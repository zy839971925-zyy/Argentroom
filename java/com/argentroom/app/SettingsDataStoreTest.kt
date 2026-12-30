package com.argentroom.app

import com.argentroom.app.settings.*
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// The Android DataStore backend chooses its atomic file move using Build.VERSION.
// Exercise both sides of API 26 instead of relying on a host stub's default SDK.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24, 35])
class SettingsDataStoreTest {
    private val dir: File = Files.createTempDirectory("settings").toFile()
    private val file = File(dir, "argentroom_settings.preferences_pb")
    private val jobs = mutableListOf<Job>()

    private val theme = stringPreferencesKey("theme")
    private val quality = intPreferencesKey("export_quality")
    private val gps = booleanPreferencesKey("export_keep_gps")

    /** A store over [file], plus a way to read what actually reached the file. */
    private fun open(
        wrap: (DataStore<Preferences>) -> DataStore<Preferences> = { it },
    ): Pair<SettingsDataStore, DataStore<Preferences>> {
        val job = SupervisorJob()
        val scope = CoroutineScope(job + Dispatchers.IO)
        jobs += job
        val dataStore = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
        return SettingsDataStore(wrap(dataStore), scope) to dataStore
    }

    private fun closeAll() = runBlocking { jobs.forEach { it.cancelAndJoin() }; jobs.clear() }

    @After fun tearDown() {
        closeAll()
        dir.deleteRecursively()
    }

    @Test fun emptyFileReadsAsDefaults() {
        val (store, _) = open()
        assertNull(store[theme])
        assertFalse(theme in store)
    }

    @Test fun editIsVisibleImmediately() {
        val (store, _) = open()
        store.edit { it[theme] = "DARK" }
        assertEquals("DARK", store[theme])
        assertTrue(theme in store)
        assertEquals("DARK", store.data.value[theme])
    }

    @Test fun editsReachTheFileInOrder() = runBlocking {
        val (store, dataStore) = open()
        for (q in 1..50) store.edit { it[quality] = q }
        store.edit { it[gps] = true }
        assertTrue("writer did not drain", store.flush(timeoutMs = 10_000))
        val persisted = dataStore.data.first()
        assertEquals(true, persisted[gps])
        assertEquals(50, persisted[quality])
    }

    @Test fun aNewStoreReadsWhatTheLastOneWrote() = runBlocking {
        val (store, dataStore) = open()
        store.edit { it[theme] = "LIGHT"; it[quality] = 80 }
        // Wait on the writer itself, then read the file back, instead of waiting for the
        // DataStore data flow to re-emit: flush() returns once the edit is persisted.
        assertTrue("writer did not drain", store.flush(timeoutMs = 10_000))
        assertEquals(80, dataStore.data.first()[quality])
        closeAll()

        val (reopened, _) = open()
        assertEquals("LIGHT", reopened[theme])
        assertEquals(80, reopened[quality])
    }

    @Test fun flushWaitsUntilEveryEditIsOnDisk() = runBlocking {
        val (store, dataStore) = open()
        assertTrue(store.flush())
        for (q in 1..20) store.edit { it[quality] = q }
        assertTrue(store.flush(timeoutMs = 10_000))
        assertEquals(20, dataStore.data.first()[quality])
    }

    @Test fun removingAKeyRestoresTheDefault() {
        val (store, _) = open()
        store.edit { it[gps] = true }
        store.edit { it.remove(gps) }
        assertNull(store[gps])
    }

    /**
     * Edits are saved as they are made, so once the writer has caught up, onStop's flush
     * must return on its fast path without waiting at all (MAD audit fix 1).
     */
    @Test fun flushDoesNotWaitOnceEditsAreSaved() = runBlocking {
        // Publication and writer acknowledgement are distinct. Hold the latter
        // deliberately instead of assuming 50 ms of host scheduling is enough.
        val published = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val (store, dataStore) = open { delegate ->
            object : DataStore<Preferences> by delegate {
                override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
                    val result = delegate.updateData(transform)
                    published.complete(Unit)
                    release.await()
                    return result
                }
            }
        }
        try {
            store.edit { it[theme] = "DARK" }
            withTimeout(10_000) {
                published.await()
                assertEquals("DARK", dataStore.data.first()[theme])
            }
            assertFalse(store.flush(timeoutMs = 0))
        } finally {
            release.complete(Unit)
        }
        assertTrue("writer did not drain", store.flush(timeoutMs = 10_000))
        assertTrue(store.flush(timeoutMs = 0))
    }

    /** A burst written as one batched edit still lands in order, removals included. */
    @Test fun aBurstOfEditsLandsInOrder() = runBlocking {
        val (store, dataStore) = open()
        for (i in 1..500) {
            store.edit { it[quality] = i }
            store.edit { if (i % 2 == 0) it[gps] = true else it.remove(gps) }
        }
        assertTrue("writer did not drain", store.flush(timeoutMs = 10_000))
        val persisted = dataStore.data.first()
        assertEquals(500, persisted[quality])
        assertEquals(true, persisted[gps])
    }

    /**
     * The first read happens in the background (MAD audit fix 4). An edit made before it
     * lands must be applied on top of the saved values, not replace them with defaults.
     */
    @Test fun anEditBeforeTheFirstReadKeepsSavedValues() = runBlocking {
        val (store, _) = open()
        store.edit { it[theme] = "LIGHT"; it[quality] = 80 }
        assertTrue("writer did not drain", store.flush(timeoutMs = 10_000))
        closeAll()

        val (reopened, dataStore) = open()
        reopened.edit { it[quality] = 50 }
        reopened.awaitLoaded()
        assertTrue(reopened.isLoaded)
        assertEquals("LIGHT", reopened[theme])
        assertEquals(50, reopened[quality])
        assertTrue("writer did not drain", reopened.flush(timeoutMs = 10_000))
        assertEquals("LIGHT", dataStore.data.first()[theme])
        assertEquals(50, dataStore.data.first()[quality])
    }
}

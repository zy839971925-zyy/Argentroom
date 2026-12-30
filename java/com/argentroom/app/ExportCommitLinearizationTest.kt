/*
 * Argentroom for Android — export publication linearization regressions. GPLv3.
 */
package com.argentroom.app

import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportCommitLinearizationTest {
    @Test
    fun publishedInsideWorkerRemainsVisibleWhenWithContextPromptlyCancelsReturn() = runBlocking {
        val linearization = ExportCommitLinearization()
        val cancellationSurfaced = AtomicBoolean(false)

        val observer = launch {
            try {
                withContext(Dispatchers.Default) {
                    linearization.markPublished("content://media/images/42")
                    currentCoroutineContext().cancel(
                        CancellationException("cancelled after provider publication"),
                    )
                }
            } catch (_: CancellationException) {
                cancellationSurfaced.set(true)
            }
        }
        joinAll(observer)

        assertTrue("test did not exercise prompt cancellation", cancellationSurfaced.get())
        assertTrue(
            "provider publication must synchronously win over cancellation at dispatcher return",
            linearization.isPublished,
        )
        assertEquals("content://media/images/42", linearization.contentUri)
    }

    @Test
    fun lateCallbackCannotOverwriteACommittedProviderHandle() {
        val l = ExportCommitLinearization()
        l.markPublished("content://media/images/1")
        l.markPublished("content://media/images/2")
        l.rememberLegacyIndex("content://media/images/3")
        assertEquals("content://media/images/1", l.contentUri)
    }

    @Test
    fun legacyRenameCountsButRequiresAnIndexBeforeSharing() {
        val l = ExportCommitLinearization()
        l.rememberLegacyIndex("content://media/images/2")
        assertFalse(l.isPublished)
        l.markPublished(null)
        l.rememberLegacyIndex("file:///Pictures/Argentroom/photo.jpg")
        assertTrue(l.isPublished)
        assertNull(l.contentUri)
        l.rememberLegacyIndex("content://media/images/5")
        assertEquals("content://media/images/5", l.contentUri)
    }

    @Test
    fun aBarePathOrFileUriIsNeverShareable() {
        assertNull("/Pictures/Argentroom/sample.jpg".shareableGalleryUri())
        assertNull("file:///Pictures/Argentroom/sample.jpg".shareableGalleryUri())
        assertNull("content://".shareableGalleryUri())
        assertNull(null.shareableGalleryUri())
    }
}

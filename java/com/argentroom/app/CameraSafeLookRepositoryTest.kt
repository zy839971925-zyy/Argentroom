package com.argentroom.app

import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.argentroom.app.look.*
import java.io.File
import java.security.MessageDigest
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Uses real app-private AtomicFile recipe storage; no real device/camera claim. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CameraSafeLookRepositoryTest {
    @Test fun sameOriginalBytesDistinctUrisRetainLocalEditsAndUndoWithoutResetMarker() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val root = File(ctx.cacheDir, "look-independent").apply { mkdirs() }
        val fileA = File(root, "a.dng").apply { writeBytes(byteArrayOf(73,73,42,0,8,0,0,0)) }
        val fileB = File(root, "b.dng").apply { writeBytes(fileA.readBytes()) }
        val fileC = File(root, "untouched.jpg").apply { writeBytes(fileA.readBytes()) }
        fun digest(f: File) = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).toList()
        val original = digest(fileA)
        val a = Uri.fromFile(fileA); val b = Uri.fromFile(fileB); val c = Uri.fromFile(fileC)
        val src = requireNotNull(Recipes.keyFor(a))
        val dst = requireNotNull(Recipes.keyFor(b))
        val other = requireNotNull(Recipes.keyFor(c))
        assertNotEquals(src, dst)
        val store = FileRecipeRepository(ctx)
        fun recipe(film: String, kelvin: Int, captureJpeg: Boolean): JSONObject =
            JSONObject(Presets.toJsonString(ParamsState())).apply {
                put("filmProfile", film)
                getJSONObject("raw").put("whiteBalance", "CUSTOM").put("temperature", kelvin)
                if (captureJpeg) getJSONObject("camera").put("captureJpegBaseOnly", true)
            }
        assertTrue(store.saveJson(src, recipe("kodak_portra_400", 3000, true).toString(), "a.dng", 0))
        assertTrue(store.saveJson(other, recipe("fujifilm_c200", 4500, false).toString(), "untouched.jpg", 0))
        val otherBefore = requireNotNull(store.peek(other))
        val targets = listOf(LookSync.Target(b.toString(), fileB.name))
        assertFalse(store.wasCleared(dst))
        var result = LookSync.paste(store, a.toString(), targets)
        assertEquals(1, result.applied); assertEquals(1, result.undo?.count)
        val inherited = requireNotNull(store.peek(dst))
        assertFalse(inherited.params.has("raw"))
        assertFalse(inherited.params.getJSONObject("camera").has("captureJpegBaseOnly"))
        assertEquals(LookSync.UndoResult(1, 0), LookSync.undo(store, requireNotNull(result.undo)))
        assertNull(store.peek(dst)); assertFalse(store.wasCleared(dst))
        // Undo an existing edit too: retain its rotation, WB and its original
        // timestamp, and preserve an intentional earlier reset marker.
        store.delete(dst)
        val previous = recipe("fujifilm_c200", 5200, false)
        assertTrue(store.saveJson(dst, previous.toString(), "b.dng", 90))
        val saved = requireNotNull(store.peek(dst))
        result = LookSync.paste(store, a.toString(), targets)
        assertEquals(1, result.applied)
        assertEquals(5200, requireNotNull(store.peek(dst)).params.getJSONObject("raw").getInt("temperature"))
        assertEquals(LookSync.UndoResult(1, 0), LookSync.undo(store, requireNotNull(result.undo)))
        val restored = requireNotNull(store.peek(dst))
        assertEquals(saved.updatedAtMillis, restored.updatedAtMillis)
        assertEquals(saved.params.toString(), restored.params.toString())
        assertEquals(90, restored.manualRotationDeg)
        assertTrue(store.wasCleared(dst))
        assertEquals(otherBefore.params.toString(), requireNotNull(store.peek(other)).params.toString())
        for (file in listOf(fileA,fileB,fileC)) assertEquals(original, digest(file))
    }
}

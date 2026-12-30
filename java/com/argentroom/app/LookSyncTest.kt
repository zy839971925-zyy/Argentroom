/*
 * Argentroom for Android -- Library look paste (multi-select sync) tests. GPLv3.
 */
package com.argentroom.app

import com.argentroom.app.look.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// Real Android logging is reached on the deliberately failed write path.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LookSyncTest {
    /** A complete, valid preset document, as the editor saves it. */
    private fun fullParams(film: String, ev: Double, crop: Boolean, center: Double, masks: JSONArray): JSONObject {
        val o = JSONObject(Presets.toJsonString(ParamsState()))
        o.put("filmProfile", film)
        o.getJSONObject("camera").put("exposureCompensationEv", ev)
        o.getJSONObject("input").put("crop", crop)
        o.getJSONObject("input").put("cropCenter", JSONArray(listOf(center, center)))
        o.put("masks", masks)
        return o
    }

    private val sourceMasks = JSONArray()
    private val targetMasks = JSONArray()

    @Test fun mergeTakesTheLookAndKeepsTheTargetsFraming() {
        val source = fullParams("kodak_portra_400", 1.5, crop = false, center = 0.5, masks = sourceMasks)
        val target = fullParams("fujifilm_c200", -1.0, crop = true, center = 0.3, masks = targetMasks)
        val merged = LookSync.merge(source, target)
        assertEquals("kodak_portra_400", merged.getString("filmProfile"))
        assertEquals(1.5, merged.getJSONObject("camera").getDouble("exposureCompensationEv"), 0.0)
        assertTrue(merged.getJSONObject("input").getBoolean("crop"))
        assertEquals(0.3, merged.getJSONObject("input").getJSONArray("cropCenter").getDouble(0), 0.0)
        assertEquals(targetMasks.toString(), merged.getJSONArray("masks").toString())
        // Neither input changed.
        assertEquals("fujifilm_c200", target.getString("filmProfile"))
        assertFalse(source.getJSONObject("input").getBoolean("crop"))
    }

    @Test fun mergeOntoAFrameWithNoRecipeCarriesNoFraming() {
        val source = fullParams("kodak_portra_400", 1.5, crop = true, center = 0.2, masks = sourceMasks)
        val merged = LookSync.merge(source, null)
        assertFalse(merged.has("masks"))
        assertFalse(merged.getJSONObject("input").has("crop"))
        assertFalse(merged.getJSONObject("input").has("cropCenter"))
        assertFalse(merged.getJSONObject("input").has("cropSize"))
        assertFalse(merged.getJSONObject("input").has("straighten"))
        // Still a document the recipe codec accepts.
        Presets.parseImportJson(merged.toString())
    }

    /** In-memory store that validates what it is given exactly as the file codec does. */
    private class FakeRepo : RecipeRepository {
        val docs = HashMap<String, RecipeDocument>()
        val unreadable = HashSet<String>()
        val generations = HashMap<String, Long>()
        var bumpOnRead: String? = null
        val failedWrites = HashSet<String>()
        override fun generation(key: String) = generations[key] ?: 0L
        override fun readResult(key: String?): RecipeReadResult {
            if (key == bumpOnRead) generations[key!!] = generation(key) + 1
            if (key in unreadable) return RecipeReadResult.IoFailure("boom")
            return docs[key]?.let { RecipeReadResult.Loaded(it) } ?: RecipeReadResult.Missing
        }
        override fun peek(key: String?) = docs[key].takeUnless { key in unreadable }
        override fun saveJson(
            key: String,
            paramsJson: String,
            sourceName: String,
            rotationDegrees: Int,
            expectedGeneration: Long?,
        ): Boolean {
            if (expectedGeneration != null && expectedGeneration != generation(key)) return false
            if (key in failedWrites) throw java.io.IOException("write failed")
            docs[key] = RecipeDocument(key, sourceName, 0L, rotationDegrees, Presets.parseImportJson(paramsJson))
            return true
        }
        override fun delete(key: String?) {
            docs.remove(key)
            if (key != null) generations[key] = generation(key) + 1
        }
        override fun restoreBatchSnapshot(key: String, previous: RecipeDocument?, expectedGeneration: Long): Boolean {
            if (expectedGeneration != generation(key) || key in failedWrites) return false
            if (previous != null) docs[key] = previous else docs.remove(key)
            generations[key] = generation(key) + 1
            return true
        }
    }

    private fun keyOf(uri: String) = "k-$uri"

    @Test fun pasteWritesEveryTargetKeepsRotationAndSkipsTheSource() {
        val repo = FakeRepo()
        val source = fullParams("kodak_portra_400", 1.0, crop = false, center = 0.5, masks = sourceMasks)
        repo.docs[keyOf("b")] = RecipeDocument(
            keyOf("b"), "b.dng", 0L, 90,
            fullParams("fujifilm_c200", 0.0, crop = true, center = 0.4, masks = targetMasks),
        )
        val result = LookSync.pasteParams(
            repo,
            Presets.parseImportJson(source.toString()),
            sourceKey = keyOf("src"),
            targets = listOf(
                LookSync.Target("b", "b.dng"),
                LookSync.Target("a", "a.jpg"),
                LookSync.Target("src", "src.jpg"),
                LookSync.Target("a", "a.jpg"),
            ),
            keyOf = ::keyOf,
        )
        assertEquals(2, result.applied); assertEquals(0, result.skipped); assertEquals(2, result.undo?.count)
        assertFalse(repo.docs.containsKey(keyOf("src")))
        val b = repo.docs.getValue(keyOf("b"))
        assertEquals(90, b.manualRotationDeg)
        assertEquals("kodak_portra_400", b.params.getString("filmProfile"))
        assertTrue(b.params.getJSONObject("input").getBoolean("crop"))
        val a = repo.docs.getValue(keyOf("a"))
        assertEquals(0, a.manualRotationDeg)
        assertEquals("a.jpg", a.sourceName)
    }

    @Test fun anUnreadableOrRacedTargetIsSkippedNotOverwritten() {
        val repo = FakeRepo()
        repo.unreadable += keyOf("bad")
        repo.bumpOnRead = keyOf("raced")
        val source = Presets.parseImportJson(
            fullParams("kodak_portra_400", 1.0, crop = false, center = 0.5, masks = sourceMasks).toString(),
        )
        val result = LookSync.pasteParams(
            repo,
            source,
            sourceKey = keyOf("src"),
            targets = listOf(LookSync.Target("bad", "bad.jpg"), LookSync.Target("raced", "raced.jpg")),
            keyOf = ::keyOf,
        )
        assertEquals(LookSync.Result(applied = 0, skipped = 2), result)
        assertTrue(repo.docs.isEmpty())
    }
    @Test fun captureLookNeverTransfersDecodeWhiteBalanceOrFrameIdentity() {
        val source = fullParams("kodak_portra_400", 1.5, true, 0.4, sourceMasks)
        val target = fullParams("fujifilm_c200", -0.5, false, 0.3, targetMasks)
        source.getJSONObject("raw").put("temperature", 3000).put("whiteBalance", "CUSTOM")
        source.getJSONObject("input").put("inputColorSpace", "sRGB").put("inputCctfDecoding", true)
        source.getJSONObject("camera").put("captureJpegBaseOnly", true)
        source.getJSONObject("camera").getJSONObject("filmEdge").put("frameNumber", 27).put("dateText", "2026/12/27")
        source.getJSONObject("camera").getJSONObject("dateStamp").put("text", "source-only")
        target.getJSONObject("raw").put("temperature", 5200).put("whiteBalance", "CUSTOM")
        target.getJSONObject("input").put("inputColorSpace", "ProPhoto RGB").put("inputCctfDecoding", false)
        target.getJSONObject("camera").getJSONObject("filmEdge").put("frameNumber", 6).put("dateText", "2026/01/02")
        target.getJSONObject("camera").getJSONObject("dateStamp").put("text", "target-only")
        val merged = LookSync.merge(source, target)
        assertEquals("kodak_portra_400", merged.getString("filmProfile"))
        assertEquals(1.5, merged.getJSONObject("camera").getDouble("exposureCompensationEv"), 0.0)
        assertEquals(target.getJSONObject("raw").toString(), merged.getJSONObject("raw").toString())
        assertEquals("ProPhoto RGB", merged.getJSONObject("input").getString("inputColorSpace"))
        assertFalse(merged.getJSONObject("input").getBoolean("inputCctfDecoding"))
        assertFalse(merged.getJSONObject("camera").has("captureJpegBaseOnly"))
        for (key in listOf("filmEdge", "dateStamp")) {
            assertEquals(target.getJSONObject("camera").getJSONObject(key).toString(),
                merged.getJSONObject("camera").getJSONObject(key).toString())
        }
        val fresh = LookSync.merge(source, null)
        assertFalse(fresh.has("raw"))
        assertFalse(fresh.getJSONObject("input").has("inputColorSpace"))
        assertFalse(fresh.getJSONObject("camera").has("captureJpegBaseOnly"))
        assertFalse(fresh.getJSONObject("camera").has("filmEdge"))
        assertFalse(fresh.getJSONObject("camera").has("dateStamp"))
        Presets.parseImportJson(fresh.toString())
    }

    @Test fun partialWriteFailureUndoRestoresOnlyExactUnchangedReceipts() {
        val repo = FakeRepo()
        val src = fullParams("kodak_portra_400", 1.0, false, 0.5, sourceMasks)
        val prior = fullParams("fujifilm_c200", -1.0, true, 0.4, targetMasks)
        val before = RecipeDocument("k-existing", "old.dng", 42L, 90, prior)
        repo.docs["k-existing"] = before
        repo.docs["k-later"] = before.copy(sourceKey = "k-later")
        repo.docs["k-fail"] = before.copy(sourceKey = "k-fail")
        repo.docs["k-unselected"] = before.copy(sourceKey = "k-unselected")
        repo.failedWrites += "k-fail"
        val result = LookSync.pasteParams(repo, src, "k-src",
            listOf(LookSync.Target("existing","a.dng"), LookSync.Target("new","b.jpg"),
                LookSync.Target("later","c.jpg"), LookSync.Target("fail","d.jpg")), ::keyOf)
        assertEquals(3, result.applied); assertEquals(1, result.skipped)
        assertEquals(3, result.undo?.count)
        val late = before.copy(sourceKey = "k-later", updatedAtMillis = 99L)
        repo.docs["k-later"] = late
        val undone = LookSync.undo(repo, requireNotNull(result.undo))
        assertEquals(LookSync.UndoResult(2,1), undone)
        assertEquals(before.params.toString(), repo.docs["k-existing"]?.params?.toString())
        assertEquals(42L, repo.docs["k-existing"]?.updatedAtMillis)
        assertEquals(90, repo.docs["k-existing"]?.manualRotationDeg)
        assertFalse(repo.docs.containsKey("k-new"))
        assertTrue(repo.docs["k-later"] === late)
        assertEquals(prior.toString(), repo.docs["k-fail"]?.params?.toString())
        assertEquals(prior.toString(), repo.docs["k-unselected"]?.params?.toString())
        // A stale repeat receipt cannot overwrite the restored or newly edited state.
        assertEquals(LookSync.UndoResult(0,3), LookSync.undo(repo, requireNotNull(result.undo)))
    }

}

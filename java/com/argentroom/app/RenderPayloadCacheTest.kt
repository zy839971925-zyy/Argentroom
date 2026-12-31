/*
 * Argentroom for Android — idle pre-render payload store tests (issue #179). GPLv3.
 *
 * The defect to guard against is a HIT that returns the wrong pixels: a payload from another
 * edit, another app build, or a half-written file. Every one of those must read as a miss,
 * because a miss only costs a re-render while a wrong hit exports someone else's image.
 */
package com.argentroom.app

import com.argentroom.app.export.*
import com.argentroom.app.render.*
import com.argentroom.engine.ColorSpace
import com.argentroom.engine.SimResult
import com.argentroom.engine.SpektraParams
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CancellationException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RenderPayloadCacheTest {

    private val root = File(System.getProperty("java.io.tmpdir"), "spk-prerender-${System.nanoTime()}")

    @After
    fun cleanup() {
        root.listFiles()?.forEach { it.delete() }
        root.delete()
    }

    private var allocations = 0
    private var releases = 0

    private fun cache(contract: String = "app11/0.9.0/engine-2026-09-02") =
        RenderPayloadCache(root, contract, log = { _, _ -> }, allocate = { bytes ->
            allocations++
            val buffer = ByteBuffer.allocateDirect(bytes.toInt()).order(ByteOrder.nativeOrder())
            OwnedPayload(buffer) { releases++ }
        })

    private fun result(width: Int, height: Int, fill: (Int) -> Float): SimResult {
        val buffer = ByteBuffer
            .allocateDirect(width * height * 3 * 4)
            .order(ByteOrder.nativeOrder())
        val floats = buffer.asFloatBuffer()
        for (i in 0 until width * height * 3) floats.put(i, fill(i))
        return SimResult.fromExternalBuffer(buffer, width, height, ColorSpace.SRGB) { }
    }

    @Test fun sameLengthCorruptionReleasesRgbAndCannotBecomeAHit() {
        val store = cache()
        result(512, 480) { (it % 81) * .017f }.use { assertTrue(store.put("x", it)) }
        val bin = File(root, "payload.bin")
        java.io.RandomAccessFile(bin, "rw").use { f ->
            val at = f.length() / 2; f.seek(at); val b = f.read(); f.seek(at); f.write(b xor 0x40)
        }
        assertTrue(store.holds("x")) // Cheap probe is deliberately not a full RGB scan.
        val beforeA = allocations; val beforeR = releases
        assertNull(store.get("x"))
        assertEquals(beforeA + 1, allocations); assertEquals(beforeR + 1, releases)
        assertTrue(!store.holds("x"))
    }

    @Test fun sameLengthHdrSceneCorruptionDoesNotPoisonTheUsableRgb() {
        val store = cache()
        val tap = SceneLuma(191, 97, FloatArray(191 * 97) { it * .125f })
        result(7, 9) { it * .25f }.use { assertTrue(store.put("x", it, tap)) }
        org.junit.Assert.assertArrayEquals(tap.y, requireNotNull(store.getScene("x")).y, 0f)
        val bin = File(root, "scene.bin")
        val bytes = bin.readBytes(); bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte(); bin.writeBytes(bytes)
        assertNull(store.getScene("x"))
        assertNotNull(store.get("x")?.use { it.width })
    }

    @Test fun legacyAndModernChecksumMatchForHeapSliceAndDirectSegments() {
        val bytes = ByteArray(132_877) { ((it * 71) xor (it ushr 7)).toByte() }
        val expected = java.util.zip.CRC32().apply { update(bytes, 13, bytes.size - 31) }.value
        for (modern in listOf(true, false)) for (direct in listOf(true, false)) {
            val crc = PayloadIntegrity(modern)
            val buf = if (direct) ByteBuffer.allocateDirect(bytes.size) else ByteBuffer.allocate(bytes.size)
            buf.put(bytes); buf.position(13); buf.limit(bytes.size - 18)
            val window=buf.slice()
            for (end in listOf(173, 100_000, window.capacity())) {
                val part = window.duplicate().apply { limit(end) }
                crc.add(part); window.position(end)
            }
            assertEquals(expected, crc.value)
        }
    }

    @Test fun idleReadinessMatchesExportWithoutLoadingAnyPixels() {
        val bins = File(root, "payload.bin")
        val meta = File(root, "payload.json")
        val hour = 3_600_000L
        val cases = listOf(
            "fresh", "23h", "25h", "short", "extended", "empty", "no-meta", "no-pixels",
            "invalid-json", "zero-width", "negative-height", "bytes", "color", "other-key",
            "other-build", "old-during-stage", "staged-only", "staged-and-old",
        )
        for (case in cases) {
            val normal = cache()
            result(4, 3) { it * .125f }.use { assertTrue(normal.put("k", it)) }
            assertTrue(normal.holds("k")) // warm the metadata memo before changing a file
            val before = allocations
            val request = if (case == "other-key" || case == "staged-and-old") "new" else "k"
            val store = if (case == "other-build") cache("different") else normal
            fun change(field: String, value: Any) {
                meta.writeText(org.json.JSONObject(meta.readText()).put(field, value).toString())
                assertTrue(meta.setLastModified(System.currentTimeMillis() - 100_000L))
            }
            when (case) {
                "23h" -> assertTrue(meta.setLastModified(System.currentTimeMillis() - 23 * hour))
                "25h" -> assertTrue(meta.setLastModified(System.currentTimeMillis() - 25 * hour))
                "short" -> bins.writeBytes(bins.readBytes().copyOf(8))
                "extended" -> bins.appendBytes(byteArrayOf(0))
                "empty" -> bins.writeBytes(ByteArray(0))
                "no-meta" -> assertTrue(meta.delete())
                "no-pixels" -> assertTrue(bins.delete())
                "invalid-json" -> meta.writeText("{ \"key\": \"k\"")
                "zero-width" -> change("width", 0)
                "negative-height" -> change("height", -3)
                "bytes" -> change("bytes", 12L)
                "color" -> change("color_space", "UNKNOWN")
                "old-during-stage", "staged-and-old", "staged-only" -> {
                    File(root, "payload.tmp").writeBytes(byteArrayOf(7))
                    if (case == "staged-only") {
                        assertTrue(meta.delete())
                        assertTrue(bins.delete())
                    }
                }
            }
            val entries = root.listFiles().orEmpty().associate { it.name to it.length() }
            val held = store.holds(request)
            assertEquals("no pixel allocation: $case", before, allocations)
            assertEquals("read-only probe: $case", entries, root.listFiles().orEmpty().associate { it.name to it.length() })
            val restored = store.get(request)?.use { it.width == 4 && it.height == 3 } == true
            val expected = case in setOf("fresh", "23h", "old-during-stage")
            assertEquals("actual restore: $case", expected, restored)
            assertEquals("idle readiness: $case", restored, held)
            assertEquals(allocations, releases)
            if (case in setOf("other-key", "other-build", "staged-and-old")) {
                requireNotNull(normal.get("k")).close()
            }
        }
    }

    @Test
    fun cancelledRestoreReleasesThePrivateCopyButKeepsThePayload() {
        val c = cache()
        result(1024, 512) { 0.125f }.use { assertTrue(c.put("k", it)) }
        var checks = 0
        assertThrows(CancellationException::class.java) { c.get("k") { ++checks >= 3 } }
        assertEquals(1, allocations)
        assertEquals(1, releases)
        requireNotNull(c.get("k")).use { assertEquals(1024, it.width) }
        assertEquals(2, allocations)
        assertEquals(2, releases)
    }

    @Test
    fun cancelledReplacementLeavesThePreviousRenderAndNoStage() {
        val c = cache()
        result(3, 2) { 0.125f }.use { assertTrue(c.put("first", it)) }
        result(1024, 512) { 0.5f }.use { candidate ->
            var checks = 0
            assertThrows(CancellationException::class.java) {
                c.put("new", candidate) { ++checks >= 3 }
            }
        }
        assertTrue(!File(root, "payload.tmp").exists())
        assertNull(c.get("new"))
        requireNotNull(c.get("first")).use { assertEquals(3, it.width) }
    }

    @Test
    fun `a stored render comes back with the same pixels and geometry`() {
        val store = cache()
        result(4, 3) { it * 0.25f }.use { assertTrue(store.put("k", it)) }

        val restored = store.get("k")
        assertNotNull("the payload must be readable", restored)
        restored!!.use {
            assertEquals(4, it.width)
            assertEquals(3, it.height)
            assertEquals(ColorSpace.SRGB, it.colorSpace)
            it.acquireDataLease().use { lease ->
                val floats = lease.data.duplicate().order(ByteOrder.nativeOrder()).asFloatBuffer()
                for (i in 0 until 4 * 3 * 3) assertEquals(i * 0.25f, floats.get(i), 0f)
            }
        }
    }

    @Test
    fun `a restored payload gives its buffer back exactly once, when the result closes`() {
        val cache = cache()
        result(3, 2) { it.toFloat() }.use { cache.put("k", it) }

        val restored = requireNotNull(cache.get("k"))
        assertEquals(1, allocations)
        assertEquals(0, releases)
        restored.close()
        assertEquals(1, releases)
        restored.close()
        assertEquals(1, releases)
    }

    @Test
    fun `a different edit is a miss, not another edit's pixels`() {
        val store = cache()
        result(2, 2) { 1f }.use { store.put("first", it) }
        assertNull(store.get("second"))
    }

    @Test
    fun `a payload from another app build is a miss`() {
        result(2, 2) { 1f }.use { cache("app11/0.9.0/engine-A").put("k", it) }
        assertNull(cache("app12/0.9.1/engine-B").get("k"))
    }

    @Test
    fun `a truncated payload is a miss`() {
        val store = cache()
        result(2, 2) { 1f }.use { store.put("k", it) }
        val payload = File(root, "payload.bin")
        payload.writeBytes(payload.readBytes().copyOf(8))
        assertNull(store.get("k"))
        assertTrue("a payload that failed its length check must not linger", !payload.exists())
    }

    @Test
    fun `a payload whose metadata never landed is a miss`() {
        val store = cache()
        result(2, 2) { 1f }.use { store.put("k", it) }
        File(root, "payload.json").delete()
        assertNull(store.get("k"))
    }

    @Test
    fun `unreadable metadata is a miss rather than a crash`() {
        val store = cache()
        result(2, 2) { 1f }.use { store.put("k", it) }
        File(root, "payload.json").writeText("{ not json")
        assertNull(store.get("k"))
    }

    @Test
    fun `an empty store is a miss`() {
        assertNull(cache().get("k"))
        assertEquals(0L, cache().sizeBytes())
    }

    @Test
    fun `the key ignores container choices and tracks the engine inputs`() {
        val source = ExportCacheKey.Source("abc", 10L, 4096, "kind=IMAGE")
        val params = SpektraParams(
            filmProfile = "kodak_portra_400",
            printProfile = "kodak_portra_endura",
        )
        val base = RenderPayloads.key(source, params, ColorSpace.SRGB, "c1")
        assertEquals(base, RenderPayloads.key(source, params, ColorSpace.SRGB, "c1"))
        assertTrue(base != RenderPayloads.key(source, params, ColorSpace.PROPHOTO, "c1"))
        assertTrue(base != RenderPayloads.key(source, params, ColorSpace.SRGB, "c2"))
        assertTrue(
            base != RenderPayloads.key(
                ExportCacheKey.Source("abd", 10L, 4096, "kind=IMAGE"), params, ColorSpace.SRGB, "c1",
            ),
        )
    }

    @Test
    fun `the Ultra HDR scene tap is stored and restored with its payload`() {
        val store = cache()
        val tap = SceneLuma(3, 2, floatArrayOf(0.1f, 2f, 9.5f, 0f, 1f, 64f))
        result(4, 3) { 0.5f }.use { assertTrue(store.put("k", it, tap)) }
        val back = requireNotNull(store.getScene("k"))
        assertEquals(3, back.width)
        assertEquals(2, back.height)
        for (i in tap.y.indices) assertEquals(tap.y[i], back.y[i], 0f)
        assertNull("another edit's key must not see this tap", store.getScene("other"))
    }

    @Test
    fun `a payload stored without a tap has none, and a new put drops the old tap`() {
        val store = cache()
        result(2, 2) { 0f }.use { store.put("a", it, SceneLuma(1, 1, floatArrayOf(5f))) }
        result(2, 2) { 0f }.use { store.put("b", it) }
        assertNull(store.getScene("b"))
        assertNull(store.getScene("a"))
    }

    @Test
    fun `a truncated tap reads as a miss`() {
        val store = cache()
        result(2, 2) { 0f }.use { store.put("k", it, SceneLuma(2, 2, FloatArray(4) { 1f })) }
        File(root, "scene.bin").writeBytes(ByteArray(6))
        assertNull(store.getScene("k"))
        assertNotNull("the payload itself stays valid", store.get("k")?.also { it.close() })
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import com.argentroom.app.render.*
import com.argentroom.engine.ColorSpace
import com.argentroom.engine.SimResult
import java.io.File
import java.net.URLClassLoader
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private fun storeAt(root: File) = RenderPayloadCache(root, "staging-recovery", log = { _, _ -> })
private fun result() = SimResult.fromExternalBuffer(
    ByteBuffer.allocateDirect(1024 * 1024 * 12).order(ByteOrder.nativeOrder()),
    1024, 1024, ColorSpace.SRGB,
) {}

object InterruptedRenderer {
    @JvmStatic fun main(args: Array<String>) {
        val root = File(args.single()); val scratch = File(root, "payload.tmp")
        result().use { pixels ->
            // This is the actual cache write, not random bytes chosen to look like the writer's.
            storeAt(root).put("interrupted-negative", pixels) {
                if (scratch.length() >= 4L shl 20) Runtime.getRuntime().halt(73)
                false
            }
        }
        error("writer unexpectedly completed before the requested interruption")
    }
}

class FailedPreRenderCleanupTest {
    @get:Rule val temp = TemporaryFolder()
    @Test fun aRelaunchedCacheCanReportAndDeleteAnActualInterruptedProducer() {
        val root = temp.newFolder("render"); val scratch = File(root, "payload.tmp")
        val source = File(root, "source.dng").apply { writeText("original") }
        val foreign = File(root, "other.tmp").apply { writeText("unowned") }
        val io = temp.newFile("child-output")
        val cli = File(System.getProperty("java.home"), "bin/java").path
        // Gradle test workers can keep their test/runtime jars in a child URL loader.
        val classpath = (System.getProperty("java.class.path").split(File.pathSeparator) +
            generateSequence(Thread.currentThread().contextClassLoader) { it.parent }
                .filterIsInstance<URLClassLoader>().flatMap { it.urLs.asSequence() }
                .filter { it.protocol == "file" }.map { File(it.toURI()).path }.toList()
        ).distinct().joinToString(File.pathSeparator)
        val process = ProcessBuilder(cli, "-Xmx100m","-cp", classpath,
            "com.argentroom.app.InterruptedRenderer", root.absolutePath)
            .redirectErrorStream(true).redirectOutput(io).start()
        assertTrue(process.waitFor(30, TimeUnit.SECONDS))
        assertEquals(io.readText(), 73, process.exitValue())
        assertEquals(4L shl 20, scratch.length())
        val fresh = storeAt(root)
        assertFalse(fresh.holds("interrupted-negative"))
        assertEquals(scratch.length(), fresh.maintain(false).bytes)
        assertTrue(scratch.exists())
        assertEquals(4L shl 20, fresh.maintain(true).bytes)
        assertFalse(scratch.exists())
        assertEquals(0, fresh.maintain(false).bytes)
        assertEquals("original", source.readText()); assertEquals("unowned", foreign.readText())
    }

    @Test fun clearCannotUnlinkTheWritersLiveOwnedStage() {
        val root = temp.newFolder("render"); val scratch = File(root, "payload.tmp")
        val store = storeAt(root); val parked = CountDownLatch(1); val resume = CountDownLatch(1)
        val entered = CountDownLatch(1); val pool = Executors.newFixedThreadPool(2)
        try {
            val writing = pool.submit<Boolean> { result().use { frame ->
                store.put("live",frame) {
                    if (scratch.length() >= 4L shl 20 && parked.count != 0L) {
                        parked.countDown()
                        check(resume.await(10, TimeUnit.SECONDS))
                    }
                    false
                }
            } }
            assertTrue(parked.await(10, TimeUnit.SECONDS))
            val clearing = pool.submit<Long> { entered.countDown(); store.maintain(true).bytes }
            assertTrue(entered.await(4, TimeUnit.SECONDS))
            try { clearing.get(120, TimeUnit.MILLISECONDS); fail("clear raced the live writer") }
            catch (_: java.util.concurrent.TimeoutException) { }
            assertEquals(4L shl 20, scratch.length());resume.countDown()
            assertTrue(writing.get(10, TimeUnit.SECONDS))
            assertTrue(clearing.get(10, TimeUnit.SECONDS) >= 12L shl 20)
            assertFalse(scratch.exists());assertEquals(0,store.maintain(false).bytes)
        } finally { resume.countDown();pool.shutdownNow() }
    }

    @Test fun canonicalOwnedNameCannotEraseAnotherFilesContentsThroughALink() {
        val root = temp.newFolder("render");val outside=temp.newFile("kept.dng").apply {writeText("source")}
        val link=File(root,"payload.tmp").toPath();Files.createSymbolicLink(link,outside.toPath())
        assertEquals(0,storeAt(root).maintain(true).bytes)
        assertEquals("source",outside.readText());assertTrue(Files.isSymbolicLink(link))
    }
}

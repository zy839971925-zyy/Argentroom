// SPDX-License-Identifier: GPL-3.0-only
// Proof-only: do not include in the production candidate.
package com.argentroom.app

import android.app.Application
import com.argentroom.engine.MemoryBudgetStage
import com.argentroom.engine.SpektraEngine
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class JointNativeAdmissionHostDiagnosticTest {
    @Test fun realMemoryAdmissionLibraryAndToken() {
        val expected = File(requireNotNull(System.getenv("ARGENTROOM_JOINT_HOST_DIR")),"libspektra.so").canonicalPath
        println("HOST_JNI_EXPECTED=$expected")
        println("HOST_JNI_JAVA_LIBRARY_PATH=${System.getProperty("java.library.path")}")
        println("HOST_JNI_LD_LIBRARY_PATH=${System.getenv("LD_LIBRARY_PATH")}")
        fun loaded(): List<String> = File("/proc/self/maps").readLines().filter { "libspektra.so" in it }
        try {
            // Do not go through the optional observer's protected catch-all;
            // show the genuine native loader error if one is present.
            val before = JSONObject(SpektraEngine.memoryBudgetSnapshotJson())
            assertTrue(before.has("limit_bytes"))
            val token = SpektraEngine.reserveJvmMemory(256 * 1024L, MemoryBudgetStage.DECODE)
            assertTrue("real memory reservation was denied", token > 0L)
            try {
                assertTrue("expected host ELF not mapped: ${loaded()}", loaded().any { expected in it })
            } finally {
                assertTrue("real native memory reservation was not released",SpektraEngine.releaseJvmMemory(token))
            }
            println("HOST_JNI_REAL_RESERVE_RELEASE=ok")
        } catch (failure:Throwable) {
            // Runner-local diagnostics only; the production observer remains
            // privacy-preserving and has exactly the same reviewed bytes.
            println("HOST_JNI_THROWABLE=${failure.javaClass.name}: ${failure.message}")
            failure.printStackTrace(System.out)
            throw failure
        } finally {
            println("HOST_JNI_MAPPINGS=${loaded()}")
        }
    }
}

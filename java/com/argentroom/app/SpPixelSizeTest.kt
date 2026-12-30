/* Argentroom · original-size metadata ownership in the phone editor. GPLv3. */
package com.argentroom.app

import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import androidx.compose.runtime.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.argentroom.app.silverphase.rememberSpPixelSize
import com.argentroom.app.silverphase.spReadPixelSize
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SpPixelSizeTest {
    @get:Rule(order = 0) val hostActivity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    private val context get() = RuntimeEnvironment.getApplication()
    private class Owner : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this)
    }

    private class Dispatch : CoroutineDispatcher() {
        val work = ConcurrentLinkedQueue<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { work.add(block) }
    }

    private val gate = Dispatch()
    private val worker = Executors.newSingleThreadExecutor()
    private val owner = Owner()
    private val first = Uri.parse("content://org.argentroom.example/image/AA")
    private val second = Uri.parse("content://org.argentroom.example/image/aa")
    private val calls = ConcurrentLinkedQueue<Uri>()
    private var display: String? = null
    private var source by mutableStateOf<Uri?>(first)
    private var hidden by mutableStateOf(false)
    private var allowed by mutableStateOf(true)
    private var generation by mutableStateOf(1L)
    private var onMain = false
    @Volatile private var firstBytes = byteArrayOf()

    private fun jpg(width: Int, height: Int, rotation: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val f = File.createTempFile("size-test", ".jpg", context.cacheDir)
        return try {
            f.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it)) }
            ExifInterface(f.path).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, rotation.toString())
                saveAttributes()
            }
            f.readBytes()
        } finally {
            bitmap.recycle()
            f.delete()
        }
    }

    @Before fun data() {
        val resolver = shadowOf(context.contentResolver)
        firstBytes = jpg(59, 37, ExifInterface.ORIENTATION_ROTATE_90)
        val alternate = jpg(91, 49, ExifInterface.ORIENTATION_NORMAL)
        for (uri in listOf(first, second)) {
            resolver.registerInputStreamSupplier(uri) {
                calls.add(uri)
                if (Looper.myLooper() == Looper.getMainLooper()) onMain = true
                ByteArrayInputStream(if (uri == first) firstBytes else alternate)
            }
        }
    }

    private fun settle() {
        compose.waitForIdle()
        shadowOf(Looper.getMainLooper()).idle()
        compose.waitForIdle()
    }

    private fun mount(state: Lifecycle.State = Lifecycle.State.RESUMED) {
        owner.lifecycle.currentState = state
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                val value = rememberSpPixelSize(context, source.takeIf { allowed }, generation, !hidden, gate)
                SideEffect { display = value }
            }
        }
        settle()
    }

    private fun drain() {
        var count = 0
        while (true) {
            settle()
            val task = gate.work.poll() ?: return
            check(count++ < 20)
            worker.submit(task).get(4, TimeUnit.SECONDS)
        }
    }

    private fun update(action: () -> Unit) {
        compose.runOnIdle(action)
        settle()
    }

    @After fun close() {
        try {
            if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.CREATED)) {
                update { owner.lifecycle.currentState = Lifecycle.State.DESTROYED }
                drain()
            }
        } finally { worker.shutdownNow() }
        assertFalse(onMain)
    }

    @Test fun originalOrientationAndSameUriReplacementAreNotAnOldCaption() {
        mount()
        drain()
        assertEquals("37 × 59", display)
        update { source = second; generation++ }
        assertNull(display)
        drain()
        assertEquals("91 × 49", display)
        update { source = first; generation++ }
        drain()
        firstBytes = jpg(113, 61, ExifInterface.ORIENTATION_TRANSVERSE)
        update { generation++ }
        assertNull(display)
        drain()
        assertEquals("61 × 113", display)
        update { source = null; generation++ }
        assertNull(display)
    }

    @Test fun pendingAccessAndRevocationRejectEvenAReadableProvider() {
        allowed = false
        mount()
        drain()
        assertTrue(calls.isEmpty())
        update { allowed = true }
        update { allowed = false }
        drain()
        assertTrue(calls.isEmpty())
        update { allowed = true }
        drain()
        assertEquals("37 × 59", display)
        update { allowed = false }
        assertNull(display)
        assertEquals(2, calls.size)
    }

    @Test fun aHiddenCaptionSkipsNewWorkWithoutReloadingItsCurrentPhoto() {
        mount(Lifecycle.State.CREATED)
        drain()
        assertTrue(calls.isEmpty())
        update { owner.lifecycle.currentState = Lifecycle.State.STARTED }
        drain()
        assertEquals("37 × 59", display)
        update { hidden = true }
        update { hidden = false }
        drain()
        assertEquals(2, calls.size)
        update { hidden = true; source = second; generation++ }
        drain()
        assertEquals(2, calls.size)
        update { hidden = false }
        drain()
        assertEquals("91 × 49", display)
        assertEquals(4, calls.size)
    }

    @Test fun cancellationBetweenBoundsAndExifDoesNotOpenAnotherStream() {
        // The owner disappears before the second provider call.
        var checks = 0
        val value = worker.submit<String?> {
            spReadPixelSize(context, first) { ++checks == 1 }
        }.get(4, TimeUnit.SECONDS)
        assertNull(value)
        assertEquals(listOf(first), calls.toList())
    }
}

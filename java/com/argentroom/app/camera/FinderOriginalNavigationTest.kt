// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.net.Uri
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FinderOriginalNavigationTest {
    @Test fun lateProviderReturnAfterPauseCannotOpenOrClearTheNextRequest() = runBlocking {
        val old = Uri.parse("content://private/old.dng")
        val chosen = Uri.parse("content://private/new.dng")
        val first = CompletableDeferred<Unit>()
        val second = CompletableDeferred<Unit>()
        val opened = mutableListOf<Uri>()
        val started = mutableListOf<Uri>()
        val owner = FinderOriginalNavigation(this) { uri ->
            started += uri
            // Some providers finish blocking I/O regardless of our cancellation.
            withContext(NonCancellable) { (if (uri == old) first else second).await() }
            true
        }
        owner.check(old, { true }) { opened += old }
        yield()
        assertEquals(listOf(old), started)
        owner.cancel()
        assertFalse(owner.verifying)
        owner.check(chosen, { true }) { opened += chosen }
        yield()
        owner.check(old, { true }) { fail("An already pending archive read must not be replaced") }
        assertEquals(listOf(old, chosen), started)
        first.complete(Unit)
        repeat(4) { yield() }
        assertTrue(opened.isEmpty())
        assertTrue(owner.verifying)
        second.complete(Unit)
        repeat(4) { yield() }
        assertEquals(listOf(chosen), opened)
        assertFalse(owner.verifying)
    }

    @Test fun supersedingShutterDuringRetainedFileReadNeverOpensAnOlderNegative() = runBlocking {
        val file = Uri.parse("content://private/negative.dng")
        val attempt = MutableStateFlow<CameraReviewAttempt?>(CameraReviewAttempt(1, "negative", file))
        val shots = MutableStateFlow(emptyList<SpCameraShot>())
        val entered = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val owner = FinderOriginalNavigation(this) {
            entered.complete(Unit)
            finish.await()
            true
        }
        owner.openLatest(checkNotNull(resolveCameraEditorTarget(attempt.value, shots.value, null)), 1, null,
            attempt, shots, { true }, { fail("New shutter superseded the file") }, { fail("Not a missing original") })
        entered.await()
        assertTrue(owner.latest)
        assertTrue(owner.verifying)
        attempt.value = CameraReviewAttempt(2)
        finish.complete(Unit)
        repeat(4) { yield() }
        assertFalse(owner.latest)
        assertFalse(owner.verifying)
    }
}

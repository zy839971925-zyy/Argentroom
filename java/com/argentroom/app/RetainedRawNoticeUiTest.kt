// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import android.net.Uri
import androidx.compose.runtime.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.argentroom.app.camera.*
import com.argentroom.app.editor.RetainedCameraCropNotice
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class RetainedRawNoticeUiTest {
    @get:Rule(order=0) val host = ComposeHostActivityRule()
    @get:Rule(order=1) val compose = createComposeRule()

    @Test fun lateResultOnlyExplainsTheExactOpenDngAndNeverRelabelsAFailedRetention() {
        val ctx = RuntimeEnvironment.getApplication()
        fun original(ms:String) = Uri.parse("content://${ctx.packageName}.camera/captures/Argentroom_20261231_122434_$ms.dng")
        val first = original("001")
        val second = original("002")
        var source by mutableStateOf(first)
        val shots = MutableStateFlow(emptyList<SpCameraShot>())
        val notices = mutableListOf<Uri>()
        fun shot(uri:Uri, phase:SpShotPhase, reason:CaptureRawRejection?) =
            SpCameraShot(if(uri==first) 1 else 2,uri,requireNotNull(uri.lastPathSegment),"film",phase,null,null,null,rawRejection=reason)
        compose.setContent {
            val open = source
            RetainedCameraCropNotice(ctx,open,shots) { notices += open }
        }
        compose.runOnIdle { shots.value=listOf(shot(second,SpShotPhase.FAILED,CaptureRawRejection.GEOMETRY)) }
        compose.runOnIdle { assertEquals(emptyList<Uri>(),notices); shots.value=listOf(shot(first,SpShotPhase.RETAIN_FAILED,CaptureRawRejection.GEOMETRY)) }
        compose.runOnIdle { assertEquals(emptyList<Uri>(),notices); shots.value=listOf(shot(first,SpShotPhase.FAILED,CaptureRawRejection.GEOMETRY)) }
        compose.waitUntil(5000) { notices.size == 1 }
        compose.runOnIdle { shots.value=shots.value+shot(second,SpShotPhase.DONE,null); source=second }
        compose.runOnIdle { assertEquals(listOf(first),notices) }
    }
}

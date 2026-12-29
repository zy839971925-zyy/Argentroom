// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.argentroom.app.editor.CameraOriginBackHandler
import com.argentroom.app.editor.cameraEditorOriginMatches
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CameraOriginBackUiTest {
    @get:Rule(order=0) val host=ComposeHostActivityRule()
    @get:Rule(order=1) val compose=createComposeRule()

    @Test fun sameOriginalReturnsToCameraOnlyAfterDismissingTopSurface(){
        val origin="content://com.argentroom.app.camera/Argentroom_20261229_075000_123.dng"
        var current by mutableStateOf<String?>(origin)
        var fromCamera by mutableStateOf<String?>(origin)
        var overlay by mutableStateOf(true)
        var camera=0;var normal=0
        lateinit var activity:ComponentActivity
        compose.setContent {
            val owner=LocalActivity.current as ComponentActivity
            SideEffect { activity=owner }
            BackHandler { normal++ }
            CameraOriginBackHandler(fromCamera,current){camera++}
            BackHandler(enabled=overlay){overlay=false}
            Box{}
        }
        fun back(){compose.runOnIdle{activity.onBackPressedDispatcher.onBackPressed()};compose.waitForIdle()}
        back();compose.runOnIdle{assertFalse(overlay);assertEquals(0,camera);assertEquals(0,normal)}
        back();compose.runOnIdle{assertEquals(1,camera);assertEquals(0,normal)}
        compose.runOnIdle{current="content://external/new.dng"}
        back();compose.runOnIdle{assertEquals(1,camera);assertEquals(1,normal)}
        compose.runOnIdle{current=origin;fromCamera=null}
        back();compose.runOnIdle{assertEquals(1,camera);assertEquals(2,normal)}
        assertFalse(cameraEditorOriginMatches(null,null))
    }
}

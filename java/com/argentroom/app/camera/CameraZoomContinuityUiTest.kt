// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import com.argentroom.app.ComposeHostActivityRule
import com.argentroom.app.R
import com.argentroom.app.ui.SpektraTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Actual Compose drag through a synthetic change in the *observed* range.
 * No physical OEM lens behavior is asserted on Robolectric. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[35],qualifiers="zh-rCN-w320dp-h640dp-port-mdpi")
class CameraZoomContinuityUiTest {
    @get:Rule(order=0) val host=ComposeHostActivityRule()
    @get:Rule(order=1) val compose=createComposeRule()
    val label get()=RuntimeEnvironment.getApplication().getString(R.string.camera_drive_zoom_roll)
    private val anchors=listOf(.55f,1f,2f,5f).map{q->
        OpticAnchor(q,CameraHardwareLens("test$q","test$q",null,false,
            null,null,emptyList(),emptyList(),null))
    }

    private fun proof(label:String) {
        if(System.getenv("ARGENTROOM_DESK_PROOFS")!="1")return
        val dir=File("build/reports/desk-proofs").apply{mkdirs()}
        val bitmap=compose.onNodeWithTag("zoom-continuity").captureToImage().asAndroidBitmap()
        dir.resolve("zoom-continuity-$label.png").outputStream().use{
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))
        }
    }

    @Test fun aRangeAndAnchorRefreshKeepsTheOriginalPointerDown() {
        var high by mutableStateOf(8f)
        var ratio by mutableStateOf(2f)
        var marks by mutableStateOf(anchors)
        val requests=mutableListOf<Float>()
        val drags=mutableListOf<Boolean>()
        var cancels=0
        compose.setContent {
            SpektraTheme(dark=true,dynamicColor=false){
                Box(Modifier.width(280.dp).testTag("zoom-continuity")){
                    CameraZoomRing(.55f,high,ratio,true,0f,true,{},physicalAnchors=marks,
                        onDragCancel={cancels++},onDraggingChange={drags+=it},
                        onZoom={requests+=it;ratio=it})
                }
            }
        }
        val dial=compose.onNodeWithContentDescription(label)
        dial.performTouchInput { down(center);moveBy(Offset(64f,0f)) }
        compose.waitForIdle()
        compose.runOnIdle {
            assertEquals(listOf(true),drags)
            assertTrue("first physical command",requests.isNotEmpty()&&ratio>3f)
        }
        proof("before-range-change")
        val boundary=compose.runOnIdle {
            // A newly bound sensor reports a smaller real range and the
            // public route list changes width; user has not lifted a finger.
            high=3f;ratio=minOf(ratio,high);marks=anchors.take(3)
            requests.size
        }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(listOf(true),drags);assertEquals(0,cancels) }
        proof("while-range-changed")
        dial.performTouchInput { moveBy(Offset(-25f,0f));up() }
        compose.runOnIdle {
            assertEquals(listOf(true,false),drags)
            assertEquals(0,cancels)
            assertTrue(requests.size>boundary)
            assertTrue(requests.drop(boundary).all{it in .55f..3f})
            assertTrue(ratio<3f)
        }
        proof("after-release")
    }

    @Test fun displayedPendingIntentStartsTheNewDragAndDisableCancelsIt() {
        var enabled by mutableStateOf(true)
        val requests=mutableListOf<Float>()
        val drags=mutableListOf<Boolean>()
        var cancelled=0
        compose.setContent {
            SpektraTheme(dark=true,dynamicColor=false){
                Box(Modifier.width(280.dp).testTag("zoom-continuity")){
                    CameraZoomRing(.55f,8f,1.7f,enabled,0f,true,{},pendingRatio=3.5f,
                        physicalAnchors=anchors,onDragCancel={cancelled++},
                        onDraggingChange={drags+=it},onZoom={requests+=it})
                }
            }
        }
        val dial=compose.onNodeWithContentDescription(label)
        dial.performTouchInput { down(center);moveBy(Offset(30f,0f)) }
        compose.waitForIdle()
        compose.runOnIdle {
            assertTrue(requests.first()>3.5f)
            assertEquals(listOf(true),drags)
            enabled=false
        }
        compose.waitForIdle()
        val count=compose.runOnIdle {
            assertEquals(1,cancelled);assertEquals(listOf(true,false),drags);requests.size
        }
        dial.performTouchInput { moveBy(Offset(30f,0f));up() }
        compose.runOnIdle { assertEquals(count,requests.size);assertEquals(1,cancelled) }
    }
}

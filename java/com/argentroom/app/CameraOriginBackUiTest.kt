// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import androidx.navigationevent.DirectNavigationEventInput
import kotlinx.coroutines.flow.collect
import com.argentroom.app.editor.CameraOriginBackHandler
import com.argentroom.app.editor.cameraEditorOriginMatches
import com.argentroom.app.editor.Category
import com.argentroom.app.editor.editorWideBackCategory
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

    /** Actual locked Navigation3 and Activity 1.13 dispatcher with the
     * camera/library routes removed before receiving the editor's Back. */
    @Test fun actualNavDisplayRootReceivesDirectBackAfterCameraRouteWasPopped(){
        val origin="content://com.argentroom.app.camera/Argentroom_source.dng"
        val stack=mutableStateListOf("editor","library","camera")
        var ownsPhoto by mutableStateOf(false)
        var panel by mutableStateOf(false)
        var cameraReturns=0;var navPops=0
        lateinit var activity:ComponentActivity
        compose.setContent {
            val owner=LocalActivity.current as ComponentActivity
            SideEffect { activity=owner }
            NavDisplay(backStack=stack,
                onBack={navPops++;if(stack.size>1)stack.removeAt(stack.lastIndex)},
                entryDecorators=listOf(rememberSaveableStateHolderNavEntryDecorator()),
                entryProvider={ route -> NavEntry(route) {
                    if(route=="editor"&&stack.last()=="editor"){
                        CameraOriginBackHandler(origin.takeIf{ownsPhoto},origin) {
                            ownsPhoto=false;cameraReturns++;stack.add("library");stack.add("camera")
                        }
                        PredictiveBackHandler(enabled=panel){events->events.collect{};panel=false}
                    }
                    Box{}
                }})
        }
        compose.runOnIdle{ownsPhoto=true;while(stack.size>1)stack.removeAt(stack.lastIndex);panel=true}
        compose.waitForIdle()
        // Platform-style navigation input uses the same NavEvent dispatcher
        // as Activity's registered OnBackInvokedCallback.
        lateinit var input:DirectNavigationEventInput
        compose.runOnIdle{
            input=DirectNavigationEventInput()
            activity.navigationEventDispatcher.addInput(input)
            input.backCompleted()
        }
        compose.waitForIdle()
        compose.runOnIdle{assertFalse(panel);assertEquals(0,cameraReturns);assertEquals(0,navPops)}
        compose.runOnIdle{input.backCompleted()}
        compose.waitForIdle()
        compose.runOnIdle{assertEquals(1,cameraReturns);assertEquals("camera",stack.last());assertEquals(0,navPops)}
    }


    @Test fun aHiddenWideCategoryCannotConsumeTheActualNarrowCameraReturn(){
        val origin="content://test/CameraOriginal.dng"
        var narrow by mutableStateOf(true)
        var visiblePhonePanel by mutableStateOf(true)
        val hiddenWideCursor=Category.FRAME
        var returned=0;var wideClosed=0
        lateinit var hostActivity:ComponentActivity
        compose.setContent{
            val owner=LocalActivity.current as ComponentActivity
            SideEffect{hostActivity=owner}
            CameraOriginBackHandler(origin,origin){returned++}
            PredictiveBackHandler(enabled=editorWideBackCategory(hiddenWideCursor,narrow)!=null){events->
                events.collect{};wideClosed++
            }
            BackHandler(enabled=narrow&&visiblePhonePanel){visiblePhonePanel=false}
            Box{}
        }
        fun back(){compose.runOnIdle{hostActivity.onBackPressedDispatcher.onBackPressed()};compose.waitForIdle()}
        back();compose.runOnIdle{assertFalse(visiblePhonePanel);assertEquals(0,returned);assertEquals(0,wideClosed)}
        back();compose.runOnIdle{assertEquals(1,returned);assertEquals(0,wideClosed)}
        compose.runOnIdle{narrow=false}
        back();compose.runOnIdle{assertEquals(1,returned);assertEquals(1,wideClosed)}
    }

}

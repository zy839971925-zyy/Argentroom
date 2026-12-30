// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.awaitCancellation
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import com.argentroom.app.ComposeHostActivityRule
import com.argentroom.app.ui.SpektraTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The real production boundary compared with the prior inline Box.
 * Counters record committed compositions, not elapsed time/FPS.
 * No fake camera or HAL is involved in this structural test.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[35],qualifiers="en-rUS-w320dp-h600dp-port-mdpi")
class CameraChromeBoundaryUiTest {
    @get:Rule(order=0)val activity=ComposeHostActivityRule()
    @get:Rule(order=1)val compose=createComposeRule()

    private class Counts {
        var owner=0
        var chrome=0
        var mounted=0
        var disposed=0
        var effectStarted=0
        var effectCancelled=0
        var clicked:Int?=null
    }

    @Composable
    private fun Owner(
        boundary:Boolean,display:MutableIntState,ownerVersion:MutableIntState,
        showing:MutableState<Boolean>,counts:Counts,tag:String,
    ){
        val version=ownerVersion.intValue
        SideEffect{counts.owner++}
        val modifier=Modifier.size(140.dp,92.dp).testTag("$tag-container")
        if(boundary){
            CameraChromeBoundary(modifier){
                val visible=showing.value
                if(visible)Probe(display.intValue,version,counts,tag)
            }
        }else{
            // Keep this literal inline Box as the old implementation's
            // control; extracting a separate lambda here would obscure
            // whether the display state read invalidated the owner.
            Box(modifier){
                val visible=showing.value
                if(visible)Probe(display.intValue,version,counts,tag)
            }
        }
    }

    @Composable
    private fun BoxScope.Probe(value:Int,version:Int,counts:Counts,tag:String){
        SideEffect{counts.chrome++}
        DisposableEffect(Unit){
            counts.mounted++
            onDispose{counts.disposed++}
        }
        // Model a child's independent visual hint coroutine. An ordinary
        // state update must not restart it, and removing the overlay must
        // cancel it before another overlay can acquire its own effect.
        LaunchedEffect(version){
            counts.effectStarted++
            try{awaitCancellation()}finally{counts.effectCancelled++}
        }
        Text("$version:$value",Modifier.align(Alignment.BottomEnd).testTag(tag)
            .clickable{counts.clicked=value})
    }

    private fun change(block:()->Unit){compose.runOnIdle(block);compose.waitForIdle()}

    @Test fun presentationReadsStopInvalidatingParentButKeepRealLabelGeometryAndAction(){
        val display=mutableIntStateOf(0);val ownerVersion=mutableIntStateOf(10)
        val showing=mutableStateOf(true);val old=Counts();val next=Counts()
        compose.setContent{
            SpektraTheme(dark=true,dynamicColor=false){
                Column{
                    Owner(false,display,ownerVersion,showing,old,"inline")
                    Owner(true,display,ownerVersion,showing,next,"boundary")
                }
            }
        }
        compose.waitForIdle()
        val oldRoot=old.owner;val nextRoot=next.owner
        val oldChild=old.chrome;val nextChild=next.chrome
        fun equalBoxLocalGeometry(){
            val ob=compose.onNodeWithTag("inline-container").fetchSemanticsNode().boundsInRoot
            val nb=compose.onNodeWithTag("boundary-container").fetchSemanticsNode().boundsInRoot
            val ot=compose.onNodeWithTag("inline").fetchSemanticsNode().boundsInRoot
            val nt=compose.onNodeWithTag("boundary").fetchSemanticsNode().boundsInRoot
            assertEquals(ob.width,nb.width,.1f);assertEquals(ob.height,nb.height,.1f)
            assertEquals(ot.right-ob.left,nt.right-nb.left,.1f)
            assertEquals(ot.bottom-ob.top,nt.bottom-nb.top,.1f)
        }
        equalBoxLocalGeometry()
        for(i in 1..20){
            change{display.intValue=i}
            compose.onNodeWithTag("inline").assertTextEquals("10:$i")
            compose.onNodeWithTag("boundary").assertTextEquals("10:$i")
        }
        compose.runOnIdle{
            assertTrue("inline owner should see visual reads: ${old.owner-oldRoot}",old.owner-oldRoot>=20)
            assertEquals("ordinary boundary owner was invalidated by a child-only read",nextRoot,next.owner)
            assertTrue(old.chrome-oldChild>=20)
            assertTrue(next.chrome-nextChild>=20)
            assertEquals(1,old.mounted);assertEquals(1,next.mounted)
            assertEquals(0,old.disposed);assertEquals(0,next.disposed)
            assertEquals(1,old.effectStarted);assertEquals(1,next.effectStarted)
            assertEquals(0,old.effectCancelled);assertEquals(0,next.effectCancelled)
        }
        equalBoxLocalGeometry()
        // Actual semantics and callback use the latest display, not a stale
        // content lambda from the initial owner composition.
        compose.onNodeWithTag("inline").assertHasClickAction().performClick()
        compose.onNodeWithTag("boundary").assertHasClickAction().performClick()
        compose.runOnIdle{assertEquals(20,old.clicked);assertEquals(20,next.clicked)}
        change{ownerVersion.intValue=11}
        compose.onNodeWithTag("inline").assertTextEquals("11:20")
        compose.onNodeWithTag("boundary").assertTextEquals("11:20")
        compose.runOnIdle{
            assertTrue(next.owner>nextRoot);assertEquals(1,next.mounted)
            assertEquals(2,next.effectStarted);assertEquals(1,next.effectCancelled)
        }
    }

    @Test fun childOverlayLeavesAndReentersWithoutChangingOwnerLifetime(){
        val display=mutableIntStateOf(3);val ownerVersion=mutableIntStateOf(1)
        val showing=mutableStateOf(true);val next=Counts()
        compose.setContent{
            SpektraTheme(dark=true,dynamicColor=false){
                Owner(true,display,ownerVersion,showing,next,"boundary")
            }
        }
        compose.waitForIdle()
        val root=next.owner
        change{showing.value=false}
        compose.onNodeWithTag("boundary").assertDoesNotExist()
        compose.runOnIdle{
            assertEquals(root,next.owner);assertEquals(1,next.mounted);assertEquals(1,next.disposed)
            assertEquals(1,next.effectStarted);assertEquals(1,next.effectCancelled)
        }
        change{display.intValue=5}
        change{showing.value=true}
        compose.onNodeWithTag("boundary").assertTextEquals("1:5").performClick()
        compose.runOnIdle{
            assertEquals(root,next.owner);assertEquals(2,next.mounted);assertEquals(1,next.disposed)
            assertEquals(2,next.effectStarted);assertEquals(1,next.effectCancelled)
            assertEquals(5,next.clicked)
        }
    }
}

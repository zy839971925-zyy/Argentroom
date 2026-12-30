// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.argentroom.app.ComposeHostActivityRule
import com.argentroom.app.ui.SpektraTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The real memoized production functions; the fixture supplies only public
 * metadata, not a camera or an actual RAW/preview/physical-sensor receipt.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[35],qualifiers="en-rUS-w320dp-h600dp-port-mdpi")
class CameraFinderCatalogMemoUiTest {
    @get:Rule(order=0)val activity=ComposeHostActivityRule()
    @get:Rule(order=1)val compose=createComposeRule()

    private fun lens(parent:String,child:String?,focal:Float,diagonal:Double,front:Boolean=false,
        main:Boolean=false,unity:Boolean=false)=CameraHardwareLens(
        "camera:$parent"+(child?.let{"/physical:$it"}?:""),parent,child,front,null,focal,
        emptyList(),emptyList(),null,mainMatch=main,focalChoicesMm=listOf(focal),
        sensorDiagonalMm=diagonal,unityOpticalReference=unity,
    )

    @Test fun stableInventoryAndReferenceSurviveZoomButInvalidateForRealChanges(){
        val main=lens("group","main",6f,9.0,main=true,unity=true)
        val wide=lens("group","wide",3f,9.0)
        val tele=lens("tele",null,12f,6.0)
        val childAlias=lens("group","tele",12f,6.0)
        val frontLens=lens("selfie",null,4f,5.0,front=true,unity=true)
        val both=listOf(main,wide,childAlias,tele,frontLens)
        val generation=mutableIntStateOf(1)
        val hardware=mutableStateOf<List<CameraHardwareLens>?>(null)
        val front=mutableStateOf(false)
        val observedUnity=mutableStateOf<String?>(null)
        val zoom=mutableFloatStateOf(1f)
        data class Observation(val catalog:FacingCameraCatalog,val ref:FinderOpticalReference,val ratio:Float)
        val seen=mutableListOf<Observation>()
        compose.setContent{
            SpektraTheme(dark=true,dynamicColor=false){
                val c=rememberFacingCameraCatalog(generation.intValue,hardware.value,front.value)
                val r=rememberFinderOpticalReference(c,observedUnity.value)
                val ratio=zoom.floatValue
                SideEffect{seen+=Observation(c,r,ratio)}
                Text("Zoom ${ratio}")
            }
        }
        fun change(block:()->Unit):Observation{
            compose.runOnIdle(block);compose.waitForIdle()
            return seen.last()
        }
        compose.waitForIdle()
        assertTrue(seen.last().catalog.routes.isEmpty())
        assertNull(seen.last().ref.main)
        val ready=change{hardware.value=both}
        assertEquals(listOf(main,wide,childAlias,tele),ready.catalog.routes)
        assertEquals(listOf(main,wide,tele),ready.catalog.selectable)
        assertEquals(main,ready.ref.main);assertEquals(main,ready.ref.unity)
        assertEquals(listOf(.5f,1f,3f),ready.ref.anchors.map{opticMarkLabel(it.ratio)})
        // Real owner recompositions, same static routes/reference instances.
        val before=seen.size
        repeat(20){ i->
            val current=change{zoom.floatValue=1f+(i+1)*.05f}
            assertEquals(zoom.floatValue,current.ratio,0f)
            assertSame(ready.catalog,current.catalog);assertSame(ready.ref,current.ref)
            assertSame(ready.catalog.selectable,current.catalog.selectable)
            assertSame(ready.ref.anchors,current.ref.anchors)
        }
        assertTrue(seen.size-before>=20)
        // The actual unity observation must take effect without dropping the
        // independently recorded legacy-main eligibility.
        val observed=change{observedUnity.value=wide.id}
        assertSame(ready.catalog,observed.catalog)
        assertNotSame(ready.ref,observed.ref)
        assertEquals(main,observed.ref.main);assertEquals(wide,observed.ref.unity)
        assertEquals(listOf(1f,2f,6f),observed.ref.anchors.map{opticMarkLabel(it.ratio)})
        val newOwner=change{generation.intValue=2}
        assertNotSame(observed.catalog,newOwner.catalog)
        assertNotSame(observed.ref,newOwner.ref)
        assertEquals(observed.catalog.selectable,newOwner.catalog.selectable)
        assertEquals(observed.ref.anchors,newOwner.ref.anchors)
        val selfie=change{front.value=true}
        assertNotSame(newOwner.catalog,selfie.catalog)
        assertEquals(listOf(frontLens),selfie.catalog.routes)
        assertTrue(selfie.catalog.selectable.isEmpty())
        assertEquals(frontLens,selfie.ref.main);assertEquals(frontLens,selfie.ref.unity)
        assertTrue(selfie.ref.anchors.isEmpty())
        val back=change{front.value=false}
        assertEquals(listOf(main,wide,tele),back.catalog.selectable)
        val changed=change{hardware.value=both.filterNot{it==tele}}
        assertNotSame(back.catalog,changed.catalog)
        assertEquals(listOf(main,wide,childAlias),changed.catalog.selectable)
        assertEquals(childAlias,changed.ref.anchors.last().route)
        val unknown=change{hardware.value=null}
        assertTrue(unknown.catalog.routes.isEmpty());assertTrue(unknown.catalog.selectable.isEmpty())
        assertNull(unknown.ref.main);assertNull(unknown.ref.unity);assertTrue(unknown.ref.anchors.isEmpty())
        val restored=change{hardware.value=both;observedUnity.value=null}
        assertNotSame(ready.catalog,restored.catalog)
        assertEquals(main,restored.ref.unity)
        assertEquals(ready.ref.anchors,restored.ref.anchors)
    }
}

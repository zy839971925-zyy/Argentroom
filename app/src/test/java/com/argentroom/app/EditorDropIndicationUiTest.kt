// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import android.content.ClipData
import android.content.ClipDescription
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.view.DragEvent
import android.view.View
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.core.content.FileProvider
import com.argentroom.app.editor.EditorFrame
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.source.droppedContentUri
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="zh-rCN-w760dp-h640dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EditorDropIndicationUiTest {
    @get:Rule(order=0) val host = ComposeHostActivityRule()
    @get:Rule(order=1) val compose = createComposeRule()
    private val ctx get() = RuntimeEnvironment.getApplication()

    // Use the API35 platform DragEvent factory. No synthetic Compose hover state or direct
    // onDrop invocation: dispatch through the mounted AndroidComposeView and native DnD adapter.
    private val factory = DragEvent::class.java.declaredMethods.single {
        it.name == "obtain" && it.parameterTypes.size == 12
    }.apply { isAccessible=true }
    // API35 ViewRootImpl#setDragFocus synthesizes ENTERED/EXITED directly on the focused
    // ViewHandler. ViewGroup.dispatchDragEvent intentionally has no such action cases.
    private val focusHandler = View::class.java.getDeclaredMethod("callDragEventHandler",DragEvent::class.java)
        .apply { isAccessible=true }
    private fun focusEvent(action:Int) = action==DragEvent.ACTION_DRAG_ENTERED || action==DragEvent.ACTION_DRAG_EXITED
    private fun event(action:Int,desc:ClipDescription,data:ClipData?):DragEvent {
        val isFocus=focusEvent(action)
        return factory.invoke(null,action,if(isFocus)0f else 60f,if(isFocus)0f else 100f,
            0f,0f,0,null,desc,data,null,null,false) as DragEvent
    }
    private fun save(name:String){
        val b=compose.onRoot().captureToImage().asAndroidBitmap()
        File("build/reports/drop-proof",name+".png").also { it.parentFile!!.mkdirs() }
            .outputStream().use { assertTrue(b.compress(Bitmap.CompressFormat.PNG,100,it)) }
    }

    @Test fun androidViewEventsOpenAnActualContentPhotoAndCannotOutliveAnExportOrCancel() {
        RuntimeEnvironment.setFontScale(2f)
        var accept by mutableStateOf(true); var modal by mutableStateOf(false)
        var ordinary=0; var adopted=0
        lateinit var androidView:View
        val src=File(ctx.filesDir,"shared-sources/drop-fixture.png").also { it.parentFile!!.mkdirs() }
        val image=Bitmap.createBitmap(23,17,Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.CYAN) }
        src.outputStream().use { image.compress(Bitmap.CompressFormat.PNG,100,it) }
        val uri=FileProvider.getUriForFile(ctx,ctx.packageName+".sharedsources",src)
        val clip=ClipData(ClipDescription("photo",arrayOf("image/png")),ClipData.Item(uri))
        var data=clip
        fun send(action:Int):Boolean {
            val result=compose.runOnUiThread {
                val native=event(action,data.description,if(action==DragEvent.ACTION_DROP)data else null)
                if(focusEvent(action)) focusHandler.invoke(androidView,native) as Boolean
                else androidView.dispatchDragEvent(native)
            }
            compose.waitForIdle()
            return result
        }
        fun enter(){
            // A new Android drag starts in a separate user event, after the frame that
            // re-enables the editor. Do not deliver both inside the same test frame.
            compose.waitForIdle()
            assertTrue("Eligible target accepts a new OS drag after the UI frame",send(DragEvent.ACTION_DRAG_STARTED))
            send(DragEvent.ACTION_DRAG_ENTERED)
            send(DragEvent.ACTION_DRAG_LOCATION)
            compose.waitForIdle()
        }
        val ready=ctx.getString(R.string.photo_drop_ready); val busy=ctx.getString(R.string.photo_drop_busy)
        compose.setContent {
            androidView=LocalView.current
            SpektraTheme(dark=true,dynamicColor=false){
                CompositionLocalProvider(LocalSpReduceMotion provides true) {
                    EditorFrame(modalOverlayShown=modal,acceptDrop=accept,onDropImage={
                        val received=droppedContentUri(it.toAndroidDragEvent().clipData) ?: return@EditorFrame false
                        val got=ctx.contentResolver.openInputStream(received)?.use(BitmapFactory::decodeStream)
                        require(got?.width==23 && got.height==17 && got.getPixel(5,6)==android.graphics.Color.CYAN)
                        adopted++;true
                    },topBar={},body={_,_-> Button(onClick={ordinary++}) { Text("Open file picker") } },overlays={})
                }
            }
        }
        compose.onNodeWithText("Open file picker").performClick(); assertEquals(1,ordinary)
        enter()
        compose.onNodeWithText(ready).assertIsDisplayed()
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion,LiveRegionMode.Polite)).assertExists()
        save("01-tablet-accepted")
        compose.runOnIdle{accept=false}
        compose.onNodeWithText(ready).assertDoesNotExist()
        compose.onNodeWithText(busy).assertIsDisplayed()
        save("02-busy-stale-target")
        assertFalse(send(DragEvent.ACTION_DROP));send(DragEvent.ACTION_DRAG_ENDED)
        assertEquals(0,adopted);compose.onNodeWithText(busy).assertDoesNotExist()
        assertFalse(send(DragEvent.ACTION_DRAG_STARTED));send(DragEvent.ACTION_DRAG_ENDED)
        compose.runOnIdle{accept=true}
        enter();send(DragEvent.ACTION_DRAG_EXITED);compose.onNodeWithText(ready).assertDoesNotExist()
        send(DragEvent.ACTION_DRAG_ENDED);assertEquals(0,adopted)
        enter();compose.runOnIdle{modal=true};compose.onNodeWithText(ready).assertDoesNotExist()
        compose.onNodeWithText(busy).assertDoesNotExist();assertFalse(send(DragEvent.ACTION_DROP))
        send(DragEvent.ACTION_DRAG_ENDED);compose.runOnIdle{modal=false}
        enter();assertTrue(send(DragEvent.ACTION_DROP));send(DragEvent.ACTION_DRAG_ENDED)
        assertEquals(1,adopted);compose.onNodeWithText(ready).assertDoesNotExist()
        data=ClipData.newPlainText("no photo","text")
        assertFalse(send(DragEvent.ACTION_DRAG_STARTED));send(DragEvent.ACTION_DRAG_ENDED)
        compose.onNodeWithText("Open file picker").performClick();assertEquals(2,ordinary)
    }
}

package com.argentroom.app.silverphase

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.argentroom.app.ComposeHostActivityRule
import com.argentroom.app.library.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="w320dp-h600dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SpImageLoadingUiTest {
    @get:Rule(order=0) val host=ComposeHostActivityRule()
    @get:Rule(order=1) val compose=createComposeRule()

    @Test fun exactRevisionKeepsRealRasterButAChangedSourceRejectsLatePixels(){
        val frame=BrowseFrame("content://test/current",false,4096,LibraryRevision(1))
        val low=LibraryPreviewKey(frame,128)
        val large=low.copy(edge=512)
        val replaced=large.copy(frame=frame.copy(revision=LibraryRevision(2)))
        assertNotEquals(low,large)
        assertNotEquals(large,replaced)
        val current=mutableStateOf<LibraryPreviewKey?>(low)
        val work=listOf(low,large,replaced).associateWith{CompletableDeferred<Bitmap>()}
        val calls=java.util.concurrent.CopyOnWriteArrayList<LibraryPreviewKey>()
        val rendered=java.util.concurrent.CopyOnWriteArrayList<String>()
        fun pixels(color:Int)=Bitmap.createBitmap(32,32,Bitmap.Config.ARGB_8888).apply{eraseColor(color)}
        compose.setContent{
            val image=rememberSpLoadedValue(current.value,cached={null},
                load={key->
                    calls+=key
                    // A provider may complete even after the request has been
                    // cancelled. The real composition must reject that result.
                    withContext(NonCancellable){work.getValue(key).await()}
                },retainWhileLoading=::sameLibraryPreviewSource)
            androidx.compose.runtime.SideEffect { rendered.add(current.value.toString()) }
            Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.White).testTag("photo")){
                image?.let{Image(it.asImageBitmap(),contentDescription="loaded",modifier=Modifier.fillMaxSize())}
            }
        }
        fun seen(key:LibraryPreviewKey){
            try{compose.waitUntil(10000){calls.contains(key)}}
            catch(failure:Throwable){throw AssertionError("expected $key; actual calls=$calls rendered=$rendered",failure)}
            assertEquals("one actual decode for $key",1,calls.count{it==key})
        }
        fun request(next:LibraryPreviewKey?){
            compose.runOnIdle{
                current.value=next
                assertEquals(next,current.value)
                androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
            }
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
        fun color():Int=compose.onNodeWithTag("photo").captureToImage().asAndroidBitmap().let{
            it.getPixel(it.width/2,it.height/2)
        }
        try{
        seen(low)
        work.getValue(low).complete(pixels(Color.RED))
        compose.waitUntil(5000){compose.onAllNodesWithContentDescription("loaded").fetchSemanticsNodes().isNotEmpty()}
        assertEquals(Color.RED,color())
        request(large)
        seen(large)
        // Keeping the old bitmap does not skip the new high-resolution load.
        assertEquals(Color.RED,color())
        request(replaced)
        seen(replaced)
        compose.onNodeWithContentDescription("loaded").assertDoesNotExist()
        work.getValue(large).complete(pixels(Color.GREEN))
        compose.waitForIdle()
        compose.onNodeWithContentDescription("loaded").assertDoesNotExist()
        assertEquals(Color.WHITE,color())
        work.getValue(replaced).complete(pixels(Color.BLUE))
        compose.waitUntil(5000){compose.onAllNodesWithContentDescription("loaded").fetchSemanticsNodes().isNotEmpty()}
        assertEquals(Color.BLUE,color())
        request(null)
        compose.onNodeWithContentDescription("loaded").assertDoesNotExist()
        assertEquals(Color.WHITE,color())
        assertEquals(listOf(low,large,replaced),calls)
        }finally{
            work.values.forEach{if(!it.isCompleted)it.complete(pixels(Color.WHITE))}
        }
    }

    @Test fun continuityNeedsKnownPhotoRevisionOrTheIdenticalBundledAsset(){
        val a=LibraryPreviewKey(BrowseFrame("content://test/a",false,13,LibraryRevision(1)),128)
        assertTrue(sameLibraryPreviewSource(a,a.copy(edge=512)))
        assertFalse(sameLibraryPreviewSource(a,a.copy(frame=a.frame.copy(uri="content://test/b"))))
        assertFalse(sameLibraryPreviewSource(a,a.copy(frame=a.frame.copy(revision=LibraryRevision(2)))))
        val unknown=a.copy(frame=a.frame.copy(revision=null))
        assertFalse(sameLibraryPreviewSource(unknown,unknown.copy(edge=512)))
        assertTrue(sameSpCoverAsset(spCoverKey("static/a@b.webp",64),spCoverKey("static/a@b.webp",384)))
        assertFalse(sameSpCoverAsset(spCoverKey("static/a.webp",64),spCoverKey("static/b.webp",64)))
    }
}

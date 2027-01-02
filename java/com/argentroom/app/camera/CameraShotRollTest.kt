// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.argentroom.app.R
import com.argentroom.app.render.CropBox
import com.argentroom.app.render.sampledDisplayRegionBitmap
import com.argentroom.engine.LinearImage
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CameraShotRollTest {
    private fun shot(id: Long, phase: SpShotPhase = SpShotPhase.WAITING)=SpCameraShot(
        id=id,original=Uri.parse("content://test/$id.dng"),name="$id.dng",
        filmName="test",phase=phase,latent=null,developed=null,resultUri=null,
    )

    @Test fun recoveredBacklogAndTerminalNoticesRemainHonestBeyondTheRecentHistoryLimit() {
        var roll=emptyList<SpCameraShot>()
        for(id in 1L..65L) roll=compactCameraRoll(roll+shot(id))
        assertEquals(65,roll.count{it.phase.inProgress})
        assertFalse(cameraCanExpose(true,true,true,false,false,true,roll.count{it.phase.inProgress}))
        val notice=RollNotices(roll)
        roll=compactCameraRoll(roll.map { if(it.id==1L)it.copy(phase=SpShotPhase.RETAIN_FAILED,failed=true) else it })
        assertEquals(R.string.studio_camera_original_failed,notice.read(roll))
        for(id in 2L..40L) roll=compactCameraRoll(roll.map{if(it.id==id)it.copy(phase=SpShotPhase.DONE)else it})
        assertEquals(25,roll.count{it.phase.inProgress})
        assertEquals(24,roll.count{!it.phase.inProgress})
        assertEquals((41L..65L).toList(),roll.filter{it.phase.inProgress}.map{it.id})
        for(id in 41L..58L) roll=compactCameraRoll(roll.map{if(it.id==id)it.copy(phase=SpShotPhase.DONE)else it})
        assertEquals(7,roll.count{it.phase.inProgress})
        // The existing queue admission policy is unchanged.
        assertTrue(cameraCanExpose(true,true,true,false,false,true,roll.count{it.phase.inProgress}))
        assertEquals(65L,roll.last().id)
    }

    @Test fun losingTheLatestShotOrRawAuthorityRecyclesOnlyNeverPublishedImages() {
        val state=MutableStateFlow(listOf(shot(1L)))
        fun bitmap()=Bitmap.createBitmap(20,16,Bitmap.Config.ARGB_8888)
        val latent=bitmap()
        assertTrue(publishLatestCameraBitmap(state,1L,latent){s,b->s.copy(latent=b)})
        assertFalse(latent.isRecycled)
        assertSame(latent,state.value.single().latent?.asAndroidBitmap())
        val raw=bitmap()
        assertTrue(publishLatestCameraBitmap(state,1L,raw){s,b->s.copy(captureProof=b,captureProofIsRaw=true)})
        val losingJpeg=bitmap()
        assertFalse(publishLatestCameraBitmap(state,1L,losingJpeg){s,b->s.takeUnless{it.captureProofIsRaw}?.copy(captureProof=b)})
        assertTrue(losingJpeg.isRecycled)
        assertSame(raw,state.value.single().captureProof?.asAndroidBitmap())
        val racing=bitmap()
        assertFalse(publishLatestCameraBitmap(state,1L,racing){s,b->
            // Model a real intervening shutter between reading and CAS.
            state.value=compactCameraRoll(state.value+shot(2L))
            s.copy(captureProof=b)
        })
        assertTrue(racing.isRecycled)
        assertEquals(2L,state.value.last().id)
        assertNull(state.value.first().captureProof)
        assertNull(state.value.first().latent)
        assertFalse("may still be in a Compose/archival reader",latent.isRecycled)
        assertFalse(raw.isRecycled)
        latent.recycle();raw.recycle()
    }

    @Test fun obsoleteRawProofStopsMidRowsAndNeverInvalidatesTheOriginalLease() {
        val w=320;val h=240
        val buffer=ByteBuffer.allocateDirect(w*h*12).order(ByteOrder.nativeOrder())
        val floats=buffer.asFloatBuffer()
        for(y in 0 until h) for(x in 0 until w) {
            floats.put((x+1f)/w);floats.put((y+1f)/h);floats.put(.25f)
        }
        val input=LinearImage(buffer,w,h)
        val box=CropBox(24,16,272,204)
        try {
            var checkpoints=0
            try {
                sampledDisplayRegionBitmap(input,box,96){if(++checkpoints==6)throw ObsoleteCameraProof()}
                fail("obsolete proof must stop")
            } catch(_:ObsoleteCameraProof) {}
            assertEquals(6,checkpoints)
            // The actual current source can still render; cancelled optional
            // work neither mutates its pixels nor retires its native lease.
            val reference=sampledDisplayRegionBitmap(input,box,96)
            val current=sampledDisplayRegionBitmap(input,box,96){}
            try {
                assertTrue(reference.sameAs(current))
                assertEquals(96,current.width)
                assertEquals(72,current.height)
            } finally {reference.recycle();current.recycle()}
        } finally {input.close()}
    }
}

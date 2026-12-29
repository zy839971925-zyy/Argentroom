// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import android.graphics.Bitmap
import com.argentroom.app.editor.publishDraftBitmap
import com.argentroom.app.render.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DraftBitmapPublicationTest {
    @Test fun lateDraftDuringNewRevisionDebounceRecyclesOnlyUnpublishedPixels(){
        val gate=RenderPublicationGate()
        val old=gate.begin(gate.nextRevision(),RenderPublicationPriority.DRAFT)
        val retained=Bitmap.createBitmap(3,2,Bitmap.Config.ARGB_8888)
        retained.eraseColor(0xff224466.toInt())
        var visible=retained
        val late=Bitmap.createBitmap(3,2,Bitmap.Config.ARGB_8888)
        val next=gate.nextRevision()
        try{
            assertFalse(publishDraftBitmap(late,gate,old,true){visible=it})
            assertTrue(late.isRecycled)
            assertSame(retained,visible)
            assertEquals(0xff224466.toInt(),visible.getPixel(1,1))
            val fresh=Bitmap.createBitmap(3,2,Bitmap.Config.ARGB_8888)
            fresh.eraseColor(0xff3355aa.toInt())
            val ticket=gate.begin(next,RenderPublicationPriority.DRAFT)
            assertTrue(publishDraftBitmap(fresh,gate,ticket,true){visible=it})
            // A job cancelled/superseded after the synchronous handoff must
            // never own the displayed bitmap's cleanup.
            gate.nextRevision()
            assertSame(fresh,visible)
            assertFalse(fresh.isRecycled)
            assertEquals(0xff3355aa.toInt(),visible.getPixel(1,1))
            fresh.recycle()
        }finally{if(!late.isRecycled)late.recycle();retained.recycle()}
    }

    @Test fun cancelledBeforeUiHandoffDisposesCandidateAndDoesNotClaimTheRevision(){
        val gate=RenderPublicationGate()
        val ticket=gate.begin(gate.nextRevision(),RenderPublicationPriority.DRAFT)
        val dropped=Bitmap.createBitmap(3,2,Bitmap.Config.ARGB_8888)
        var published=false
        assertFalse(publishDraftBitmap(dropped,gate,ticket,false){published=true})
        assertFalse(published);assertTrue(dropped.isRecycled)
        assertTrue(gate.tryClaim(ticket))
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import com.argentroom.app.silverphase.spSourcePixelLabel
import org.junit.Assert.*
import org.junit.Test

/** The exact header/proxy pairs are independently reproduced using actual
 * public Sony/Fuji/iPhone RAWs and the disposable virtual camera. */
class RawSourcePixelLabelTest {
    @Test fun knownEmbeddedJpegBoundsNeverOwnTheRawSourceLabel(){
        assertEquals("4032 × 3024",spSourcePixelLabel(true,"image/jpeg",852,640,4032,3024,4032,3024,false))
        assertEquals("3024 × 4032",spSourcePixelLabel(true,"image/jpeg",852,640,4032,3024,4032,3024,true))
        assertEquals("6000 × 4000",spSourcePixelLabel(true,"image/jpeg",1616,1080,6000,4000,6000,4000,false))
        assertEquals("9504 × 6336",spSourcePixelLabel(true,"image/jpeg",1616,1080,9504,6336,9504,6336,false))
        assertEquals("8256 × 6192",spSourcePixelLabel(true,"image/jpeg",4000,3000,8256,6192,4000,3000,false))
        assertEquals("8640 × 5760",spSourcePixelLabel(true,null,-1,-1,8640,5760,8640,5760,false))
    }
    @Test fun actualPlatformRawAndOrdinaryRasterBoundsRemainIntact(){
        assertEquals("1376 × 1840",spSourcePixelLabel(true,"image/x-adobe-dng",1840,1376,1856,1392,0,0,true))
        assertEquals("852 × 640",spSourcePixelLabel(false,"image/jpeg",852,640,4032,3024,4032,3024,false))
        assertEquals("37 × 59",spSourcePixelLabel(false,"image/jpeg",59,37,0,0,0,0,true))
        assertEquals("300 × 500",spSourcePixelLabel(false,null,-1,-1,500,0,123,300,true))
    }
    @Test fun rawCannotBorrowAmbiguousPreviewOrIncompleteMetadata(){
        assertNull(spSourcePixelLabel(true,"image/jpeg",1616,1080,1616,1080,9504,6336,false))
        assertNull(spSourcePixelLabel(true,"image/jpeg",1616,1080,9504,0,1616,1080,false))
        assertNull(spSourcePixelLabel(true,null,-1,-1,0,0,1616,1080,false))
    }
}

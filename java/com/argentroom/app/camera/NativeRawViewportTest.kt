// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera
import org.junit.Assert.*
import org.junit.Test

class NativeRawViewportTest{
    @Test fun actualCenteredNativeRectangleAndExplicitSquareAreSupported(){
        assertTrue(nativePreviewViewport(1440,1080,0,0,1440,1080,960,720,4080,3072,false))
        assertTrue(nativePreviewViewport(1440,1080,0,0,1440,1080,720,960,4080,3072,false))
        assertTrue(nativePreviewViewport(1440,1080,0,0,1440,1080,720,720,4080,3072,true))
    }
    @Test fun unknownCropOrNonNativeAspectNeverAuthorizesNewShutter(){
        assertFalse(nativePreviewViewport(1440,1080,10,0,1420,1080,960,720,4080,3072,false))
        assertFalse(nativePreviewViewport(1920,1080,0,0,1920,1080,960,720,4080,3072,false))
        assertFalse(nativePreviewViewport(1440,1080,0,0,1440,1080,1080,1920,4080,3072,false))
        assertFalse(nativePreviewViewport(1440,1080,0,0,1440,1080,0,0,4080,3072,false))
        assertFalse(nativePreviewViewport(1440,1080,0,0,1440,1080,960,720,4080,3072,true))
    }
}

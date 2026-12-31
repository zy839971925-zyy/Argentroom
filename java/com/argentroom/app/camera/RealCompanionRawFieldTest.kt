// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import com.argentroom.engine.LinearImage
import java.awt.image.BufferedImage
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.imageio.ImageIO
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Real JPEG byte streams + real scene-linear buffer. No hardware or OEM claim. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RealCompanionRawFieldTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun fullFieldVsAlreadyCroppedCompanionDeterminesWhetherThePrintCanBeProduced() {
        val w = 512
        val h = 384
        val data = ByteBuffer.allocateDirect(w*h*12).order(ByteOrder.nativeOrder())
        fun intensity(x: Int, y: Int): Float {
            val u = x.toDouble()
            val v = y.toDouble()
            return (.46 + .14*sin(.086*u+.022*v) + .12*cos(.098*v-.019*u) +
                .13*cos(.17*u)*sin(.075*v) + .09*sin(.093*u+.0013*u*v)).toFloat()
        }
        for (y in 0 until h) for (x in 0 until w) {
            val i = intensity(x,y); repeat(3) { data.putFloat(i) }
        }
        data.rewind()
        fun jpeg(name: String, width: Int = w/2, height: Int = h/2, field: (Int,Int)->Float): File {
            val b = BufferedImage(width,height,BufferedImage.TYPE_INT_RGB)
            for (y in 0 until b.height) for (x in 0 until b.width) {
                val linear=field(x,y).toDouble().coerceIn(0.0,1.0)
                val srgb=(255 * if(linear<=.0031308) 12.92*linear else 1.055*linear.pow(1/2.4)-.055)
                    .roundToInt().coerceIn(0,255)
                b.setRGB(x,y,srgb*0x010101)
            }
            return temp.newFile(name).also { assertTrue(ImageIO.write(b,"jpeg",it)) }
        }
        val croppedJpeg = jpeg("accepted.jpg") { x,y -> intensity(w/4+x,h/4+y) }
        val fullJpeg = jpeg("already-same-field.jpg") { x,y -> intensity(2*x,2*y) }
        // Real 16:9 Camera2 output: a horizontal central strip of the 4:3 optical field.
        val widescreen = jpeg("cropped-wide.jpg", height=144) { x,y -> intensity(128+x,120+y) }
        val sameWide = jpeg("already-same-wide.jpg", height=144) { x,y -> intensity(x*2,48+2*y) }
        val offsetWide = jpeg("different-region-wide.jpg", height=144) { x,y -> intensity(30+x,12+y) }
        val misoriented = jpeg("wrong-orientation.jpg", width=144,height=256) { x,y -> intensity(170+x,70+y) }
        val flat = jpeg("no-evidence.jpg") { _,_ -> .5f }
        val framing = CameraRawFraming(2f,listOf(w to h),verifyCompanionField=true)
        LinearImage(data,w,h).use { raw ->
            fun verify(companion: File) = framing.validatesCapturedRaw(w,h,
                CameraDngMetadata(6f,1,false), false) { sameShotRawCropMatches(raw,companion,framing){} }
            assertTrue("Matches a true 2× crop of the RAW", verify(croppedJpeg))
            assertFalse("Full RAW and JPEG already have the same field; another crop cuts off the photo", verify(fullJpeg))
            assertTrue("A genuine center zoom can be proven across a different output aspect ratio",verify(widescreen))
            assertFalse("Aspect conversion alone must never be mistaken for zoom",verify(sameWide))
            assertFalse("A nonmatching scene region is not a registered crop",verify(offsetWide))
            assertFalse("Do not invent a 90-degree orientation",verify(misoriented))
            assertFalse("No distinguishable content is not proof", verify(flat))
        }
    }
}

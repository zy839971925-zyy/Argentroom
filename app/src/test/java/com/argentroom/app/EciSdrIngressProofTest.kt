// SPDX-License-Identifier: GPL-3.0-only
package com.argentroom.app

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.net.Uri
import com.argentroom.app.render.BitmapInputProfile
import com.argentroom.app.render.DecodeTimings
import com.argentroom.app.render.decodeToLinearProPhoto
import com.argentroom.engine.LinearImage
import java.io.File
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.math.abs
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Actual independent file/Android codec observations, not a mocked ColorSpace. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35], application=Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EciSdrIngressProofTest {
    private val root:File get() {
        val path=System.getenv("ARGENTROOM_ECI_FIXTURES")
        if(System.getenv("ARGENTROOM_ECI_REQUIRED")=="1") require(!path.isNullOrBlank())
        assumeTrue("external CC BY-SA public photo and original synthetic chart",!path.isNullOrBlank())
        return File(requireNotNull(path))
    }
    private fun fixture(name:String):Pair<File,JSONObject> {
        val cases=JSONObject(File(root,"manifest.json").readText()).getJSONArray("cases")
        val entry=(0 until cases.length()).map{cases.getJSONObject(it)}.single{it.getString("name")==name}
        val file=File(root,name)
        assertEquals(entry.getString("sha256"),digest(file))
        return file to entry
    }
    private fun digest(file:File)=MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString(""){"%02x".format(it.toInt() and 255)}
    private fun matrixRgb(bitmap:Bitmap):ColorSpace.Rgb = requireNotNull(bitmap.colorSpace as? ColorSpace.Rgb)
    private fun directLinear(bitmap:Bitmap):FloatArray {
        val input=matrixRgb(bitmap)
        val connector=ColorSpace.connect(input,ColorSpace.get(ColorSpace.Named.PRO_PHOTO_RGB),ColorSpace.RenderIntent.RELATIVE)
        val pro=ColorSpace.get(ColorSpace.Named.PRO_PHOTO_RGB) as ColorSpace.Rgb
        return FloatArray(bitmap.width*bitmap.height*3).also { out ->
            var n=0
            for(y in 0 until bitmap.height)for(x in 0 until bitmap.width){
                val colour=bitmap.getColor(x,y)
                val encoded=connector.transform(colour.red(),colour.green(),colour.blue())
                for(c in 0..2)out[n++]=pro.eotf.applyAsDouble(encoded[c].toDouble()).toFloat()
            }
        }
    }
    private fun actual(image:LinearImage):FloatArray=image.acquireDataLease().use{lease->
        val f=lease.data.duplicate().order(ByteOrder.nativeOrder()).asFloatBuffer()
        FloatArray(image.width*image.height*3).also{f.get(it)}
    }
    private fun patch(data:FloatArray,w:Int,entry:JSONObject):FloatArray{
        val x=entry.getInt("x");val y=entry.getInt("y");val r=entry.getInt("radius")
        val out=FloatArray(3);var n=0
        for(yy in (y-r)..(y+r))for(xx in (x-r)..(x+r)){
            for(c in 0..2)out[c]+=data[(yy*w+xx)*3+c]
            n++
        }
        return out.map{it/n}.toFloatArray()
    }
    private fun expected(entry:JSONObject)=FloatArray(3){entry.getJSONArray("linear").getDouble(it).toFloat()}

    @Test fun actualEciBitmapCanPreserveCodesButTheOldNormalEntryCollapsesRedGamut(){
        val (file,entry)=fixture("eci-tiles.jpg")
        val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeFile(file.path,bounds)
        val space=requireNotNull(bounds.outColorSpace as? ColorSpace.Rgb)
        println("eci-bounds id=${space.id} wide=${space.isWideGamut} parametric=${space.transferParameters!=null}")
        assertNotNull("actual ICC must be represented as matrix/TRC by Android",space.transferParameters)
        assertFalse("legal eciRGB is not an Android fully enclosing wide gamut",space.isWideGamut)
        assertNull("old product admission rejects this actual decoded SDR gamut",BitmapInputProfile.table(space))
        val explicit=BitmapFactory.Options().apply{
            inPreferredConfig=Bitmap.Config.ARGB_8888
            inPreferredColorSpace=space
        }
        val tagged=requireNotNull(BitmapFactory.decodeFile(file.path,explicit))
        try{
            assertFalse(tagged.hasAlpha())
            val actualSpace=matrixRgb(tagged)
            assertNotNull(actualSpace.transferParameters)
            assertFalse(actualSpace.isWideGamut)
            assertNull(BitmapInputProfile.table(actualSpace))
            val expectedMatrix=JSONObject(File(root,"manifest.json").readText()).getJSONArray("eci_matrix_d50_column_major")
            val adapted=ColorSpace.adapt(actualSpace,ColorSpace.ILLUMINANT_D50,ColorSpace.Adaptation.BRADFORD) as ColorSpace.Rgb
            for(i in 0..8)assertEquals(expectedMatrix.getDouble(i),adapted.transform[i].toDouble(),.004)
            val direct=directLinear(tagged)
            val samples=entry.getJSONArray("samples")
            val oldTiming=DecodeTimings()
            val old=decodeToLinearProPhoto(RuntimeEnvironment.getApplication(),Uri.fromFile(file),640,timings=oldTiming).use{image->
                assertEquals(tagged.width,image.width);assertEquals(tagged.height,image.height);actual(image)
            }
            assertFalse(oldTiming.preservedWideGamut)
            val oldReds=ArrayList<List<Int>>()
            val trueReds=ArrayList<Float>()
            var maxOracleError=0f
            for(i in 0 until samples.length()){
                val s=samples.getJSONObject(i)
                val mean=patch(direct,tagged.width,s)
                val ref=expected(s)
                for(c in 0..2)maxOracleError=maxOf(maxOracleError,abs(mean[c]-ref[c]))
                if(i<6){
                    assertEquals(0xffff0000.toInt(),tagged.getPixel(s.getInt("x"),s.getInt("y")))
                    val clipped=patch(old,tagged.width,s)
                    assertArrayEquals(floatArrayOf(.5290825f,.0982640f,.0167029f),clipped,.001f)
                    oldReds.add(clipped.map{(it*10000).toInt()})
                    trueReds.add(mean[0])
                }
            }
            assertTrue("independent JPEG/ICC oracle tolerance",maxOracleError<.008f)
            assertEquals(1,oldReds.distinct().size)
            assertTrue("six genuinely distinct red samples collapse to one",trueReds.last()-trueReds.first()>.20)
            println("eci-gamut-proof actual-srgb-coded-old=${oldReds.distinct()} preserved-red=${trueReds} max-oracle-error=$maxOracleError old-profile-preserved=${oldTiming.preservedWideGamut}")
            assertEquals(entry.getString("sha256"),digest(file))
        }finally{tagged.recycle()}
    }

    @Test fun realPublicJpegEciDerivativeHasIndependentColorimetricReferenceNotInventedRaw(){
        val (eci,ref)=fixture("real-eci.jpg")
        val (srgb,sRef)=fixture("real-srgb.jpg")
        val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeFile(eci.path,bounds)
        val options=BitmapFactory.Options().apply{inPreferredConfig=Bitmap.Config.ARGB_8888;inPreferredColorSpace=bounds.outColorSpace}
        val tagged=requireNotNull(BitmapFactory.decodeFile(eci.path,options))
        try{
            assertEquals(ref.getInt("width"),tagged.width);assertEquals(ref.getInt("height"),tagged.height)
            val linear=directLinear(tagged)
            val items=ref.getJSONArray("samples")
            val sItems=sRef.getJSONArray("samples")
            var oracle=0.0;var matched=0.0;var count=0
            for(i in 0 until items.length()){
                val e=items.getJSONObject(i);val other=sItems.getJSONObject(i)
                val predicted=expected(e);val control=expected(other)
                val sample=patch(linear,tagged.width,e)
                for(c in 0..2){
                    oracle+=abs(sample[c]-predicted[c])
                    matched+=abs(predicted[c]-control[c]);count++
                }
            }
            assertTrue("independent actual decoded ECI oracle",oracle/count<.006)
            assertTrue("the real photo conversions preserve the same authored SDR colors",matched/count<.01)
            println("eci-real-photo ${tagged.width}x${tagged.height} patches=${items.length()} android-oracle-mae=${oracle/count} color-matched-control-mae=${matched/count}")
            assertEquals(ref.getString("sha256"),digest(eci));assertEquals(sRef.getString("sha256"),digest(srgb))
        }finally{tagged.recycle()}
    }
}

// SPDX-License-Identifier: GPL-3.0-only
package com.argentroom.app

import com.argentroom.app.editor.Category
import com.argentroom.app.editor.categoryDefaults
import com.argentroom.app.editor.dirtyCategories
import com.argentroom.app.look.ParamsState
import com.argentroom.app.look.PresetAmount
import com.argentroom.app.look.Presets
import com.argentroom.engine.LinearImage
import com.argentroom.engine.SpektraEngine
import java.security.MessageDigest
import java.nio.ByteOrder
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class EnlargerOpticalRecipeTest {
    private fun legacy(value: Double) = Presets.encode(ParamsState()).also { json ->
        json.getJSONObject("enlarger").apply {
            put("lensBlur",value)
            remove("lensBlurModelVersion")
        }
    }
    private fun read(json: JSONObject) = ParamsState().also { Presets.decode(json,it) }

    @Test fun historicalNonzeroIsRetainedButHasNoOpticsUntilExplicitActivation() {
        val s=read(legacy(13.0))
        assertTrue(s.enlargerLensBlurLegacyDormant)
        assertEquals(13f,s.enlargerLensBlur,0f)
        assertEquals(0f,s.toParams().enlarger.effectiveLensBlur,0f)
        assertTrue(Category.ENLARGER in dirtyCategories(s))

        val durable=Presets.encode(s)
        assertEquals(0,durable.getJSONObject("enlarger").getInt("lensBlurModelVersion"))
        assertEquals(13.0,durable.getJSONObject("enlarger").getDouble("lensBlur"),0.0)
        val reopened=read(durable)
        assertTrue(reopened.enlargerLensBlurLegacyDormant)

        reopened.activateEnlargerLensBlur()
        assertEquals(13f,reopened.toParams().enlarger.effectiveLensBlur,0f)
        assertFalse(reopened.enlargerLensBlurLegacyDormant)
        val edited=read(Presets.encode(reopened))
        assertEquals(13f,edited.toParams().enlarger.effectiveLensBlur,0f)
        Presets.decode(requireNotNull(categoryDefaults(Category.ENLARGER)),edited)
        assertEquals(0f,edited.toParams().enlarger.effectiveLensBlur,0f)
        assertFalse(Category.ENLARGER in dirtyCategories(edited))
    }

    @Test fun legacyZeroAndUnknownFutureModelNeverActivateUnexpectedly() {
        val neutral=read(legacy(0.0))
        assertEquals(emptySet<Category>(),dirtyCategories(neutral))
        val future=legacy(12.0).also { it.getJSONObject("enlarger").put("lensBlurModelVersion",999) }
        val s=read(future)
        assertEquals(0f,s.toParams().enlarger.effectiveLensBlur,0f)
        assertEquals(999,Presets.encode(s).getJSONObject("enlarger").getInt("lensBlurModelVersion"))
    }

    @Test fun amountBlendsEffectiveOpticsNotInactiveLegacyNumericValue() {
        val base=Presets.encode(read(legacy(13.0)))
        val full=Presets.encode(ParamsState().apply { enlargerLensBlur=8f })
        val start=read(PresetAmount.blend(base,full,0f))
        assertEquals(13f,start.enlargerLensBlur,0f)
        assertTrue(start.enlargerLensBlurLegacyDormant)
        for((t,expected) in listOf(.1f to .8f,.5f to 4f,.9f to 7.2f,1f to 8f)){
            val sample=read(PresetAmount.blend(base,full,t))
            assertEquals(expected,sample.toParams().enlarger.effectiveLensBlur,1e-5f)
        }
        val end=read(PresetAmount.blend(full,base,1f))
        assertEquals(13f,end.enlargerLensBlur,0f)
        assertTrue(end.enlargerLensBlurLegacyDormant)
        assertEquals(0f,end.toParams().enlarger.effectiveLensBlur,0f)
    }

    @Test fun realHostJniHonoursLegacyGateAndActivationWithoutChangingDirectScan(){
        val assets=System.getenv("ARGENTROOM_ENLARGER_HOST_ASSETS")
        assumeTrue("Real optical JNI is supplied by the directed workflow",assets!=null)
        val s=read(legacy(20.0)).apply{
            filmProfile="kodak_portra_400"; printProfile="kodak_portra_endura"
            scanFilm=false;autoExposure=false;grainActive=false;halationActive=false
            glareActive=false;couplersActive=false;scanUnsharpMask=0f to 0f
            filmFormatMm=8f;extendedDynamicRange=false
        }
        // A 513px side/8mm frame makes this actual physical sigma >1 sample.
        val w=161;val h=513
        val f=java.nio.ByteBuffer.allocateDirect(w*h*3*4).order(ByteOrder.nativeOrder())
        val pixels=f.asFloatBuffer()
        repeat(w*h){ i->
            val l=if(((i%w)/7+(i/w)/11)%2==0).08f else .65f
            pixels.put(l).put(.8f*l).put(1.1f*l)
        }
        LinearImage(f,w,h,"ProPhoto RGB").use{input->
            SpektraEngine(requireNotNull(assets)).use{engine->
                fun digest():String=engine.simulatePreview(input,s.toParams(previewMaxSizeOverride=640)).use{result->
                    result.acquireDataLease().use{lease->
                        val bytes=lease.data.duplicate()
                        MessageDigest.getInstance("SHA-256").apply{update(bytes)}.digest().joinToString(""){"%02x".format(it)}
                    }
                }
                val old=digest()
                s.activateEnlargerLensBlur()
                val applied=digest()
                assertNotEquals("live lens sigma must reach the real native engine",old,applied)
                s.scanFilm=true
                val directActive=digest()
                s.enlargerLensBlur=0f
                assertEquals("no physical enlarger on direct scans",directActive,digest())
                s.scanFilm=false
                assertEquals("legacy optical output remains the exact zero model",old,digest())
            }
        }
    }
}

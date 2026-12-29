// SPDX-License-Identifier: GPL-3.0-only
package com.argentroom.app

import com.argentroom.app.editor.Category
import com.argentroom.app.editor.categoryDefaults
import com.argentroom.app.look.ParamsState
import com.argentroom.app.look.PresetAmount
import com.argentroom.app.look.Presets
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** The two versioned optical models share the exact saved/preset schema.
 * This tests their cross-product, not the two independent branch tests. */
class CombinedOpticalRecipeTest {
    private fun old(value:Float=13f)=Presets.encode(ParamsState().apply{
        enlargerLensBlur=value;filmGammaFactor=.7f;printGammaFactor=1.4f
    }).also{
        it.getJSONObject("enlarger").remove("lensBlurModelVersion")
        it.getJSONObject("print").remove("midgrayReferenceModelVersion")
    }
    private fun fresh()=Presets.encode(ParamsState().apply{
        enlargerLensBlur=8f;filmGammaFactor=.7f;printGammaFactor=1.4f
    })
    private fun read(o:JSONObject)=ParamsState().also{Presets.decode(o,it)}
    private fun assertModes(s:ParamsState,sigma:Float,reference:Int){
        assertEquals(sigma,s.toParams().enlarger.effectiveLensBlur,1e-5f)
        assertEquals(reference,s.toParams().printRender.midgrayReferenceModelVersion)
    }
    @Test fun twoIndependentCompatibilityVersionsSurviveBidirectionalAmountBlending(){
        val a=old();val b=fresh()
        val rawOld=a.toString();val rawNew=b.toString()
        for(t in listOf(0f,.1f,.49f,.5f,.9f,1f)){
            val forward=read(PresetAmount.blend(a,b,t))
            assertModes(forward,8f*t,if(t<.5f)0 else 1)
            val reverse=read(PresetAmount.blend(b,a,t))
            assertModes(reverse,8f*(1f-t),if(t<.5f)1 else 0)
            if(t==0f) {
                assertTrue(forward.enlargerLensBlurLegacyDormant)
                assertEquals(13f,forward.enlargerLensBlur,0f)
            }
            if(t==1f) {
                assertTrue(reverse.enlargerLensBlurLegacyDormant)
                assertEquals(13f,reverse.enlargerLensBlur,0f)
            }
        }
        assertEquals(rawOld,a.toString())
        assertEquals(rawNew,b.toString())
        val oldMid=read(PresetAmount.blend(a,old(4f),.7f))
        assertModes(oldMid,0f,0)
        assertTrue(oldMid.enlargerLensBlurLegacyDormant)
    }
    @Test fun resetAndPartialPresetNeverMigrateTheOtherPhysicalModel(){
        val s=read(old());assertModes(s,0f,0)
        s.activateEnlargerLensBlur()
        assertModes(s,13f,0)
        Presets.decode(requireNotNull(categoryDefaults(Category.PRINT_EXPOSURE)),s)
        assertModes(s,13f,0)
        s.printMidgrayReferenceModelVersion=1
        Presets.decode(requireNotNull(categoryDefaults(Category.ENLARGER)),s)
        assertModes(s,0f,1)
        val partial=JSONObject().put("print",JSONObject().put("extendedDynamicRange",true))
        assertModes(read(PresetAmount.blend(fresh(),partial,1f)),8f,1)
        val reopened=read(Presets.encode(read(old())))
        assertModes(reopened,0f,0)
        assertEquals(13f,reopened.enlargerLensBlur,0f)
    }
}

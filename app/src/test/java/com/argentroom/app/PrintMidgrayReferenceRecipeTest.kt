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
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class PrintMidgrayReferenceRecipeTest {
    private fun legacy() = Presets.encode(ParamsState().apply{
        filmGammaFactor=.7f; printGammaFactor=1.4f; exposureCompensationEv=2f
    }).apply {
        getJSONObject("print").remove("midgrayReferenceModelVersion")
    }
    private fun read(o:JSONObject)=ParamsState().also{Presets.decode(o,it)}
    private fun model(s:ParamsState)=s.toParams().printRender.midgrayReferenceModelVersion

    @Test fun freshVersusHistoricalRecipesAndExplicitReversion(){
        assertEquals(1,model(ParamsState()))
        val s=read(legacy())
        assertEquals(0,model(s))
        assertEquals(.7f,s.filmGammaFactor,0f)
        assertEquals(1.4f,s.printGammaFactor,0f)
        val oldSaved=Presets.encode(s)
        assertEquals(0,oldSaved.getJSONObject("print").getInt("midgrayReferenceModelVersion"))
        assertEquals(0,model(read(oldSaved)))
        s.printMidgrayReferenceModelVersion=1
        val upgraded=Presets.encode(s)
        assertEquals(1,model(read(upgraded)))
        val reload=ParamsState().apply{loadFrom(s.toParams())}
        assertEquals(1,model(reload))
        Presets.decode(oldSaved,s) // same entry point as undo/session restore
        assertEquals(0,model(s))
        Presets.decode(upgraded,s)
        s.printMidgrayReferenceModelVersion=0
        assertEquals(oldSaved.toString(),Presets.encode(s).toString())
    }

    @Test fun partialEditsNeverSilentlyUpgradeOrDowngradeCompatibleRecipe(){
        val old=read(legacy())
        Presets.decode(requireNotNull(categoryDefaults(Category.PRINT_EXPOSURE)),old)
        assertEquals(0,model(old))
        Presets.decode(requireNotNull(categoryDefaults(Category.OUTPUT)),old)
        assertEquals(0,model(old))
        val new=ParamsState()
        Presets.decode(JSONObject().put("print",JSONObject().put("extendedDynamicRange",true)),new)
        assertEquals(1,model(new))
        val historicalNeutral=Presets.encode(ParamsState()).apply{
            getJSONObject("print").remove("midgrayReferenceModelVersion")
        }
        assertEquals(emptySet<Category>(), dirtyCategories(read(historicalNeutral)))
    }

    @Test fun unknownOrFractionalModelCannotMutateLiveState(){
        val live=ParamsState().apply { exposureCompensationEv=.8f }
        val original=Presets.encode(live).toString()
        for(v in listOf(2,0.5,"1")){
            val bad=legacy().also{it.getJSONObject("print").put("midgrayReferenceModelVersion",v)}
            assertTrue(runCatching{Presets.decode(bad,live)}.isFailure)
            assertEquals(original,Presets.encode(live).toString())
        }
    }

    @Test fun amountTreatsModelAsDiscreteIncludingOldUnmigratedTarget(){
        val new=Presets.encode(ParamsState())
        val old=legacy()
        assertEquals(1,model(read(PresetAmount.blend(new,old,0f))))
        assertEquals(1,model(read(PresetAmount.blend(new,old,.49f))))
        assertEquals(0,model(read(PresetAmount.blend(new,old,.5f))))
        assertEquals(0,model(read(PresetAmount.blend(new,old,1f))))
        val durable=Presets.encode(read(old))
        assertEquals(0,model(read(PresetAmount.blend(durable,new,0f))))
        assertEquals(1,model(read(PresetAmount.blend(durable,new,1f))))
    }

    @Test fun realJniReferenceUpgradeAndRestoreAffectOnlyOpticalPrint(){
        val assets=System.getenv("ARGENTROOM_PRINT_REFERENCE_HOST_ASSETS")
        assumeTrue("Directed workflow supplies the real native engine",assets!=null)
        val s=read(legacy()).apply{
            filmProfile="kodak_portra_400"; printProfile="kodak_portra_endura"
            autoExposure=false;scanFilm=false;digitalIntermediate=false
            grainActive=false;halationActive=false;glareActive=false;couplersActive=false
            scanUnsharpMask=0f to 0f;extendedDynamicRange=false;printExposureCompensation=true
        }
        val w=64;val h=8
        val levels=floatArrayOf(.012f,.035f,.09f,.184f,.32f,.5f,.75f,1f)
        val bytes=ByteBuffer.allocateDirect(w*h*3*4).order(ByteOrder.nativeOrder())
        val pixels=bytes.asFloatBuffer()
        repeat(w*h){i-> val v=levels[(i%w)/8];pixels.put(v).put(v).put(v)}
        LinearImage(bytes,w,h,"ProPhoto RGB").use{input->
            SpektraEngine(requireNotNull(assets)).use{engine->
                fun digest()=engine.simulatePreview(input,s.toParams(previewMaxSizeOverride=640)).use{result->
                    result.acquireDataLease().use{lease->
                        MessageDigest.getInstance("SHA-256").apply{
                            update(lease.data.duplicate())
                        }.digest().joinToString(""){"%02x".format(it)}
                    }
                }
                val old=digest()
                s.printMidgrayReferenceModelVersion=1
                val fixed=digest()
                assertNotEquals("The corrected film reference must reach actual native output",old,fixed)
                assertEquals(fixed,digest())
                s.scanFilm=true
                val direct=digest()
                s.printMidgrayReferenceModelVersion=0
                assertEquals("No physical paper when scanning the negative",direct,digest())
                s.scanFilm=false
                assertEquals(old,digest())
                s.filmGammaFactor=1f;s.printGammaFactor=1f
                val neutral=digest()
                s.printMidgrayReferenceModelVersion=1
                assertEquals(neutral,digest())
            }
        }
    }
}

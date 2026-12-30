// SPDX-License-Identifier: GPL-3.0-only
package com.argentroom.app

import com.argentroom.app.look.ParamsState
import com.argentroom.app.look.Presets
import com.argentroom.engine.ColorSpace
import com.argentroom.engine.LinearImage
import com.argentroom.engine.SpektraEngine
import com.argentroom.engine.SpektraParams
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class ScannerMidgrayGuardTest {
    @Test fun realEditorScannerLevelsKeepTheirValuesAndRenderDetailThroughJni(){
        val assets=System.getenv("ARGENTROOM_SCANNER_GUARD_HOST_ASSETS")
        assumeTrue("The directed workflow supplies the real production JNI engine",assets!=null)
        val state=ParamsState().apply{
            filmProfile="kodak_portra_400";printProfile="kodak_portra_endura"
            scanFilm=false;digitalIntermediate=false;autoExposure=false;grainActive=false
            halationActive=false;glareActive=false;couplersActive=false;scanUnsharpMask=0f to 0f
            fastRender=false;extendedDynamicRange=false;outputColorSpace=ColorSpace.SRGB
            savingCctfEncoding=true;scanBlackCorrection=true;scanWhiteCorrection=true
        }
        val w=96;val h=8
        val levels=floatArrayOf(.001f,.007f,.012f,.035f,.09f,.184f,.32f,.5f,.75f,1f,2f,5f)
        val data=ByteBuffer.allocateDirect(w*h*3*4).order(ByteOrder.nativeOrder())
        val pixels=data.asFloatBuffer()
        repeat(w*h){i-> val v=levels[(i%w)/8];pixels.put(v).put(v).put(v)}
        fun span(a:FloatArray):Double {
            val values=List(12){j->
                val i=((h/2)*w+j*8+4)*3
                .2126*a[i]+.7152*a[i+1]+.0722*a[i+2]
            }
            return requireNotNull(values.maxOrNull())-requireNotNull(values.minOrNull())
        }
        LinearImage(data,w,h,"ProPhoto RGB").use{input->
            SpektraEngine(requireNotNull(assets)).use{engine->
                fun render(params:SpektraParams=state.toParams()):FloatArray=
                    engine.simulate(input,params).use{r->
                        assertEquals(w,r.width);assertEquals(h,r.height)
                        r.acquireDataLease().use{lease->
                            FloatArray(w*h*3).also{
                                lease.data.duplicate().order(ByteOrder.nativeOrder()).asFloatBuffer().get(it)
                                assertTrue(it.all(Float::isFinite))
                            }
                        }
                    }
                state.scanBlackLevel=.01f;state.scanWhiteLevel=.98f
                val normal=render()
                val normalRecipe=Presets.encode(state)
                state.scanBlackLevel=.6f;state.scanWhiteLevel=.98f
                val high=render()
                assertTrue("Raised black level must not flatten image into white",span(high)>.20)
                val highRecipe=Presets.encode(state)
                assertEquals(.6f,state.scanBlackLevel,0f);assertEquals(.98f,state.scanWhiteLevel,0f)
                val reopened=ParamsState().also{Presets.decode(highRecipe,it)}
                reopened.fastRender=false
                assertEquals(.6f,reopened.scanBlackLevel,0f);assertEquals(.98f,reopened.scanWhiteLevel,0f)
                assertArrayEquals(high,render(reopened.toParams()),0f)
                state.scanBlackLevel=0f;state.scanWhiteLevel=.1f
                val low=render()
                assertTrue("Lowered white level retains compressed image detail",span(low)>.05)
                state.fastRender=true
                val fast=render()
                assertTrue(fast.zip(low).maxOf{kotlin.math.abs(it.first-it.second)}<.005f)
                state.fastRender=false
                // Inverted valid endpoints remain exactly the user's intentional
                // old effect; never reorder or replace scanner controls.
                state.scanBlackLevel=.95f;state.scanWhiteLevel=.05f
                assertTrue(span(render())>.3)
                Presets.decode(normalRecipe,state)
                assertArrayEquals(normal,render(),0f)
                val raw=state.toParams()
                val noCorrection=raw.copy(scanner=raw.scanner.copy(blackCorrection=false,whiteCorrection=false))
                val invalid=raw.copy(scanner=raw.scanner.copy(blackLevel=Float.NaN))
                assertArrayEquals(render(noCorrection),render(invalid),0f)
            }
        }
    }
}

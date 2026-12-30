/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.argentroom.app

import com.argentroom.app.look.ColorGrade
import com.argentroom.engine.ColorSpace
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.Assert.*
import org.junit.Test

/** Real production Kotlin ColorGrade, not a reimplemented expected formula. */
class NativeCreativeGradeOracleTest {
    @Test fun compareActualAndroidGradeAgainstNativeSameFrame() {
        val root=System.getenv("ARGENTROOM_NATIVE_GRADE_ROOT")
        org.junit.Assume.assumeTrue("native actual grade evidence not supplied",root!=null)
        val dir=File(checkNotNull(root))
        data class Grade(val name:String,val sat:Float,val vib:Float,val gamut:Float)
        val cases=listOf(Grade("neutral",0f,0f,0f),Grade("monochrome",-100f,0f,0f),
            Grade("sat-30",-30f,0f,0f),Grade("sat100",100f,0f,0f),Grade("vib-70",0f,-70f,0f),
            Grade("vib65",0f,65f,0f),Grade("gamut40",0f,0f,40f),Grade("gamut100",0f,0f,100f),
            Grade("mixed",28f,-19f,53f),Grade("mixed-extreme",100f,100f,100f),Grade("muted",-45f,32f,18f))
        val results=org.json.JSONArray()
        for(kind in listOf("synthetic","real")){
            val raw=File(dir,"$kind.f32").readBytes()
            assertEquals(0,raw.size%12)
            val pixels=raw.size/12
            for(c in cases){
                val data=ByteBuffer.allocateDirect(raw.size).order(ByteOrder.nativeOrder())
                data.put(raw).flip()
                ColorGrade.applyInPlace(data,pixels,1,ColorSpace.SRGB,true,c.sat,c.vib,c.gamut)
                val f=data.asFloatBuffer()
                val expected=File(dir,"$kind-${c.name}.rgba").readBytes()
                assertEquals(pixels*4,expected.size)
                val fpReference=if(kind=="synthetic")ByteBuffer.wrap(File(dir,"$kind-${c.name}.f32").readBytes())
                    .order(ByteOrder.nativeOrder()).asFloatBuffer() else null
                var different=0;var maxCode=0;var maxFloat=0f;var fpDifferent=0
                repeat(pixels){i->
                    repeat(3){ch->
                        val v=f.get(i*3+ch)
                        assertTrue(v.isFinite())
                        if(fpReference!=null){
                            val x=fpReference.get(i*3+ch)
                            if(v.toRawBits()!=x.toRawBits())fpDifferent++
                            maxFloat=maxOf(maxFloat,abs(v-x))
                        }
                        val actual=(v.coerceIn(0f,1f)*255f).roundToInt()
                        val n=abs(actual-(expected[i*4+ch].toInt() and 255))
                        if(n!=0)different++
                        maxCode=maxOf(maxCode,n)
                    }
                    assertEquals(255,expected[i*4+3].toInt() and 255)
                }
                // C++ and JVM libm may differ before float rounding. Do not
                // permit a perceptible code-level discrepancy or an arbitrary
                // percentage. Inactive controls must be entirely unchanged.
                assertTrue("$kind/${c.name} FP32 error $maxFloat",maxFloat<=0.000002f)
                assertTrue("$kind/${c.name} code error $maxCode",maxCode<=1)
                assertTrue("$kind/${c.name} code mismatches $different",different<=maxOf(1,pixels*3/100000))
                if(c.name=="neutral"){
                    assertEquals(0,different);assertEquals(0,fpDifferent)
                }
                results.put(org.json.JSONObject().put("source",kind).put("case",c.name)
                    .put("pixels",pixels).put("floatBitDifferences",fpDifferent).put("floatMax",maxFloat)
                    .put("encodedCodeDifferences",different).put("maxCode",maxCode))
            }
        }
        File(dir,"actual-android-grade-oracle.json").writeText(results.toString(2))
    }
}

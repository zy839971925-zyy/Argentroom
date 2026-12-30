/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.argentroom.app

import com.argentroom.app.look.CreativeWhiteBalance
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test

/** Actual existing relative D50/RGB matrix and Android direct-buffer transform. */
class NativeCreativeWhiteBalanceOracleTest {
    @Test fun sameLinearBuffersNativeWhiteBalanceProof() {
        val root=System.getenv("ARGENTROOM_NATIVE_WB_ROOT")
        org.junit.Assume.assumeTrue("native creative WB proof not supplied",root!=null)
        val dir=File(checkNotNull(root))
        data class WB(val name:String,val temperature:Float,val tint:Float)
        val cases=listOf(WB("neutral",0f,0f),WB("epsilon",.0005f,-.0005f),WB("warm",35f,-20f),
            WB("cold",-35f,20f),WB("warm-max",100f,0f),WB("cold-max",-100f,0f),WB("green",0f,-100f),
            WB("magenta",0f,100f),WB("mix",82f,73f),WB("mix-cold",-90f,-75f),WB("fraction",.125f,-.27f))
        val results=org.json.JSONArray()
        for(kind in listOf("synthetic","real","jpeg")){
            val raw=File(dir,"$kind.f32").readBytes();assertEquals(0,raw.size%12)
            val pixels=raw.size/12
            for(c in cases){
                val expectedMatrix=ByteBuffer.wrap(File(dir,"matrix-${c.name}.f32").readBytes()).order(ByteOrder.nativeOrder()).asFloatBuffer()
                val matrix=CreativeWhiteBalance.matrix(c.temperature,c.tint)
                var matrixDifferences=0;var maxMatrix=0f
                for(i in matrix.indices){
                    val v=expectedMatrix.get(i)
                    if(matrix[i].toRawBits()!=v.toRawBits())matrixDifferences++
                    maxMatrix=maxOf(maxMatrix,abs(matrix[i]-v))
                }
                val data=ByteBuffer.allocateDirect(raw.size).order(ByteOrder.nativeOrder())
                data.put(raw).flip()
                if(!CreativeWhiteBalance.isNeutral(c.temperature,c.tint))
                    CreativeWhiteBalance.applyInPlace(data,pixels,matrix)
                val f=data.asFloatBuffer()
                val expected=ByteBuffer.wrap(File(dir,"$kind-${c.name}.f32").readBytes()).order(ByteOrder.nativeOrder()).asFloatBuffer()
                var fpDifferent=0;var maxFloat=0f
                repeat(pixels*3){i->
                    val v=f.get(i);val target=expected.get(i)
                    assertTrue(v.isFinite()&&target.isFinite())
                    if(v.toRawBits()!=target.toRawBits())fpDifferent++
                    maxFloat=maxOf(maxFloat,abs(v-target))
                }
                assertTrue("matrix error ${c.name}: $maxMatrix",maxMatrix<=0.00000025f)
                assertTrue("$kind/${c.name} linear max error $maxFloat",maxFloat<=0.000002f)
                if(CreativeWhiteBalance.isNeutral(c.temperature,c.tint)){
                    assertEquals(0,matrixDifferences);assertEquals(0,fpDifferent)
                }
                results.put(org.json.JSONObject().put("source",kind).put("case",c.name).put("pixels",pixels)
                    .put("matrixBitDifferences",matrixDifferences).put("matrixMax",maxMatrix)
                    .put("floatBitDifferences",fpDifferent).put("floatMax",maxFloat))
            }
        }
        File(dir,"actual-android-wb-oracle.json").writeText(results.toString(2))
    }
}

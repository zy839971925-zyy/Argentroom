// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import com.argentroom.app.look.ContrastCurve
import com.argentroom.app.look.ToneCurveMath
import java.io.DataOutputStream
import java.io.File
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Test

class NativeCurveOracleTest {
    @Test fun productionAndroidMasterCompositionAndChannelSamplerOracle(){
        val output=System.getenv("ARGENTROOM_NATIVE_CURVE_ORACLE")
        Assume.assumeTrue("external native curve parity evidence not requested",output!=null)
        val masters=mutableListOf(
            emptyList(),listOf(.51f to .8f),listOf(0f to 0f,1f to 1f),
            listOf(0f to .06f,.16f to .13f,.46f to .48f,.81f to .9f,1f to .97f),
            listOf(.05f to .1f,.3f to .03f,.6f to .9f,.95f to .88f),
            listOf(0f to 0f,.25f to .2f,.5f to .2f,.75f to .7f,1f to 1f),
            listOf(0f to 1f,.15f to .96f,.45f to .4f,.9f to .09f,1f to 0f),
            (0..15).map{it/15f to ((it*17%29)/28f)}
        )
        val random=Random(31531)
        repeat(8){
            val n=2+random.nextInt(15)
            masters+=(0 until n).map{i->i.toFloat()/(n-1) to random.nextFloat()}
        }
        val contrast=(-100..100).map(Int::toFloat)+(0..100).map{random.nextFloat()*200f-100f}
        val result=File(checkNotNull(output))
        result.parentFile?.mkdirs()
        DataOutputStream(result.outputStream().buffered()).use{out->
            out.writeInt(0x41524356);out.writeInt(masters.size*contrast.size)
            for(master in masters)for(c in contrast){
                val points=ContrastCurve.composeMaster(master,c)
                val samples=ToneCurveMath.sample(master,256)
                assertTrue(points.size<=16&&points.all{it.first.isFinite()&&it.second in 0f..1f})
                assertTrue(samples.all{it.isFinite()&&it in 0f..1f})
                out.writeFloat(c);out.writeInt(master.size)
                master.forEach{out.writeFloat(it.first);out.writeFloat(it.second)}
                out.writeInt(points.size);points.forEach{out.writeFloat(it.first);out.writeFloat(it.second)}
                samples.forEach(out::writeFloat)
            }
        }
        assertTrue(result.length()>1_000_000)
    }
}

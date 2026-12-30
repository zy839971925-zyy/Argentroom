// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.masks

import com.argentroom.engine.ColorSpace
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Retired AI records are kept for round-trip compatibility, not inference. */
class MaskSemanticTest {
    private val skin=MaskComponent.Semantic(setOf(SemanticClass.FACE_SKIN,SemanticClass.BODY_SKIN),0.2f,0.8f)
    private val linear=MaskComponent.Linear(0f,0f,1f,1f)
    private val ordinary=LocalAdjustment(Mask(listOf(Mask.Component(BlendMode.ADD,linear))),TierADelta(exposureEv=.8f))

    @Test fun legacyInversionAndEveryBlendModeAlwaysSelectNothing() {
        for (mode in BlendMode.entries) for (invert in listOf(false,true)) for (componentInvert in listOf(false,true)) {
            val mask=Mask(listOf(Mask.Component(BlendMode.ADD, linear),Mask.Component(mode,skin,componentInvert)),
                invert=invert)
            assertTrue(mask.hasSemantic)
            assertEquals(0f,mask.alphaAt(.8f,.8f),0f)
            assertEquals(0f,MaskRaster.coverage(mask),0f)
            assertTrue(MaskRaster.rasterize(mask,19,11).all{it==0f})
        }
    }

    @Test fun legacyRawRecordIsPreservedWhileOtherAdjustmentsCanBeEdited() {
        val legacy=LocalAdjustment(Mask(listOf(Mask.Component(BlendMode.ADD,skin,true)),invert=true),
            TierADelta(exposureEv=4f))
        val doc=MaskJson.toJson(listOf(ordinary,legacy))
        val old=doc.getJSONArray("adjustments").getJSONObject(1)
        old.put("historicOpaqueMetadata",JSONObject().put("note","retain this exact object"))
        val saved=MaskJson.fromJson(doc)
        assertEquals(1,saved.count{it.mask.hasSemantic})
        val next=listOf(saved.first().copy(delta=TierADelta(exposureEv=-.4f)),saved.last())
        val encoded=MaskJson.toJson(next)
        assertEquals(2,encoded.getInt("version"))
        assertEquals(old.toString(),encoded.getJSONArray("adjustments").getJSONObject(1).toString())
        assertEquals(-.4f,MaskJson.fromJson(encoded).first().delta.exposureEv,0f)
    }

    @Test fun actualCompositorIgnoresLegacyWhileGeometricResultRemainsBitExact() {
        fun pixels()=ByteBuffer.allocateDirect(31*19*3*4).order(ByteOrder.nativeOrder()).apply {
            val f=asFloatBuffer();for(i in 0 until f.capacity())f.put(i,.12f+(i%61)*.011f)
        }
        fun raw(b:ByteBuffer)=ByteArray(b.capacity()).also { bytes ->
            val copy=b.duplicate();copy.clear();copy.get(bytes)
        }
        val legacy=LocalAdjustment(Mask(listOf(Mask.Component(BlendMode.ADD,skin,true)),invert=true),
            TierADelta(exposureEv=4f,highlights=100f,clarity=100f))
        val a=pixels();val b=pixels();val untouched=pixels()
        MaskCompositor.applyInPlace(a,31,19,ColorSpace.SRGB,true,listOf(ordinary))
        MaskCompositor.applyInPlace(b,31,19,ColorSpace.SRGB,true,listOf(legacy,ordinary,legacy))
        assertArrayEquals(raw(a),raw(b))
        val expected=raw(untouched)
        MaskCompositor.applyInPlace(untouched,31,19,ColorSpace.SRGB,true,listOf(legacy))
        assertArrayEquals(expected,raw(untouched))
        assertFalse(raw(a).contentEquals(expected))
    }
}

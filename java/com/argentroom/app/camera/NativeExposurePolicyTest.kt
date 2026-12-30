// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import com.argentroom.app.camera.maxraw.*
import org.junit.Assert.*
import org.junit.Test

class NativeExposurePolicyTest {
    private val neutral = NativeExposureIntent.Neutral
    private val plusOneThird = NativeExposureIntent(1,1,3)
    private val one = NativeExposureIntent(3,1,3)
    private val thirds = NativeExposureRange(-9,9,1,3)
    private val halves = NativeExposureRange(-6,6,1,2)
    private val sixths = NativeExposureRange(-18,18,1,6)

    @Test fun noUnconfirmedOrStaleControlCanTransferToIndependentSession() {
        assertEquals(plusOneThird,freezeNativeExposure(1,1,1,1,3))
        assertNull(freezeNativeExposure(1,1,null,1,3))
        assertNull(freezeNativeExposure(1,1,0,1,3))
        assertNull(freezeNativeExposure(0,1,1,1,3))
        assertNull(freezeNativeExposure(1,0,1,1,3))
        assertNull(freezeNativeExposure(1,null,1,1,3))
        assertNull(freezeNativeExposure(1,1,1,null,3))
        assertNull(freezeNativeExposure(1,1,1,1,0))
        assertNull(freezeNativeExposure(0,0,1,1,3))
        assertEquals(neutral,freezeNativeExposure(null,null,null,null,null))
        assertEquals(neutral,freezeNativeExposure(0,0,null,null,null))
    }
    @Test fun rationalStepsMapExactlyIncludingNegativeAndDifferentUnits() {
        assertEquals(plusOneThird,thirds.exact(plusOneThird))
        assertEquals(NativeExposureIntent(2,1,6),sixths.exact(plusOneThird))
        assertEquals(NativeExposureIntent(2,1,2),halves.exact(one))
        val negative=NativeExposureIntent(-3,2,3)
        assertEquals(NativeExposureIntent(-4,1,2),halves.exact(negative))
        assertEquals(-2.0,negative.ev,0.0)
        assertNull(halves.exact(plusOneThird))
        assertNull(NativeExposureRange(-1,1,1,3).exact(one))
        assertNull(NativeExposureRange(0,0,1,3).exact(one))
        assertNull(NativeExposureRange(1,6,1,3).exact(one))
        assertNull(NativeExposureRange(-6,6,0,3).exact(one))
        assertNull(NativeExposureIntent.from(Int.MAX_VALUE,Int.MAX_VALUE,1))
        // Malformed large vendor rational cannot overflow into an admissible index.
        assertNull(NativeExposureRange(Int.MIN_VALUE,Int.MAX_VALUE,1,Int.MAX_VALUE)
            .exact(NativeExposureIntent(Int.MAX_VALUE,3,Int.MAX_VALUE)))
    }
    @Test fun opticalModeAdmissionIsStrictWithoutChangingOldNeutral() {
        assertEquals(NativeExposurePlan.Neutral,planNativeExposure(neutral,null,null,true,true))
        assertNull(planNativeExposure(one,null,null,false,false))
        assertNull(planNativeExposure(one,thirds,null,true,false))
        assertNull(planNativeExposure(plusOneThird,thirds,halves,true,false))
        assertNull(planNativeExposure(one,thirds,halves,true,true))
        assertEquals(NativeExposurePlan(one,null),planNativeExposure(one,thirds,null,false,false))
        assertEquals(NativeExposurePlan(one,NativeExposureIntent(2,1,2)),planNativeExposure(one,thirds,halves,true,false))
    }
    @Test fun sameFramePhysicalMetadataMustHaveItsOwnCorrectRationalIndex() {
        val plan=checkNotNull(planNativeExposure(one,thirds,halves,true,false))
        assertTrue(plan.metered(3,true));assertFalse(plan.metered(null,true));assertFalse(plan.metered(2,true));assertFalse(plan.metered(3,false))
        assertEquals(one,plan.verified(3,true,false,null,false))
        assertEquals(NativeExposureIntent(2,1,2),plan.verified(3,true,true,2,true))
        assertNull(plan.verified(3,true,true,3,true))
        assertNull(plan.verified(3,true,true,null,true))
        assertNull(plan.verified(3,true,true,2,false))
        assertNull(plan.verified(3,false,true,2,true))
        assertNull(plan.verified(null,true,true,2,true))
        assertTrue(NativeExposurePlan.Neutral.metered(null,false))
        assertNull(NativeExposurePlan.Neutral.verified(null,false,false,null,false))
    }
    @Test fun aSavedOriginalAloneIsNotPublicationAuthorityForNonzeroTarget() {
        assertTrue(nativeExposureAllowsDevelop(neutral,null,null))
        assertTrue(nativeExposureAllowsDevelop(one,NativeExposureIntent(2,1,2),null))
        assertFalse(nativeExposureAllowsDevelop(one,null,null))
        assertFalse(nativeExposureAllowsDevelop(one,plusOneThird,null))
        assertFalse(nativeExposureAllowsDevelop(one,one,"exposure_unconfirmed_retained"))
        assertFalse(nativeExposureAllowsDevelop(neutral,null,"failed"))
    }
}

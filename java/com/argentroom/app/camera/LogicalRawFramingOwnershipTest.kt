// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.util.Size
import com.argentroom.app.look.ColourIntent
import com.argentroom.app.look.FrameSpec
import com.argentroom.engine.ColorSpace
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Synthesized HAL descriptions, real finder, shutter, journal and development decisions. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LogicalRawFramingOwnershipTest {
    private val logical = CameraHardwareLens("rear", "rear", null, false, 25, 6f,
        listOf(Size(4000, 3000)), emptyList(), null, focalChoicesMm = listOf(6f),
        reportsRawCapability = true, reportedLogicalMulti = true)
    private val tele = logical.copy(id = "rear:tele", physicalId = "tele", equivalentMm = 50,
        actualFocalMm = 9f, focalChoicesMm = listOf(9f), reportedLogicalMulti = false)
    private fun plan(ratio: Float, basis: FinderRawCropBasis) = planCameraSession(
        frontCamera = false, rawSupported = true, prefersRaw = true, rawBindRefused = false,
        requestedRatio = ratio, confirmedRatio = ratio, zoomConfirmed = true, zoomAdjusting = false,
        fixedRawFieldOfView = basis.geometry != null, observedRawCropRatio = basis.observedLocalCrop,
        opticalRawSupport = basis.opticalRawSupport, automaticLogicalCamera = true)
    private val shutter = CameraShotSettings("cinestill_800t", "kodak_2383", ColourIntent.BALANCED,
        ColorSpace.SRGB, 95, FrameSpec.NONE, keepGps = false, fastRender = true, fastNoise = false)
    private val uncertain = CameraRawFraming(10f, listOf(4000 to 3000), verifyCompanionField = true)

    @Test fun ambiguousLogicalCameraAdmitsActualRawAtUnityAndTenWithoutSwitchingToJpeg() {
        assertNull("One advertised focal is not a physical field", logical.rawGeometry())
        val bound = requireNotNull(logical.boundRawField())
        assertTrue(bound.provisional)
        for (zoom in listOf(1f, 2f, 5f, 10f)) {
            val basis = finderRawCropBasis(bound, logical, zoom, 25, null)
            assertEquals(zoom > 1f, basis.verifyCompanionField)
            val session = plan(zoom, basis)
            val frozen = requireNotNull(freezeFinderRawFraming(basis, session, false, null, 6))
            assertEquals(zoom, frozen.zoom, 0f)
            assertEquals(zoom > 1f, frozen.verifyCompanionField)
            val admission = ordinaryCameraShutter(session, true, true, false)
            assertTrue(admission.useRawDevelop)
            assertFalse(admission.jpegInsteadOfPreferredRaw)
        }
    }

    @Test fun shutterUsesItsOwnFreshTeleGeometryNotEarlierPreviewNorNominalLogicalFocal() {
        val bound = requireNotNull(logical.boundRawField())
        val preview = finderRawCropBasis(bound, tele, 2f, 25, "tele")
        val shot = finderRawCropBasis(bound, tele, 10f, 25, "tele")
        assertEquals(1f, requireNotNull(preview.observedLocalCrop), 0f)
        assertEquals(5f, requireNotNull(shot.observedLocalCrop), 0f)
        assertEquals(9f, requireNotNull(shot.geometry?.second), 0f)
        assertTrue(shot.verifyCompanionField)
        val framing = requireNotNull(freezeFinderRawFraming(shot, plan(10f,shot), false, 9f, 6))
        assertEquals(5f, framing.zoom, 0f)
        assertTrue(framing.strictFocalMatch)
        val unknown = finderRawCropBasis(bound, tele, 10f, 25, null)
        assertNull(unknown.observedLocalCrop)
        assertNull(unknown.geometry?.second)
        assertTrue(unknown.verifyCompanionField)
    }

    @Test fun perShutterPixelWitnessIsRequiredEvenWithPlausibleExifAndCannotOverrideContradiction() {
        for (focal in listOf(6f, null)) {
            var count = 0
            val meta = CameraDngMetadata(focal, 1, false)
            assertTrue(uncertain.validatesCapturedRaw(4000, 3000, meta, false) { count++; true })
            assertFalse(uncertain.validatesCapturedRaw(4000, 3000, meta, false) { count++; false })
            assertEquals(2, count)
            assertFalse(uncertain.validatesCapturedRaw(1200, 900, meta, false) { error("wrong size") })
            assertFalse(uncertain.validatesCapturedRaw(4000, 3000, meta.copy(malformed=true), false) { error("malformed") })
        }
        assertFalse(uncertain.copy(expectedFocalMm=9f).validatesCapturedRaw(4000,3000,
            CameraDngMetadata(6f,1,false), false) { error("contradictory focal") })
        assertFalse(uncertain.validatesCapturedRaw(4000,3000,CameraDngMetadata(6f,1,false),true){error("no companion")})
    }

    @Test fun oldJournalsRemainCompatibleButInterruptedProvisionalShotsNeverPublishJpegInstead() {
        val settings = shutter.copy(rawFraming = uncertain)
        val reopened = requireNotNull(CameraShotSettings.decode(settings.encode()))
        assertEquals(uncertain, reopened.rawFraming)
        assertTrue(reopened.requiresRawOriginal())
        assertFalse(cameraQueuedSourceAllowed(false, reopened, false, true))
        assertFalse(cameraQueuedSourceAllowed(true, reopened, false, false))
        assertTrue(cameraQueuedSourceAllowed(true, reopened, false, true))
        assertNull(CameraShotSettings.decode(JSONObject(settings.encode()).put("rawCompanionField","invalid").toString()))
        val legacy = requireNotNull(CameraShotSettings.decode(JSONObject(settings.encode()).apply { remove("rawCompanionField") }.toString()))
        assertFalse(legacy.rawFraming.verifyCompanionField)
        assertFalse(legacy.requiresRawOriginal())
    }

    @Test fun focalGuessCannotVetoBoundRawButPositiveNoRawFieldStillRequestsConsent() {
        val jpegOnly = tele.copy(rawSizes=emptyList(), reportsRawCapability=false, rawStreamMapReadable=true)
        val bound = logical.boundRawField()
        val guess = finderRawCropBasis(bound,jpegOnly,10f,25,null)
        assertNull(guess.opticalRawSupport)
        assertTrue(ordinaryCameraShutter(plan(10f,guess),true,true,false).useRawDevelop)
        val observed = finderRawCropBasis(bound,jpegOnly,10f,25,"tele")
        assertEquals(false,observed.opticalRawSupport)
        assertTrue(ordinaryCameraShutter(plan(10f,observed),true,true,false).jpegInsteadOfPreferredRaw)
    }

    @Test fun fixedOrUnknownCameraNeedsNoNewCapabilityAtTwoTimes() {
        for (capability in listOf(false, null)) {
            val direct = logical.copy(id="direct", logicalId="direct", reportedLogicalMulti=capability)
            val field = requireNotNull(direct.boundRawField())
            assertFalse(field.provisional)
            val basis = finderRawCropBasis(field, null, 2f, 25, null)
            assertFalse(basis.verifyCompanionField)
            assertTrue(ordinaryCameraShutter(plan(2f,basis),true,true,false).useRawDevelop)
        }
    }
}

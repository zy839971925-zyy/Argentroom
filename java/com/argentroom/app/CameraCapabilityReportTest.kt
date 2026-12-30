// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import com.argentroom.app.diagnostics.CameraCapabilityFormat
import com.argentroom.app.diagnostics.CameraCapabilityFormat.Dimensions
import com.argentroom.app.diagnostics.CameraCapabilityFormat.Row
import com.argentroom.app.diagnostics.CameraCapabilityFormat.Choice
import com.argentroom.app.diagnostics.CameraProviderInventory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraCapabilityReportTest {
    @Test fun partialProviderListCanOnlyProveAnOfferedLogicalRoute(){
        val inventory=CameraProviderInventory()
        assertNull(inventory.latest())
        val partial=inventory.record(listOf("vendor-private-id",null,"invalid\nroute"),1000)
        assertFalse(partial.complete)
        assertEquals(true,partial.offered("vendor-private-id"))
        assertNull(partial.offered("other"))
        assertNull(partial.offered("invalid\nroute"))
        assertNull(partial.ageSeconds(999))
        assertEquals(3L,partial.ageSeconds(4050))
        val complete=inventory.record(listOf("other"),2000)
        assertTrue(complete.complete)
        assertEquals(false,complete.offered("vendor-private-id"))
        assertEquals(true,complete.offered("other"))
        assertEquals(complete,inventory.latest())
        // An old captured observation remains immutable.
        assertEquals(true,partial.offered("vendor-private-id"))
        val oversized=inventory.record(List(65){"route$it"},3000)
        assertFalse(oversized.complete)
        assertEquals(true,oversized.offered("route0"))
        assertNull(oversized.offered("route64"))
        assertNull(inventory.record(listOf("a"),-1).ageSeconds(1000))
    }

    @Test fun logicalRouteAvailabilityIsAnAnonymousHistoricalObservationNotPhysicalProof(){
        val inventory=CameraProviderInventory()
        val observed=inventory.record(listOf("real-private-vendor-id"),1000)
        val report=CameraCapabilityFormat.format(35,true,listOf(
            Row(0,lastCameraXLogicalRouteOffered=observed.offered("real-private-vendor-id")),
            Row(0,0,readable=false,lastCameraXLogicalRouteOffered=observed.offered("real-private-vendor-id")),
            Row(1,lastCameraXLogicalRouteOffered=observed.offered("missing")),
            Row(2,lastCameraXLogicalRouteOffered=null)
        ),false,observed.ageSeconds(6050),observed.complete)
        assertTrue(report.contains("age_seconds=5 complete=yes"))
        assertEquals(2,Regex("last CameraX logical route: offered").findAll(report).count())
        assertTrue(report.contains("C0/P0: characteristics_unavailable"))
        assertTrue(report.contains("not_seen_in_complete_inventory"))
        assertTrue(report.contains("last CameraX logical route: unknown"))
        assertTrue(report.contains("does not prove physical-output support"))
        assertFalse(report.contains("real-private-vendor-id"))
        assertFalse(report.contains("missing"))
    }

    @Test fun reportsActualAdvertisedModesSeparatelyFromPolicyAndPhysicalChildren() {
        val low=Dimensions(4032,3024); val high=Dimensions(8160,6144)
        val rows=listOf(
            Row(publicIndex=0,facing=1,hardwareLevel=3,children=2,raw=true,ultraHighResolution=true,
                remosaic=true,croppedRawAdvertised=true,normalRaw=listOf(low),maximumRaw=listOf(high),normalArray=low,maximumArray=high,
                normalActive=Dimensions(4028,2978),maximumActive=Dimensions(8000,6000),binning=Dimensions(2,2),
                focalLengths=listOf(5.42f),sensorWidthMm=8.4f,sensorHeightMm=6.3f,
                policyChoices=listOf(Choice(high,Dimensions(640,480),35))),
            Row(publicIndex=0,physicalIndex=0,facing=1,raw=false,croppedRawAdvertised=false,normalRaw=emptyList(),maximumRaw=null),
            Row(publicIndex=0,physicalIndex=1,readable=false),
            Row(publicIndex=1,facing=0,raw=false,policyReason="back_only")
        )
        val report=CameraCapabilityFormat.format(35,true,rows)
        for (expected in listOf("camera_permission=already_granted","C0: facing=back","children=2","normal RAW=4032x3024",
            "cropped_RAW_use_case_advertised=yes","cropped_RAW_use_case_advertised=no","not proof of in-sensor zoom","maximum RAW=8160x6144","metadata_eligible_only 8160x6144(+YUV_420_888 640x480)","binning=2x2",
            "active=4028x2978","focal_mm=5.420","sensor_mm=8.400x6.300","C0/P0:","normal RAW=none_reported",
            "maximum RAW=not_exposed","physical_characteristics_only","C0/P1: characteristics_unavailable","back_only",
            "do not prove a successful still capture")) assertTrue(expected,report.contains(expected))
    }

    @Test fun unknownAndInvalidFactsRemainUnknownOrOmitted() {
        val report=CameraCapabilityFormat.format(29,false,listOf(
            Row(publicIndex=0,normalRaw=listOf(Dimensions(0,2),Dimensions(640,480),Dimensions(640,480)),
                focalLengths=listOf(Float.NaN,Float.POSITIVE_INFINITY,-1f),policyReason="private/path=external")
        ))
        assertTrue(report.contains("camera_permission=not_granted"))
        assertTrue(report.contains("RAW=not_exposed UHR=not_exposed"))
        assertTrue(report.contains("cropped_RAW_use_case_advertised=not_exposed"))
        assertTrue(report.contains("normal RAW=640x480; JPEG=not_exposed"))
        assertTrue(report.contains("focal_mm=not_exposed"))
        assertTrue(report.contains("Argentroom maximum RAW policy: probe_unavailable"))
        assertFalse(report.contains("private/path"))
        assertFalse(report.contains("NaN"))
        assertFalse(report.contains("0x2"))
    }

    @Test fun rowsAndDimensionListsAreBoundedAndSortedByActualPixels() {
        val dim=(1..25).map { Dimensions(it*100,it*100) }
        val row=Row(publicIndex=0,normalJpeg=dim)
        val report=CameraCapabilityFormat.format(36,true,listOf(row)+List(80){Row(publicIndex=it+1)})
        assertTrue(report.contains("normal RAW=not_exposed; JPEG=2500x2500,2400x2400"))
        assertTrue(report.contains("(+17)"))
        assertTrue(report.contains("[additional camera characteristics omitted]"))
        assertFalse(report.contains("C64:"))
        assertFalse(report.contains("100x100"))
    }
}

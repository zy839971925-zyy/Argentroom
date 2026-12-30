// SPDX-License-Identifier: GPL-3.0-only
package com.argentroom.app

import com.argentroom.app.export.EditorExportTrace
import com.argentroom.app.export.EditorExportTrace.Route
import com.argentroom.app.export.ExportFormat
import com.argentroom.app.export.ExportRouteDecoder
import com.argentroom.app.export.ExportRouteProof
import com.argentroom.app.export.ObservedRoutes
import org.junit.Assert.*
import org.junit.Test

class SessionExportRoutesTest {
    private val cpu = "fast_film=exp2/dev4/grain8"
    private val film = "gpu_film=ok1/calls3/first:stage:private_marker"
    private val spatial = "fallback/reason/bands2/up1.0/gpu1.0/down1.0/calls3/eng2/sum3.0/max1.0/fb:none"
    private val record = "other=1.2 $cpu $film gpu_halation=$spatial gpu_dir=${spatial.replace("eng2", "eng0")}"

    @Test fun keepsNumericEvidenceOnlyAndUsesCumulativeNotLastOperation() {
        val routes = requireNotNull(ExportRouteDecoder.read(record))
        assertEquals(ObservedRoutes.CpuFast(2, 4, 8), routes.cpuFast)
        assertEquals(ObservedRoutes.Usage(1, 3), routes.gpuFilm)
        assertEquals(ObservedRoutes.Usage(2, 3), routes.gpuHalation)
        assertEquals(ObservedRoutes.Usage(0, 3), routes.gpuDir)
        assertFalse(routes.toString().contains("private_marker"))
        assertFalse(routes.toString().contains("fallback"))
    }

    @Test fun absentIsNotZeroAndZeroAttemptsAreNotRefusals() {
        val routes = requireNotNull(ExportRouteDecoder.read("gpu_film=ok0/calls0/first:-:-"))
        assertEquals(ObservedRoutes.Usage(0, 0), routes.gpuFilm)
        assertNull(routes.gpuDir)
        assertNull(routes.gpuHalation)
        assertNull(routes.cpuFast)
        assertEquals(4_294_967_295L, ExportRouteDecoder.read("fast_film=exp4294967295/dev0/grain0")?.cpuFast?.exposure)
        assertNull(ExportRouteDecoder.read("gpu_submits=3"))
        assertNull(ExportRouteDecoder.read(" "))
    }

    @Test fun suppressesMalformedDuplicatedAndTruncatedReadings() {
        for (bad in listOf(
            "$record $cpu", "$record $film", "$record gpu_dir=$spatial",
            "$record\n", "$record\u0000", "$record\u200B",
            record.replace("exp2", "exp4294967296"),
            record.replace("dev4", "dev-4"),
            record.replace("ok1", "ok4"),
            record.replace("calls3/eng2", "calls1/eng2"),
            record.replace("calls3/eng2", "calls4/eng2/eng1"),
            record.replace("calls3/eng2", "calls4/eng"),
            record.replace("calls3/eng2", "eng1/calls3"),
            record.replace("/first:", "/"),
            record.padEnd(1899, ' '),
        )) assertNull(bad.take(280), ExportRouteDecoder.read(bad))
        assertNotNull(ExportRouteDecoder.read(record.padEnd(1898, ' ')))
    }

    @Test fun aCacheOrSceneSaveMustNotInheritEvenAnExplicitObservation() {
        val proof = ExportRouteProof(3840, fast = true, fastNoise = false, gpu = true, ExportRouteDecoder.read(record))
        for (route in listOf(Route.RENDER, Route.ENCODED_CACHE, Route.PAYLOAD_CACHE, Route.SCENE_LINEAR)) {
            var t = 1_000L
            val trace = EditorExportTrace { t }
            trace.route = route
            trace.proof = proof
            t += 100
            trace.published()
            t += 10
            val traceText = trace.finish(1, true)
            assertFalse(traceText.contains("private_marker"))
            assertFalse(traceText.contains("gpu_film"))
            val reading = requireNotNull(trace.reading(ExportFormat.JPEG))
            assertEquals(if (route == Route.RENDER) proof else null, reading.proof)
        }
    }
}

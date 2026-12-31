// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PhysicalGroupDiscoveryTest {
    // The provider inventory is synthetic; the child selectors and physical-ID extraction
    // are the actual shipping AndroidX implementation. This is not a physical device test.
    private fun info(answer: (String) -> Any?): CameraInfo =
        Proxy.newProxyInstance(CameraInfo::class.java.classLoader, arrayOf(CameraInfo::class.java)) { p, m, args ->
            when (m.name) {
                "hashCode" -> System.identityHashCode(p)
                "equals" -> p === args?.singleOrNull()
                "toString" -> "fixture CameraInfo"
                else -> answer(m.name)
            }
        } as CameraInfo
    private fun child(id: String?) = info { fn ->
        require(fn == "getCameraSelector")
        CameraSelector.Builder().apply { if (id != null) setPhysicalCameraId(id) }.build()
    }
    @Test fun recoverOnlyPublicSelectorsWhenPlatformTemporarilyFails() {
        val unsupported = info { throw UnsupportedOperationException() }
        val parent = info { method ->
            require(method == "getPhysicalCameraInfos")
            linkedSetOf(child("3"), unsupported, child(null), child("7"), child("3"))
        }
        val candidate = discoverPhysicalGroup({ throw IllegalStateException("optional HAL") }) { publicSelectorChildren(parent) }
        assertEquals(PhysicalGroup(setOf("3","7"), PhysicalGroupSource.CAMERAX_SELECTORS), candidate)
        val choices = publicCameraLensChoices(uncharacterizedRoutes("0", false, candidate.ids))
        assertEquals(listOf("3","7"), choices.map { it.selector().physicalCameraId })
        assertTrue(choices.all { it.logicalId == "0" && it.opticalRawSupport == null &&
            it.actualFocalMm == null && !it.unityOpticalReference })
    }
    @Test fun knownEmptyAndKnownPopulatedCamera2GroupsWinWithoutAnotherProviderCall() {
        for (ids in listOf(emptySet(),setOf("1","6"))) {
            assertEquals(PhysicalGroup(ids,PhysicalGroupSource.CAMERA2), discoverPhysicalGroup({ ids }) {
                error("must not consult a stale provider when Camera2 actually responded")
            })
        }
    }
    @Test fun absenceOfPositiveEvidenceRemainsUnknownNotASingleSensor() {
        for (p in listOf(info { throw IllegalArgumentException() }, info { linkedSetOf(child(null)) })) {
            assertEquals(PhysicalGroup(emptySet(),PhysicalGroupSource.UNKNOWN), discoverPhysicalGroup({ null }) { publicSelectorChildren(p) })
        }
    }
}

/* Argentroom — frosted MD3 navigation, real capability and memory gates. GPLv3. */
package com.argentroom.app

import com.argentroom.app.silverphase.*
import org.junit.Assert.*
import org.junit.Test

class FrostDockPolicyTest {
    @Test fun independentFrostNeverBypassesAccessibilityOrGpuCapability() {
        for (api in 24..37) for (mask in 0..31) {
            val hardware = mask and 1 != 0
            val lowRam = mask and 2 != 0
            val reducedTransparency = mask and 4 != 0
            val highContrast = mask and 8 != 0
            val preview = mask and 16 != 0
            val value = frostDockPolicy(api, hardware, lowRam, reducedTransparency, highContrast, preview)
            assertEquals(!lowRam && !reducedTransparency && !highContrast, value.translucent)
            assertEquals(value.translucent && api >= 31 && hardware && !preview, value.blur)
        }
    }

    @Test fun twoTypicalCapsulesFitIndependentBoundedTargetsRatherThanScreenshot() {
        val nav = requireNotNull(DockSample.fitting(900, 174, 48f))
        val camera = requireNotNull(DockSample.fitting(174, 174, 48f))
        assertEquals(996, nav.extentX)
        assertEquals(270, nav.extentY)
        assertEquals(341_820, nav.extentX * nav.extentY + camera.extentX * camera.extentY)
        assertNull(DockSample.fitting(1800, 360, 64f))
        assertEquals(.76f, dockFrostTintAlpha(light = false), 0f)
        assertEquals(.82f, dockFrostTintAlpha(light = true), 0f)
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.settings

import org.junit.Assert.*
import org.junit.Test

class ExportPreparationModeTest {
    @Test fun defaultIsBatteryFriendlyWithoutLosingAnExplicitPreference() {
        assertEquals(ExportPreparationMode.WHILE_CHARGING, ExportPreparationMode.fromPersisted(null))
        assertEquals(ExportPreparationMode.WHILE_CHARGING, ExportPreparationMode.fromPersisted("unknown"))
        for (mode in ExportPreparationMode.entries) assertEquals(mode, ExportPreparationMode.fromPersisted(mode.name))
    }
    @Test fun chargingOnlyRunsOnExternalPowerAndManualNeverStartsASpeculativeFlight() {
        assertFalse(ExportPreparationMode.ON_EXPORT.maySpeculate(false))
        assertFalse(ExportPreparationMode.ON_EXPORT.maySpeculate(true))
        assertFalse(ExportPreparationMode.WHILE_CHARGING.maySpeculate(false))
        assertTrue(ExportPreparationMode.WHILE_CHARGING.maySpeculate(true))
        assertTrue(ExportPreparationMode.WHEN_IDLE.maySpeculate(false))
        assertTrue(ExportPreparationMode.WHEN_IDLE.maySpeculate(true))
    }
}

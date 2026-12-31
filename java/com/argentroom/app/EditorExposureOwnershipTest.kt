// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import com.argentroom.app.editor.*
import com.argentroom.app.look.ExposureMeterAnchor
import com.argentroom.app.source.SourceKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EditorExposureOwnershipTest {
    private val screen = EditorScreenState()
    private val session = EditorSession(null, 0, EditorSourceState("content://capture/current", SourceKind.RAW, "current", false))
    private val tools = EditorToolViewModel()
    private val source get() = session.source.value
    private var locks = 0
    private fun choose(method: String?) = chooseEditorExposureMeter(
        method, RuntimeEnvironment.getApplication(), CoroutineScope(Dispatchers.Unconfined),
        AppDispatchers(), screen, session, tools, engine = { null }, previewRevision = 7,
        onLocked = { locks++ },
    )
    private fun submit() = screen.grayPointGate.begin(screen.metadataEpoch.longValue, source, session.snapshot())
    private fun stillAccepted(ticket: GrayPointRequestGate.Ticket) =
        screen.grayPointGate.accepts(ticket, screen.metadataEpoch.longValue, source, session.snapshot())

    @Test fun enteringPointPickerSupersedesRunningMeterBeforeAnyTapWithoutChangingTheExistingExposure() {
        session.params.autoExposure = true
        session.params.autoExposureMethod = "adaptive_matrix"
        val previous = ExposureMeterAnchor("adaptive_matrix", -.75f)
        session.params.meteringAnchor = previous
        val old = submit()
        assertTrue(stillAccepted(old))
        choose("spot_point")
        assertTrue(tools.current.sampleExposure)
        assertFalse(stillAccepted(old))
        assertEquals(previous, session.params.meteringAnchor)
        assertEquals("adaptive_matrix", session.params.autoExposureMethod)
        assertEquals(0, locks)
    }

    @Test fun unavailableMatrixAndExplicitOffAlsoRetireThePriorMeasurement() {
        val old = submit()
        choose("adaptive_matrix")
        assertFalse(stillAccepted(old))
        val newer = submit()
        choose(null)
        assertFalse(stillAccepted(newer))
        assertFalse(session.params.autoExposure)
        assertEquals(0, locks)
    }
}

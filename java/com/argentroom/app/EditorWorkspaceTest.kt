/* Argentroom — workspace density never changes the photographer's edit. GPLv3. */
package com.argentroom.app

import com.argentroom.app.editor.Category
import com.argentroom.app.editor.onDesk
import com.argentroom.app.editor.simpleByDefault
import com.argentroom.app.editor.simpleStages
import com.argentroom.app.editor.simpleTools
import com.argentroom.app.silverphase.SpStage
import org.junit.Assert.*
import org.junit.Test

class EditorWorkspaceTest {
    @Test fun defaultsAreForNewInstallationsOnlyAndExplicitChoicesWin() {
        assertTrue(simpleByDefault(null, usedEditor = false))
        assertFalse(simpleByDefault(null, usedEditor = true))
        for (legacy in listOf(false, true)) for (chosen in listOf(false, true))
            assertEquals(chosen, simpleByDefault(chosen, usedEditor = legacy))
    }

    @Test fun everyProPanelProjectsOntoAVisibleTabAndBackWithoutMutatingItsCursor() {
        val closed: SpStage? = null
        assertNull(closed.onDesk(true))
        assertNull(closed.onDesk(false))
        assertEquals(listOf(SpStage.FILM, SpStage.CAMERA, SpStage.OUTPUT, SpStage.GEOMETRY, SpStage.FILM_EDGE), simpleStages)
        for (cursor in SpStage.entries) {
            val projected = cursor.onDesk(true)
            assertTrue(projected in simpleStages)
            assertSame(projected, projected.onDesk(true))
            assertSame(cursor, cursor.onDesk(false))
        }
        assertSame(SpStage.FILM, SpStage.PRINT.onDesk(true))
        assertSame(SpStage.FILM_EDGE, SpStage.FILM_EDGE.onDesk(true))
    }

    @Test fun everyWidePanelProjectsIntoTheSameWorkspace() {
        val closed: Category? = null
        assertNull(closed.onDesk(true))
        val visible = simpleTools + listOf(Category.PAPER, Category.PRESETS)
        for (cursor in Category.entries) {
            val projected = cursor.onDesk(true)
            assertTrue(projected in visible)
            assertSame(projected, projected.onDesk(true))
            assertSame(cursor, cursor.onDesk(false))
        }
        assertSame(Category.FRAME, Category.FRAME.onDesk(true))
        assertSame(Category.EXPOSURE, Category.TONE_CURVE.onDesk(true))
        assertSame(Category.SAT_VIB, Category.PRINT_COLOR.onDesk(true))
    }
}

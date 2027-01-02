// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import com.argentroom.app.editor.LutExportRequest
import com.argentroom.app.look.ParamsState
import com.argentroom.app.render.lutFileName
import org.junit.Assert.*
import org.junit.Test

/** Actual editor parameters and the production LUT metadata/serialization path.
 * A user may change stocks/sliders while the background bake completes. */
class LutExportRequestTest {
    private val cube="""LUT_3D_SIZE 2
0 0 0
0 0 1
0 1 0
0 1 1
1 0 0
1 0 1
1 1 0
1 1 1
"""

    @Test fun subsequentEditorEditsCannotChangeFrozenParamsOrClfIdentity() {
        val state=ParamsState().apply {
            filmProfile="fujifilm_velvia_100"
            printProfile="kodak_endura_premier"
            exposureCompensationEv=1.25f
            toneCurveMaster=listOf(0f to 0f, .5f to .6f, 1f to 1f)
        }
        val request=LutExportRequest.capture(state,2,true) { id ->
            when(id){
                "fujifilm_velvia_100" -> "Velvia & 100"
                "kodak_endura_premier" -> "Endura Premier"
                else -> id
            }
        }
        val frozenTone=request.params.toneCurvePacked().copyOf()
        state.filmProfile="kodak_portra_400"
        state.printProfile="kodak_2383"
        state.exposureCompensationEv=-2f
        state.toneCurveMaster=listOf(0f to 0f, .5f to .2f, 1f to 1f)
        assertEquals("fujifilm_velvia_100",request.params.filmProfile)
        assertEquals("kodak_endura_premier",request.params.printProfile)
        assertEquals(1.25f,request.params.camera.exposureCompensationEv,0f)
        assertArrayEquals(frozenTone,request.params.toneCurvePacked(),0f)
        assertEquals(lutFileName("Velvia & 100","Endura Premier",2,true),request.fileName)
        val text=request.serialize(cube)
        assertTrue(text.contains("name=\"Velvia &amp; 100 / Endura Premier\""))
        assertTrue(text.contains("dim=\"2 2 2 3\""))
        assertFalse(text.contains("portra_400"))
    }

    @Test fun cubeOutputReordersOnlyRowsAndPreservesTapTimeName() {
        val state=ParamsState()
        val oldFilm=state.filmProfile
        val oldPaper=state.printProfile
        val request=LutExportRequest.capture(state,2,false){it}
        state.filmProfile="edited_film"
        state.printProfile="edited_paper"
        val out=request.serialize(cube)
        assertTrue(out.contains("# Data order: RED fastest, then GREEN, then BLUE."))
        assertEquals(listOf("0 0 0","1 0 0","0 1 0","1 1 0","0 0 1","1 0 1","0 1 1","1 1 1"),
            out.lineSequence().filter{it.firstOrNull()?.isDigit()==true}.toList())
        assertEquals(lutFileName(oldFilm,oldPaper,2,false),request.fileName)
    }

    @Test fun malformedOrWrongSizeClfCannotBeLabelledAsConfirmedRequest() {
        val state=ParamsState()
        val request=LutExportRequest.capture(state,3,true){it}
        assertThrows(IllegalArgumentException::class.java){request.serialize(cube)}
        assertThrows(IllegalStateException::class.java){request.serialize("not a LUT")}
    }
}

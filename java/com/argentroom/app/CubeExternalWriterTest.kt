// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import com.argentroom.app.export.CubeExternalWriter
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

/** Independent coordinate-order oracle: base rows are B-fastest, an external
 * Adobe-style consumer indexes R-fastest. Preserve the original numeric text. */
class CubeExternalWriterTest {
    private fun row(r:Int,g:Int,b:Int) = "$r.000000 -$g.000000 $b.123456"
    private fun native(size:Int, terminalNewline:Boolean=true) = buildString {
        append("# Data order: BLUE fastest, then GREEN, then RED.\nTITLE \"probe\"\n")
        append("LUT_3D_SIZE $size\nDOMAIN_MIN 0.0 0.0 0.0\nDOMAIN_MAX 1.0 1.0 1.0\n")
        for(r in 0 until size)for(g in 0 until size)for(b in 0 until size){
            append(row(r,g,b)); if(terminalNewline||r!=size-1||g!=size-1||b!=size-1)append('\n')
        }
    }

    @Test fun allExternalRowsUseCorrectInputCoordinateAndIdenticalDecimals() {
        for(size in listOf(2,17,33,65))for(terminal in listOf(true,false)){
            val output=CubeExternalWriter.fromEngineText(native(size,terminal),size)
            assertTrue(output.startsWith("# Data order: RED fastest, then GREEN, then BLUE."))
            assertTrue(output.contains("TITLE \"probe\"\nLUT_3D_SIZE $size\nDOMAIN_MIN 0.0 0.0 0.0\nDOMAIN_MAX 1.0 1.0 1.0\n"))
            val rows=output.lineSequence().filter{it.firstOrNull()?.isDigit()==true}.iterator()
            for(b in 0 until size)for(g in 0 until size)for(r in 0 until size){
                assertTrue(rows.hasNext());assertEquals(row(r,g,b),rows.next())
            }
            assertFalse(rows.hasNext())
        }
    }

    @Test fun missingOrExtraRowsCannotProduceNamedLutAndCancellationStopsWork() {
        val input=native(4)
        assertThrows(IllegalArgumentException::class.java){CubeExternalWriter.fromEngineText(input,3)}
        assertThrows(IllegalArgumentException::class.java){CubeExternalWriter.fromEngineText(input+"0 0 0\n",4)}
        assertThrows(IllegalArgumentException::class.java){CubeExternalWriter.fromEngineText(input.trimEnd().substringBeforeLast('\n')+"\n",4)}
        assertThrows(CancellationException::class.java){CubeExternalWriter.fromEngineText(native(17),17){throw CancellationException()}}
    }
}

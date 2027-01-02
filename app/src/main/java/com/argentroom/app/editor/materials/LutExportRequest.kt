/* Argentroom for Android — immutable, tap-time LUT export request. GPLv3. */
package com.argentroom.app.editor

import com.argentroom.app.export.ClfWriter
import com.argentroom.app.export.CubeExternalWriter
import com.argentroom.app.look.ParamsState
import com.argentroom.app.render.CubeLut
import com.argentroom.app.render.lutFileName
import com.argentroom.engine.SpektraParams

/** Freeze the complete physical parameters and the exact labels at confirmation.
 * A slower LUT must not pick up a different film while the editor remains live. */
internal class LutExportRequest private constructor(
    val params: SpektraParams,
    val size: Int,
    val clf: Boolean,
    val filmName: String,
    val paperName: String,
) {
    val fileName: String = lutFileName(filmName, paperName, size, clf)

    fun serialize(cubeText: String, checkCancelled: () -> Unit = {}): String = if (clf) {
        val lut = CubeLut.parse(cubeText) ?: error("baked LUT could not be parsed")
        require(lut.size == size) { "baked LUT size does not match the confirmed request" }
        ClfWriter.write(lut, title = "$filmName / $paperName")
    } else CubeExternalWriter.fromEngineText(cubeText, size, checkCancelled)

    companion object {
        /** Call on the editor's main owner: no later worker may read live state. */
        fun capture(
            state: ParamsState,
            size: Int,
            clf: Boolean,
            displayName: (String) -> String,
        ): LutExportRequest {
            val frozen = state.toParams()
            return LutExportRequest(frozen, size, clf,
                displayName(frozen.filmProfile), displayName(frozen.printProfile))
        }
    }
}

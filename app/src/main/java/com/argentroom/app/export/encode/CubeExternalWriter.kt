/* Argentroom for Android — export standard red-fastest .cube files. GPLv3. */
package com.argentroom.app.export

/** The native bake deliberately uses blue-fastest lattice order, as required
 * by the internal GPU preview and CLF writer. Adobe CUBE consumers instead
 * enumerate red fastest. Convert only at the external CUBE file boundary.
 * The same original decimal rows are copied, never parsed/reformatted. */
internal object CubeExternalWriter {
    private const val BLUE_ORDER = "# Data order: BLUE fastest, then GREEN, then RED."
    private const val RED_ORDER = "# Data order: RED fastest, then GREEN, then BLUE."

    fun fromEngineText(cube: String, size: Int, checkCancelled: () -> Unit = {}): String {
        require(size in 2..256)
        val count = size * size * size
        val starts = IntArray(count + 1)
        val result = StringBuilder(cube.length + 64)
        var pos = 0
        var row = 0
        var declared = false
        var orderWritten = false
        while (pos < cube.length) {
            val nextLine = cube.indexOf('\n', pos).let { if (it < 0) cube.length else it + 1 }
            if (row == 0) {
                // Small native header only; the sample data below is never
                // materialized as substrings or reserialized with new rounding.
                val line = cube.substring(pos, nextLine).trim()
                when {
                    line == BLUE_ORDER -> {
                        result.append(RED_ORDER).append('\n'); orderWritten = true
                        pos = nextLine; continue
                    }
                    line.startsWith("LUT_3D_SIZE ") -> {
                        require(!declared && line.substringAfter(' ').trim().toInt() == size) {
                            "baked CUBE size does not match the confirmed request"
                        }
                        declared = true
                    }
                    line.isNotEmpty() && !line.startsWith("#") && !line.startsWith("TITLE ") &&
                        !line.startsWith("DOMAIN_MIN ") && !line.startsWith("DOMAIN_MAX ") -> {
                        require(declared) { "baked CUBE has no declared size" }
                        if (!orderWritten) result.append(RED_ORDER).append('\n')
                        starts[0] = pos; row = 1
                        pos = nextLine; continue
                    }
                }
                result.append(cube, pos, nextLine)
            } else {
                require(row < count) { "baked CUBE has too many samples" }
                // Native bake emits exactly one RGB triple on each line.
                require(nextLine > pos && cube[pos] != '\n' && cube[pos] != '\r') {
                    "baked CUBE has an empty sample"
                }
                if (row and 1023 == 0) checkCancelled()
                starts[row++] = pos
            }
            pos = nextLine
        }
        require(declared && row == count) { "baked CUBE has incomplete samples" }
        starts[count] = cube.length
        // New row index (b,g,r) traverses red fastest. The old row index
        // (r,g,b) addresses exactly the same input RGB lattice coordinate.
        for (b in 0 until size) for (g in 0 until size) for (r in 0 until size) {
            val i = (r * size + g) * size + b
            if (r == 0 && (g and 15) == 0) checkCancelled()
            val end = starts[i + 1]
            result.append(cube, starts[i], end)
            if (cube[end - 1] != '\n') result.append('\n')
        }
        return result.toString()
    }
}

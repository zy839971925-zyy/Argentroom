// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.diagnostics

import java.util.Locale

/** Static Camera2 characteristics only. No open camera, capture request, frame,
 * photo file, EXIF, user path, GPS, account, or device-unique camera identifier. */
internal object CameraCapabilityFormat {
    const val MAX_ROWS = 64
    const val MAX_SIZES = 8
    data class Dimensions(val width: Int, val height: Int) {
        val valid: Boolean get() = width in 1..32768 && height in 1..32768
        val pixels: Long get() = width.toLong() * height
        override fun toString() = "${width}x${height}"
    }
    data class Choice(val size: Dimensions, val auxiliary: Dimensions? = null, val auxiliaryFormat: Int? = null)
    data class Row(
        val publicIndex: Int,
        val physicalIndex: Int? = null,
        val facing: Int? = null,
        val hardwareLevel: Int? = null,
        val children: Int? = null,
        val raw: Boolean? = null,
        val ultraHighResolution: Boolean? = null,
        val remosaic: Boolean? = null,
        val focalLengths: List<Float>? = null,
        val sensorWidthMm: Float? = null,
        val sensorHeightMm: Float? = null,
        val cfa: Int? = null,
        val normalPreCorrection: Dimensions? = null,
        val maximumPreCorrection: Dimensions? = null,
        val normalArray: Dimensions? = null,
        val normalActive: Dimensions? = null,
        val maximumArray: Dimensions? = null,
        val maximumActive: Dimensions? = null,
        val binning: Dimensions? = null,
        val normalRaw: List<Dimensions>? = null,
        val normalJpeg: List<Dimensions>? = null,
        val maximumRaw: List<Dimensions>? = null,
        val maximumJpeg: List<Dimensions>? = null,
        val policyChoices: List<Choice>? = null,
        val policyReason: String? = null,
        val readable: Boolean = true,
        val lastCameraXLogicalRouteOffered:Boolean?=null,
        val croppedRawAdvertised:Boolean?=null,
    )
    private val knownReasons = setOf(
        "api", "not_public", "back_only", "no_raw", "no_uhr", "no_max_raw", "no_gain",
        "grouped_cfa", "unsupported_cfa", "no_pixel_mode", "no_meter",
    )
    private fun visibility(value: Boolean?) = when (value) { true -> "yes"; false -> "no"; null -> "not_exposed" }
    private fun dim(value: Dimensions?) = value?.takeIf { it.valid }?.toString() ?: "not_exposed"
    private fun millimeters(value: Float?) = value?.takeIf { it.isFinite() && it > 0f && it <= 10000f }
        ?.let { String.format(Locale.ROOT,"%.3f",it) } ?: "not_exposed"
    private fun focals(values: List<Float>?): String = values?.filter { it.isFinite() && it > 0f && it <= 10000f }
        ?.distinct()?.take(MAX_SIZES)?.takeIf { it.isNotEmpty() }?.joinToString(",") { millimeters(it) } ?: "not_exposed"
    private fun sizes(value: List<Dimensions>?): String {
        if (value == null) return "not_exposed"
        val valid = value.asSequence().filter { it.valid }.distinct()
            .sortedWith(compareByDescending<Dimensions> { it.pixels }.thenByDescending { it.width }).toList()
        if (valid.isEmpty()) return "none_reported"
        return valid.take(MAX_SIZES).joinToString(",") + if (valid.size > MAX_SIZES) " (+${valid.size-MAX_SIZES})" else ""
    }
    private fun choices(row: Row): String {
        if (row.physicalIndex != null) return "physical_characteristics_only"
        val reason = row.policyReason
        if (reason != null) return if (reason in knownReasons) reason else "probe_unavailable"
        val options = row.policyChoices ?: return "not_probed"
        val selected = options.filter { it.size.valid }.distinctBy { it.size }
            .sortedByDescending { it.size.pixels }
        if (selected.isEmpty()) return "no_eligible_options"
        return "metadata_eligible_only " + selected.take(MAX_SIZES).joinToString(",") {
            val aux = it.auxiliary?.takeIf { size -> size.valid }
            val format = when (it.auxiliaryFormat) { 35 -> "YUV_420_888"; 256 -> "JPEG"; else -> "unknown_format" }
            it.size.toString() + if (aux != null) "(+$format $aux)" else ""
        }
    }
    fun format(sdk:Int,permission:Boolean,rows:List<Row>,truncated:Boolean=false):String =
        format(sdk,permission,rows,truncated,null,null)

    fun format(
        sdk:Int,permission:Boolean,rows:List<Row>,truncated:Boolean,
        providerAgeSeconds:Long?,providerComplete:Boolean?,
    ):String=buildString{
        appendLine("--- static camera capabilities (no stream opened) ---")
        appendLine("Android API $sdk; camera_permission=${if(permission) "already_granted" else "not_granted"}")
        appendLine("Indices are report-local, not actual camera IDs. Published metadata and policy eligibility do not prove a successful still capture or optical field of view.")
        appendLine("Last already-open CameraX provider inventory: " + if(providerComplete==null)
            "not_observed_this_process" else "age_seconds=${providerAgeSeconds?: "unknown"} complete=${if(providerComplete)"yes"else"no"}")
        appendLine("CameraX availability below refers only to the logical route in that last inventory; for a physical child it does not prove physical-output support.")
        if (rows.isEmpty()) appendLine("No public camera characteristics available.")
        rows.take(MAX_ROWS).forEach { row ->
            append("C${row.publicIndex}")
            row.physicalIndex?.let { append("/P$it") }
            val provider=when(row.lastCameraXLogicalRouteOffered){
                true->"offered"
                false->"not_seen_in_complete_inventory"
                null->"unknown"
            }
            if (!row.readable) {
                appendLine(": characteristics_unavailable")
                appendLine("  last CameraX logical route: $provider")
                return@forEach
            }
            appendLine(": facing=${when(row.facing){0->"front";1->"back";2->"external";else->"not_exposed"}} level=${row.hardwareLevel ?: "not_exposed"} children=${row.children ?: "not_exposed"}")
            appendLine("  last CameraX logical route: $provider")
            appendLine("  RAW=${visibility(row.raw)} UHR=${visibility(row.ultraHighResolution)} remosaic=${visibility(row.remosaic)} binning=${dim(row.binning)} cropped_RAW_use_case_advertised=${visibility(row.croppedRawAdvertised)}")
            appendLine("  reported focal_mm=${focals(row.focalLengths)} sensor_mm=${millimeters(row.sensorWidthMm)}x${millimeters(row.sensorHeightMm)} CFA=${row.cfa ?: "not_exposed"}")
            appendLine("  normal pixel array=${dim(row.normalArray)} active=${dim(row.normalActive)} pre_correction=${dim(row.normalPreCorrection)}")
            appendLine("  maximum pixel array=${dim(row.maximumArray)} active=${dim(row.maximumActive)} pre_correction=${dim(row.maximumPreCorrection)}")
            appendLine("  normal RAW=${sizes(row.normalRaw)}; JPEG=${sizes(row.normalJpeg)}")
            appendLine("  maximum RAW=${sizes(row.maximumRaw)}; JPEG=${sizes(row.maximumJpeg)}")
            appendLine("  Argentroom maximum RAW policy: ${choices(row)}")
        }
        if (truncated || rows.size > MAX_ROWS) appendLine("[additional camera characteristics omitted]")
        appendLine("CROPPED_RAW is an advertised stream use case, not proof of in-sensor zoom, unbinning, capture success, or more detail in a shot.")
        appendLine("Actual selected physical optics, sensor pixel mode, CFA/remosaic result, original DNG and saved dimensions need a real same-shutter check.")
        appendLine()
    }
}

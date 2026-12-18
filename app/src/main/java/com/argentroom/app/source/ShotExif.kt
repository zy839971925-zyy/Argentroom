// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.source

import androidx.exifinterface.media.ExifInterface as Exif
import com.argentroom.app.library.PhotoInfoFormat
import kotlin.math.pow

/** The small, non-sensitive set allowed to become visible pixels on a photo.
 * Grouped by meaning, not tag spelling, so an alternate encoding never wins over a
 * valid value in the preferred copy of the same shot. */
internal object ShotExif {
    private val camera = listOf(Exif.TAG_MAKE, Exif.TAG_MODEL)
    private val focal = listOf(Exif.TAG_FOCAL_LENGTH, Exif.TAG_FOCAL_LENGTH_IN_35MM_FILM)
    private val aperture = listOf(Exif.TAG_F_NUMBER, Exif.TAG_APERTURE_VALUE)
    private val time = listOf(Exif.TAG_EXPOSURE_TIME, Exif.TAG_SHUTTER_SPEED_VALUE)
    private val iso = listOf(Exif.TAG_PHOTOGRAPHIC_SENSITIVITY, Exif.TAG_ISO_SPEED)
    val tags = camera + focal + aperture + time + iso
    val tagSet = tags.toSet()

    fun read(exif: Exif): Map<String, String> = tags.mapNotNull { tag ->
        exif.getAttribute(tag)?.takeIf { valid(tag, it) }?.let { tag to it }
    }.toMap()

    fun cameraText(get: (String) -> String?): String? = PhotoInfoFormat.camera(
        get(Exif.TAG_MAKE)?.takeIf(::validName),
        get(Exif.TAG_MODEL)?.takeIf(::validName),
    )

    fun focalLength(get: (String) -> String?): Double? = number(get, Exif.TAG_FOCAL_LENGTH)
    fun equivalentFocal(get: (String) -> String?): Int? =
        get(Exif.TAG_FOCAL_LENGTH_IN_35MM_FILM)?.trim()?.toIntOrNull()?.takeIf { it in 1..10_000 }

    // CIPA DC-008 Annex C: Av = 2 * log2(N), Tv = -log2(t in seconds).
    fun fNumber(get: (String) -> String?): Double? =
        number(get, Exif.TAG_F_NUMBER) ?: number(get, Exif.TAG_APERTURE_VALUE)?.let { 2.0.pow(it / 2) }

    fun shutterSeconds(get: (String) -> String?): Double? =
        number(get, Exif.TAG_EXPOSURE_TIME) ?: number(get, Exif.TAG_SHUTTER_SPEED_VALUE)?.let { 2.0.pow(-it) }

    fun sensitivity(get: (String) -> String?): String? {
        val standard = get(Exif.TAG_PHOTOGRAPHIC_SENSITIVITY)?.takeIf {
            val n = isoValue(it)
            n != null && n < 65_535 // EXIF SHORT overflow sentinel; ISOSpeed is the long value.
        }
        return standard ?: get(Exif.TAG_ISO_SPEED)?.takeIf { isoValue(it) != null }
    }

    fun complete(tags: Map<String, String>): Boolean {
        val get = tags::get
        return get(Exif.TAG_MODEL)?.let(::validName) == true &&
            (focalLength(get) != null || equivalentFocal(get) != null) &&
            fNumber(get) != null && shutterSeconds(get) != null && sensitivity(get) != null
    }

    /** Same photo only. Keep all non-shot EXIF from [primary]; recover an incomplete
     * group from the alternate representation without copying GPS, date or identities
     * such as serial numbers. Camera make alone does not suppress a real model. */
    fun fill(primary: Map<String, String>, alternate: Map<String, String>): Map<String, String> {
        if (alternate.isEmpty()) return primary
        return primary.toMutableMap().apply {
            fun add(tag: String) {
                if (primary[tag]?.let { valid(tag, it) } != true) {
                    alternate[tag]?.takeIf { valid(tag, it) }?.let { put(tag, it) }
                }
            }
            camera.forEach(::add)
            focal.forEach(::add)
            if (fNumber(primary::get) == null) aperture.forEach(::add)
            if (shutterSeconds(primary::get) == null) time.forEach(::add)
            if (sensitivity(primary::get) == null) iso.forEach(::add)
        }
    }

    private fun number(get: (String) -> String?, tag: String): Double? =
        get(tag)?.takeIf { valid(tag, it) }?.let(PhotoInfoFormat::rational)

    private fun validName(text: String): Boolean =
        text.length <= 128 && text.trim().let { it.isNotEmpty() && !it.equals("unknown", ignoreCase = true) } &&
            text.none { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }

    private fun isoValue(raw: String): Int? =
        raw.substringBefore(',').trim().toIntOrNull()?.takeIf { it in 1..10_000_000 }

    private fun valid(tag: String, raw: String): Boolean = when (tag) {
        Exif.TAG_MAKE, Exif.TAG_MODEL -> validName(raw)
        Exif.TAG_PHOTOGRAPHIC_SENSITIVITY, Exif.TAG_ISO_SPEED -> isoValue(raw) != null
        Exif.TAG_FOCAL_LENGTH_IN_35MM_FILM -> equivalentFocal { raw } != null
        else -> PhotoInfoFormat.rational(raw)?.let { x ->
            when (tag) {
                Exif.TAG_FOCAL_LENGTH -> x in 0.1..10_000.0
                Exif.TAG_F_NUMBER -> x in 0.1..256.0
                Exif.TAG_APERTURE_VALUE -> x in -6.6..16.0
                Exif.TAG_EXPOSURE_TIME -> x in 0.000000001..1_000_000.0
                Exif.TAG_SHUTTER_SPEED_VALUE -> x in -19.9..29.9
                else -> false
            }
        } == true
    }
}

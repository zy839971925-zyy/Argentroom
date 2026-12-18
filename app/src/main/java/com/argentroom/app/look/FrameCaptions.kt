/*
 * Argentroom for Android -- frame caption wording. GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * Turns a [FrameLook]'s caption choice into the line printed under the photo, from the photo's
 * own EXIF and the film stock in use. Pure and JVM-testable; [FilmBorderGeometry] places it.
 */
package com.argentroom.app.look

import com.argentroom.app.library.*
import com.argentroom.app.source.ShotExif
import androidx.exifinterface.media.ExifInterface

internal object FrameCaptions {
    /** Between the parts of a shot-info caption. */
    const val SEPARATOR = " · "

    /**
     * The caption for [look], or null when it has none or the photo lacks what it asks for.
     * [tags] are the photo's EXIF tags by name (as read for export); [stock] is the film
     * stock's display name.
     */
    fun text(look: FrameLook, tags: Map<String, String>, stock: String?): String? {
        val raw = when (look.caption) {
            CaptionKind.NONE -> null
            CaptionKind.SHOT_INFO -> shotInfo(tags)
            CaptionKind.DATE -> date(tags)
            CaptionKind.FILM_STOCK -> stock
            CaptionKind.CUSTOM -> look.captionText
        }
        // Shot fields are sanitized individually. Keep exposure values intact when a
        // long camera name would hit the custom-caption storage limit. Old frame geometry
        // still applies its original cap; the new white proof has separately measured rows.
        if (look.caption == CaptionKind.SHOT_INFO) return raw
        return raw?.let(FrameLook::cleanCaption)?.takeIf { it.isNotEmpty() }
    }

    /** "X-T5 · 35 mm · f/2.8 · 1/250 s · ISO 400", leaving out whatever is missing. */
    fun shotInfo(tags: Map<String, String>): String? {
        val get = tags::get
        val parts = listOfNotNull(
            // Reserve the separator for the renderer even for arbitrary source metadata.
            ShotExif.cameraText(get)?.replace(SEPARATOR, " ")?.let(FrameLook::cleanCaption)?.take(32)
                ?.let(FrameLook::cleanCaption),
            PhotoInfoFormat.focal(ShotExif.focalLength(get), null)
                ?: ShotExif.equivalentFocal(get)?.let { "$it mm eq." },
            PhotoInfoFormat.aperture(ShotExif.fNumber(get)),
            PhotoInfoFormat.shutter(ShotExif.shutterSeconds(get)),
            PhotoInfoFormat.iso(ShotExif.sensitivity(get)),
        )
        return parts.takeIf { it.isNotEmpty() }?.joinToString(SEPARATOR)
    }

    /** The capture date as "2026-11-10" (locale-neutral, like the rest of the photo facts). */
    fun date(tags: Map<String, String>): String? {
        val taken = PhotoInfoFormat.taken(
            tags[ExifInterface.TAG_DATETIME_ORIGINAL] ?: tags[ExifInterface.TAG_DATETIME],
        ) ?: return null
        return Regex("""^\d{4}-\d{2}-\d{2}""").find(taken)?.value ?: taken
    }
}

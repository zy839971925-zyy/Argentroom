// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import java.io.File
import java.io.IOException
import java.util.Properties

/** On API 29+ scoped MediaStore never depends on a legacy storage permission. */
internal enum class CameraSaveChoice { ALBUM, REVIEW, APP_ONLY }

internal fun cameraSaveChoice(api: Int, writeGranted: Boolean, appOnlyChosen: Boolean): CameraSaveChoice = when {
    api >= 29 || writeGranted -> CameraSaveChoice.ALBUM
    appOnlyChosen -> CameraSaveChoice.APP_ONLY
    else -> CameraSaveChoice.REVIEW
}

/** A later grant or process restart must not publish a capture deliberately kept private. */
internal fun keepShotPrivate(api: Int, writeGranted: Boolean, appOnlyAtShutter: Boolean): Boolean =
    appOnlyAtShutter || (api <= 28 && !writeGranted)

/** A capture is staged until its selected original is kept for the editor. */
internal class SpCameraCaptureFiles(private val directory: File, private val stem: String) {
    data class Request(
        val film: String, val metering: String, val exposureEv: Float, val useDng: Boolean,
        val appOnly: Boolean = false,
        val square: Boolean = false,
        val filmicLc: Boolean = false,
        val checkRawMeter: Boolean = false,
    )

    private val staging = File(directory, STAGING)
    val jpeg = File(staging, "$stem.jpg")
    val dng = File(staging, "$stem.dng")
    private val pending = File(staging, "$stem.pending")
    private val running = File(staging, "$stem.running")
    private val temporary = File(staging, "$stem.tmp")
    private val staged = listOf(jpeg, dng, pending, running, temporary)

    fun prepare() {
        if (!staging.isDirectory && !staging.mkdirs() && !staging.isDirectory) {
            throw IOException("camera staging directory unavailable")
        }
    }

    fun alreadyExists(): Boolean =
        staged.any(File::exists) || original(true).exists() || original(false).exists()

    fun enqueue(request: Request) {
        val properties = Properties().apply {
            setProperty("version", JOURNAL_VERSION.toString())
            setProperty("film", request.film)
            setProperty("metering", request.metering)
            setProperty("exposureEv", request.exposureEv.toString())
            setProperty("useDng", request.useDng.toString())
            if (request.appOnly) setProperty("appOnly", "true")
            if (request.square) setProperty("square", "true")
            if (request.checkRawMeter) setProperty("checkRawMeter", "true")
            if (request.filmicLc) setProperty("displayLook", com.argentroom.app.look.FilmicLcStandard.ID)
        }
        try {
            temporary.outputStream().use {
                properties.store(it, null)
                it.fd.sync()
            }
            move(temporary, pending)
        } finally {
            temporary.delete()
        }
    }

    fun start() = move(pending, running)

    fun readQueued(): Request? = read(pending)

    fun readInterrupted(): Request? = read(running)

    private fun read(marker: File): Request? = if (!marker.isFile) null else runCatching {
        val properties = Properties().apply { marker.inputStream().use { load(it) } }
        Request(
            film = properties.getProperty("film").orEmpty(),
            metering = properties.getProperty("metering").orEmpty(),
            exposureEv = properties.getProperty("exposureEv")?.toFloatOrNull()?.takeIf(Float::isFinite) ?: 0f,
            useDng = properties.getProperty("useDng") == "true",
            appOnly = properties.getProperty("appOnly") == "true",
            square = properties.getProperty("square") == "true",
            checkRawMeter = properties.getProperty("checkRawMeter") == "true",
            filmicLc = properties.getProperty("displayLook") == com.argentroom.app.look.FilmicLcStandard.ID,
        )
    }.getOrNull()

    fun original(useDng: Boolean): File = File(directory, if (useDng) dng.name else jpeg.name)

    fun keepOriginal(useDng: Boolean, retainBackupDng: Boolean = false): File {
        // A process can die between the rename and journal removal. Prefer the existing final
        // original in that case rather than overwriting it.
        val retained = listOf(original(useDng), original(!useDng)).firstOrNull { it.length() > 0L }
        val destination = retained ?: run {
            val takeDng = useDng && dng.length() > 0L
            val source = if (takeDng) dng else jpeg
            if (source.length() <= 0L) throw IOException("camera original missing")
            original(takeDng).also { move(source, it) }
        }
        // When RAW decode failed (e.g. OOM or memory budget denial) and we fell back to
        // developing the JPEG, preserve the valid DNG privately rather than discarding it,
        // while keeping `destination` (and recipes/ledger) bound to the developed JPEG.
        if (retainBackupDng && !useDng && dng.length() > 0L && original(true).length() <= 0L) {
            runCatching { move(dng, original(true)) }
        }
        SpCaptureShotExif.retain(directory, destination, jpeg)
        discard()
        return destination
    }

    /** Retain only the completed DNG in private storage when JPEG failed/timed out. */
    fun retainDngOnly(): File {
        val existing = original(true).takeIf { it.length() > 0L }
        val destination = existing ?: run {
            if (dng.length() <= 0L) throw IOException("camera DNG missing")
            original(true).also { move(dng, it) }
        }
        SpCaptureShotExif.retain(directory, destination, jpeg)
        discard()
        return destination
    }

    /** Crash-recovery salvage for staged files without a complete/valid journal. */
    fun retainAvailablePrivate(): File? {
        return when {
            dng.length() > 0L -> retainDngOnly()
            jpeg.length() > 0L -> keepOriginal(useDng = false)
            else -> {
                discard()
                null
            }
        }
    }

    fun discard() {
        for (file in staged) file.delete()
    }

    private fun move(source: File, destination: File) {
        if (!source.renameTo(destination)) throw IOException("could not move camera capture ${source.extension}")
    }

    companion object {
        private const val STAGING = "staging"
        private const val JOURNAL_VERSION = 2

        /** Private originals only. Never expose a journal, an in-flight capture or a zero-byte file. */
        fun retainedOriginals(directory: File, prefix: String): List<File> {
            val name = Regex(Regex.escape(prefix) + """_\d{8}_\d{6}_\d{3}(?:_\d+)?\.(?:jpg|dng)""")
            return directory.listFiles().orEmpty()
                .filter { name.matches(it.name) && it.isFile && it.length() > 0L }
                .sortedByDescending { it.name }
        }

        /** Format the local shutter date embedded in app-generated camera names for EXIF. */
        fun shutterDate(filename: String, prefix: String): String? {
            val pattern = Regex(Regex.escape(prefix) + """_(\d{4})(\d{2})(\d{2})_(\d{2})(\d{2})(\d{2})_\d{3}(?:_\d+)?\.(?:jpg|dng)""")
            val parts = pattern.matchEntire(filename)?.groupValues ?: return null
            return "${parts[1]}:${parts[2]}:${parts[3]} ${parts[4]}:${parts[5]}:${parts[6]}"
        }

        fun previousCaptures(directory: File, prefix: String, beforeMillis: Long): List<SpCameraCaptureFiles> {
            val captureName = Regex(Regex.escape(prefix) + """_\d{8}_\d{6}_\d{3}(?:_\d+)?""")
            return File(directory, STAGING).listFiles().orEmpty()
                .filter { it.isFile && it.lastModified() < beforeMillis }
                .map { it.nameWithoutExtension }
                .filter(captureName::matches)
                .distinct()
                .sorted()
                .map { SpCameraCaptureFiles(directory, it) }
        }
    }
}

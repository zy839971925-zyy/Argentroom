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
        val shotSettings: CameraShotSettings? = null,
    )

    private val staging = File(directory, STAGING)
    val jpeg = File(staging, "$stem.jpg")
    val dng = File(staging, "$stem.dng")
    private val pending = File(staging, "$stem.pending")
    private val running = File(staging, "$stem.running")
    private val temporary = File(staging, "$stem.tmp")
    private val staged = listOf(jpeg, dng, pending, running, temporary)

    // Set once on the callback lane, before handing the capture to the worker.
    // Only CameraX's DNG callback (or recovery in the next process) owns this file.
    var deferDngCleanup = false
        private set
    fun deferDng() { deferDngCleanup = true }

    fun prepare() {
        if (!staging.isDirectory && !staging.mkdirs() && !staging.isDirectory) {
            throw IOException("camera staging directory unavailable")
        }
    }

    fun alreadyExists(): Boolean =
        staged.any(File::exists) || original(true).exists() || original(false).exists()

    fun enqueue(request: Request) {
        val properties = Properties().apply {
            setProperty("version", if (request.shotSettings == null) "3" else JOURNAL_VERSION.toString())
            setProperty("film", request.film)
            setProperty("metering", request.metering)
            setProperty("exposureEv", request.exposureEv.toString())
            setProperty("useDng", request.useDng.toString())
            setProperty("appOnly", request.appOnly.toString())
            if (request.square) setProperty("square", "true")
            if (request.checkRawMeter) setProperty("checkRawMeter", "true")
            if (request.filmicLc) setProperty("displayLook", com.argentroom.app.look.FilmicLcStandard.ID)
            request.shotSettings?.let { setProperty("shotSettings", it.encode()) }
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

    fun readQueued(): Request? = if (running.exists()) null else read(pending)

    fun readInterrupted(): Request? = read(running)

    private fun read(marker: File): Request? = if (!marker.isFile) null else runCatching {
        val properties = Properties().apply { marker.inputStream().use { load(it) } }
        // A truncated Properties stream can still parse. Never infer permission
        // to publish from an unknown version or incomplete request.
        val version = properties.getProperty("version")?.toIntOrNull()
        if (version != 2 && version != 3 && version != JOURNAL_VERSION) return null
        if (properties.getProperty("film").isNullOrBlank() ||
            properties.getProperty("metering").isNullOrBlank() ||
            properties.getProperty("exposureEv")?.toFloatOrNull()?.isFinite() != true ||
            properties.getProperty("useDng")?.toBooleanStrictOrNull() == null ||
            (version != 2 && properties.getProperty("appOnly")?.toBooleanStrictOrNull() == null) ||
            (properties.containsKey("appOnly") && properties.getProperty("appOnly").toBooleanStrictOrNull() == null)
        ) return null
        val snapshot = if (version == JOURNAL_VERSION) {
            val encoded = properties.getProperty("shotSettings") ?: return null
            CameraShotSettings.decode(encoded) ?: return null
        } else null
        Request(
            film = properties.getProperty("film").orEmpty(),
            metering = properties.getProperty("metering").orEmpty(),
            exposureEv = properties.getProperty("exposureEv")?.toFloatOrNull()?.takeIf(Float::isFinite) ?: 0f,
            useDng = properties.getProperty("useDng") == "true",
            appOnly = properties.getProperty("appOnly") == "true",
            square = properties.getProperty("square") == "true",
            checkRawMeter = properties.getProperty("checkRawMeter") == "true",
            filmicLc = properties.getProperty("displayLook") == com.argentroom.app.look.FilmicLcStandard.ID,
            shotSettings = snapshot,
        )
    }.getOrNull()

    fun original(useDng: Boolean): File = File(directory, if (useDng) dng.name else jpeg.name)

    fun keepOriginal(useDng: Boolean, retainBackupDng: Boolean = false): File {
        // A process can die between the rename and journal removal. Prefer the existing final
        // original in that case rather than overwriting it.
        if (deferDngCleanup) {
            check(!useDng)
            val photo = retainCompleted(false) ?: throw IOException("camera JPEG missing")
            clearJournal()
            return photo
        }
        val destination = retainCompleted(useDng) ?: retainCompleted(!useDng)
            ?: throw IOException("camera original missing")
        // When RAW decode failed (e.g. OOM or memory budget denial) and we fell back to
        // developing the JPEG, preserve the valid DNG privately rather than discarding it,
        // while keeping `destination` (and recipes/ledger) bound to the developed JPEG.
        if (retainBackupDng) {
            // Keep the marker and the failed backup for the next process.
            retainCompleted(destination == original(false))
        }
        if (retainBackupDng) clearJournal() else discard()
        return destination
    }

    // A callback owns only its own file. Its sibling may still be open in CameraX.
    fun retainCompleted(raw: Boolean): File? {
        val file = original(raw)
        if (file.isFile && file.length() > 0L) return file
        val source = if (raw) dng else jpeg
        if (!source.isFile || source.length() <= 0L) return null
        move(source, file)
        SpCaptureShotExif.retain(directory, file, jpeg)
        return file
    }

    fun retainDngOnly(): File = retainCompleted(true) ?: throw IOException("camera DNG missing")

    private fun clearJournal() {
        for (file in listOf(pending, running, temporary)) file.delete()
    }

    /** No successful decode to prefer. Keep BOTH candidates privately. A
     * partial DNG cannot displace the processed shot or authorize publication. */
    fun retainAvailablePrivate(): File? {
        val raw = retainCompleted(true)
        val photo = retainCompleted(false)
        clearJournal()
        return photo ?: raw
    }

    fun discard() {
        for (file in staged) file.delete()
    }

    private fun move(source: File, destination: File) {
        if (!source.renameTo(destination)) throw IOException("could not move camera capture ${source.extension}")
    }

    companion object {
        private const val STAGING = "staging"
        private const val JOURNAL_VERSION = 4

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

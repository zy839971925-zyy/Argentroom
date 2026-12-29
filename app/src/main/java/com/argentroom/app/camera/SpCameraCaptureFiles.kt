// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import com.argentroom.app.camera.maxraw.MaxRawStaging
import com.argentroom.app.camera.maxraw.RawSize
import com.argentroom.app.camera.maxraw.nativeExposureAllowsDevelop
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

/** A new explicit RAW shutter is not consent to develop its JPEG companion.
 * Keep the old journal semantics only when it never recorded RAW-only intent. */
internal fun CameraShotSettings?.requiresRawOriginal(dedicatedRawOnly: Boolean = false): Boolean =
    dedicatedRawOnly || this?.shutterEvidence?.strictRaw == true

internal fun cameraQueuedSourceAllowed(
    useDng: Boolean, settings: CameraShotSettings?, dedicatedRawOnly: Boolean, stagedDng: Boolean,
): Boolean = !settings.requiresRawOriginal(dedicatedRawOnly) || useDng && stagedDng

private fun CameraShotSettings.journalRawIntent():String = shutterEvidence?.let {
    if(it.strictRaw)"raw" else "other"
} ?: "legacy"

/** A capture is staged until its selected original is kept for the editor. */
internal class SpCameraCaptureFiles(
    private val directory:File,private val stem:String,
    private val originalPromotion:CameraOriginalPromotion=CameraOriginalPromotion(cameraOriginalIo()),
) {
    private val retentionGate get()=retentionGates[(File(directory,stem).absolutePath.hashCode() and Int.MAX_VALUE)%retentionGates.size]
    // Only the ordinary writer of this process sets this flag. Recovery can
    // additionally use a successfully read ordinary receipt with its claim.
    private var ordinaryAdmission=false
    data class Request(
        val film: String, val metering: String, val exposureEv: Float, val useDng: Boolean,
        val appOnly: Boolean = false,
        val square: Boolean = false,
        val filmicLc: Boolean = false,
        val checkRawMeter: Boolean = false,
        val shotSettings: CameraShotSettings? = null,
        val dedicatedRawOnly: Boolean = false,
    )

    private val staging = File(directory, STAGING)
    val jpeg = File(staging, "$stem.jpg")
    val dng = File(staging, "$stem.dng")
    /** Existence only admits the queued route, not a valid RAW decode. */
    fun hasStagedDng(): Boolean = dng.isFile && dng.length() > 0L

    private val pending = File(staging, "$stem.pending")
    private val running = File(staging, "$stem.running")
    private val temporary = File(staging, "$stem.tmp")
    private val claim=File(staging,"$stem.claim")
    private val staged = listOf(jpeg, dng, pending, running, temporary,claim)
    private val shutter = File(File(directory, "shutter-recipes"), "$stem.properties")
    private val shutterTemporary=File(shutter.parentFile,"$stem.shutter-part")
    private val maxRawStaging = MaxRawStaging(dng)

    fun hasMaximumRawStaging(): Boolean = maxRawStaging.exists()
    fun hasFreshPairStaging(): Boolean = android.os.Build.VERSION.SDK_INT >= 26 &&
        com.argentroom.app.camera.freshraw.FreshPairRecovery.hasStage(this)


    /** A receipt proves the exact completed writer, but the shutter admission
     * is still required and never authorizes gallery publication by itself. */
    fun recoverMaximumRaw(syncDirectory: ((File) -> Unit)? = null): Boolean {
        if (!hasMaximumRawStaging()) return false
        val request=readShutter()?.takeIf{it.dedicatedRawOnly}?:return false
        val admitted=request.shotSettings?.rawFraming?:return false
        val (w,h) = admitted.fullSizes.singleOrNull()?.takeIf { admitted.strictFocalMatch } ?: return false
        val publisher=claimedWriter()
        val staging = if(publisher!=null)
            MaxRawStaging(dng,syncDirectory?:originalPromotion::syncDirectory,publisher)
            else syncDirectory?.let { MaxRawStaging(dng, it) } ?: maxRawStaging
        return staging.recover(original(true), RawSize(w,h))
    }

    // Set once on the callback lane, before handing the capture to the worker.
    // Only CameraX's DNG callback (or recovery in the next process) owns this file.
    private var deferDngCleanup = false
    fun deferDng() = synchronized(retentionGate) { deferDngCleanup = true }

    // With an early JPEG, the develop worker and the late CameraX callback
    // finish in either order. Both need the original claim for ordinary
    // promotion. A missing callback leaves it for next-process recovery.
    // Access only under retentionGate.
    private var deferredDngRetained = false
    private var jpegJournalCleared = false

    fun prepare() {
        if (!staging.isDirectory && !staging.mkdirs() && !staging.isDirectory) {
            throw IOException("camera staging directory unavailable")
        }
    }

    fun alreadyExists(): Boolean =
        staged.any(File::exists) || hasMaximumRawStaging() || hasFreshPairStaging() || shutter.exists() ||
            shutterTemporary.exists() || original(true).exists() || original(false).exists()

    /** Claim the still-empty capture stem before returning it to any writer.
     * Reopened handles all use the same gate and createNewFile is atomic. */
    fun reserveStem():Boolean=synchronized(retentionGate){
        if(alreadyExists())false else claim.createNewFile()
    }

    /** A private admission record, never a publication queue. It survives an
     * interruption before CameraX's saved callbacks or a failed develop.
     * Keep it while either real original remains, independently of the film
     * recipe which the user may later edit or explicitly reset. */
    fun recordShutter(request:Request,syncDirectory:((File)->Unit)?=null)=synchronized(retentionGate){
        require(request.shotSettings!=null)
        val dir=checkNotNull(shutter.parentFile)
        if(!dir.isDirectory&&!dir.mkdirs()&&!dir.isDirectory)throw IOException("camera shutter recipe directory unavailable")
        if(shutter.exists()||!shutterTemporary.createNewFile())throw IOException("camera shutter recipe already recorded")
        try{
            writeRequestBytes(request,shutterTemporary)
            // Sync both parent entries, including a new camera root and its
            // staging/shutter-recipes children, before the sealed record.
            originalPromotion.syncDirectory(checkNotNull(directory.parentFile))
            originalPromotion.syncDirectory(directory)
            if(claimedPlan(request)!=null){
                originalPromotion.syncDirectory(staging)
                originalPromotion.publishClaimedPrivate(shutterTemporary,shutter,syncDirectory)
            }else originalPromotion.publishShutterRecord(shutterTemporary,shutter,syncDirectory)
        }finally{
            // This call created this part exclusively. A different record
            // or any actual image is never removed on the failure path.
            shutterTemporary.delete()
        }
    }

    /** Ordinary CameraX uses the reserved private filename and the synced
     * complete Properties record, as in v1.4.9. Optional hard-link/directory
     * durability proof must not prevent the basic exposure. This is an
     * admission record only, never a permit to publish a partial image. */
    fun recordOrdinaryShutter(request: Request) = synchronized(retentionGate) {
        require(request.shotSettings != null && !request.dedicatedRawOnly && !request.shotSettings.requiresRawOriginal())
        check(claim.isFile) { "camera capture identity was not reserved" }
        ordinaryAdmission=true
        val dir=checkNotNull(shutter.parentFile)
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) throw IOException("camera shutter recipe directory unavailable")
        if (shutter.exists() || !shutterTemporary.createNewFile()) throw IOException("camera shutter recipe already recorded")
        try {
            writeRequestBytes(request, shutterTemporary)
            // Only this completed writer owns the reserved stem. All app
            // writers and recovery for it share this gate; never replace an
            // occupied receipt, and retain the original on failure.
            check(!shutter.exists()) { "camera shutter record occupied" }
            move(shutterTemporary, shutter)
            runCatching { originalPromotion.syncDirectory(dir) }
        } finally { shutterTemporary.delete() }
    }

    /** Native multi-optic route uses only Android-permitted private rename.
     * Its immutable claim, admission and completion receipts are independent. */
    fun recordNativeShutter(request:Request)=synchronized(retentionGate){
        val shot=checkNotNull(request.shotSettings?.shutterEvidence)
        require(when(shot.plan){
            CapturePlanRoute.NATIVE_OPTIC_RAW->request.dedicatedRawOnly&&request.useDng&&shot.strictRaw&&shot.requestedRaw
            CapturePlanRoute.NATIVE_JPEG->!request.dedicatedRawOnly&&!request.useDng&&!shot.strictRaw&&!shot.requestedRaw
            else->false
        })
        check(claimedPlan(request)==shot.plan)
        val dir=checkNotNull(shutter.parentFile)
        if(!dir.isDirectory&&!dir.mkdirs()&&!dir.isDirectory)throw IOException("camera shutter recipe directory unavailable")
        if(shutter.exists()||!shutterTemporary.createNewFile())throw IOException("camera shutter recipe already recorded")
        try{
            writeRequestBytes(request,shutterTemporary)
            originalPromotion.syncDirectory(checkNotNull(directory.parentFile))
            originalPromotion.syncDirectory(directory)
            originalPromotion.syncDirectory(staging)
            originalPromotion.publishClaimedPrivate(shutterTemporary,shutter)
        }finally{shutterTemporary.delete()}
    }

    private fun claimedPlan(request:Request):CapturePlanRoute? {
        if(!claim.isFile||java.nio.file.Files.isSymbolicLink(claim.toPath())||
            java.nio.file.Files.isSymbolicLink(staging.toPath()))return null
        val shot=request.shotSettings?.shutterEvidence?:return null
        return shot.plan.takeIf {
            when(it){
                CapturePlanRoute.NATIVE_OPTIC_RAW,CapturePlanRoute.NATIVE_RAW,CapturePlanRoute.MAX_NATIVE->
                    request.dedicatedRawOnly&&request.useDng&&shot.strictRaw&&shot.requestedRaw
                CapturePlanRoute.FRESH_CAMERA_X->!request.dedicatedRawOnly&&request.useDng&&shot.strictRaw&&shot.requestedRaw&&!shot.quickJpeg
                CapturePlanRoute.NATIVE_JPEG->!request.dedicatedRawOnly&&!request.useDng&&!shot.strictRaw&&!shot.requestedRaw
                // A burst's separate group files and derivative have their own
                // owners and commit protocol. Do not redirect them here.
                else->false
            }
        }
    }
    private fun claimedPlan():CapturePlanRoute?=readShutter()?.let(::claimedPlan)

    /** The older max/normal RAW and fresh single-shutter pair paths already
     * own this same exclusive stem. Only these exact recognized admissions
     * can use the Android-safe publication; unrelated legacy/unclaimed
     * recovery keeps the existing no-replace hard-link semantics. */
    fun claimedWriter():((File,File)->Unit)?=synchronized(retentionGate){
        val plan=claimedPlan()?:return@synchronized null
        val publish:(File,File)->Unit = { source,target->
            synchronized(retentionGate){
                check(claimedPlan()==plan)
                val stage=staging.canonicalFile
                val from=source.canonicalFile;val to=target.canonicalFile
                check(!java.nio.file.Files.isSymbolicLink(source.toPath())&&!java.nio.file.Files.isSymbolicLink(target.toPath()))
                val names=when(plan){
                    CapturePlanRoute.NATIVE_JPEG->listOf("$stem.jpg.fresh" to jpeg.name)
                    CapturePlanRoute.FRESH_CAMERA_X->listOf("$stem.jpg.fresh" to jpeg.name,"$stem.dng.fresh" to dng.name)
                    else->listOf("$stem.maxraw" to dng.name)
                }
                val allowed=from.parentFile==stage&&to.parentFile==stage&&names.any{(prefix,dest)->
                    (from.name=="$prefix-seal-tmp"&&to.name=="$prefix-seal")||
                        (from.name=="$prefix-part"&&to.name==dest)
                }
                check(allowed){"not a claimed camera capture publication"}
                originalPromotion.publishClaimedPrivate(from,to)
            }
        }
        publish
    }
    fun nativePublisher():(File,File)->Unit {
        check(claimedPlan() in setOf(CapturePlanRoute.NATIVE_OPTIC_RAW,CapturePlanRoute.NATIVE_JPEG))
        return checkNotNull(claimedWriter())
    }

    fun readShutter(): Request? = read(shutter)

    /** A night-burst owns an independent copy of the exact frozen shutter
     * record. The normal queue may remove an unused staging admission after
     * restart; that must never erase the burst's source recipe. */
    fun frozenShutterBytes(): ByteArray {
        check(readShutter()?.dedicatedRawOnly==true&&shutter.length() in 1..524288 &&
            !java.nio.file.Files.isSymbolicLink(shutter.toPath()))
        return shutter.readBytes().also{check(it.isNotEmpty()&&it.size<=524288)}
    }
    fun readFrozenShutter(record:File): Request? =
        if(record.isFile&&record.length() in 1..524288&&!java.nio.file.Files.isSymbolicLink(record.toPath()))
            read(record)?.takeIf{it.dedicatedRawOnly&&it.useDng} else null

    fun discardUncapturedShutter() {
        if (!jpeg.exists() && !dng.exists() && !hasMaximumRawStaging() && !hasFreshPairStaging() &&
            !original(false).exists() && !original(true).exists()) {
            shutter.delete()
            shutterTemporary.delete()
            claim.delete()
        }
    }

    private fun Request.dedicatedExposureProven(): Boolean {
        if (!dedicatedRawOnly) return true
        val snapshot = shotSettings ?: return false
        val requested = snapshot.shutterEvidence?.requestedSensorExposure ?: return true
        return nativeExposureAllowsDevelop(requested,snapshot.nativeCapture?.sensorExposure,null)
    }

    fun enqueue(request: Request) {
        // Private shutter admission and a sealed RAW source are not permission
        // to publish a print at an unverified explicit hardware AE target.
        if (!request.dedicatedExposureProven()) throw IOException("native RAW exposure unconfirmed")
        writeRequest(request, temporary, pending)
    }

    private fun writeRequestBytes(request:Request,temp:File) {
        val properties = Properties().apply {
            setProperty("version", if (request.shotSettings == null) "3" else JOURNAL_VERSION.toString())
            setProperty("film", request.film)
            setProperty("metering", request.metering)
            setProperty("exposureEv", request.exposureEv.toString())
            require(!request.dedicatedRawOnly || (request.useDng && request.shotSettings != null))
            setProperty("useDng", request.useDng.toString())
            if (request.dedicatedRawOnly) setProperty("dedicatedRawOnly", "true")
            setProperty("appOnly", request.appOnly.toString())
            if (request.square) setProperty("square", "true")
            if (request.checkRawMeter) setProperty("checkRawMeter", "true")
            if (request.filmicLc) setProperty("displayLook", com.argentroom.app.look.FilmicLcStandard.ID)
            request.shotSettings?.let {
                setProperty("shotSettings", it.encode())
                // An optional diagnostic field must not be able to remove
                // the photographer's explicit RAW-only publication policy.
                setProperty("rawIntent", it.journalRawIntent())
            }
        }
        temp.outputStream().use {
            properties.store(it,null)
            it.fd.sync()
        }
    }

    private fun writeRequest(request:Request,temp:File,destination:File){
        try{
            writeRequestBytes(request,temp)
            move(temp,destination)
        }finally{temp.delete()}
    }

    fun start() = move(pending, running)

    fun readQueued(): Request? = if (running.exists()) null else read(pending)?.takeIf { it.dedicatedExposureProven() }

    fun readInterrupted(): Request? = read(running)

    private fun read(marker: File): Request? = if (!marker.isFile) null else runCatching {
        val properties = Properties().apply { marker.inputStream().use { load(it) } }
        // A truncated Properties stream can still parse. Never infer permission
        // to publish from an unknown version or incomplete request.
        val version = properties.getProperty("version")?.toIntOrNull()
        if (version !in setOf(2,3,4,JOURNAL_VERSION)) return null
        if (properties.getProperty("film").isNullOrBlank() ||
            properties.getProperty("metering").isNullOrBlank() ||
            properties.getProperty("exposureEv")?.toFloatOrNull()?.isFinite() != true ||
            properties.getProperty("useDng")?.toBooleanStrictOrNull() == null ||
            (version != 2 && properties.getProperty("appOnly")?.toBooleanStrictOrNull() == null) ||
            (properties.containsKey("appOnly") && properties.getProperty("appOnly").toBooleanStrictOrNull() == null)
        ) return null
        val dedicated = properties.getProperty("dedicatedRawOnly")?.let {
            it.toBooleanStrictOrNull() ?: return null
        } ?: false
        if (dedicated && (properties.getProperty("useDng") != "true" || version !in setOf(4,JOURNAL_VERSION))) return null
        val snapshot = if (version in setOf(4,JOURNAL_VERSION)) {
            val encoded = properties.getProperty("shotSettings") ?: return null
            val decoded=CameraShotSettings.decode(encoded) ?: return null
            // The general recipe codec remains backward-compatible with
            // optional future diagnostics; recovery is a publication gate,
            // so malformed shutter evidence must instead stay private.
            if(org.json.JSONObject(encoded).has("shutterEvidence") && decoded.shutterEvidence==null) return null
            if(version==JOURNAL_VERSION && properties.getProperty("rawIntent")!=decoded.journalRawIntent()) return null
            decoded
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
            dedicatedRawOnly = dedicated,
        )
    }.getOrNull()

    fun original(useDng: Boolean): File = File(directory, if (useDng) dng.name else jpeg.name)

    fun keepOriginal(useDng: Boolean, retainBackupDng: Boolean = false): File = synchronized(retentionGate) {
        // A process can die after publishing an archive name but before
        // removing the staging link or journal. The same inode can recover;
        // a different same-named original must never be substituted.
        if (deferDngCleanup) {
            check(!useDng)
            val photo = retainCompleted(false) ?: throw IOException("camera JPEG missing")
            clearJournal()
            return@synchronized photo
        }
        val destination = retainCompleted(useDng) ?: retainCompleted(!useDng)
            ?: throw IOException("camera original missing")
        // When RAW decode failed (e.g. OOM or memory budget denial) and we fell back to
        // developing the JPEG, preserve the valid DNG privately rather than discarding it,
        // while keeping `destination` (and recipes/ledger) bound to the developed JPEG.
        // Never delete a real completed DNG just because a JPEG became the
        // developed source. Late callbacks retain their own sibling separately.
        if (retainBackupDng || destination == original(false)) {
            retainCompleted(destination == original(false))
        }
        if (retainBackupDng) clearJournal() else discard()
        destination
    }

    // A callback owns only its own file. Its sibling may still be open in CameraX.
    fun retainCompleted(raw: Boolean): File? = synchronized(retentionGate) {
        val file=original(raw)
        val source=if(raw)dng else jpeg
        val hadStage=source.isFile
        val compatibility=claim.isFile && (ordinaryAdmission || readShutter()?.let {
            !it.dedicatedRawOnly && it.shotSettings?.shutterEvidence?.strictRaw==false
        }==true)
        val claimed=claimedPlan()?.let {
            when(it){
                CapturePlanRoute.FRESH_CAMERA_X->true
                CapturePlanRoute.NATIVE_JPEG->!raw
                else->raw
            }
        }==true
        val retained=(if(claimed) originalPromotion.retainClaimedOrdinary(source,file,requireDirectorySync=true)
            else if(compatibility) originalPromotion.retainClaimedOrdinary(source,file)
            else originalPromotion.retain(source,file))?:return@synchronized null
        if(hadStage)SpCaptureShotExif.retain(directory,retained,jpeg)
        if (raw && deferDngCleanup) {
            deferredDngRetained = true
            if (jpegJournalCleared) claim.delete()
        }
        retained
    }

    fun canBindRetainedRecipe(raw:Boolean):Boolean = synchronized(retentionGate){
        runCatching{originalPromotion.canBindRetained(if(raw)dng else jpeg,original(raw))}.getOrDefault(false)
    }

    fun retainDngOnly(): File = retainCompleted(true) ?: throw IOException("camera DNG missing")

    private fun clearJournal() {
        for (file in listOf(pending,running,temporary)) file.delete()
        jpegJournalCleared = true
        if (!deferDngCleanup || deferredDngRetained) claim.delete()
    }

    /** No successful decode to prefer. Keep BOTH candidates privately. A
     * partial DNG cannot displace the processed shot or authorize publication. */
    fun retainAvailablePrivate(preferRaw: Boolean = false): File? = synchronized(retentionGate) {
        val raw = retainCompleted(true)
        val photo = retainCompleted(false)
        clearJournal()
        if (preferRaw) raw ?: photo else photo ?: raw
    }

    fun discard() = synchronized(retentionGate) {
        // Even a later callback/cleanup must not erase contradictory source
        // bytes merely because a same-named retained original already exists.
        originalPromotion.requireDiscardSafe(jpeg,original(false))
        originalPromotion.requireDiscardSafe(dng,original(true))
        for (file in staged) file.delete()
        discardUncapturedShutter()
    }

    private fun move(source: File, destination: File) {
        if (!source.renameTo(destination)) throw IOException("could not move camera capture ${source.extension}")
    }

    companion object {
        private const val STAGING = "staging"
        private const val JOURNAL_VERSION = 5
        // Bounded locks shared by all reopened capture handles. The filename
        // allocator and closed callback owners never share an active writer.
        private val retentionGates=Array(64){Any()}


        /** Private originals only. Never expose a journal, an in-flight capture or a zero-byte file. */
        fun retainedOriginals(directory: File, prefix: String,checkpoint:()->Unit={}): List<File> {
            val name = Regex(Regex.escape(prefix) + """_\d{8}_\d{6}_\d{3}(?:_\d+)?\.(?:jpg|dng)""")
            return directory.listFiles().orEmpty()
                .filter { checkpoint();name.matches(it.name) && it.isFile && it.length() > 0L }
                .sortedByDescending { it.name }.also{checkpoint()}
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

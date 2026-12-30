// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.argentroom.app.AtomicJsonStore
import com.argentroom.app.diagnostics.Diag
import com.argentroom.app.export.EXPORT_BRAND
import com.argentroom.app.export.ExportCache
import com.argentroom.app.look.Presets
import com.argentroom.app.look.Recipes
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import com.argentroom.app.library.VersionReceipt
import org.json.JSONArray
import org.json.JSONObject

/** Historical contact preview identity. The source hash was computed by
 * the real publication transaction. Its private immutable file's current
 * stat is checked at display time; this cache is not a new pixel proof or
 * an authority to restore/edit/export a photo. */
internal data class CameraArchiveContactStamp(
    val original:Uri,val version:CameraPrintVersion,val sourceBytes:Long,val sourceDigest:String,
    val device:Long,val inode:Long,val modifiedMs:Long,
)

/** A stat value is only a cheap continuity observation of an app-owned
 * immutable file, never a substitute for its actual SHA. */
private data class ContactFileIdentity(val bytes:Long,val device:Long,val inode:Long,val modifiedMs:Long){
    fun json()=JSONObject().put("bytes",bytes).put("device",device).put("inode",inode).put("modifiedMs",modifiedMs)
    companion object{
        fun read(value:JSONObject?):ContactFileIdentity?=runCatching{
            val j=checkNotNull(value)
            ContactFileIdentity(j.getLong("bytes"),j.getLong("device"),j.getLong("inode"),j.getLong("modifiedMs"))
                .takeIf{it.bytes>0&&it.device>=0&&it.inode>0&&it.modifiedMs>0}
        }.getOrNull()
    }
}

private fun observedContactFile(file:File,expectedBytes:Long):ContactFileIdentity?{
    fun identity(mode:Int,links:Long,bytes:Long,dev:Long,ino:Long,modified:Long):ContactFileIdentity?=
        ContactFileIdentity(bytes,dev,ino,modified).takeIf{
            android.system.OsConstants.S_ISREG(mode)&&links==1L&&bytes==expectedBytes&&bytes>0&&dev>=0&&ino>0&&modified>0
        }
    val platform=runCatching{
        val stat=android.system.Os.lstat(file.absolutePath)
        identity(stat.st_mode,stat.st_nlink,stat.st_size,stat.st_dev,stat.st_ino,file.lastModified())
    }.getOrNull()
    if(platform!=null)return platform
    // Some filesystem providers cannot expose a complete identity through
    // Os (including host Android harnesses). Use actual supported unix
    // attributes on API 26+; no made-up inode, link count or URI hash.
    // If either API cannot prove a regular single-link file, skip the cache.
    if(Build.VERSION.SDK_INT<26)return null
    return runCatching{
        val attrs=java.nio.file.Files.readAttributes(file.toPath(),
            "unix:mode,nlink,size,dev,ino,lastModifiedTime",java.nio.file.LinkOption.NOFOLLOW_LINKS)
        fun n(key:String)=(attrs[key] as Number).toLong()
        val modified=(attrs["lastModifiedTime"] as java.nio.file.attribute.FileTime).toMillis()
        identity(n("mode").toInt(),n("nlink"),n("size"),n("dev"),n("ino"),modified)
    }.getOrNull()
}

/** Original identity and optional immutable capture/export recipe. A working
 * edit is independent: clearing or changing it never invalidates the negative. */
internal data class CameraPrintVersion(
    val printBytes: Long, val printDigest: String, val binding: String,
)
internal data class CameraPrintMatch(
    val original:Uri?,val version:CameraPrintVersion?=null,val captureReport:CameraCaptureReport?=null,
)
internal data class CameraSavedPrint(val row: Uri, val original: Uri?, val name: String)

/**
 * Private, content-verified camera receipts. V1 sealed receipts remain readable.
 * V2 stages the retained negative, its exact digest and version recipe BEFORE
 * reserving a MediaStore row. Reservation is durably recorded while the row is
 * still pending; a provider-confirmed publish seals it. A process kill after
 * unpending but before seal is recoverable only by checking the recorded public
 * row and its exact bytes. Never republish or infer identity from a name/URI.
 *
 * All methods are blocking worker IO; no bitmap, activity, or renderer held.
 */
internal class CameraPrintLedger(context: Context) {
    private val app = context.applicationContext
    private val root = File(app.noBackupFilesDir, "camera-prints-v1")

    internal class Pending internal constructor(
        internal val directory: File,
        internal val original: Uri,
        internal val recipeDigest: String,
        internal val printBytes: Long,
        internal val printDigest: String,
        internal val cameraCapture: Boolean,
    )

    private data class Receipt(
        val json: JSONObject, val version: Int, val original: Uri, val sourceKey: String,
        val negativeBytes: Long, val negativeDigest: String, val recipeDigest: String,
        val manualRotationDeg: Int,
    )

    private data class Hint(val printDigest: String, val printBytes: Long?, val binding: String?)

    /** Called after the staged image's final EXIF/ICC bytes are hashed; the
     * selected original has already moved into its immutable retained path.
     * A full original hash is computed once here, not after the user can see
     * the gallery photo. Recipe version bytes are separate from mutable edits. */
    fun prepare(
        original: Uri, recipeJson: String, printBytes: Long, printDigest: String,
        cameraCapture: Boolean = false, manualRotationDeg: Int = 0,
        expectedOriginal: Pair<String,Long>? = null, captureReport:CameraCaptureReport?=null,
        isCurrent: () -> Boolean = { true },
    ): Pending? = runCatching {
        require(isCurrent() && SpCameraStorage.isRetainedOriginal(app, original))
        require(printBytes > 0 && SHA.matches(printDigest) && manualRotationDeg in listOf(0, 90, 180, 270))
        // Enforce the existing schema before allowing a durable version record.
        Presets.parseImportJson(recipeJson)
        val source = checkNotNull(Recipes.keyFor(original))
        val recipe = digest(recipeJson)
        val name = checkNotNull(original.lastPathSegment)
        val negative = File(SpCameraStorage.directory(app), name)
        val bytes = negative.length()
        // Optional contact identity is observed on both sides of the
        // exact original hash that this receipt already has to calculate.
        // An unsupported filesystem/stat does NOT block the real photo.
        val beforeContact=if(SpCameraStorage.isDng(app,original))observedContactFile(negative,bytes)else null
        val sha = negative.inputStream().use { checkNotNull(cameraPayloadSha256(it, bytes, isCurrent)) }
        val hashedContact=beforeContact?.takeIf{it==observedContactFile(negative,bytes)}
        // Editor exports already obtained an exact source digest around their
        // render. If that source changed before final publication, do not
        // bind the old rendered pixels to a new negative at the same path.
        check(expectedOriginal == null || expectedOriginal == (sha to bytes))
        check(isCurrent())
        val entry = entry(printBytes, printDigest, binding(source, recipe, manualRotationDeg))
        val ready = File(entry, READY)
        AtomicJsonStore.withPathLock(ready) {
            check(entry.isDirectory || entry.mkdirs() || entry.isDirectory)
            // An identical rerender may reuse a receipt, but cannot silently
            // replace a negative whose bytes have changed at the same path.
            // Preserve any prior genuine capture observation on identical
            // re-publication; an ordinary editor export must not overwrite it.
            var previousReport:CameraCaptureReport?=null
            var previousContact:ContactFileIdentity?=null
            for (prior in listOf(File(entry, SEAL), ready)) {
                if (prior.isFile) {
                    val old = readReceipt(prior, entry, printBytes, printDigest)
                    check(old.original == original && old.negativeBytes == bytes &&
                        old.negativeDigest == sha && old.recipeDigest == recipe && old.manualRotationDeg == manualRotationDeg)
                    if(previousReport==null)previousReport=reportFor(old)
                    if(previousContact==null)previousContact=ContactFileIdentity.read(old.json.optJSONObject("contactFileIdentity"))
                        ?.takeIf{it==hashedContact}
                }
            }
            val versionFile = File(entry, VERSION_RECIPE)
            if (versionFile.isFile) {
                check(digest(AtomicJsonStore.readUtf8(versionFile, AtomicJsonStore.MAX_RECIPE_BYTES)) == recipe)
            } else {
                AtomicJsonStore.writeUtf8(versionFile, recipeJson, AtomicJsonStore.MAX_RECIPE_BYTES)
            }
            check(isCurrent())
            val payload=JSONObject()
                .put("version", 2).put("negative", name).put("sourceKey", source)
                .put("recipeDigest", recipe).put("manualRotationDeg", manualRotationDeg)
                .put("negativeBytes", bytes).put("negativeDigest", sha)
                .put("printDigest", printDigest).put("printBytes", printBytes)
            val observation=previousReport?:captureReport?.takeIf{
                cameraCapture&&(it.input==CaptureActualInput.DNG)==SpCameraStorage.isDng(app,original)
            }
            // Keep the optional observation subordinate to the existing
            // receipt limit. Absence must not prevent a real photograph.
            if(observation!=null)runCatching{
                payload.put("captureReport",observation.json())
                if(payload.toString().toByteArray(Charsets.UTF_8).size>MAX_BYTES)payload.remove("captureReport")
            }.onFailure{payload.remove("captureReport")}
            val contactIdentity=if(cameraCapture&&observation?.input==CaptureActualInput.DNG)hashedContact else previousContact
            if(contactIdentity!=null)runCatching{
                payload.put("contactFileIdentity",contactIdentity.json())
                if(payload.toString().toByteArray(Charsets.UTF_8).size>MAX_BYTES)payload.remove("contactFileIdentity")
            }.onFailure{payload.remove("contactFileIdentity")}
            AtomicJsonStore.writeUtf8(ready,payload.toString(),MAX_BYTES)
        }
        Pending(entry, original, recipe, printBytes, printDigest, cameraCapture)
    }.onFailure { Diag.w("camera receipt preparation unavailable: ${it.javaClass.simpleName}") }.getOrNull()

    /** A provider reservation MUST be durable before any row data is written.
     * The exact row and artifact identity allow safe post-crash recovery. */
    fun reserve(pending: Pending, row: Uri) {
        check(isMediaRow(row))
        checkReady(pending)
        AtomicJsonStore.writeUtf8(File(pending.directory, RESERVED), JSONObject()
            .put("row", row.toString()).put("printDigest", pending.printDigest)
            .put("printBytes", pending.printBytes).put("binding", pending.directory.name).toString(), MAX_BYTES)
        writeHint(pending, row)
        // Optional reverse index for the version desk. A failed index write
        // must NEVER block real capture/publication. Pending rows are
        // candidates only; the desk verifies the actual public bytes.
        rememberDeskRow(pending,row,System.currentTimeMillis())
        if (pending.cameraCapture) {
            rememberCameraRow(pending, row)
            rememberLatestCameraRow(pending,row)
        }
    }

    /** Synchronous after provider-confirmed unpending. Ready data is already
     * hashed and fsynced. Lookup still checks the actual immutable file bytes.
     * A failed seal is recoverable from the recorded reserved/public row. */
    fun seal(pending: Pending, retained: Uri, isCurrent: () -> Boolean = { true }): Boolean = runCatching {
        check(isCurrent() && retained == pending.original)
        val record = checkReady(pending)
        check(isCurrent())
        AtomicJsonStore.writeUtf8(File(pending.directory, SEAL), record.json.toString(), MAX_BYTES)
        true
    }.onFailure { Diag.w("camera receipt not sealed: ${it.javaClass.simpleName}") }.getOrDefault(false)

    fun notePublication(pending: Pending, published: Uri) {
        if (!isMediaRow(published)) return
        rememberDeskRow(pending,published,System.currentTimeMillis())
        runCatching {
            writeHint(pending, published)
            if (pending.cameraCapture) {
                rememberCameraRow(pending, published)
                rememberLatestCameraRow(pending,published)
            }
        }.onFailure { Diag.w("camera publication index unavailable: ${it.javaClass.simpleName}") }
    }

    /** A disposable contact image can only be written after a real camera
     * DNG receipt was sealed. No second source hash or public-row scan:
     * the already hashed immutable original and captured report bind it. */
    fun archiveContactStamp(pending:Pending):CameraArchiveContactStamp? =
        if(!pending.cameraCapture)null else archiveContactStamp(pending.original,
            CameraPrintVersion(pending.printBytes,pending.printDigest,pending.directory.name))

    /** Cheap display-only lookup of an existing exact sealed receipt. Do not
     * call this for edit restoration or pixel verification. Missing or
     * changed private source/receipt identity hides the old contact image. */
    fun archiveContactStamp(original:Uri,version:CameraPrintVersion):CameraArchiveContactStamp?=runCatching{
        require(version.printBytes>0&&SHA.matches(version.printDigest)&&SHA.matches(version.binding))
        val d=entry(version.printBytes,version.printDigest,version.binding)
        val record=readReceipt(File(d,SEAL),d,version.printBytes,version.printDigest)
        require(record.original==original&&record.version==2&&
            reportFor(record)?.input==CaptureActualInput.DNG)
        val source=File(SpCameraStorage.directory(app),checkNotNull(original.lastPathSegment))
        val hashed=checkNotNull(ContactFileIdentity.read(record.json.optJSONObject("contactFileIdentity")))
        val current=observedContactFile(source,record.negativeBytes)
        require(current==hashed)
        CameraArchiveContactStamp(original,version,record.negativeBytes,record.negativeDigest,
            hashed.device,hashed.inode,hashed.modifiedMs)
    }.getOrNull()

    private fun checkReady(pending: Pending): Receipt {
        val record = readReceipt(File(pending.directory, READY), pending.directory, pending.printBytes, pending.printDigest)
        check(record.original == pending.original && record.recipeDigest == pending.recipeDigest)
        return record
    }

    private fun readReceipt(file: File, entry: File, length: Long, hash: String): Receipt {
        val data = AtomicJsonStore.parseObject(AtomicJsonStore.readUtf8(file, MAX_BYTES))
        val version = data.getInt("version")
        val name = data.getString("negative")
        require(version in 1..2 && data.getLong("printBytes") == length && data.getString("printDigest") == hash &&
            SpCameraCaptureFiles.shutterDate(name, EXPORT_BRAND) != null)
        val negative = File(SpCameraStorage.directory(app), name)
        val uri = SpCameraStorage.uriFor(app, negative)
        val key = checkNotNull(Recipes.keyFor(uri))
        val recipe = data.getString("recipeDigest")
        val manualRotation = if (version == 2) data.optInt("manualRotationDeg", 0) else 0
        require(manualRotation in listOf(0, 90, 180, 270))
        val negativeBytes = data.getLong("negativeBytes")
        val negativeDigest = data.getString("negativeDigest")
        check(SHA.matches(recipe) && SHA.matches(negativeDigest) && negativeBytes > 0 &&
            key == data.getString("sourceKey") && entry.name == binding(key, recipe, manualRotation) &&
            uri.lastPathSegment == name && SpCameraStorage.isRetainedOriginal(app, uri) &&
            negative.length() == negativeBytes)
        return Receipt(data, version, uri, key, negativeBytes, negativeDigest, recipe, manualRotation)
    }

    /** Optional observational data cannot grant association/recovery.
     * Only interpret it after validating the enclosing receipt and actual
     * source/print hashes; malformed/unknown reports leave the original usable. */
    private fun reportFor(record:Receipt):CameraCaptureReport?=
        CameraCaptureReport.read(record.json.optJSONObject("captureReport"))?.takeIf{
            (it.input==CaptureActualInput.DNG)==SpCameraStorage.isDng(app,record.original)
        }

    private fun originalStillMatches(record: Receipt, isCurrent: () -> Boolean): Boolean {
        if (!isCurrent()) return false
        val file = File(SpCameraStorage.directory(app), record.original.lastPathSegment ?: return false)
        return file.inputStream().use { cameraPayloadSha256(it, record.negativeBytes, isCurrent) } == record.negativeDigest &&
            isCurrent()
    }

    /** A hashed local hint can veto a wrong row. A V2 binding can disambiguate
     * identical artifacts only after exact bytes and original hash still match. */
    private fun isMediaRow(uri: Uri): Boolean = uri.scheme == "content" && uri.authority == "media"
    private fun hintFile(uri: Uri): File? = if (isMediaRow(uri)) File(root, "published-" + digest(uri.toString())) else null

    private fun writeHint(pending: Pending, uri: Uri) {
        val marker = checkNotNull(hintFile(uri))
        AtomicJsonStore.writeUtf8(marker, JSONObject().put("printDigest", pending.printDigest)
            .put("printBytes", pending.printBytes).put("binding", pending.directory.name).toString(), MAX_BYTES)
    }

    private fun readHint(file: File): Hint {
        val text = AtomicJsonStore.readUtf8(file, MAX_BYTES)
        if (SHA.matches(text)) return Hint(text, null, null) // v1 marker
        val data = AtomicJsonStore.parseObject(text)
        val hash = data.getString("printDigest")
        val bytes = data.getLong("printBytes")
        val key = data.getString("binding")
        require(SHA.matches(hash) && SHA.matches(key) && bytes > 0)
        return Hint(hash, bytes, key)
    }

    private fun rowIsPublished(row: Uri): Boolean {
        if (!isMediaRow(row)) return false
        if (Build.VERSION.SDK_INT < 29) return runCatching {
            // Legacy media scanner only creates the row after the committed
            // file rename. No IS_PENDING column exists on these versions.
            app.contentResolver.query(row,arrayOf(android.provider.BaseColumns._ID),null,null,null)?.use {
                it.moveToFirst() && !it.isNull(0) && !it.moveToNext()
            } == true
        }.getOrDefault(false)
        return runCatching {
            app.contentResolver.query(row, arrayOf(MediaStore.MediaColumns.IS_PENDING), null, null, null)?.use {
                val col = it.getColumnIndex(MediaStore.MediaColumns.IS_PENDING)
                col >= 0 && it.moveToFirst() && !it.isNull(col) && it.getInt(col) == 0
            } == true
        }.getOrDefault(false)
    }

    private fun isActualPrint(row: Uri, length: Long, hash: String, isCurrent: () -> Boolean): Boolean =
        rowIsPublished(row) && isCurrent() && runCatching {
            app.contentResolver.openInputStream(row)?.use { cameraPayloadSha256(it, length, isCurrent) } == hash
        }.getOrDefault(false)

    /** Recover an unsealed V2 record only if its original and exact reserved
     * MediaStore row survived and the provider confirms the row is public.
     * An ordinary prepared intent (no publication) can never grant an edit. */
    private fun validatedReceipt(entry: File, length: Long, hash: String, isCurrent: () -> Boolean): Receipt? {
        val seal = File(entry, SEAL)
        val record = if (seal.isFile) readReceipt(seal, entry, length, hash) else {
            val ready = readReceipt(File(entry, READY), entry, length, hash)
            val reserved = AtomicJsonStore.parseObject(AtomicJsonStore.readUtf8(File(entry, RESERVED), MAX_BYTES))
            if (ready.version != 2 || reserved.getString("printDigest") != hash ||
                reserved.getLong("printBytes") != length || reserved.getString("binding") != entry.name ||
                !isActualPrint(Uri.parse(reserved.getString("row")), length, hash, isCurrent)) return null
            ready
        }
        if (!originalStillMatches(record, isCurrent)) return null
        if (!seal.isFile) {
            // Evidence-based, idempotent recovery. No MediaStore mutation.
            runCatching { AtomicJsonStore.writeUtf8(seal, record.json.toString(), MAX_BYTES) }
                .onFailure { Diag.w("camera receipt recovery not sealed: ${it.javaClass.simpleName}") }
        }
        return record
    }

    fun lookup(print: Uri, isCurrent: () -> Boolean): CameraPrintMatch? = lookupSelection(print, print, isCurrent)

    fun lookupSelection(print: Uri, incoming: Uri, isCurrent: () -> Boolean): CameraPrintMatch? {
        if (!isCurrent() || SpCameraStorage.isCapture(app, print) || !root.isDirectory) return null
        val marker = hintFile(incoming)?.takeIf { it.isFile }
        fun unverified() = if (marker != null && isCurrent()) CameraPrintMatch(null) else null
        val hint = marker?.let { runCatching { readHint(it) }.getOrNull() ?: return unverified() }
        val length = runCatching {
            app.contentResolver.query(print, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
                val size = it.getColumnIndex(OpenableColumns.SIZE)
                if (size < 0 || !it.moveToFirst() || it.isNull(size)) null else it.getLong(size)
            }
        }.getOrNull()?.takeIf { it > 0 } ?: hint?.printBytes ?: return unverified()
        if (hint?.printBytes != null && hint.printBytes != length) return unverified()
        val sameSize = File(root, length.toString())
        if (!isCurrent()) return null
        if (!sameSize.isDirectory) return unverified()
        val hash = runCatching {
            app.contentResolver.openInputStream(print)?.use { cameraPayloadSha256(it, length, isCurrent) }
        }.getOrNull() ?: return unverified()
        if (!isCurrent()) return null
        if (hint != null && hint.printDigest != hash) return unverified()
        val matches = File(sameSize, hash)
        if (!matches.isDirectory) return unverified()
        val result = runCatching {
            val entry = if (hint?.binding != null) {
                File(matches, hint.binding).takeIf(File::isDirectory) ?: return@runCatching null
            } else matches.listFiles()?.filter(File::isDirectory)?.singleOrNull() ?: return@runCatching null
            val record = validatedReceipt(entry, length, hash, isCurrent) ?: return@runCatching null
            if (hint?.binding == null && matches.listFiles()?.filter(File::isDirectory)?.singleOrNull() != entry)
                return@runCatching null
            CameraPrintMatch(record.original,if(record.version==2)CameraPrintVersion(length,hash,entry.name)else null,reportFor(record))
        }.getOrNull()
        return if (isCurrent()) result ?: CameraPrintMatch(null) else null
    }

    /** Only the explicit edit-Original action invokes this. Never overwrite
     * a current, deliberately cleared, corrupt, or future recipe. A missing
     * version snapshot does not make an intact negative uneditable. */
    fun restoreMissingVersion(match: CameraPrintMatch) {
        val uri = match.original ?: return
        val version = match.version ?: return
        runCatching {
            val entry = entry(version.printBytes, version.printDigest, version.binding)
            val receipt = readReceipt(File(entry, SEAL).takeIf(File::isFile) ?: File(entry, READY),
                entry, version.printBytes, version.printDigest)
            check(receipt.original == uri)
            val recipe = AtomicJsonStore.readUtf8(File(entry, VERSION_RECIPE), AtomicJsonStore.MAX_RECIPE_BYTES)
            check(digest(recipe) == receipt.recipeDigest)
            Recipes.withOperationGate(receipt.sourceKey) {
                if (!Recipes.exists(app, receipt.sourceKey) && !Recipes.wasCleared(app, receipt.sourceKey)) {
                    Recipes.saveJson(app, receipt.sourceKey, recipe, uri.lastPathSegment.orEmpty(), receipt.manualRotationDeg)
                }
            }
        }.onFailure { Diag.w("camera version restore unavailable: ${it.javaClass.simpleName}") }
    }

    private fun sourceIndex(original: Uri): File =
        File(root, "camera-original-" + checkNotNull(Recipes.keyFor(original)) + ".json")

    private fun rememberCameraRow(pending: Pending, row: Uri) {
        val file = sourceIndex(pending.original)
        AtomicJsonStore.withPathLock(file) {
            val existing = runCatching {
                if (file.isFile) AtomicJsonStore.parseObject(AtomicJsonStore.readUtf8(file, MAX_BYTES)).getJSONArray("rows")
                else JSONArray()
            }.getOrDefault(JSONArray())
            val next = JSONArray().put(JSONObject().put("row", row.toString())
                .put("printBytes", pending.printBytes).put("printDigest", pending.printDigest))
            // A failed new reservation must not erase the previous valid print.
            for (i in 0 until minOf(existing.length(), 3)) {
                val item = existing.optJSONObject(i) ?: continue
                if (item.optString("row") != row.toString()) next.put(item)
            }
            AtomicJsonStore.writeUtf8(file, JSONObject().put("rows", next).toString(), MAX_BYTES)
        }
    }


    private fun deskIndex(original:Uri)=File(root,"print-desk-"+checkNotNull(Recipes.keyFor(original))+".json")

    private fun isDeskRow(row:Uri):Boolean {
        val path=row.pathSegments
        return isMediaRow(row)&&row.query==null&&row.fragment==null&&row.toString().length<=512&&
            path.size==4&&path[1]=="images"&&path[2]=="media"&&
            (path[3].toLongOrNull()?:0L)>0L
    }

    private fun readDeskCandidates(file:File,limit:Int,isCurrent:()->Boolean):List<DeskPrintCandidate> =
        runCatching{
            if(!file.isFile||!isCurrent())return@runCatching emptyList()
            val data=AtomicJsonStore.parseObject(AtomicJsonStore.readUtf8(file,DESK_INDEX_BYTES)).getJSONArray("rows")
            buildList{
                for(i in 0 until minOf(data.length(),limit)){
                    if(!isCurrent())break
                    val item=data.optJSONObject(i)?:continue
                    val row=Uri.parse(item.optString("row"))
                    val bytes=item.optLong("printBytes",0L)
                    val hash=item.optString("printDigest")
                    val binding=item.optString("binding").takeIf(SHA::matches)
                    val stamp=item.optLong("recordedAt",0L).takeIf{it>0L}
                    if(isDeskRow(row)&&bytes>0L&&SHA.matches(hash))
                        add(DeskPrintCandidate(row,CameraPrintIdentity(bytes,hash),binding,stamp,rowIsPublished(row)))
                }
            }
        }.getOrDefault(emptyList())

    private fun rememberDeskRow(pending:Pending,row:Uri,recordedAt:Long)=runCatching{
        if(!isDeskRow(row))return@runCatching
        val file=deskIndex(pending.original)
        AtomicJsonStore.withPathLock(file){
            val old=runCatching{
                AtomicJsonStore.parseObject(AtomicJsonStore.readUtf8(file,DESK_INDEX_BYTES)).getJSONArray("rows")
            }.getOrDefault(JSONArray())
            // reserve() has usually recorded this exact identity already.
            // notePublication() then incurs no second index fsync.
            val first=old.optJSONObject(0)
            if(first!=null&&first.optString("row")==row.toString()&&first.optString("printDigest")==pending.printDigest&&
                first.optLong("printBytes")==pending.printBytes&&first.optString("binding")==pending.directory.name)
                return@withPathLock
            val next=JSONArray().put(JSONObject().put("row",row.toString())
                .put("printBytes",pending.printBytes).put("printDigest",pending.printDigest)
                .put("binding",pending.directory.name).put("recordedAt",recordedAt))
            for(i in 0 until minOf(old.length(),DESK_LIMIT)){
                val item=old.optJSONObject(i)?:continue
                if(item.optString("row")==row.toString())continue
                if(next.length()>=DESK_LIMIT)break
                next.put(item)
            }
            AtomicJsonStore.writeUtf8(file,JSONObject().put("rows",next).toString(),DESK_INDEX_BYTES)
        }
    }.onFailure{Diag.w("camera print desk index unavailable: ${it.javaClass.simpleName}")}

    /** A bounded per-original candidate ledger, not an album scan and not a
     * version claim. Pre-upgrade camera rows are the only historical fallback. */
    fun printDeskCandidates(original:Uri,isCurrent:()->Boolean={true}):List<DeskPrintCandidate>{
        if(!isCurrent()||!SpCameraStorage.isRetainedReference(app,original))return emptyList()
        val current=readDeskCandidates(deskIndex(original),DESK_LIMIT,isCurrent)
        val legacy=if(current.size<DESK_LIMIT)readDeskCandidates(sourceIndex(original),4,isCurrent)else emptyList()
        return (current+legacy).distinctBy{it.row}.take(DESK_LIMIT).takeIf{isCurrent()}.orEmpty()
    }

    /** Where an already indexed row is unavailable, distinguish an actual
     * replaced/truncated payload from access/deletion/pending. No write, no
     * guessing by a filename and never an embedded camera preview. */
    private fun deskRowFailure(candidate:DeskPrintCandidate,isCurrent:()->Boolean):DeskPrintStatus{
        if(!rowIsPublished(candidate.row)||!isCurrent())return DeskPrintStatus.UNAVAILABLE
        return try{
            val stream=app.contentResolver.openInputStream(candidate.row)?:return DeskPrintStatus.UNAVAILABLE
            val actual=stream.use{cameraPayloadSha256(it,candidate.identity.bytes,isCurrent)}
            if(!isCurrent())DeskPrintStatus.UNAVAILABLE
            else if(actual!=candidate.identity.digest)DeskPrintStatus.CHANGED
            else DeskPrintStatus.UNVERIFIED
        }catch(cancelled:kotlinx.coroutines.CancellationException){throw cancelled}
         catch(_:Exception){DeskPrintStatus.UNAVAILABLE}
    }

    /** Verified association and immutable saved recipe facts from the actual
     * publication, never the open editor's current recipe or another row. */
    fun verifyDeskPrint(original:Uri,candidate:DeskPrintCandidate,isCurrent:()->Boolean):DeskPrintProof{
        fun answer(status:DeskPrintStatus)=DeskPrintProof(status)
        if(!isCurrent()||!SpCameraStorage.isRetainedOriginal(app,original))return answer(DeskPrintStatus.SOURCE_MISSING)
        if(!isDeskRow(candidate.row)||!rowIsPublished(candidate.row))return answer(DeskPrintStatus.UNAVAILABLE)
        val hint=hintFile(candidate.row)?.takeIf(File::isFile)?.let{runCatching{readHint(it)}.getOrNull()}
            ?:return answer(DeskPrintStatus.UNVERIFIED)
        if(hint.printDigest!=candidate.identity.digest||
            hint.printBytes?.let{it!=candidate.identity.bytes}==true||
            candidate.binding?.let{it!=hint.binding}==true)return answer(DeskPrintStatus.CHANGED)
        val match=lookupSelection(candidate.row,candidate.row,isCurrent)
        if(match==null||match.original!=original||!isCurrent()){
            if(!SpCameraStorage.isRetainedOriginal(app,original))return answer(DeskPrintStatus.SOURCE_MISSING)
            return answer(deskRowFailure(candidate,isCurrent))
        }
        val version=match.version
        if(version!=null){
            if(version.printDigest!=candidate.identity.digest||version.printBytes!=candidate.identity.bytes||
                candidate.binding?.let{it!=version.binding}==true)return answer(DeskPrintStatus.CHANGED)
        }else if(candidate.binding!=null||!isActualPrint(candidate.row,candidate.identity.bytes,candidate.identity.digest,isCurrent)){
            return answer(deskRowFailure(candidate,isCurrent))
        }
        if(!rowIsPublished(candidate.row)||!isCurrent())return answer(DeskPrintStatus.UNAVAILABLE)
        val metadata=version?.let{v->runCatching{
            val dir=entry(v.printBytes,v.printDigest,v.binding)
            val file=File(dir,SEAL).takeIf(File::isFile)?:File(dir,READY)
            val record=readReceipt(file,dir,v.printBytes,v.printDigest)
            check(record.original==original)
            val json=AtomicJsonStore.readUtf8(File(dir,VERSION_RECIPE),AtomicJsonStore.MAX_RECIPE_BYTES)
            check(digest(json)==record.recipeDigest)
            VersionReceipt.parse(json)
        }.getOrNull()}
        return DeskPrintProof(DeskPrintStatus.VERIFIED,metadata)
    }

    /** A selected file may disappear between association proof and bitmap
     * decoding. Re-observe the exact payload when that preview failed. */
    fun deskPreviewFailure(candidate:DeskPrintCandidate,isCurrent:()->Boolean):DeskPrintStatus =
        deskRowFailure(candidate,isCurrent).let{
            if(it==DeskPrintStatus.UNVERIFIED)DeskPrintStatus.PREVIEW_UNAVAILABLE else it
        }

    /** Global, bounded camera-only contact index. An interrupted or failed new
     * capture must not force the normal gallery button into the raw editor,
     * nor erase the last genuinely published camera print. This small viewer
     * convenience index is not an association or publication authority. */
    private fun rememberLatestCameraRow(pending: Pending, row: Uri) = runCatching {
        val file=File(root,"camera-recent-prints.json")
        AtomicJsonStore.withPathLock(file) {
            val old=runCatching { AtomicJsonStore.parseObject(AtomicJsonStore.readUtf8(file,MAX_BYTES)).getJSONArray("rows") }
                .getOrDefault(JSONArray())
            val rows=JSONArray().put(JSONObject().put("row",row.toString()).put("original",pending.original.toString())
                .put("printBytes",pending.printBytes).put("printDigest",pending.printDigest))
            for(i in 0 until minOf(old.length(),7)) {
                val entry=old.optJSONObject(i) ?: continue
                if(entry.optString("row")!=row.toString()) rows.put(entry)
            }
            AtomicJsonStore.writeUtf8(file,JSONObject().put("rows",rows).toString(),MAX_BYTES)
        }
    }.onFailure { Diag.w("camera latest print index unavailable: ${it.javaClass.simpleName}") }

    fun latestCameraPrint(isCurrent: () -> Boolean = { true }): CameraSavedPrint? = runCatching {
        val rows=AtomicJsonStore.parseObject(AtomicJsonStore.readUtf8(File(root,"camera-recent-prints.json"),MAX_BYTES))
            .getJSONArray("rows")
        for (i in 0 until minOf(rows.length(),8)) {
            if(!isCurrent()) return@runCatching null
            val item=rows.getJSONObject(i)
            val row=Uri.parse(item.getString("row")); val bytes=item.getLong("printBytes"); val hash=item.getString("printDigest")
            if(bytes>0L && SHA.matches(hash) && isActualPrint(row,bytes,hash,isCurrent)) {
                val original=Uri.parse(item.getString("original")).takeIf { SpCameraStorage.isRetainedReference(app,it) }
                return@runCatching CameraSavedPrint(row,original?.takeIf { SpCameraStorage.isRetainedOriginal(app,it) },
                    original?.lastPathSegment.orEmpty())
            }
        }
        null
    }.getOrNull()

    fun verifyPublicPrint(row: Uri, identity: CameraPrintIdentity, isCurrent: () -> Boolean): Boolean =
        isActualPrint(row, identity.bytes, identity.digest, isCurrent)

    /** Restart-safe, bounded reverse lookup for the camera's own thumbnail.
     * The row is checked, never substituted with an editable negative URI. */
    fun latestPublishedForOriginal(original: Uri, isCurrent: () -> Boolean = { true }): Uri? = runCatching {
        if (!SpCameraStorage.isRetainedOriginal(app, original)) return@runCatching null
        val file = sourceIndex(original)
        val rows = AtomicJsonStore.parseObject(AtomicJsonStore.readUtf8(file, MAX_BYTES)).getJSONArray("rows")
        for (i in 0 until minOf(rows.length(), 4)) {
            if (!isCurrent()) return@runCatching null
            val item = rows.getJSONObject(i)
            val row = Uri.parse(item.getString("row"))
            val size = item.getLong("printBytes")
            val hash = item.getString("printDigest")
            if (size > 0 && SHA.matches(hash) && isActualPrint(row, size, hash, isCurrent)) return@runCatching row
        }
        null
    }.getOrNull()

    /** Read only for the current original's explicit info action. Do not
     * hash another image, scan the gallery, or treat the index as proof. A
     * row must be public AND its receipt hashes must genuinely match. */
    fun latestCaptureReportForOriginal(original:Uri,isCurrent:()->Boolean={true}):CameraCaptureReport?=runCatching{
        if(!isCurrent()||!SpCameraStorage.isRetainedOriginal(app,original))return@runCatching null
        val rows=AtomicJsonStore.parseObject(AtomicJsonStore.readUtf8(sourceIndex(original),MAX_BYTES)).getJSONArray("rows")
        for(i in 0 until minOf(rows.length(),4)){
            if(!isCurrent())return@runCatching null
            val indexed=rows.getJSONObject(i)
            val row=Uri.parse(indexed.getString("row"))
            if(!rowIsPublished(row))continue
            // Cheap non-authoritative absence check: historical receipts
            // lacking this extension do not need big image hashes just to
            // establish that no report exists. Never trust this as proof.
            val hint=hintFile(row)?.takeIf(File::isFile)?.let{runCatching{readHint(it)}.getOrNull()}?:continue
            val length=hint.printBytes?:continue
            val binding=hint.binding?:continue
            if(length!=indexed.optLong("printBytes")||hint.printDigest!=indexed.optString("printDigest"))continue
            val candidate=entry(length,hint.printDigest,binding)
            val file=File(candidate,SEAL).takeIf(File::isFile)?:File(candidate,READY)
            if(runCatching{readReceipt(file,candidate,length,hint.printDigest)}.getOrNull()?.let(::reportFor)==null)continue
            val match=lookup(row,isCurrent)?:continue
            if(match.original==original&&match.captureReport!=null&&isCurrent())return@runCatching match.captureReport
        }
        null
    }.getOrNull()

    private fun entry(bytes: Long, hash: String, binding: String): File {
        require(bytes > 0 && SHA.matches(hash) && SHA.matches(binding))
        return File(File(File(root, bytes.toString()), hash), binding)
    }
    private fun binding(key: String, recipe: String, rotation: Int): String =
        digest(if (rotation == 0) "$key:$recipe" else "$key:$recipe:rotation=$rotation")
    private fun digest(value: String): String =
        ExportCache.hex(MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)))

    private companion object {
        const val MAX_BYTES = 4096
        const val DESK_INDEX_BYTES=16*1024
        const val DESK_LIMIT=12
        const val READY = "ready.json"
        const val RESERVED = "reserved.json"
        const val SEAL = "receipt.json"
        const val VERSION_RECIPE = "recipe.json"
        val SHA = Regex("[0-9a-f]{64}")
    }
}

internal fun cameraPayloadSha256(input: InputStream, bytes: Long, isCurrent: () -> Boolean): String? =
    cameraPayloadSha256(input,bytes,isCurrent,null)

internal fun cameraPayloadSha256(input:InputStream,bytes:Long,isCurrent:()->Boolean,
    onBytes:((Long,Long)->Unit)?):String? {
    if (bytes <= 0L) return null
    val hash = MessageDigest.getInstance("SHA-256")
    val block = ByteArray(64 * 1024)
    var left = bytes
    while (left > 0 && isCurrent()) {
        val count = input.read(block, 0, minOf(left, block.size.toLong()).toInt())
        if (count <= 0) return null
        hash.update(block, 0, count)
        left -= count
        onBytes?.invoke(bytes-left,bytes)
    }
    if (left != 0L || !isCurrent() || input.read() != -1) return null
    return ExportCache.hex(hash.digest())
}

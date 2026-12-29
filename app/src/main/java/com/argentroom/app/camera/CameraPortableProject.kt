// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.content.Context
import android.net.Uri
import android.system.Os
import com.argentroom.app.AtomicJsonStore
import com.argentroom.app.JsonStructureLimits
import com.argentroom.app.export.EXPORT_BRAND
import com.argentroom.app.export.ExportCache
import com.argentroom.app.look.Presets
import com.argentroom.app.look.Recipes
import com.argentroom.app.source.ShotExif
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.security.DigestInputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import org.json.JSONObject

/**
 * One original and one current non-destructive edit, independent of a local URI.
 * ARGPROJ + format byte, BE32 UTF-8 manifest length, manifest, original bytes,
 * SHA-256 of all preceding bytes. No compression, filenames as paths, nested
 * archives, or whole-RAW byte arrays. A complete footer and EOF are mandatory.
 * See docs/CAMERA_PROJECT_FORMAT.md. This is not an authenticated signature,
 * full-library backup, MediaStore receipt, or a copy of the rendered print.
 */
internal object CameraProjectCodec {
    enum class RecipeState { EDITED, RESET, ORIGINAL_ONLY }
    data class Edit(val state: RecipeState, val paramsJson: String? = null, val rotation: Int = 0)
    data class Manifest(val name: String, val bytes: Long, val sourceSha: String, val edit: Edit,
        val shotTags: Map<String,String>)
    data class Verified(val manifest: Manifest, val containerSha: String)

    private val magic = byteArrayOf(65,82,71,80,82,79,74,1)
    const val HEADER_LIMIT = AtomicJsonStore.MAX_RECIPE_BYTES + 32*1024
    private const val CHUNK = 64*1024
    const val SOURCE_LIMIT = 512L*1024*1024
    private val sha = Regex("[0-9a-f]{64}")
    private val rotations = setOf(0,90,180,270)
    private const val SCHEMA = "org.argentroom.camera-project"

    fun encode(m: Manifest): ByteArray {
        validate(m)
        val tags=JSONObject().apply { m.shotTags.toSortedMap().forEach { (k,v) -> put(k,v) } }
        val doc=JSONObject().put("schema",SCHEMA).put("version",1).put("source",m.name)
            .put("sourceBytes",m.bytes).put("sourceSha256",m.sourceSha)
            .put("recipeState",m.edit.state.name).put("rotation",m.edit.rotation)
            .put("shotTags",tags)
        m.edit.paramsJson?.let { doc.put("recipe",Presets.parseImportJson(it)) }
        AtomicJsonStore.validate(doc)
        return doc.toString().toByteArray(Charsets.UTF_8).also { require(it.size in 1..HEADER_LIMIT) }
    }

    private fun exactLong(doc: JSONObject,key: String): Long {
        // AtomicJsonStore returns exact integer tokens as BigInteger; do not
        // accept a string, fractional number, or silent JSONObject truncation.
        val n=doc.get(key) as? BigInteger ?: throw IOException("invalid project integer")
        return n.longValueExact()
    }

    fun decode(text:String):Manifest {
        val doc=AtomicJsonStore.parseObject(text,JsonStructureLimits(maxInputChars=HEADER_LIMIT))
        require(doc.get("schema")==SCHEMA && exactLong(doc,"version")==1L)
        val string={ key:String -> doc.get(key) as? String ?: throw IOException("invalid project string") }
        val rotation=exactLong(doc,"rotation").also { require(it in 0..270L) }.toInt()
        val state=RecipeState.valueOf(string("recipeState"))
        val recipe=if(doc.has("recipe")) Presets.parseImportJson(doc.getJSONObject("recipe").toString()).toString() else null
        val tags=doc.getJSONObject("shotTags")
        val shot=tags.keys().asSequence().associateWith { tags.get(it) as? String ?: throw IOException("invalid shot tag") }
        return Manifest(string("source"),exactLong(doc,"sourceBytes"),string("sourceSha256"),
            Edit(state,recipe,rotation),shot).also(::validate)
    }

    private fun validate(m:Manifest) {
        require(SpCameraCaptureFiles.shutterDate(m.name,EXPORT_BRAND)!=null && m.name.length<=128)
        require(m.bytes in 1..SOURCE_LIMIT && sha.matches(m.sourceSha))
        require(m.edit.rotation in rotations)
        if(m.edit.state==RecipeState.EDITED) {
            val recipe=checkNotNull(m.edit.paramsJson)
            require(recipe.toByteArray(Charsets.UTF_8).size<=AtomicJsonStore.MAX_RECIPE_BYTES)
            Presets.parseImportJson(recipe)
        } else require(m.edit.paramsJson==null && m.edit.rotation==0)
        require(m.shotTags==ShotExif.validated(m.shotTags))
        // Supplemental public exposure values belong only to a same-shutter RAW.
        require(m.name.endsWith(".dng") || m.shotTags.isEmpty())
    }

    private fun exactSource(input:InputStream, output:OutputStream, count:Long, isCurrent:()->Boolean,
        onBytes:((Long,Long)->Unit)?):String {
        val digest=MessageDigest.getInstance("SHA-256")
        val buffer=ByteArray(CHUNK)
        var left=count
        while(left>0) {
            check(isCurrent()) { "project transfer cancelled" }
            val n=input.read(buffer,0,minOf(left,buffer.size.toLong()).toInt())
            if(n<=0) throw IOException("project source ended early")
            output.write(buffer,0,n); digest.update(buffer,0,n); left-=n
            onBytes?.invoke(count-left,count)
        }
        check(isCurrent()) { "project transfer cancelled" }
        return ExportCache.hex(digest.digest())
    }

    /** Caller owns all streams; read back the destination with [read] to
     * compare this exact body SHA and require a complete container. */
    fun write(output:OutputStream,m:Manifest,source:InputStream,isCurrent:()->Boolean):String=
        write(output,m,source,isCurrent,null)

    fun write(output:OutputStream, m:Manifest, source:InputStream, isCurrent:()->Boolean,
        onBytes:((Long,Long)->Unit)?):String {
        val manifest=encode(m)
        val digest=MessageDigest.getInstance("SHA-256")
        val tracked=DigestOutputStream(output,digest)
        val data=DataOutputStream(tracked)
        data.write(magic); data.writeInt(manifest.size); data.write(manifest)
        val actual=exactSource(source,data,m.bytes,isCurrent,onBytes)
        check(actual==m.sourceSha && source.read()==-1 && isCurrent()) { "original changed during project export" }
        val footer=digest.digest()
        tracked.on(false)
        data.write(footer); data.flush()
        return ExportCache.hex(footer)
    }

    /** Accept only the documented envelope, strict recipe schema and bounded
     * source length. Output is an isolated staging stream, NOT a visible source.
     * A failed footer or source digest invalidates the entire transaction. */
    fun read(input:InputStream,output:(Manifest)->OutputStream,isCurrent:()->Boolean):Verified=
        read(input,output,isCurrent,null)

    fun read(input:InputStream, output:(Manifest)->OutputStream, isCurrent:()->Boolean,
        onBytes:((Long,Long)->Unit)?):Verified {
        check(isCurrent())
        val digest=MessageDigest.getInstance("SHA-256")
        val tracked=DigestInputStream(input,digest)
        val data=DataInputStream(tracked)
        val marker=ByteArray(magic.size).also(data::readFully)
        require(marker.contentEquals(magic)) { "unsupported camera project" }
        val headerSize=data.readInt()
        require(headerSize in 1..HEADER_LIMIT)
        val header=ByteArray(headerSize).also(data::readFully)
        val text=Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(header)).toString()
        val m=decode(text)
        val actual=output(m).use { dst -> exactSource(data,dst,m.bytes,isCurrent,onBytes).also { dst.flush() } }
        check(actual==m.sourceSha) { "project original digest mismatch" }
        val expected=digest.digest()
        tracked.on(false)
        val footer=ByteArray(expected.size).also(data::readFully)
        check(MessageDigest.isEqual(footer,expected) && data.read()==-1 && isCurrent()) { "project checksum or end mismatch" }
        return Verified(m,ExportCache.hex(footer))
    }

    fun discardOutput():OutputStream=object:OutputStream(){
        override fun write(b:Int)=Unit
        override fun write(b:ByteArray,off:Int,len:Int)=Unit
    }
}

internal enum class CameraProjectIoStage{PREPARE,HASH_ORIGINAL,WRITE_CONTAINER,FINALIZE_NAME,VERIFY_CONTAINER}
internal data class CameraProjectIoProgress(val stage:CameraProjectIoStage,val bytes:Long=0L,val total:Long=0L)
internal data class CameraVerifiedProjectExport(val destination:Uri,val verified:CameraProjectCodec.Verified)
internal enum class CameraProjectRestoreStage{READ_CONTAINER,CHECK_PRIVATE_ORIGINAL,PUBLISH}
internal data class CameraProjectRestoreProgress(val stage:CameraProjectRestoreStage,val bytes:Long=0L,val total:Long=0L)
internal data class CameraRestoredProject(val source:Uri,val verified:CameraProjectCodec.Verified,
    val alreadyRestored:Boolean,val workingEditReady:Boolean)
internal class CameraProjectRestoreStorageException(message:String,cause:Throwable?=null):IOException(message,cause)
internal fun <T> cameraProjectLocalWrite(block:()->T):T=try{block()}
catch(cancelled:kotlinx.coroutines.CancellationException){throw cancelled}
catch(problem:Exception){throw CameraProjectRestoreStorageException("could not restore to private storage",problem)}

internal object CameraPortableProject {
    private val importLock=Any()
    private val random=SecureRandom()
    private val stagingName=Regex("project-[0-9]+\\.part")
    private const val STAGING="portable-import"
    private fun receipt(app:Context,uri:Uri)=File(File(SpCameraStorage.directory(app),"portable-recipes"),
        checkNotNull(uri.lastPathSegment)+".json")

    /** Restore from the durable, source-bound package only when the app-private
     * working recipe has never been edited or reset. Called when reopening a
     * retained original, including after a kill just after publication. */
    fun restoreMissing(app:Context,original:Uri):Boolean {
        if(!SpCameraStorage.isRetainedOriginal(app,original)) return false
        val key=checkNotNull(Recipes.keyFor(original))
        val marker=receipt(app,original)
        if(!marker.isFile) return false
        if(Recipes.exists(app,key)||Recipes.wasCleared(app,key)) return true
        return runCatching {
            val m=CameraProjectCodec.decode(AtomicJsonStore.readUtf8(marker,CameraProjectCodec.HEADER_LIMIT))
            val file=File(SpCameraStorage.directory(app),checkNotNull(original.lastPathSegment))
            check(file.length()==m.bytes && file.extension==m.name.substringAfterLast('.'))
            if(m.edit.state==CameraProjectCodec.RecipeState.ORIGINAL_ONLY) return@runCatching true
            val io=cameraOriginalIo()
            val original=checkNotNull(io.state(file))
            check(original.regular&&file.inputStream().use { cameraPayloadSha256(it,m.bytes) { true } }==m.sourceSha)
            check(io.state(file)==original)
            // A rename that survived an interrupted final directory sync is
            // still an exact private original, but restore the durability
            // of both parent entries before the saved edit becomes ready.
            io.syncFile(file)
            io.syncDirectory(checkNotNull(file.parentFile))
            val staging=File(checkNotNull(file.parentFile),STAGING)
            if(staging.isDirectory)io.syncDirectory(staging)
            io.syncDirectory(checkNotNull(marker.parentFile))
            check(io.state(file)==original)
            installWorkingEdit(app,key,m)
        }.getOrDefault(false)
    }

    private fun installWorkingEdit(app:Context,key:String,m:CameraProjectCodec.Manifest):Boolean =
        Recipes.withOperationGate(key) {
            // Hash/provider work is outside the recipe gate the UI uses.
            if(Recipes.exists(app,key)||Recipes.wasCleared(app,key)) return@withOperationGate true
            when(m.edit.state) {
                CameraProjectCodec.RecipeState.EDITED -> Recipes.saveJson(app,key,
                    checkNotNull(m.edit.paramsJson),m.name,m.edit.rotation)
                CameraProjectCodec.RecipeState.RESET -> {
                    Recipes.delete(app,key); Recipes.wasCleared(app,key)
                }
                CameraProjectCodec.RecipeState.ORIGINAL_ONLY -> true
            }
        }

    /** Snapshot only the current saved edit. Never invent a recipe for a missing
     * or failed capture; the user can open/edit that original before backup.
     * A corrupt/future recipe is refused, not silently downgraded. */
    private fun snapshot(app:Context, original:Uri):CameraProjectCodec.Edit {
        val key=checkNotNull(Recipes.keyFor(original))
        return Recipes.withOperationGate(key) {
            val doc=Recipes.peek(app,key)
            when {
                doc!=null -> CameraProjectCodec.Edit(CameraProjectCodec.RecipeState.EDITED,
                    doc.params.toString(),doc.manualRotationDeg)
                Recipes.exists(app,key) -> throw IOException("saved edit cannot be read")
                Recipes.wasCleared(app,key) -> CameraProjectCodec.Edit(CameraProjectCodec.RecipeState.RESET)
                else -> CameraProjectCodec.Edit(CameraProjectCodec.RecipeState.ORIGINAL_ONLY)
            }
        }
    }

    fun export(context:Context,original:Uri,destination:Uri,isCurrent:()->Boolean={true}):CameraProjectCodec.RecipeState =
        exportVerified(context,original,destination,isCurrent).verified.manifest.edit.state

    /** A newly created SAF .part file can be renamed after the complete
     * source/body/footer were written and closed. Always verify the actual
     * returned final URI exactly once before reporting success. Ordinary
     * single export uses the original created destination unchanged. */
    fun exportVerified(context:Context,original:Uri,destination:Uri,isCurrent:()->Boolean={true},
        finalizeDestination:((Uri)->Uri)?=null,
        progress:((CameraProjectIoProgress)->Unit)?=null):CameraVerifiedProjectExport {
        val app=context.applicationContext
        progress?.invoke(CameraProjectIoProgress(CameraProjectIoStage.PREPARE))
        require(isCurrent()&&destination.scheme=="content" && destination!=original && !SpCameraStorage.isCapture(app,destination))
        require(SpCameraStorage.isRetainedOriginal(app,original))
        val file=File(SpCameraStorage.directory(app),checkNotNull(original.lastPathSegment))
        // A restored project can have a committed snapshot but no working
        // recipe yet (e.g. killed exactly after the publication link).
        if(receipt(app,original).isFile) check(restoreMissing(app,original))
        val edit=snapshot(app,original)
        val bytes=file.length().also { require(it in 1..CameraProjectCodec.SOURCE_LIMIT) }
        fun reporter(stage:CameraProjectIoStage):((Long,Long)->Unit)?=
            progress?.let{update->{done,total->update(CameraProjectIoProgress(stage,done,total))}}
        progress?.invoke(CameraProjectIoProgress(CameraProjectIoStage.HASH_ORIGINAL,0L,bytes))
        val sha=file.inputStream().use { checkNotNull(cameraPayloadSha256(it,bytes,isCurrent,reporter(CameraProjectIoStage.HASH_ORIGINAL))) }
        val tags=ShotExif.validated(SpCaptureShotExif.resolve(app,original,emptyMap()))
            .takeIf { file.extension=="dng" }.orEmpty()
        val m=CameraProjectCodec.Manifest(file.name,bytes,sha,edit,tags)
        val resolver=app.contentResolver
        progress?.invoke(CameraProjectIoProgress(CameraProjectIoStage.WRITE_CONTAINER,0L,bytes))
        val expected=checkNotNull(resolver.openOutputStream(destination,"rwt")).use { raw ->
            file.inputStream().use { source ->
                val out=BufferedOutputStream(raw,64*1024)
                CameraProjectCodec.write(out,m,source,isCurrent,reporter(CameraProjectIoStage.WRITE_CONTAINER)).also {
                    out.flush()
                    if(raw is FileOutputStream && runCatching {
                            android.system.OsConstants.S_ISREG(Os.fstat(raw.fd).st_mode)
                        }.getOrDefault(false)) raw.fd.sync()
                }
            }
        }
        check(isCurrent())
        val final=if(finalizeDestination!=null){
            progress?.invoke(CameraProjectIoProgress(CameraProjectIoStage.FINALIZE_NAME))
            finalizeDestination(destination)
        }else destination
        require(isCurrent()&&final.scheme=="content"&&final!=original&&!SpCameraStorage.isCapture(app,final))
        progress?.invoke(CameraProjectIoProgress(CameraProjectIoStage.VERIFY_CONTAINER,0L,bytes))
        val verified=checkNotNull(resolver.openInputStream(final)).use {
            CameraProjectCodec.read(BufferedInputStream(it,64*1024),{CameraProjectCodec.discardOutput()},isCurrent,
                reporter(CameraProjectIoStage.VERIFY_CONTAINER))
        }
        // Once the exact final payload and EOF have actually passed, a
        // later Cancel affects the next item, not this completed backup.
        check(verified.containerSha==expected && file.length()==bytes)
        return CameraVerifiedProjectExport(final,verified)
    }

    /**
     * Separate private, source-bound identity receipt. Written before the
     * source is published, not inside the transfer container or editable
     * recipe. Older imports keep their original receipt format.
     */
    private fun identityReceipt(app:Context,uri:Uri)=File(
        File(SpCameraStorage.directory(app),"portable-identities"),checkNotNull(uri.lastPathSegment)+".sha")
    private fun manifestIdentity(m:CameraProjectCodec.Manifest)=
        ExportCache.hex(MessageDigest.getInstance("SHA-256").digest(CameraProjectCodec.encode(m)))

    /**
     * A bounded per-batch index of actually retained imported originals.
     * Receipt metadata alone never decides a duplicate: the selected
     * incoming container must pass its complete two hashes and EOF and the
     * retained source must independently pass its actual hash. Different
     * original names, saved edits, reset state, rotation or shot metadata
     * therefore cannot be collapsed just because their RAW bytes match.
     */
    internal class RestoredIndex internal constructor(private val app:Context,
        private val entries:MutableMap<String,MutableList<Uri>>){
        fun candidates(m:CameraProjectCodec.Manifest):List<Uri> =
            entries[manifestIdentity(m)].orEmpty().toList()
        fun record(m:CameraProjectCodec.Manifest,source:Uri)=recordHint(manifestIdentity(m),source)
        fun recordHint(key:String,source:Uri){
            val group=entries.getOrPut(key){mutableListOf()}
            if(source !in group)group.add(source)
        }
        fun exact(verified:CameraProjectCodec.Verified,candidates:List<Uri>,
            current:()->Boolean,progress:((CameraProjectRestoreProgress)->Unit)?):Uri?{
            val m=verified.manifest
            val key=manifestIdentity(m)
            for(uri in candidates){
                check(current())
                val matched=runCatching{
                    check(SpCameraStorage.isRetainedOriginal(app,uri))
                    val marker=receipt(app,uri)
                    val saved=CameraProjectCodec.decode(AtomicJsonStore.readUtf8(marker,CameraProjectCodec.HEADER_LIMIT))
                    check(manifestIdentity(saved)==key)
                    val source=File(SpCameraStorage.directory(app),checkNotNull(uri.lastPathSegment))
                    check(source.length()==m.bytes&&cameraFileSignature(source,m.name.endsWith(".dng")))
                    val identity=identityReceipt(app,uri)
                    progress?.invoke(CameraProjectRestoreProgress(CameraProjectRestoreStage.CHECK_PRIVATE_ORIGINAL,0L,m.bytes))
                    val exactContainer=if(identity.isFile){
                        val fingerprint=AtomicJsonStore.readUtf8(identity,160)
                        if(fingerprint!=verified.containerSha+"\n"+key+"\n")return@runCatching false
                        source.inputStream().use{cameraPayloadSha256(it,m.bytes,current){done,total->
                            progress?.invoke(CameraProjectRestoreProgress(CameraProjectRestoreStage.CHECK_PRIVATE_ORIGINAL,done,total))
                        }}==m.sourceSha
                    }else{
                        // Legacy import: prove that its actual original and
                        // complete canonical container match the incoming
                        // exact hash, without creating another file.
                        source.inputStream().use{CameraProjectCodec.write(CameraProjectCodec.discardOutput(),saved,it,current){done,total->
                            progress?.invoke(CameraProjectRestoreProgress(CameraProjectRestoreStage.CHECK_PRIVATE_ORIGINAL,done,total))
                        }}==verified.containerSha
                    }
                    check(current())
                    exactContainer&&source.length()==m.bytes&&SpCameraStorage.isRetainedOriginal(app,uri)
                }.getOrDefault(false)
                check(current())
                if(matched)return uri
            }
            return null
        }
    }

    fun restoredIndex(context:Context,current:()->Boolean={true}):RestoredIndex=synchronized(importLock){
        val app=context.applicationContext
        val dir=File(SpCameraStorage.directory(app),"portable-recipes")
        val result=RestoredIndex(app,linkedMapOf())
        if(!dir.exists())return@synchronized result
        val files=checkNotNull(dir.listFiles()){"could not inspect previous project receipts"}
        // Reject rather than silently omit identities in unusually large
        // collections. Explicit single-file restore remains available.
        check(files.size<=32768){"too many project receipts to check safely"}
        for(f in files){
            check(current())
            if(!f.isFile||!f.name.endsWith(".json"))continue
            val name=f.name.removeSuffix(".json")
            if(SpCameraCaptureFiles.shutterDate(name,EXPORT_BRAND)==null)continue
            val source=File(SpCameraStorage.directory(app),name)
            // An absent original (even after an interrupted publication)
            // never counts as a previously restored project.
            val uri=runCatching{SpCameraStorage.uriFor(app,source)}.getOrNull()?:continue
            if(!SpCameraStorage.isRetainedOriginal(app,uri))continue
            // Modern imports need only their 130-byte identity hint at
            // index time, not the full (potentially large) recipe. It is
            // merely a candidate index; exact() still validates the real
            // full receipt and both source/selected container identities.
            val hint=runCatching{AtomicJsonStore.readUtf8(identityReceipt(app,uri),160)}
                .getOrNull()?.takeIf{it.length==130&&it[64]=='\n'&&it[129]=='\n'&&
                    it.indices.all{i->i==64||i==129||it[i] in '0'..'9'||it[i] in 'a'..'f'}}
            if(hint!=null){result.recordHint(hint.substring(65,129),uri);continue}
            val m=runCatching{CameraProjectCodec.decode(AtomicJsonStore.readUtf8(f,CameraProjectCodec.HEADER_LIMIT))}
                .getOrNull()?:continue
            if(source.length()==m.bytes&&source.extension==m.name.substringAfterLast('.'))result.record(m,uri)
        }
        result
    }

    /** Explicit individual import always creates a fresh identity, so users
     * may intentionally branch a project even if it is already imported. */
    fun restore(context:Context,project:Uri,isCurrent:()->Boolean={true},
        afterPublish:()->Unit={}):Uri=restoreVerified(context,project,isCurrent,
        afterPublish=afterPublish).source

    /** A batch can skip an already restored exact container without writing
     * another multi-megabyte temporary file. A different (but semantically
     * similar) container or changed/missing original gets a fresh copy.
     * Identity and recovery receipts are durable before publication under
     * the exact reserved private camera stem. */
    fun restoreVerified(context:Context,project:Uri,isCurrent:()->Boolean={true},
        previous:RestoredIndex?=null,progress:((CameraProjectRestoreProgress)->Unit)?=null,
        freeSpace:(File)->Long={it.usableSpace},
        nextSuffix:()->Long={random.nextLong() and Long.MAX_VALUE},
        publicationSync:((File)->Unit)?=null,afterPublish:()->Unit={}):CameraRestoredProject=synchronized(importLock) {
        val app=context.applicationContext
        require(project.scheme=="content" && !SpCameraStorage.isCapture(app,project))
        val directory=SpCameraStorage.directory(app)
        var staging:File?=null
        var temp:File?=null
        var preparedReceipt:File?=null
        var preparedIdentity:File?=null
        var preparedShot:File?=null
        var published=false
        var reservation:SpCameraCaptureFiles?=null
        val io=cameraOriginalIo()
        val promotion=CameraOriginalPromotion(if(publicationSync==null)io else object:CameraOriginalIo by io{
            override fun syncDirectory(path:File)=checkNotNull(publicationSync).invoke(path)
        })
        fun occupiedGeneration(file:File)=listOf(file,File(file.path+".new"),File(file.path+".bak"))
            .any{io.state(it)!=null}
        fun sink(m:CameraProjectCodec.Manifest):OutputStream=cameraProjectLocalWrite{
            val dir=staging?:File(directory,STAGING).apply{check(isDirectory||mkdirs()||isDirectory);staging=this
                // Only abandoned, known private staging files.
                val now=System.currentTimeMillis()
                listFiles().orEmpty().filter{stagingName.matches(it.name)&&it.isFile&&
                    now-it.lastModified()>24L*60*60*1000}.forEach{it.delete()}
            }
            check(dir.canonicalFile.parentFile==directory.canonicalFile&&dir.canonicalFile.name==STAGING)
            check(freeSpace(dir)>m.bytes+16L*1024*1024){"insufficient project restore space"}
            val file=File.createTempFile("project-",".part",dir).also{temp=it}
            object:FileOutputStream(file){
                override fun write(b:Int)=cameraProjectLocalWrite{super.write(b)}
                override fun write(b:ByteArray,off:Int,len:Int)=cameraProjectLocalWrite{super.write(b,off,len)}
                override fun close()=cameraProjectLocalWrite{try{flush();fd.sync()}finally{super.close()}}
            }
        }
        fun read(allowDuplicate:Boolean,lookups:(List<Uri>)->Unit)=
            checkNotNull(app.contentResolver.openInputStream(project)).use{input->
                CameraProjectCodec.read(BufferedInputStream(input,64*1024),{m->
                    progress?.invoke(CameraProjectRestoreProgress(CameraProjectRestoreStage.READ_CONTAINER,0L,m.bytes))
                    val candidates=if(allowDuplicate)previous?.candidates(m).orEmpty()else emptyList()
                    lookups(candidates)
                    if(candidates.isNotEmpty())CameraProjectCodec.discardOutput()else sink(m)
                },isCurrent){done,total->progress?.invoke(CameraProjectRestoreProgress(CameraProjectRestoreStage.READ_CONTAINER,done,total))}
            }
        try {
            var candidates=emptyList<Uri>()
            var verified=read(true){candidates=it}
            if(candidates.isNotEmpty()){
                val existing=previous?.exact(verified,candidates,isCurrent,progress)
                if(existing!=null){
                    val ready=restoreMissing(app,existing)
                    return@synchronized CameraRestoredProject(existing,verified,true,ready)
                }
                // A duplicate hint was not authoritative. Reopen and verify
                // exactly the same container before publishing another copy.
                // A mutable/cloud source changing in between is rejected.
                val first=verified.containerSha
                verified=read(false){}
                check(first==verified.containerSha){"project changed during duplicate check"}
            }
            val m=verified.manifest
            val file=checkNotNull(temp)
            check(file.length()==m.bytes&&isCurrent())
            progress?.invoke(CameraProjectRestoreProgress(CameraProjectRestoreStage.CHECK_PRIVATE_ORIGINAL,0L,m.bytes))
            check(file.inputStream().use{cameraPayloadSha256(it,m.bytes,isCurrent){done,total->
                progress?.invoke(CameraProjectRestoreProgress(CameraProjectRestoreStage.CHECK_PRIVATE_ORIGINAL,done,total))
            }}==m.sourceSha)
            check(cameraFileSignature(file,m.name.endsWith(".dng"))){"not a DNG/JPEG original"}
            val base=m.name.substringBeforeLast('.').split('_').take(4).joinToString("_")
            val extension=m.name.substringAfterLast('.')
            lateinit var target:File
            lateinit var uri:Uri
            lateinit var key:String
            var attempts=0
            while(true){
                check(isCurrent())
                check(++attempts<=512){"portable stem allocation exhausted"}
                val suffix=nextSuffix().also{check(it>=0L)}
                val stem="${base}_$suffix"
                val candidate=cameraProjectLocalWrite{SpCameraStorage.reservePortableStem(app,stem,promotion)}?:continue
                reservation=candidate
                target=candidate.original(extension=="dng")
                uri=SpCameraStorage.uriFor(app,target);key=checkNotNull(Recipes.keyFor(uri))
                val free=!occupiedGeneration(receipt(app,uri))&&!occupiedGeneration(identityReceipt(app,uri))&&
                    !occupiedGeneration(SpCaptureShotExif.portableFile(directory,target))&&
                    // A prior AtomicFile generation counts even when its
                    // canonical working-recipe/reset path is missing.
                    !occupiedGeneration(File(Recipes.directory(app),"$key.json"))&&
                    !occupiedGeneration(File(File(app.filesDir,"recipes_cleared"),key))&&
                    !Recipes.exists(app,key)&&!Recipes.wasCleared(app,key)
                if(free)break
                cameraProjectLocalWrite{candidate.releasePortableStem()}
                reservation=null
            }
            require(SpCameraStorage.isRetainedReference(app,uri))
            progress?.invoke(CameraProjectRestoreProgress(CameraProjectRestoreStage.PUBLISH))
            cameraProjectLocalWrite{
                val marker=receipt(app,uri)
                preparedReceipt=marker
                val encoded=CameraProjectCodec.encode(m).toString(Charsets.UTF_8)
                AtomicJsonStore.writeUtf8(marker,encoded,CameraProjectCodec.HEADER_LIMIT)
                check(AtomicJsonStore.readUtf8(marker,CameraProjectCodec.HEADER_LIMIT)==encoded)
                val id=identityReceipt(app,uri)
                preparedIdentity=id
                val identity=verified.containerSha+"\n"+manifestIdentity(m)+"\n"
                AtomicJsonStore.writeUtf8(id,identity,160)
                check(AtomicJsonStore.readUtf8(id,160)==identity)
                preparedShot=SpCaptureShotExif.portableFile(directory,target).takeIf{m.shotTags.isNotEmpty()}
                SpCaptureShotExif.restorePortable(directory,target,m.shotTags)
                // AtomicFile syncs contents; we also need the immutable
                // receipt names and newly created parents durable before the
                // original becomes visible to the normal private roll.
                val receipts=listOfNotNull(preparedReceipt,preparedIdentity,preparedShot)
                receipts.forEach{proof->check(io.state(proof)?.regular==true);io.syncFile(proof)}
                receipts.map{checkNotNull(it.parentFile)}.distinct().forEach(io::syncDirectory)
                io.syncDirectory(directory)
                io.syncDirectory(checkNotNull(directory.parentFile))
            }
            check(isCurrent())
            val staged=checkNotNull(io.state(file))
            check(staged.regular&&staged.size==m.bytes)
            try{
                cameraProjectLocalWrite{
                    checkNotNull(reservation).publishPortableOriginal(file,extension=="dng")
                }
                published=true
            }catch(failure:Throwable){
                // A rename can have won before directory fsync failed. Do
                // not delete the matching recovery receipts in that case.
                // An indeterminate stat is conservative: retain evidence.
                val observed=runCatching{io.state(target)}
                if(observed.isFailure||observed.getOrNull()==staged)published=true
                throw failure
            }
            // Recovery and exact import identity already committed. A late
            // cancel cannot change this completed entry into a failure.
            afterPublish()
            val ready=runCatching{installWorkingEdit(app,key,m)}.getOrDefault(false)
            previous?.record(m,uri)
            CameraRestoredProject(uri,verified,false,ready)
        }finally{
            try {
                temp?.delete()
                if(!published){
                    preparedReceipt?.let(AtomicJsonStore::delete)
                    preparedIdentity?.let(AtomicJsonStore::delete)
                    preparedShot?.let{android.util.AtomicFile(it).delete()}
                }
            }finally{
                // If an interrupted final rename survived, the reserved
                // marker is unnecessary once this process-owned import ended.
                reservation?.let{runCatching{it.releasePortableStem()}}
            }
        }
    }

    private fun cameraFileSignature(file:File,raw:Boolean):Boolean=file.inputStream().use {
        val a=it.read(); val b=it.read(); val c=it.read(); val d=it.read()
        if(raw) (a==73&&b==73&&c==42&&d==0)||(a==77&&b==77&&c==0&&d==42)
        else a==255&&b==216&&c==255
    }
}

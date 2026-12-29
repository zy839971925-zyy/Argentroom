// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.night

import android.content.Context
import android.net.Uri
import com.argentroom.app.camera.CameraRawFraming
import com.argentroom.app.camera.CapturePlanRoute
import com.argentroom.app.camera.SpCameraCaptureFiles
import com.argentroom.app.camera.SpCameraStorage
import com.argentroom.app.camera.cameraPayloadSha256
import com.argentroom.app.camera.maxraw.MaxRawStaging
import com.argentroom.app.camera.maxraw.RawSize
import com.argentroom.app.camera.maxraw.syncMaximumRawDirectory
import com.argentroom.app.export.EXPORT_BRAND
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID

/** Private evidence vault. A group never becomes a public develop queue by
 * filesystem discovery. Explicit selection creates a new, exact editable
 * camera original with the captured recipe; no finished print is substituted.
 */
internal class NightBurstVault(private val syncDirectory:(File)->Unit) {
    companion object{
        // Device production always uses the real Android directory descriptor.
        // Host tests inject POSIX FileChannel.force since ShadowLinux.open
        // cannot open directories; neither route silently ignores fsync.
        val production=NightBurstVault(::syncMaximumRawDirectory)
    }
    data class Group(val id:UUID,val capturedName:String,val journal:NightBurstJournal)

    private fun root(context:Context):File=File(SpCameraStorage.directory(context),"night-bursts")
    private fun requireRoot(context:Context):File{
        val dir=root(context);val parent=requireNotNull(dir.parentFile)
        if(!parent.isDirectory)check(parent.mkdirs())
        if(!dir.isDirectory){
            check(dir.mkdir()||dir.isDirectory)
            syncDirectory(parent)
        }
        check(dir.isDirectory&&!Files.isSymbolicLink(dir.toPath()))
        return dir
    }
    fun create(context:Context,plan:NightBurstPlan,capture:SpCameraCaptureFiles):NightBurstJournal{
        val target=requireRoot(context)
        val id=UUID.randomUUID()
        val group=Files.createDirectory(File(target,id.toString()).toPath()).toFile()
        syncDirectory(target)
        return NightBurstJournal(group,plan,capture.frozenShutterBytes(),
            capture.dng.nameWithoutExtension,sync=syncDirectory)
    }
    /** A group list reads only bounded metadata; actual source bytes are
     * hashed when the user requests a group or original. */
    fun list(context:Context,checkpoint:()->Unit={}):List<Group>{
        val dir=root(context)
        if(!dir.isDirectory||Files.isSymbolicLink(dir.toPath()))return emptyList()
        return dir.listFiles().orEmpty().mapNotNull{file->
            checkpoint()
            val id=runCatching{UUID.fromString(file.name)}.getOrNull()?:return@mapNotNull null
            if(id.toString()!=file.name)return@mapNotNull null
            val journal=NightBurstJournal.open(file,syncDirectory)?:return@mapNotNull null
            val stem=journal.captureStem?:return@mapNotNull null
            if(SpCameraCaptureFiles.shutterDate("$stem.dng",EXPORT_BRAND)==null)return@mapNotNull null
            Group(id,stem,journal)
        }.sortedByDescending{it.capturedName}
    }
    private fun open(context:Context,id:UUID):Group?{
        val file=File(root(context),id.toString())
        if(Files.isSymbolicLink(root(context).toPath()))return null
        val j=NightBurstJournal.open(file,syncDirectory)?:return null
        val stem=j.captureStem?:return null
        if(SpCameraCaptureFiles.shutterDate("$stem.dng",EXPORT_BRAND)==null)return null
        return Group(id,stem,j)
    }
    private fun stage(target:SpCameraCaptureFiles,source:File,bytes:Long,sha:String,
        size:RawSize,cancel:()->Boolean={false}):File{
        check(source.isFile&&!Files.isSymbolicLink(source.toPath())&&source.length()==bytes&&
            bytes>=size.pixels*2&&sha.matches(Regex("[0-9a-f]{64}"))&&
            target.dng.parentFile!!.usableSpace>=bytes+16L*1024*1024)
        val staging=MaxRawStaging(target.dng,syncDirectory,checkNotNull(target.claimedWriter()));staging.begin()
        var sealing=false
        try{
            val hash=MessageDigest.getInstance("SHA-256");val buffer=ByteArray(256*1024)
            var count=0L
            source.inputStream().use{input->
                FileOutputStream(staging.part).use{out->
                    while(count<bytes){
                        if(cancel())throw InterruptedException("cancelled")
                        val n=input.read(buffer,0,minOf(buffer.size.toLong(),bytes-count).toInt())
                        check(n>0);out.write(buffer,0,n);hash.update(buffer,0,n);count+=n
                    }
                    check(input.read()==-1&&source.length()==bytes)
                    out.fd.sync()
                }
            }
            check(count==bytes&&hash.digest().joinToString(""){"%02x".format(it.toInt() and 255)}==sha)
            if(cancel())throw InterruptedException("cancelled")
            sealing=true
            staging.sealVerified(size,sha)
            return staging.publish()
        }catch(failure:Throwable){
            // This is a disposable COPY of an independently sealed group
            // file, not a camera writer's only original. Only remove the
            // fresh part that we exclusively created before sealing began.
            // After seal creation starts preserve its actual recovery proof.
            if(!sealing&&!target.dng.exists()&&!staging.seal.exists())
                runCatching{check(staging.part.delete()||!staging.part.exists());syncDirectory(checkNotNull(staging.part.parentFile))}
            throw failure
        }
    }
    /** Consume only a newly recorded, actual byte-verified derivative;
     * group originals and the fused source are kept even if develop fails. */
    fun stageVerifiedDerivative(target:SpCameraCaptureFiles,journal:NightBurstJournal,
        output:NightBurstFusion.Output,cancel:()->Boolean):File{
        journal.recordDerivative(output.derived,output.receipt)
        return stage(target,output.derived.file,output.derived.file.length(),output.derived.sha256,
            RawSize(journal.plan.width,journal.plan.height),cancel)
    }
    data class FileEntry(val index:Int?,val bytes:Long)
    data class GroupDetails(val id:UUID,val planned:Int,val retained:List<FileEntry>,val merged:FileEntry?,val canEdit:Boolean)
    fun inspect(context:Context,id:UUID,checkpoint:()->Unit={}):GroupDetails{
        val group=checkNotNull(open(context,id))
        val actual=group.journal.recoveredRetainedFiles(checkpoint).map{FileEntry(it.index,it.bytes)}
        checkpoint()
        val merged=group.journal.recoveredDerivative(checkpoint)?.let{FileEntry(null,it.file.length())}
        checkpoint()
        return GroupDetails(id,group.journal.plan.frameCount,actual,merged,group.journal.verifiedShutterFile()!=null)
    }
    private data class Selection(val file:File,val bytes:Long,val sha:String,val route:CapturePlanRoute)
    private fun select(group:Group,index:Int?,cancel:()->Boolean):Selection{
        fun checkpoint(){if(cancel())throw InterruptedException("cancelled")}
        val journal=group.journal
        if(index==null){
            val merged=checkNotNull(journal.recoveredDerivative(::checkpoint)){"merged DNG could not be verified"}
            return Selection(merged.file,merged.file.length(),merged.sha256,CapturePlanRoute.NIGHT_BURST_RAW)
        }
        val frame=checkNotNull(journal.recoveredRetainedFiles(::checkpoint).firstOrNull{it.index==index}){"RAW original not verified"}
        return Selection(frame.file,frame.bytes,frame.sha256,CapturePlanRoute.NIGHT_RAW_FRAME)
    }
    data class ProofSource(val file:File,val bytes:Long,val sha:String)
    data class ProofSources(val referenceIndex:Int,val reference:ProofSource,val merged:ProofSource,
        val framing:CameraRawFraming,val square:Boolean)
    /** The derivative's signed-by-content receipt selects the actual
     * reference, not a guessed middle frame or the newest shot on screen. */
    fun proofSources(context:Context,id:UUID,checkpoint:()->Unit):ProofSources{
        val group=checkNotNull(open(context,id));val journal=group.journal
        val d=checkNotNull(journal.recoveredDerivative(checkpoint)){"merged source unavailable"}
        val reference=checkNotNull(journal.recoveredRetainedFiles(checkpoint).firstOrNull{it.index==d.reference})
        check(reference.sha256==d.originals[d.reference])
        val record=checkNotNull(journal.verifiedShutterFile())
        val request=checkNotNull(SpCameraCaptureFiles(SpCameraStorage.directory(context),group.capturedName).readFrozenShutter(record))
        val settings=checkNotNull(request.shotSettings)
        check(settings.shutterEvidence?.plan==CapturePlanRoute.NIGHT_BURST_RAW)
        return ProofSources(reference.index,ProofSource(reference.file,reference.bytes,reference.sha256),
            ProofSource(d.file,d.file.length(),d.sha256),settings.rawFraming,request.square)
    }
    /** Explicitly opens a true standalone original or a fused derivative.
     * It is a new edit identity; all original group files remain intact. */
    fun openForEditor(context:Context,id:UUID,index:Int?,cancel:()->Boolean):Uri{
        val group=checkNotNull(open(context,id)){"night RAW group unavailable"}
        val original=select(group,index,cancel)
        val target=SpCameraStorage.newCapture(context)
        val request=checkNotNull(target.readFrozenShutter(checkNotNull(group.journal.verifiedShutterFile()))){"night shutter recipe unavailable"}
        val settings=checkNotNull(request.shotSettings)
        val evidence=checkNotNull(settings.shutterEvidence)
        val reframed=request.copy(appOnly=true,shotSettings=settings.copy(nativeCapture=null,
            shutterEvidence=evidence.copy(plan=original.route,requestedSensorExposure=null)))
        try{
            target.recordShutter(reframed,syncDirectory)
            stage(target,original.file,original.bytes,original.sha,RawSize(group.journal.plan.width,group.journal.plan.height),cancel)
            // If the sealed copy already won, its normal retained original
            // remains recoverable even if the UI has been closed.
            val kept=target.retainDngOnly()
            if(cancel())throw InterruptedException("cancelled")
            return SpCameraStorage.uriFor(context,kept)
        }finally{target.discardUncapturedShutter()}
    }
    /** The user chooses an independent output via SAF. Verify all bytes after
     * provider close; no group data or unrelated destination is deleted. */
    fun copyToNewDocument(context:Context,id:UUID,index:Int?,destination:Uri,cancel:()->Boolean){
        require(destination.scheme=="content"&&!SpCameraStorage.isCapture(context,destination))
        val group=checkNotNull(open(context,id));val source=select(group,index,cancel)
        val resolver=context.contentResolver
        val digest=MessageDigest.getInstance("SHA-256")
        var bytes=0L;val block=ByteArray(256*1024)
        source.file.inputStream().use{input->
            checkNotNull(resolver.openOutputStream(destination,"rwt")).use{out->
                while(bytes<source.bytes){
                    if(cancel())throw InterruptedException("cancelled")
                    val n=input.read(block,0,minOf(block.size.toLong(),source.bytes-bytes).toInt());check(n>0)
                    out.write(block,0,n);digest.update(block,0,n);bytes+=n
                }
                check(input.read()==-1&&source.file.length()==bytes)
                out.flush()
                if(out is FileOutputStream&&runCatching{
                    android.system.OsConstants.S_ISREG(android.system.Os.fstat(out.fd).st_mode)
                }.getOrDefault(false))out.fd.sync()
            }
        }
        check(bytes==source.bytes&&digest.digest().joinToString(""){"%02x".format(it.toInt() and 255)}==source.sha)
        val verified=resolver.openInputStream(destination)?.use{cameraPayloadSha256(it,source.bytes){!cancel()}}
        check(verified==source.sha)
    }
}

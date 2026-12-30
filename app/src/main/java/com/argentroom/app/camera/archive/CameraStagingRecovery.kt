// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.content.Context
import android.net.Uri
import android.system.Os
import android.system.OsConstants
import com.argentroom.app.export.EXPORT_BRAND
import com.argentroom.app.export.ExportCache
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal enum class StagedRecoveryReason { RETENTION_FAILED, MAXIMUM_UNVERIFIED, FRESH_PAIR_UNVERIFIED }

internal data class StagedRecoveryEntry internal constructor(
    val name:String,val suggestedName:String,val stem:String,val bytes:Long,
    val modifiedMs:Long,val reason:StagedRecoveryReason,
    internal val identity:OriginalPathState,
)

/** Not an original archive, a gallery, or a publication journal. This catalog
 * is reconstructed only by a failed recovery of a previous process. It grants
 * only an explicit byte-for-byte user copy; even complete-looking parts may
 * be corrupt, lack same-frame proof, or belong to a conflicting original. */
internal class CameraStagedRecoveryCatalog {
    private val mutable=MutableStateFlow<List<StagedRecoveryEntry>>(emptyList())
    val entries=mutable.asStateFlow()

    private data class FileCandidate(val file:File,val suggestion:String)
    private fun candidateFiles(c:SpCameraCaptureFiles):List<FileCandidate>{
        val stem=c.dng.nameWithoutExtension
        val dir=checkNotNull(c.dng.parentFile)
        return listOf(
            FileCandidate(c.dng,"${stem}_unverified.dng"),
            FileCandidate(c.jpeg,"${stem}_unverified.jpg"),
            FileCandidate(File(dir,"${stem}.maxraw-part"),"${stem}_unverified_max.dng"),
            FileCandidate(File(dir,"${stem}.dng.fresh-part"),"${stem}_unverified_fresh.dng"),
            FileCandidate(File(dir,"${stem}.jpg.fresh-part"),"${stem}_unverified_fresh.jpg"),
        )
    }
    private fun observe(file:File):Pair<OriginalPathState,Long>?=runCatching{
        val first=cameraOriginalIo().state(file)?.takeIf{it.regular&&it.size>0L}?:return null
        val modified=file.lastModified().takeIf{it>0L}?:return null
        if(first!=cameraOriginalIo().state(file))return null
        first to modified
    }.getOrNull()

    /** Called by the once-per-process startup recovery, not by a live saved
     * callback. A clock adjustment cannot make a newly allocated writer old. */
    fun recordPriorFailure(context:Context,capture:SpCameraCaptureFiles,beforeMillis:Long,reason:StagedRecoveryReason){
        if(SpCameraStorage.isProcessCapture(capture))return
        val dir=File(SpCameraStorage.directory(context),"staging")
        val stem=capture.dng.nameWithoutExtension
        if(SpCameraCaptureFiles.shutterDate("$stem.dng",EXPORT_BRAND)==null||
            capture.dng.parentFile!=dir||capture.jpeg.parentFile!=dir)return
        val observed=candidateFiles(capture).mapNotNull{candidate->
            val (identity,modified)=observe(candidate.file)?:return@mapNotNull null
            if(modified>=beforeMillis||SpCameraStorage.isProcessCapture(capture))return@mapNotNull null
            StagedRecoveryEntry(candidate.file.name,candidate.suggestion,stem,identity.size,modified,reason,identity)
        }
        if(observed.isNotEmpty())mutable.update{old->
            (old.filterNot{it.stem==stem}+observed).sortedByDescending{it.name}
        }
    }

    private fun exactFile(context:Context,entry:StagedRecoveryEntry):File?{
        val dir=SpCameraStorage.directory(context)
        val capture=SpCameraCaptureFiles(dir,entry.stem)
        if(SpCameraStorage.isProcessCapture(capture))return null
        val file=candidateFiles(capture).singleOrNull{it.file.name==entry.name&&it.suggestion==entry.suggestedName}?.file?:return null
        if(observe(file)!=(entry.identity to entry.modifiedMs))return null
        return file
    }

    /** ACTION_CREATE_DOCUMENT only; authorization comes from that explicit
     * picker. Copy bounded blocks, verify source still has the exact bytes,
     * and verify the provider's returned bytes and EOF. Never remove either
     * original or a user-selected output on an unsuccessful verification. */
    fun copyToNewDocument(context:Context,name:String,target:Uri,isCurrent:()->Boolean):String{
        val app=context.applicationContext
        require(target.scheme=="content"&&!SpCameraStorage.isCapture(app,target))
        val entry=entries.value.singleOrNull{it.name==name}?:throw IOException("recovery file not admitted")
        val file=exactFile(app,entry)?:throw IOException("recovery identity changed")
        val resolver=app.contentResolver
        fun checkpoint(){if(!isCurrent())throw kotlinx.coroutines.CancellationException("recovery copy cancelled")}
        checkpoint()
        val digest=MessageDigest.getInstance("SHA-256")
        var remaining=entry.bytes
        file.inputStream().use{input->
            checkpoint();check(exactFile(app,entry)==file)
            val output=resolver.openOutputStream(target,"rwt")?:throw IOException("recovery document unavailable")
            output.use{dst->
                val buffer=ByteArray(64*1024)
                while(remaining>0L){
                    checkpoint()
                    val n=input.read(buffer,0,minOf(remaining,buffer.size.toLong()).toInt())
                    if(n<=0)throw IOException("recovery source ended early")
                    digest.update(buffer,0,n);dst.write(buffer,0,n);remaining-=n
                }
                checkpoint();check(input.read()==-1)
                dst.flush()
                if(dst is FileOutputStream&&runCatching{OsConstants.S_ISREG(Os.fstat(dst.fd).st_mode)}.getOrDefault(false))
                    dst.fd.sync()
            }
        }
        val wanted=ExportCache.hex(digest.digest())
        check(exactFile(app,entry)==file)
        val actualSource=file.inputStream().use{cameraPayloadSha256(it,entry.bytes,isCurrent)}
        checkpoint()
        val actualTarget=resolver.openInputStream(target)?.use{cameraPayloadSha256(it,entry.bytes,isCurrent)}
        checkpoint()
        if(actualSource!=wanted||actualTarget!=wanted||exactFile(app,entry)!=file)
            throw IOException("recovery copy SHA-256 verification failed")
        return wanted
    }
}

internal object CameraStagedRecoveryRuntime {
    val catalog=CameraStagedRecoveryCatalog()
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.argentroom.app.diagnostics.Diag
import java.io.File
import kotlinx.coroutines.CancellationException

internal enum class CameraBatchRestoreState{
    RESTORED_EDITED,RESTORED_RESET,RESTORED_ORIGINAL_ONLY,RESTORED_EDIT_RECOVERY_PENDING,
    ALREADY_RESTORED,INVALID_PROJECT,STORAGE_FAILED,CANCELLED,NOT_STARTED,UNKNOWN;
    val restored get()=this==RESTORED_EDITED||this==RESTORED_RESET||
        this==RESTORED_ORIGINAL_ONLY||this==RESTORED_EDIT_RECOVERY_PENDING
}
internal enum class CameraBatchRestoreStop{NONE,CANCELLED,INDEX_FAILED,STORAGE_FAILED}
internal data class CameraBatchRestoreItem(
    val project:Uri,val name:String,val state:CameraBatchRestoreState,val original:Uri?=null,
)
internal data class CameraBatchRestoreResult(val items:List<CameraBatchRestoreItem>,val stop:CameraBatchRestoreStop){
    val restoredCount get()=items.count{it.state.restored}
    val existingCount get()=items.count{it.state==CameraBatchRestoreState.ALREADY_RESTORED}
    val failedCount get()=items.count{it.state==CameraBatchRestoreState.INVALID_PROJECT||it.state==CameraBatchRestoreState.STORAGE_FAILED}
    val cancelledCount get()=items.count{it.state==CameraBatchRestoreState.CANCELLED}
    val notStartedCount get()=items.count{it.state==CameraBatchRestoreState.NOT_STARTED}
    val unknownCount get()=items.count{it.state==CameraBatchRestoreState.UNKNOWN}
}
internal data class CameraBatchRestoreProgress(val itemNumber:Int,val total:Int,val processed:Int,
    val name:String?=null,val io:CameraProjectRestoreProgress?=null)

/**
 * Explicitly selected SAF documents, read serially using the same
 * source-bound transaction as a single restore. No document is edited
 * or deleted, and duplicate checks only use verified complete container
 * identity plus the actual retained original. Different saved recipes
 * get independent private original identities.
 */
internal object CameraProjectBatchRestore{
    const val MAX_ITEMS=256
    private fun name(context:Context,uri:Uri):String=runCatching{
        context.contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{c->
            if(c.moveToFirst())c.getString(0)?.take(180)else null
        }
    }.getOrNull()?.takeIf{it.isNotBlank()}?:uri.lastPathSegment.orEmpty().take(180)
    fun run(context:Context,selected:List<Uri>,current:()->Boolean={true},
        freeSpace:(File)->Long={it.usableSpace},progress:(CameraBatchRestoreProgress)->Unit={}):CameraBatchRestoreResult{
        val app=context.applicationContext
        require(selected.isNotEmpty()&&selected.size<=MAX_ITEMS&&selected.distinct().size==selected.size)
        fun notStarted(from:Int)=selected.drop(from).map{
            CameraBatchRestoreItem(it,it.lastPathSegment.orEmpty().take(180),CameraBatchRestoreState.NOT_STARTED)
        }
        val previous=try{
            if(!current())return CameraBatchRestoreResult(notStarted(0),CameraBatchRestoreStop.CANCELLED)
            progress(CameraBatchRestoreProgress(0,selected.size,0))
            CameraPortableProject.restoredIndex(app,current)
        }catch(failure:Exception){
            Diag.w("project restore receipt index could not be read: ${failure.javaClass.simpleName}")
            return CameraBatchRestoreResult(notStarted(0),if(!current()||failure is CancellationException)
                CameraBatchRestoreStop.CANCELLED else CameraBatchRestoreStop.INDEX_FAILED)
        }
        val results=ArrayList<CameraBatchRestoreItem>(selected.size)
        var stop=CameraBatchRestoreStop.NONE
        for((index,project) in selected.withIndex()){
            if(!current()){stop=CameraBatchRestoreStop.CANCELLED;break}
            val label=if(project.scheme=="content"&&!SpCameraStorage.isCapture(app,project))name(app,project)
                else project.lastPathSegment.orEmpty().take(180)
            var lastStage:CameraProjectRestoreStage?=null
            var lastEmit=0L
            fun report(p:CameraProjectRestoreProgress){
                val now=System.nanoTime()
                if(lastStage!=p.stage||p.total>0L&&p.bytes==p.total||now-lastEmit>=100_000_000L){
                    lastStage=p.stage;lastEmit=now
                    progress(CameraBatchRestoreProgress(index+1,selected.size,results.size,label,p))
                }
            }
            try{
                if(!current())throw CancellationException("project restore cancelled")
                progress(CameraBatchRestoreProgress(index+1,selected.size,results.size,label))
                val actual=CameraPortableProject.restoreVerified(app,project,current,previous,::report,freeSpace)
                val state=when{
                    actual.alreadyRestored->CameraBatchRestoreState.ALREADY_RESTORED
                    !actual.workingEditReady->CameraBatchRestoreState.RESTORED_EDIT_RECOVERY_PENDING
                    actual.verified.manifest.edit.state==CameraProjectCodec.RecipeState.EDITED->CameraBatchRestoreState.RESTORED_EDITED
                    actual.verified.manifest.edit.state==CameraProjectCodec.RecipeState.RESET->CameraBatchRestoreState.RESTORED_RESET
                    else->CameraBatchRestoreState.RESTORED_ORIGINAL_ONLY
                }
                // Actual archive identity only becomes a successful result
                // after the private source link and durable receipts.
                results+=CameraBatchRestoreItem(project,label,state,actual.source)
            }catch(problem:Exception){
                val cancelled=problem is CancellationException||!current()
                val storage=problem is CameraProjectRestoreStorageException
                val state=when{
                    cancelled->CameraBatchRestoreState.CANCELLED
                    storage->CameraBatchRestoreState.STORAGE_FAILED
                    else->CameraBatchRestoreState.INVALID_PROJECT
                }
                results+=CameraBatchRestoreItem(project,label,state)
                Diag.w("project restore batch item stopped: ${problem.javaClass.simpleName}")
                if(cancelled){stop=CameraBatchRestoreStop.CANCELLED;break}
                if(storage){stop=CameraBatchRestoreStop.STORAGE_FAILED;break}
            }catch(memory:OutOfMemoryError){
                // The per-project finally block removes only private staging.
                // An unexpected memory error cannot prove publication status.
                results+=CameraBatchRestoreItem(project,label,CameraBatchRestoreState.UNKNOWN)
                stop=CameraBatchRestoreStop.STORAGE_FAILED;break
            }
            progress(CameraBatchRestoreProgress(index+1,selected.size,results.size,label))
        }
        results+=notStarted(results.size)
        return CameraBatchRestoreResult(results.toList(),stop)
    }
}

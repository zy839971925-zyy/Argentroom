// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.content.Context
import android.net.Uri
import com.argentroom.app.ProcessDispatchers
import com.argentroom.app.diagnostics.Diag
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal sealed interface CameraProjectBatchWork{
    data object Idle:CameraProjectBatchWork
    data class Running(val id:Long,val progress:CameraBatchProjectProgress,val cancelling:Boolean=false):CameraProjectBatchWork
    data class Finished(val id:Long,val result:CameraBatchProjectResult):CameraProjectBatchWork
    data class Restoring(val id:Long,val progress:CameraBatchRestoreProgress,val cancelling:Boolean=false):CameraProjectBatchWork
    data class RestoreFinished(val id:Long,val result:CameraBatchRestoreResult):CameraProjectBatchWork
}

/** One process-owned explicit backup, surviving a Compose/dialog recreation.
 * No persisted tree grant, background service, auto-resume or new cloud
 * access is requested. On cancellation the worker returns the actual
 * verified/failed/not-started result after finishing current I/O cleanup. */
internal object CameraProjectBatchRuntime{
    private val lock=Any()
    private val scope=CoroutineScope(SupervisorJob()+ProcessDispatchers.io.limitedParallelism(1))
    private val mutable=MutableStateFlow<CameraProjectBatchWork>(CameraProjectBatchWork.Idle)
    val state=mutable.asStateFlow()
    private var sequence=0L
    private var stopFlag:AtomicBoolean?=null

    fun start(context:Context,selected:List<Uri>,tree:Uri):Boolean=synchronized(lock){
        if(mutable.value is CameraProjectBatchWork.Running||mutable.value is CameraProjectBatchWork.Restoring||selected.isEmpty()||
            selected.size>CameraProjectBatchBackup.MAX_ITEMS||selected.distinct().size!=selected.size)return false
        val app=context.applicationContext
        val frozen=selected.toList()
        val id=++sequence
        val stop=AtomicBoolean(false)
        stopFlag=stop
        mutable.value=CameraProjectBatchWork.Running(id,CameraBatchProjectProgress(0,frozen.size,0))
        try{scope.launch{
            val cc=currentCoroutineContext()
            val result=try{
                CameraProjectBatchBackup.run(app,frozen,tree,{cc.isActive&&!stop.get()}){p->
                    synchronized(lock){
                        val current=mutable.value as? CameraProjectBatchWork.Running
                        if(current?.id==id)mutable.value=current.copy(progress=p)
                    }
                }
            }catch(failure:Exception){
                Diag.w("camera batch runtime ended: ${failure.javaClass.simpleName}")
                CameraBatchProjectResult(null,null,frozen.map{
                    CameraBatchProjectItem(it,it.lastPathSegment.orEmpty().take(128),CameraBatchProjectState.UNKNOWN)
                },if(stop.get()||!cc.isActive)CameraBatchStop.CANCELLED else CameraBatchStop.DESTINATION_ERROR,true)
            }
            synchronized(lock){
                if((mutable.value as? CameraProjectBatchWork.Running)?.id==id){
                    stopFlag=null;mutable.value=CameraProjectBatchWork.Finished(id,result)
                }
            }
        }}catch(failure:Exception){
            stopFlag=null;mutable.value=CameraProjectBatchWork.Idle
            Diag.w("camera batch runtime could not start: ${failure.javaClass.simpleName}")
            return false
        }
        true
    }

    fun startRestore(context:Context,selected:List<Uri>):Boolean=synchronized(lock){
        if(mutable.value is CameraProjectBatchWork.Running||mutable.value is CameraProjectBatchWork.Restoring||
            selected.isEmpty()||selected.size>CameraProjectBatchRestore.MAX_ITEMS||
            selected.distinct().size!=selected.size)return false
        val app=context.applicationContext
        val frozen=selected.toList()
        val id=++sequence
        val stop=AtomicBoolean(false)
        stopFlag=stop
        mutable.value=CameraProjectBatchWork.Restoring(id,CameraBatchRestoreProgress(0,frozen.size,0))
        try{scope.launch{
            val cc=currentCoroutineContext()
            val result=try{
                CameraProjectBatchRestore.run(app,frozen,{cc.isActive&&!stop.get()}){p->
                    synchronized(lock){
                        val work=mutable.value as? CameraProjectBatchWork.Restoring
                        if(work?.id==id)mutable.value=work.copy(progress=p)
                    }
                }
            }catch(problem:Exception){
                Diag.w("project restore runtime ended: ${problem.javaClass.simpleName}")
                CameraBatchRestoreResult(frozen.map{
                    CameraBatchRestoreItem(it,it.lastPathSegment.orEmpty().take(180),CameraBatchRestoreState.UNKNOWN)
                },if(stop.get()||!cc.isActive)CameraBatchRestoreStop.CANCELLED else CameraBatchRestoreStop.STORAGE_FAILED)
            }
            synchronized(lock){
                if((mutable.value as? CameraProjectBatchWork.Restoring)?.id==id){
                    stopFlag=null;mutable.value=CameraProjectBatchWork.RestoreFinished(id,result)
                }
            }
        }}catch(problem:Exception){
            stopFlag=null;mutable.value=CameraProjectBatchWork.Idle
            Diag.w("project restore runtime could not start: ${problem.javaClass.simpleName}")
            return false
        }
        true
    }

    fun cancel(id:Long)=synchronized(lock){
        when(val work=mutable.value){
            is CameraProjectBatchWork.Running->if(work.id==id){
                stopFlag?.set(true);mutable.value=work.copy(cancelling=true)
            }
            is CameraProjectBatchWork.Restoring->if(work.id==id){
                stopFlag?.set(true);mutable.value=work.copy(cancelling=true)
            }
            else->Unit
        }
        Unit
    }

    fun acknowledge(id:Long)=synchronized(lock){
        val work=mutable.value
        if((work as? CameraProjectBatchWork.Finished)?.id==id||
            (work as? CameraProjectBatchWork.RestoreFinished)?.id==id)mutable.value=CameraProjectBatchWork.Idle
    }
}

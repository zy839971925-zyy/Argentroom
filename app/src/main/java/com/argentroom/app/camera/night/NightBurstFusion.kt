// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.night

import android.app.ActivityManager
import android.content.Context
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import com.argentroom.app.render.AppMemoryBudget
import com.argentroom.app.render.JvmMemoryReservation
import com.argentroom.engine.MemoryBudgetStage
import com.argentroom.libraw.RawDecodeCancellation
import com.argentroom.libraw.RawDecoder
import java.io.File
import java.security.MessageDigest

/** Optional experimental worker, not called by the default single-frame camera.
 * A burst that is incomplete, unsupported, gain-mapped or not worth fusing
 * retains its real originals. Never publishes a JPEG or intermediate as RAW.
 */
internal object NightBurstFusion {
    data class Output(val derived:NightDngContract.Derived,val receipt:NightDngContract.NativeReceipt)

    private fun scratch(directory:File):ParcelFileDescriptor{
        val path=File.createTempFile("night-mosaic-", ".tmp",directory)
        var descriptor:ParcelFileDescriptor?=null
        try{
            val opened=ParcelFileDescriptor.open(path,ParcelFileDescriptor.MODE_READ_WRITE)
            descriptor=opened
            check(path.delete()){"scratch unlink"}
            return opened
        }catch(t:Throwable){
            descriptor?.close();throw t
        }finally{if(path.exists())path.delete()}
    }

    /** Re-read the exact unlinked descriptor bytes used by native, not a URI
     * or a second opening of an external path. */
    private fun digest(fd:ParcelFileDescriptor,expectedBytes:Long,cancel:()->Boolean):String{
        require(expectedBytes>0&&fd.statSize==expectedBytes){"scratch length"}
        Os.lseek(fd.fileDescriptor,0,OsConstants.SEEK_SET)
        val sha=MessageDigest.getInstance("SHA-256")
        val block=ByteArray(1 shl 20);var left=expectedBytes
        while(left>0){
            if(cancel())throw InterruptedException("cancelled")
            val n=Os.read(fd.fileDescriptor,block,0,minOf(block.size.toLong(),left).toInt())
            check(n>0){"short scratch"};sha.update(block,0,n);left-=n
        }
        check(Os.read(fd.fileDescriptor,block,0,1)==0&&fd.statSize==expectedBytes)
        Os.lseek(fd.fileDescriptor,0,OsConstants.SEEK_SET)
        return sha.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
    }

    /** Calls use the exclusively-owned private journal directory, off main
     * thread. A recovered source is accepted only via its durable SHA and the
     * exact metadata contract. Output is itself a private, explicit derivative. */
    @Synchronized
    fun fuse(context:Context,journal:NightBurstJournal,reference:Int,
        cancellation:RawDecodeCancellation):Output{
        fun stopped()=cancellation.isCancellationRequested
        if(stopped())throw InterruptedException("cancelled")
        val originals=checkNotNull(journal.recoveredComplete()){"burst not durably complete"}
        val sources=originals.map{NightDngContract.Sealed(it.file,it.sha256)}
        val metadata=NightDngContract.validate(sources,reference,::stopped)
        val c=metadata[reference];val plan=journal.plan
        check(c.width==plan.width&&c.height==plan.height&&c.orientation==plan.orientation){"capture geometry"}
        val destination=File(journal.directory,"merged-v2.dng")
        check(!destination.exists()){"private derivative exists"}
        val encodedMax=originals.maxOf{it.bytes}
        val pixels=plan.pixels;val bytes=pixels*2
        val neededDisk=pixels*(2L*originals.size+4L)+encodedMax+96L*1024*1024
        check(journal.directory.usableSpace>=neededDisk){"insufficient fusion workspace"}
        val reserve=maxOf(encodedMax+pixels*6+64L*1024*1024,
            maxOf(pixels*2,(c.width/2L)*72*16*16)+16L*1024*1024)
        val am=checkNotNull(context.getSystemService(ActivityManager::class.java))
        val mem=ActivityManager.MemoryInfo().also(am::getMemoryInfo)
        check(!mem.lowMemory&&mem.availMem-mem.threshold-512L*1024*1024>=reserve){"fusion memory"}
        AppMemoryBudget.configure(context)
        val inputs=mutableListOf<ParcelFileDescriptor>()
        JvmMemoryReservation.acquire(reserve,MemoryBudgetStage.DECODE).use{
            try{
                for((i,source) in sources.withIndex()){
                    if(stopped())throw InterruptedException("cancelled")
                    val output=scratch(journal.directory)
                    inputs.add(output)
                    scratch(journal.directory).use{snapshot->
                        ParcelFileDescriptor.open(source.file,ParcelFileDescriptor.MODE_READ_ONLY).use{input->
                            RawDecoder.unpackNightMosaic(input,snapshot,output,c.width,c.height,
                                c.cfa.toIntArray(),reserve,cancellation)
                        }
                        check(digest(snapshot,originals[i].bytes,::stopped)==source.sha256){"source snapshot changed"}
                        check(output.statSize==bytes){"native mosaic length"}
                    }
                }
                scratch(journal.directory).use{merged->
                    val facts=RawDecoder.fuseNightMosaics(inputs,merged,c.width,c.height,c.cfa.toIntArray(),
                        // Reference phase levels + unchanged white + every actual
                        // source's phase offsets in frozen capture order.
                        (c.black+c.white+metadata.flatMap{it.black}).toFloatArray(),c.noise.toFloatArray(),reference,reserve,cancellation)
                    check(facts.size==2+2*inputs.size&&facts.drop(2).all{it in -32..32})
                    val receipt=NightDngContract.NativeReceipt(sources.map{it.sha256},reference,c.width,c.height,
                        facts[0],facts[1],facts.drop(2).chunked(2).map{it[0].toInt() to it[1].toInt()},
                        digest(merged,bytes,::stopped))
                    val derived=ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(merged.fileDescriptor)).use{stream->
                        NightDngContract.writeNative(sources,receipt,stream,destination,::stopped)
                    }
                    return Output(derived,receipt)
                }
            }finally{inputs.forEach{runCatching{it.close()}}}
        }
    }
}

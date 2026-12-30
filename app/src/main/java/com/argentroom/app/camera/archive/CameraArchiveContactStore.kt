// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import com.argentroom.app.storage.DisposableCacheArea

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.AtomicFile
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import com.argentroom.app.export.ExportCache
import com.argentroom.app.look.Recipes
import com.argentroom.app.source.scaledSize
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException

/** Neither kind is the developed print. The JPEG contact is explicitly the
 * camera's same-shutter companion, NOT a RAW decode, and the decoded RAW proof
 * reflects the actual capture ROI before film simulation. */
internal enum class ArchiveContactKind { RAW_PROOF, SAME_SHUTTER_JPEG }
internal data class ExistingArchiveContact(val original:Uri,val image:ImageBitmap,val kind:ArchiveContactKind)
internal data class ArchiveContactImage(val bitmap:Bitmap,val kind:ArchiveContactKind)

internal fun existingArchiveContact(shot:SpCameraShot):ExistingArchiveContact?{
    if(shot.phase!=SpShotPhase.DONE||shot.failed||shot.captureReport?.input!=CaptureActualInput.DNG)return null
    if(shot.captureProofIsRaw)return shot.captureProof?.let{ExistingArchiveContact(shot.original,it,ArchiveContactKind.RAW_PROOF)}
    if(shot.dedicatedRawOnly)return null
    return (shot.latent?:shot.captureProof)?.let{ExistingArchiveContact(shot.original,it,ArchiveContactKind.SAME_SHUTTER_JPEG)}
}

/**
 * A bounded, evictable, app-private set of small same-shutter contact images.
 * No capture waits for a cache entry; no RAW is re-decoded and no full-size
 * RGB buffer is allocated. Historical proof only: this storage is never an
 * authority for editing, exporting, recovering a negative, or RAW precision.
 *
 * A sealed, genuine capture receipt already has the exact original SHA. We
 * pair that SHA with the retained original's inode/device/size/mtime and the
 * exact receipt binding. Reopening a tile verifies that cheap identity instead
 * of rereading a 50 MB DNG. An unsealed/changed/missing record, source or
 * bounded encoded payload fails closed. No metadata/GPS is copied.
 */
internal object CameraArchiveContactStore{
    private const val EDGE=320
    private const val MAX_JPEG=128*1024
    private const val MAX_ENTRY=MAX_JPEG+4096
    private const val MAX_CACHE_BYTES=8L*1024*1024
    private const val MAX_ENTRIES=256
    private const val MAGIC=0x41524331 // ARC1
    private val hex=Regex("[0-9a-f]{64}")
    private val baseName=Regex("[0-9a-f]{64}\\.contact")
    private val extraName=Regex("[0-9a-f]{64}\\.contact\\.(?:new|bak)")
    private val lock=Any()
    fun maintain(ctx: Context, clear: Boolean) = synchronized(lock) {
        DisposableCacheArea.inspect(root(ctx), clear, baseName::matches)
    }
    private fun root(app:Context)=File(app.cacheDir,"camera-contacts-v1")
    private fun file(app:Context,original:Uri):File=File(root(app),
        checkNotNull(Recipes.keyFor(original)).also{require(hex.matches(it))}+".contact")
    private fun sha(bytes:ByteArray)=ExportCache.hex(MessageDigest.getInstance("SHA-256").digest(bytes))

    /** Only the existing already prepared shot image is borrowed. This is
     * called off the capture/export worker and may safely be skipped. */
    fun write(context:Context,receipt:CameraPrintLedger.Pending,contact:ExistingArchiveContact,
        checkpoint:()->Unit={}):Boolean{
        val app=context.applicationContext
        return try{
            checkpoint()
            val ledger=CameraPrintLedger(app)
            val stamp=ledger.archiveContactStamp(receipt)?:return false
            if(stamp.original!=contact.original)return false
            if(app.cacheDir.usableSpace<MAX_ENTRY*2L)return false
            val original=contact.image.asAndroidBitmap()
            if(original.isRecycled||original.width<1||original.height<1||
                maxOf(original.width,original.height)>1440)return false
            val (w,h)=scaledSize(original.width,original.height,EDGE)
            val scaled=if(w==original.width&&h==original.height)original else Bitmap.createScaledBitmap(original,w,h,true)
            val jpeg=try{
                val output=LimitedBytes()
                if(!scaled.compress(Bitmap.CompressFormat.JPEG,80,output))return false
                output.toByteArray().takeIf{it.size in 4..MAX_JPEG}?:return false
            }finally{if(scaled!==original)scaled.recycle()}
            checkpoint()
            val dataDigest=sha(jpeg)
            synchronized(lock){
                val owned=root(app)
                if(!owned.isDirectory&&!owned.mkdirs())return@synchronized false
                // Recover/evict only files in this disposable private directory.
                val ownedFiles=owned.listFiles()?:return@synchronized false
                ownedFiles.filter{extraName.matches(it.name)}.forEach{it.delete()}
                if(ledger.archiveContactStamp(stamp.original,stamp.version)!=stamp)return@synchronized false
                checkpoint()
                val entry=file(app,stamp.original)
                val atomic=AtomicFile(entry)
                val output=atomic.startWrite()
                try{
                    val stream=DataOutputStream(output)
                    stream.writeInt(MAGIC)
                    stream.writeInt(contact.kind.ordinal)
                    stream.writeUTF(stamp.original.toString())
                    stream.writeLong(stamp.version.printBytes)
                    stream.writeUTF(stamp.version.printDigest)
                    stream.writeUTF(stamp.version.binding)
                    stream.writeLong(stamp.sourceBytes)
                    stream.writeUTF(stamp.sourceDigest)
                    stream.writeLong(stamp.device);stream.writeLong(stamp.inode);stream.writeLong(stamp.modifiedMs)
                    stream.writeInt(jpeg.size);stream.writeUTF(dataDigest);stream.write(jpeg)
                    stream.flush()
                    checkpoint()
                    atomic.finishWrite(output)
                }catch(failure:Throwable){atomic.failWrite(output);throw failure}
                if(!prune(owned,MAX_CACHE_BYTES,MAX_ENTRIES,entry)){entry.delete();return@synchronized false}
                entry.isFile
            }
        }catch(cancelled:CancellationException){throw cancelled}
        catch(_:Exception){false}catch(_:OutOfMemoryError){false}
    }

    /** Null is a normal result; no substitute print or full RAW decode. The
     * only read is this small cache record plus the exact small sealed receipt
     * and stat of the app-owned original. */
    fun read(context:Context,original:Uri,checkpoint:()->Unit={}):ArchiveContactImage?{
        val app=context.applicationContext
        return try{
            val stored=synchronized(lock){
                checkpoint()
                if(!SpCameraStorage.isRetainedReference(app,original)||!SpCameraStorage.isDng(app,original))
                    return@synchronized null
                val entry=file(app,original)
                if(!entry.isFile||entry.length() !in 1L..MAX_ENTRY.toLong())return@synchronized null
                DataInputStream(entry.inputStream().buffered()).use{input->
                    if(input.readInt()!=MAGIC)return@use null
                    val kind=ArchiveContactKind.entries.getOrNull(input.readInt())?:return@use null
                    if(input.readUTF()!=original.toString())return@use null
                    val version=CameraPrintVersion(input.readLong(),input.readUTF(),input.readUTF())
                    val bytes=input.readLong()
                    val digest=input.readUTF()
                    val stamp=CameraArchiveContactStamp(original,version,bytes,digest,input.readLong(),input.readLong(),input.readLong())
                    val size=input.readInt()
                    val hash=input.readUTF()
                    if(size !in 4..MAX_JPEG||!hex.matches(hash)||
                        CameraPrintLedger(app).archiveContactStamp(original,version)!=stamp)return@use null
                    val jpeg=ByteArray(size);input.readFully(jpeg)
                    if(input.read()!=-1||sha(jpeg)!=hash||
                        jpeg[0]!=0xff.toByte()||jpeg[1]!=0xd8.toByte()||jpeg[2]!=0xff.toByte())return@use null
                    checkpoint()
                    kind to jpeg
                }
            }?:return null
            val (kind,jpeg)=stored
            val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
            BitmapFactory.decodeByteArray(jpeg,0,jpeg.size,bounds)
            if(bounds.outWidth !in 1..EDGE||bounds.outHeight !in 1..EDGE)return null
            checkpoint()
            val bitmap=BitmapFactory.decodeByteArray(jpeg,0,jpeg.size)?:return null
            try{
                if(bitmap.width!=bounds.outWidth||bitmap.height!=bounds.outHeight){
                    bitmap.recycle();return null
                }
                checkpoint()
                ArchiveContactImage(bitmap,kind)
            }catch(failure:Throwable){bitmap.recycle();throw failure}
        }catch(cancelled:CancellationException){throw cancelled}
        catch(_:Exception){null}catch(_:OutOfMemoryError){null}
    }

    /** Pure bounded filename policy; never remove non-cache files. Newly
     * admitted entry is retained when it fits. No access-time disk writes. */
    internal fun prune(directory:File,maxBytes:Long,maxEntries:Int,keep:File?=null):Boolean{
        require(maxBytes>=0&&maxEntries>=0)
        val entries=(directory.listFiles()?:return false).filter{it.isFile&&baseName.matches(it.name)}
            .sortedWith(compareBy<File>{it==keep}.thenBy{it.lastModified()}.thenBy{it.name})
        var bytes=entries.fold(0L){sum,file->Math.addExact(sum,file.length())};var count=entries.size
        for(entry in entries){
            if(bytes<=maxBytes&&count<=maxEntries)break
            val size=entry.length()
            if(entry.delete()){bytes-=size;count--}
        }
        return bytes<=maxBytes&&count<=maxEntries
    }

    private class LimitedBytes:ByteArrayOutputStream(16*1024){
        override fun write(value:Int){if(count>=MAX_JPEG)throw IOException("contact limit");super.write(value)}
        override fun write(b:ByteArray,off:Int,len:Int){
            if(len>MAX_JPEG-count)throw IOException("contact limit")
            super.write(b,off,len)
        }
    }
}

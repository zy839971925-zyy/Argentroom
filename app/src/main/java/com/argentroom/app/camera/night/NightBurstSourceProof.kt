// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.night

import android.content.Context
import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import com.argentroom.app.camera.CameraDngMetadata
import com.argentroom.app.camera.CameraRawFraming
import com.argentroom.app.render.*
import com.argentroom.app.source.admitRawExportDecode
import com.argentroom.app.source.rawResultToLinearImage
import com.argentroom.engine.MemoryBudgetStage
import com.argentroom.libraw.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID

/** An on-demand comparison of actual decoded RAW data, not an embedded
 * JPEG, thumbnail upscale, imaginary noise score, or a published print.
 * Exactly the same full-demosaic and display conversion are used for both. */
internal object NightBurstSourceProof {
    data class Frame(val overview:Bitmap,val detail:Bitmap,val crop:CropBox,val w:Int,val h:Int,val detailBox:CropBox):AutoCloseable{
        override fun close(){overview.recycle();detail.recycle()}
    }
    class Pair(val referenceIndex:Int,val reference:Frame,val merged:Frame,private val reservation:AutoCloseable):AutoCloseable{
        override fun close(){try{reference.close()}finally{try{merged.close()}finally{reservation.close()}}}
    }

    internal fun geometry(width:Int,height:Int,framing:CameraRawFraming,square:Boolean):kotlin.Pair<CropBox,CropBox>{
        val crop=engineCropBox(width,height,.5f to .5f,framing.extent(width.toFloat()/height,square))
        require(crop.width>0&&crop.height>0)
        val w=minOf(512,crop.width);val h=minOf(512,crop.height)
        return crop to CropBox(crop.x0+(crop.width-w)/2,crop.y0+(crop.height-h)/2,w,h)
    }

    suspend fun load(context:Context,vault:NightBurstVault,id:UUID):Pair{
        val job=currentCoroutineContext()
        val sources=vault.proofSources(context,id){job.ensureActive()}
        val held=JvmMemoryReservation.acquire(16L*1024*1024,MemoryBudgetStage.DECODE)
        var reference:Frame?=null;var merged:Frame?=null
        var transferred=false
        try{
            val r=decode(context,sources.reference,sources.framing,sources.square).also{reference=it}
            job.ensureActive()
            val m=decode(context,sources.merged,sources.framing,sources.square).also{merged=it}
            require(r.w==m.w&&r.h==m.h&&r.crop==m.crop&&r.detailBox==m.detailBox&&
                r.overview.width==m.overview.width&&r.overview.height==m.overview.height)
            job.ensureActive();val pair=Pair(sources.referenceIndex,r,m,held);transferred=true;return pair
        }finally{
            if(!transferred)try{reference?.close()}finally{try{merged?.close()}finally{held.close()}}
        }
    }
    private suspend fun decode(context:Context,source:NightBurstVault.ProofSource,framing:CameraRawFraming,square:Boolean):Frame=
        runCancellableRawDecode(onLateResult={it.close()}){token->
            fun checkpoint(){if(token.isCancellationRequested)throw CancellationException("night source proof cancelled")}
            // A fresh unlinked snapshot proves the exact same input bytes
            // as the group receipt. Neither a provider nor a mutable path is
            // the source of truth during the native decode.
            val file=source.file
            check(file.isFile&&!Files.isSymbolicLink(file.toPath())&&file.length()==source.bytes&&
                source.bytes in 8L..512L*1024*1024&&context.cacheDir.usableSpace>=
                    source.bytes*(if(RawInputLimits.needsInputSnapshot(source.bytes))2 else 1)+32L*1024*1024)
            val scratch=File.createTempFile("night-proof-",".tmp",context.cacheDir)
            try{
                ParcelFileDescriptor.open(scratch,ParcelFileDescriptor.MODE_READ_WRITE).use{dst->
                    check(scratch.delete())
                    val digest=MessageDigest.getInstance("SHA-256");var remaining=source.bytes
                    file.inputStream().use{input->
                        ParcelFileDescriptor.AutoCloseOutputStream(ParcelFileDescriptor.dup(dst.fileDescriptor)).use{out->
                            val block=ByteArray(256*1024)
                            while(remaining>0){checkpoint();val n=input.read(block,0,minOf(block.size.toLong(),remaining).toInt())
                                check(n>0);out.write(block,0,n);digest.update(block,0,n);remaining-=n}
                            check(input.read()==-1)
                        }
                    }
                    check(digest.digest().joinToString(""){"%02x".format(it.toInt() and 255)}==source.sha)
                    check(Os.fstat(dst.fileDescriptor).st_size==source.bytes)
                    Os.lseek(dst.fileDescriptor,0,OsConstants.SEEK_SET)
                    checkpoint()
                    admitRawExportDecode(context).use{admission->
                        check(admission.bytes>0){"raw comparison memory not admitted"}
                        val settings=RawDecoder.Settings(whiteBalance=WhiteBalance.AS_SHOT,halfSize=false,maxLongEdge=0,admittedBytes=admission.bytes)
                        val result=if(RawInputLimits.needsInputSnapshot(source.bytes))
                            RawDecoder.decodeToLinear(dst.fd,settings,token,context.cacheDir)
                        else RawDecoder.decodeToLinear(dst.fd,settings,token)
                        result.use{raw->
                            val p=raw.precisionDescriptor
                            check(p.decoderRoute==RawDecoderRoute.LIBRAW_NATIVE&&p.pixelLayout==RawPixelLayout.BAYER_2X2&&
                                p.processedBitsPerSample==16&&!p.halfSizeRequested&&p.outputSubsampleStep==1)
                            check(framing.validatesCapturedRaw(raw.width,raw.height,CameraDngMetadata.read(file),true){false})
                            rawResultToLinearImage(raw,32768).use{image->
                                val (crop,detail)=geometry(image.width,image.height,framing,square)
                                var overview:Bitmap?=null;var detailBitmap:Bitmap?=null;var returned=false
                                try{
                                    checkpoint()
                                    val o=sampledDisplayRegionBitmap(image,crop,960).also{overview=it}
                                    checkpoint()
                                    val d=displayRegionBitmap(image,detail){checkpoint()}.also{detailBitmap=it}
                                    checkpoint()
                                    Frame(o,d,crop,image.width,image.height,detail).also{returned=true}
                                }finally{if(!returned){overview?.recycle();detailBitmap?.recycle()}}
                            }
                        }
                    }
                }
            }finally{if(scratch.exists())scratch.delete()}
        }
}

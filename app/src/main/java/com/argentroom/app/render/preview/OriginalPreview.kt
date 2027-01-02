/* Argentroom for Android — shared, crop-aligned compare frame. GPLv3. */
package com.argentroom.app.render

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue

/**
 * Metadata for the single *already displayed* original. A look change may reuse its
 * pixels, but a decode replacement or a different pixel rectangle must not. Keep no
 * image lease or decoded allocation here; composition still owns the published Bitmap.
 */
internal class OriginalPreview private constructor(
    val bitmap: Bitmap,
    private val identity: DecodedSourceCache.FrameIdentity,
    private val referenceIdentity:DecodedSourceCache.FrameIdentity,
    private val referenceDecode:GradeCache.DecodeKey,
    val includesArtisticBalance:Boolean,
    private val region: CropBox,
    private val key: GradeCache.Key,
) {
    /** A cancelled native render can have populated the grade cache before publication. */
    fun canRegrade(next: GradeCache.Key): Boolean =
        !identity.retired && !bitmap.isRecycled && key == next

    // Main-thread stamp only. A grade-only edit can reuse this wrapper. A draft, a
    // failed settle, or a new edit still in its debounce period must not lend old pixels.
    private var settledRevision by mutableLongStateOf(0L)

    fun markSettled(revision: Long) { settledRevision = revision }

    /** Only evidence for the actual current rendered source and input choice.
     * It must never make controls from an old photo available on a new one. */
    fun jpegHdrEvidence(uri:String?,kind:String,baseOnly:Boolean):JpegHdrInputEvidence=
        if(settledRevision>0&&!identity.retired&&!bitmap.isRecycled&&kind=="PHOTO"&&
            key.decode.uri==uri&&key.decode.kind==kind&&key.decode.jpegBaseOnly==baseOnly)
            identity.jpegHdrEvidence else JpegHdrInputEvidence.UNKNOWN

    fun proofFrame(uri: String, revision: Long): DecodedSourceCache.FrameIdentity? =
        identity.takeIf {
            revision > 0L && revision == settledRevision && key.decode.uri == uri &&
                !it.retired && !bitmap.isRecycled
        }

    /** Registered linear source rectangle shown by the exact before image.
     * Only a fully settled generation can authorize a new gray-point pick.
     * No Bitmap or decoded buffer is pinned by this metadata. */
    fun graySamplingAnchor(uri:String?,kind:String,revision:Long):GraySamplingAnchor?=
        GraySamplingAnchor(identity,region,key.decode,revision,key.engineParams.io.crop,
            key.engineParams.io.cropCenter,key.engineParams.io.cropSize).takeIf{
            revision>0&&settledRevision==revision&&key.decode.uri==uri&&key.decode.kind==kind&&
                !identity.retired&&!bitmap.isRecycled
        }

    companion object {
        fun prepare(
            source: DecodedSourceCache.Lease,
            key: GradeCache.Key,
            visible: OriginalPreview?,
            checkpoint: () -> Unit = {},
        ): OriginalPreview {
            checkpoint()
            // The active render lease is still the proof identity used by
            // the film/paper contact sheets. The comparison pixels, however,
            // originate from the separately pinned neutral base when admitted.
            val original=source.originalImage
            val reference=source.originalIdentity
            val box=beforeFrameBox(original,key.engineParams)
            val exactDisplay=source.neutralDisplay?.takeIf{it.covers(box)}
            val independent=reference!==source.identity||exactDisplay!=null
            val normalized=key.decode.copy(creativeTemp=0f,creativeTint=0f,filmBalance="")
            var referenceDecode=if(independent)normalized else key.decode
            var includes=source.originalIncludesArtisticBalance&&exactDisplay==null
            fun wrap(bitmap:Bitmap)=OriginalPreview(bitmap,source.identity,reference,
                referenceDecode,includes,box,key)
            fun canReuse()=visible!=null&&visible.referenceIdentity===reference&&!reference.retired&&
                !visible.bitmap.isRecycled&&visible.region==box&&visible.referenceDecode==referenceDecode&&
                visible.includesArtisticBalance==includes
            if(canReuse())return wrap(checkNotNull(visible).bitmap)
            if(exactDisplay!=null){
                // A copied region has the same source pixels, orientation,
                // color transform and exact engine crop as the full reference.
                try{return disposeOnFailure(exactDisplay.copyFor(box,checkpoint),Bitmap::recycle){wrap(it)}}
                catch(_:OutOfMemoryError){
                    // Never present a differently adjusted image as original.
                    includes=source.originalIncludesArtisticBalance;referenceDecode=key.decode
                    if(canReuse())return wrap(checkNotNull(visible).bitmap)
                }
            }
            return disposeOnFailure(
                displayRegionBitmap(original,box,checkpoint),Bitmap::recycle,
            ){wrap(it)}
        }
    }
}

internal data class GraySamplingAnchor(
    val frame:DecodedSourceCache.FrameIdentity,val region:CropBox,val decode:GradeCache.DecodeKey,val revision:Long,
    val crop:Boolean,val cropCenter:Pair<Float,Float>,val cropSize:Pair<Float,Float>,
)

/** Only a newly minted original belongs to a pending render; the visible one is borrowed. */
internal class SettledPreview(
    val before: OriginalPreview,
    val after: Bitmap,
    visible: OriginalPreview?,
) {
    private val ownsOriginal = before.bitmap !== visible?.bitmap

    fun discard() {
        if (!after.isRecycled) after.recycle()
        if (ownsOriginal && !before.bitmap.isRecycled) before.bitmap.recycle()
    }
}

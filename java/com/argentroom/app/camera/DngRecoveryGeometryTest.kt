// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

/** Metadata-only derivative: an actual public DNG mosaic, with a new EXIF
 * directory referring to identical original metadata and contradictory generic
 * PixelX/YDimension. Raw tile offsets and every old pixel byte remain intact. */
internal fun conflictingRecoveryExif(source:File,target:File){
    val bytes=source.readBytes()
    val order=if(bytes[0]==0x49.toByte())ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
    val b=ByteBuffer.wrap(bytes).order(order)
    fun u16(o:Int)=b.getShort(o).toInt() and 65535
    val root=b.getInt(4);val n=u16(root)
    val pointer=(0 until n).map{root+2+12*it}.single{u16(it)==34665}+8
    val existing=b.getInt(pointer);val count=u16(existing);require(count==18)
    val tags=(0 until count).map{val p=existing+2+12*it;bytes.copyOfRange(p,p+12)}.toMutableList()
    fun tagId(v:ByteArray)=ByteBuffer.wrap(v).order(order).getShort(0).toInt() and 65535
    require(tags.none{tagId(it) in setOf(40962,40963)})
    fun exif(tag:Int,value:Int)=ByteBuffer.allocate(12).order(order).putShort(tag.toShort()).putShort(4).putInt(1).putInt(value).array()
    tags+=exif(40962,8192);tags+=exif(40963,6144);tags.sortBy(::tagId)
    val append=(bytes.size+1) and -2
    val result=ByteBuffer.allocate(append+2+12*tags.size+4).order(order)
    result.put(bytes);result.putInt(pointer,append);result.position(append);result.putShort(tags.size.toShort())
    tags.forEach{result.put(it)};result.putInt(b.getInt(existing+2+12*count))
    target.writeBytes(result.array())
}
internal fun publicDngGeometryFixtures():File{
    val root=System.getenv("ARGENTROOM_DNG_CALIBRATION_FIXTURES")
    org.junit.Assume.assumeTrue("public originals supplied by dedicated CI",!root.isNullOrBlank())
    return File(requireNotNull(root))
}
internal fun shaGeometry(file:File):String=MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString(""){"%02x".format(it)}
class DngRecoveryGeometryTest{
    @Test fun trueSubIfdAndDefaultCropIgnoreGenericExifAndRejectMixedModes(){
        val root=publicDngGeometryFixtures()
        val original=root.resolve("indoor-merged.dng")
        val hash="351f17adc1ef738b9cb3405e6978531e9db3e893a4dde462cafa8b34d2c980e5"
        assertEquals(hash,shaGeometry(original))
        val derivative=File.createTempFile("conflicting-recovery-exif-",".dng")
        try{
            conflictingRecoveryExif(original,derivative)
            assertEquals("035d371d82a8d50fb017760fd2257fcf6e1e389180e442c18f280d8b9a36757e",shaGeometry(derivative))
            val expected=CameraDngRecoveryGeometry(4048 to 3044,4048 to 3036,4032 to 3020)
            assertEquals(expected,CameraDngRecoveryGeometry.read(original));assertEquals(expected,CameraDngRecoveryGeometry.read(derivative))
            val metadata=CameraDngMetadata.read(derivative)
            assertEquals(6,metadata.orientation);assertEquals(4.67f,metadata.focalMm!!,.001f)
            assertEquals(3020f/4032f,expected.uprightAspect(metadata.orientation)!!,0f)
            assertNull(expected.copy(rawOrientation=1).uprightAspect(6))
            assertTrue(expected.fullFrame(CameraRawFraming(3.4f,listOf(4048 to 3044),4.67f,true,6)))
            assertFalse(expected.fullFrame(CameraRawFraming(2f,listOf(8192 to 6144),4.67f,true,6)))
            val mixed=CameraDngRecoveryGeometry(8192 to 6144,4048 to 3044,4032 to 3020)
            assertFalse(mixed.fullFrame(CameraRawFraming(2f,listOf(8192 to 6144,4048 to 3044))))
            assertEquals(hash,shaGeometry(original))
            println("Actual DNG storage 4048x3044, active 4048x3036, default crop 4032x3020; EXIF-only derivative same CFA proof.")
        }finally{derivative.delete()}
    }
    @Test fun trueIPhoneBayerSubIfdHasNoPrintedPreviewSize(){
        val file=publicDngGeometryFixtures().resolve("iphone_xs.dng")
        val hash="50bc64ee8cfbbfb6c0531e29ab428ff985506a16fe2d1d2e74656f21b54505f6"
        assertEquals(hash,shaGeometry(file))
        val x=checkNotNull(CameraDngRecoveryGeometry.read(file));assertEquals(4032 to 3024,x.storage)
        assertEquals(x.storage,x.active);assertEquals(x.storage,x.visible)
        assertEquals(4f/3f,x.uprightAspect(CameraDngMetadata.read(file).orientation)!!,0f)
        assertEquals(hash,shaGeometry(file))
    }

    @Test fun initialPrivateFrameOnlyReusesRealFullMosaicAndNeverOverridesDecoderRejection(){
        val root=publicDngGeometryFixtures()
        val source=root.resolve("indoor-merged.dng")
        val hash="351f17adc1ef738b9cb3405e6978531e9db3e893a4dde462cafa8b34d2c980e5"
        assertEquals(hash,shaGeometry(source))
        val requested=CameraRawFraming(3.4f,listOf(4048 to 3044),4.67f,true,6)
        val aspect=3020f/4032f
        val full=privateRawFrame(source,requested)
        assertEquals(requested,full.framing)
        assertEquals(aspect,full.actualAspect!!,0f)
        // Storage still describes a 12 MP mosaic, but the default crop is
        // already smaller. This is a metadata-only derivative of the actual
        // camera sample, not a claim another camera captured this crop.
        val crop=File.createTempFile("private-recipe-narrow-",".dng")
        val partial=File.createTempFile("private-recipe-truncated-",".dng")
        try{
            val original=source.readBytes()
            val b=ByteBuffer.wrap(original.copyOf()).order(ByteOrder.LITTLE_ENDIAN)
            val rootOffset=b.getInt(4)
            fun field(ifd:Int,tag:Int):Int=(0 until(b.getShort(ifd).toInt() and 65535))
                .map{ifd+2+12*it}.single{(b.getShort(it).toInt() and 65535)==tag}
            val raw=b.getInt(field(rootOffset,330)+8)
            val size=b.getInt(field(raw,50720)+8)
            assertEquals(4032,b.getInt(size));assertEquals(1,b.getInt(size+4))
            assertEquals(3020,b.getInt(size+8));assertEquals(1,b.getInt(size+12))
            b.putInt(size,1870);b.putInt(size+8,1510)
            crop.writeBytes(b.array())
            assertEquals(1870 to 1510,CameraDngRecoveryGeometry.read(crop)?.visible)
            assertEquals(1510f/1870f,privateRawFrame(crop,requested).actualAspect!!,0f)
            assertEquals(CameraRawFraming(),privateRawFrame(crop,requested).framing)
            // A known mismatch from the real decoder must be definitive.
            assertEquals(CameraRawFraming(),privateRawFrame(source,requested,aspect,
                allowRequestedCrop=false).framing)
            assertEquals(CameraRawFraming(),privateRawFrame(source,requested,4f/3f).framing)
            for(invalid in listOf(requested.copy(expectedFocalMm=6f),requested.copy(expectedOrientation=1),
                requested.copy(fullSizes=listOf(8192 to 6144)))){
                assertEquals(CameraRawFraming(),privateRawFrame(source,invalid).framing)
            }
            partial.writeBytes(original.copyOf(3072))
            assertNull(privateRawFrame(partial,requested).actualAspect)
            assertEquals(CameraRawFraming(),privateRawFrame(partial,requested).framing)
            assertEquals(hash,shaGeometry(source))
            println("Actual full RAW 3020 x 4032 upright; metadata-only narrow 1510 x 1870; no double crop.")
        }finally{crop.delete();partial.delete()}
    }
    private fun mosaic(little:Boolean,change:(ByteBuffer)->Unit={}):File{
        val count=15;val pixel=8+2+12*count+4
        val b=ByteBuffer.allocate(pixel+128*96*2).order(if(little)ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)
        b.put(0,if(little)0x49 else 0x4d);b.put(1,if(little)0x49 else 0x4d);b.putShort(2,42);b.putInt(4,8);b.putShort(8,count.toShort())
        fun tag(index:Int,id:Int,type:Int,n:Int,value:Int){val p=10+index*12;b.putShort(p,id.toShort());b.putShort(p+2,type.toShort());b.putInt(p+4,n)
            if(type==3&&n==1)b.putShort(p+8,value.toShort())else b.putInt(p+8,value)}
        tag(0,254,4,1,0);tag(1,256,4,1,128);tag(2,257,4,1,96);tag(3,258,3,1,16);tag(4,259,3,1,1);tag(5,262,3,1,32803)
        tag(6,273,4,1,pixel);tag(7,277,3,1,1);tag(8,278,4,1,96);tag(9,279,4,1,128*96*2)
        tag(10,33421,3,2,0);b.putShort(10+10*12+8,2);b.putShort(10+10*12+10,2)
        tag(11,33422,1,4,0);byteArrayOf(0,1,1,2).forEachIndexed{i,v->b.put(10+11*12+8+i,v)}
        tag(12,50706,1,4,0);b.put(10+12*12+8,1);b.put(10+12*12+9,4)
        tag(13,50719,3,2,0);tag(14,50720,3,2,0);b.putShort(10+14*12+8,128);b.putShort(10+14*12+10,96)
        change(b);return File.createTempFile("raw-recovery-mosaic-",".dng").also{it.writeBytes(b.array())}
    }
    @Test fun headerWithoutCompanionCannotReinstateAnUnprovenLogicalCrop() {
        // A genuine DNG-format CFA plane, not EXIF thumbnail geometry. The journal may
        // survive without the same-exposure JPEG through a late callback or process death.
        for (little in listOf(true, false)) {
            val source = mosaic(little) { b ->
                // Replace optional DefaultCropOrigin with an upright sensor orientation.
                val pos = 10 + 13 * 12
                b.putShort(pos, 274); b.putShort(pos + 2, 3); b.putInt(pos + 4, 1); b.putShort(pos + 8, 1)
            }
            try {
                val before = shaGeometry(source)
                val known = CameraRawFraming(2f, listOf(128 to 96), expectedOrientation=1)
                val provisional = known.copy(verifyCompanionField=true)
                val direct = privateRawFrame(source, known)
                assertEquals(known, direct.framing)
                val restored = privateRawFrame(source, provisional)
                assertEquals(4f / 3f, restored.actualAspect!!, 0f)
                assertEquals("Full-size IFD metadata cannot be used as missing same-shot pixel evidence",
                    CameraRawFraming(), restored.framing)
                assertEquals(before, shaGeometry(source))
            } finally { source.delete() }
        }
    }
    @Test fun malformedReducedOrAmbiguousGeometryCannotAuthorizeSecondCrop(){
        for(little in listOf(true,false)){
            fun check(change:(ByteBuffer)->Unit={},test:(File)->Unit){val f=mosaic(little,change);try{test(f)}finally{f.delete()}}
            val request=CameraRawFraming(2f,listOf(128 to 96))
            check{assertTrue(checkNotNull(CameraDngRecoveryGeometry.read(it)).fullFrame(request))}
            check({it.putShort(10+14*12+8,64)}){assertFalse(checkNotNull(CameraDngRecoveryGeometry.read(it)).fullFrame(request))}
            check({it.putInt(10+9*12+8,3)}){assertNull(CameraDngRecoveryGeometry.read(it))}
            check({it.putInt(10+6*12+8,-1)}){assertNull(CameraDngRecoveryGeometry.read(it))}
            check({it.putInt(10+15*12,8)}){assertNull(CameraDngRecoveryGeometry.read(it))} // IFD cycle
            check({it.putShort(10+11*12,33421.toShort())}){assertNull(CameraDngRecoveryGeometry.read(it))} // duplicate CFA tag
            check{f->f.writeBytes(f.readBytes().copyOf(500));assertNull(CameraDngRecoveryGeometry.read(f))}
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class CameraRawRegressionTest {
    private fun dng(little:Boolean,rootFocal:Int?,subFocal:Int?,orientation:Int=1,
                    invalid:Boolean=false):File{
        val b=ByteBuffer.allocate(144).order(if(little)ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)
        b.putShort(if(little)0x4949.toShort()else 0x4d4d.toShort());b.putShort(42);b.putInt(8)
        fun entry(tag:Int,type:Int,count:Int,value:()->Unit){
            b.putShort(tag.toShort());b.putShort(type.toShort());b.putInt(count);value()
        }
        b.putShort((2+(if(rootFocal!=null)1 else 0)+(if(subFocal!=null)1 else 0)).toShort())
        entry(274,3,1){b.putShort(orientation.toShort());b.putShort(0)}
        if(subFocal!=null)entry(34665,4,1){b.putInt(80)}
        if(rootFocal!=null)entry(37386,5,1){b.putInt(if(invalid)Int.MAX_VALUE else 110)}
        entry(50706,1,4){b.put(byteArrayOf(1,4,0,0))}
        b.putInt(0)
        if(subFocal!=null){
            b.position(80);b.putShort(1);entry(37386,5,1){b.putInt(122)};b.putInt(0)
            b.position(122);b.putInt(subFocal);b.putInt(100)
        }
        if(rootFocal!=null){b.position(110);b.putInt(rootFocal);b.putInt(100)}
        return File.createTempFile("camera-metadata",".dng").apply{writeBytes(b.array())}
    }
    @Test fun bothLegalFocalLocationsAndEndianAreAccepted(){
        for(little in listOf(true,false))for(pair in listOf(681 to null,null to 681,681 to 681)){
            dng(little,pair.first,pair.second,6).let{file->try{
                assertEquals(CameraDngMetadata(6.81f,6,false),CameraDngMetadata.read(file))
            }finally{file.delete()}}
        }
    }
    @Test fun malformedAndConflictingFocalNeverBecomeUnknownPermission(){
        for(file in listOf(dng(true,681,250),dng(false,681,null,invalid=true),dng(true,681,null,orientation=19))){
            try{assertTrue(CameraDngMetadata.read(file).malformed)}finally{file.delete()}
        }
        dng(true,null,null).let{file->try{
            assertEquals(CameraDngMetadata(null,1,false),CameraDngMetadata.read(file))
        }finally{file.delete()}}
    }
    @Test fun missingMetadataIsNotContradictoryButNeverProvesDoubleCrop(){
        val framing=CameraRawFraming(2f,listOf(4064 to 3056),6.81f,true,6)
        val absent=CameraDngMetadata(null,6,false)
        val real=CameraDngMetadata(6.81f,6,false)
        assertTrue(framing.validatesCapturedRaw(3056,4064,real,false){error("no proof necessary")})
        assertFalse(framing.validatesCapturedRaw(3056,4064,CameraDngMetadata(12f,6,false),false){true})
        assertFalse(framing.validatesCapturedRaw(1528,2032,real,false){true})
        assertFalse(framing.validatesCapturedRaw(3056,4064,absent,false){false})
        assertTrue(framing.validatesCapturedRaw(3056,4064,absent,false){true})
        assertFalse(framing.validatesCapturedRaw(3056,4064,absent,true){true})
        assertTrue(framing.copy(zoom=1f).validatesCapturedRaw(3056,4064,absent,false){error("unity never crops")})
        assertFalse(framing.copy(zoom=1f).validatesCapturedRaw(3056,4064,CameraDngMetadata(null,null,true),false){true})
        assertTrue(framing.provesUprightOrientation(6,3056,4064))
        assertFalse(framing.provesUprightOrientation(1,3056,4064))
        assertFalse(framing.provesUprightOrientation(6,4064,3056))
    }
    @Test fun logicalUnityMayUseActualBoundRawWithoutPhysicalMap(){
        fun plan(z:Float,automatic:Boolean,support:Boolean?)=planCameraSession(false,true,true,false,z,z,true,false,
            fixedRawFieldOfView=false,opticalRawSupport=support,automaticLogicalCamera=automatic)
        assertTrue(plan(1f,true,false).usesRawDevelop)
        assertFalse(plan(1f,false,false).usesRawDevelop)
        assertFalse(plan(2f,true,false).usesRawDevelop)
        assertFalse(plan(.6f,true,false).usesRawDevelop)
        assertTrue(plan(1f,true,null).usesRawDevelop)
        assertFalse(plan(2f,true,null).usesRawDevelop)
    }
    @Test fun explicitRawNeverPublishesACompanionJpegByItself(){
        val onlyJpeg=SpCameraCaptureResult(true,true,true)
        assertNull(onlyJpeg.saved(SpCameraCaptureResult.SavedImage.JPEG))
        assertEquals(SpCameraCaptureResult.Input.RETAIN_JPEG_ONLY,onlyJpeg.timeout())
        assertNull(onlyJpeg.saved(SpCameraCaptureResult.SavedImage.DNG))
        val rawFirst=SpCameraCaptureResult(true,true,true)
        assertNull(rawFirst.saved(SpCameraCaptureResult.SavedImage.DNG))
        assertEquals(SpCameraCaptureResult.Input.RETAIN_RAW_ONLY,rawFirst.error())
        val pair=SpCameraCaptureResult(true,true,true)
        assertNull(pair.saved(SpCameraCaptureResult.SavedImage.JPEG))
        assertEquals(SpCameraCaptureResult.Input.RAW,pair.saved(SpCameraCaptureResult.SavedImage.DNG))
        val explicitJpeg=SpCameraCaptureResult(false,false,false)
        assertEquals(SpCameraCaptureResult.Input.JPEG,explicitJpeg.saved(SpCameraCaptureResult.SavedImage.JPEG))
    }
    @Test fun uniformAndRepeatedTextureDoNotProveCrop(){
        val n=CameraGeometryMatch.GRID*CameraGeometryMatch.GRID
        assertFalse(CameraGeometryMatch.provesCrop(DoubleArray(n){1.0},DoubleArray(n){1.0},DoubleArray(n){1.0}))
        val a=DoubleArray(n){k-> kotlin.math.sin(k.toDouble()/3.0)+kotlin.math.cos((k%48).toDouble()/7)}
        assertFalse(CameraGeometryMatch.provesCrop(a,a,a))
    }
}

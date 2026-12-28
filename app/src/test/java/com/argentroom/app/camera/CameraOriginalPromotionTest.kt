// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import org.junit.Assert.*
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO

/** Real host files and hard links; injected syscall boundary failures model
 * the transaction, not a claim of physical power-loss or Android kernel testing. */
class CameraOriginalPromotionTest {
    private val stem="Argentroom_20261228_214243_000"
    private val request=SpCameraCaptureFiles.Request("fujifilm_velvia_100","CENTER_WEIGHTED",0f,true)
    private fun testDirectory(block:(File)->Unit){
        val dir=Files.createTempDirectory("ar-original-promotion").toFile()
        try{block(dir)}finally{dir.deleteRecursively()}
    }
    private fun capture(dir:File,io:CameraOriginalIo=JvmCameraOriginalIo)=
        SpCameraCaptureFiles(dir,stem,CameraOriginalPromotion(io)).also{it.prepare()}
    private fun hash(file:File)=file.inputStream().use{input->
        val digest=MessageDigest.getInstance("SHA-256")
        val chunk=ByteArray(65536)
        while(true){val n=input.read(chunk);if(n<0)break;digest.update(chunk,0,n)}
        digest.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
    }
    private fun actualJPEG(file:File,seed:Int):String{
        val img=BufferedImage(96,64,BufferedImage.TYPE_INT_RGB)
        try{
            for(y in 0 until img.height)for(x in 0 until img.width)
                img.setRGB(x,y,(((x+seed)%256) shl 16) or (((y*3+seed)%256) shl 8) or ((x+y+seed)%256))
            assertTrue(ImageIO.write(img,"JPEG",file))
        }finally{img.flush()}
        return hash(file)
    }
    private fun actualDNG(file:File):String{
        val input=System.getenv("ARGENTROOM_STRICT_RAW_FIXTURE")
        if(System.getenv("ARGENTROOM_STRICT_RAW_PROOF")!="1")org.junit.Assume.assumeTrue("Pinned CC0 DNG fixture",input!=null)
        val original=File(requireNotNull(input))
        val expected="50bc64ee8cfbbfb6c0531e29ab428ff985506a16fe2d1d2e74656f21b54505f6"
        assertEquals(expected,hash(original))
        original.copyTo(file)
        return expected
    }

    @Test fun actualRawPromotionPreservesOriginalBytesAndRecipeAcrossNewHandle()=testDirectory{dir->
        val c=capture(dir)
        val before=actualDNG(c.dng)
        c.enqueue(request);c.start()
        val sourceKey=JvmCameraOriginalIo.state(c.dng)
        assertEquals(c.original(true),c.retainDngOnly())
        assertFalse(c.dng.exists())
        assertEquals(sourceKey,JvmCameraOriginalIo.state(c.original(true)))
        assertEquals(before,hash(c.original(true)))
        val reopened=capture(dir)
        assertEquals(request,reopened.readInterrupted())
        assertEquals(c.original(true),reopened.retainDngOnly())
        assertEquals(before,hash(c.original(true)))
        assertEquals(listOf(c.original(true)),SpCameraCaptureFiles.retainedOriginals(dir,"Argentroom"))
    }

    @Test fun identicalConcurrentCompletedCallbacksConvergeWithoutReplacement()=testDirectory{dir->
        val c=capture(dir)
        val before=actualJPEG(c.jpeg,7)
        val inode=JvmCameraOriginalIo.state(c.jpeg)
        val start=CountDownLatch(1)
        val pool=Executors.newFixedThreadPool(6)
        try{
            val results=(0..23).map{pool.submit<File?>{assertTrue(start.await(10,TimeUnit.SECONDS));capture(dir).retainCompleted(false)}}
            start.countDown()
            for(result in results)assertEquals(c.original(false),result.get(20,TimeUnit.SECONDS))
        }finally{pool.shutdownNow()}
        assertFalse(c.jpeg.exists())
        assertEquals(inode,JvmCameraOriginalIo.state(c.original(false)))
        assertEquals(before,hash(c.original(false)))
    }

    @Test fun realDistinctExistingJpegIsNotACompletedCallbackAndCannotBeDiscarded()=testDirectory{dir->
        val c=capture(dir)
        val staged=actualJPEG(c.jpeg,9)
        val archived=actualJPEG(c.original(false),31)
        assertNotEquals(staged,archived)
        c.enqueue(request.copy(useDng=false));c.start()
        assertThrows(IOException::class.java){c.keepOriginal(false)}
        assertThrows(IOException::class.java){c.discard()}
        assertEquals(staged,hash(c.jpeg));assertEquals(archived,hash(c.original(false)))
        assertNotNull(c.readInterrupted())
    }

    @Test fun zeroByteTargetCannotReplaceANewOriginal()=testDirectory{dir->
        val c=capture(dir)
        val before=actualJPEG(c.jpeg,2)
        assertTrue(c.original(false).createNewFile())
        assertThrows(IOException::class.java){c.retainCompleted(false)}
        assertEquals(0L,c.original(false).length())
        assertEquals(before,hash(c.jpeg))
        assertThrows(IOException::class.java){c.discard()}
        assertEquals(before,hash(c.jpeg))
    }

    @Test fun rawSuccessCannotEraseConflictingJpegCompanionOrRecoveryRecord()=testDirectory{dir->
        val c=capture(dir)
        val stage=actualJPEG(c.jpeg,17);val existing=actualJPEG(c.original(false),40)
        val raw=actualDNG(c.dng)
        c.enqueue(request);c.start()
        assertThrows(IOException::class.java){c.keepOriginal(true)}
        assertEquals(raw,hash(c.original(true)))
        assertEquals(stage,hash(c.jpeg));assertEquals(existing,hash(c.original(false)))
        assertNotNull(c.readInterrupted())
    }

    @Test fun missingOrEmptyStageNeverCreatesArchiveName()=testDirectory{dir->
        val c=capture(dir)
        assertNull(c.retainCompleted(false))
        assertTrue(c.jpeg.createNewFile())
        assertNull(c.retainCompleted(false))
        assertFalse(c.original(false).exists())
        assertTrue(c.jpeg.exists())
    }

    @Test fun symbolicSourceOrTargetIsRefusedWithoutDeletingAnything()=testDirectory{dir->
        val c=capture(dir)
        val unrelated=File(dir,"separate").apply{writeText("unrelated")}
        Files.createSymbolicLink(c.jpeg.toPath(),unrelated.toPath())
        assertThrows(IOException::class.java){c.retainCompleted(false)}
        assertTrue(Files.isSymbolicLink(c.jpeg.toPath()))
        Files.delete(c.jpeg.toPath())
        val staged=actualJPEG(c.jpeg,13)
        Files.createSymbolicLink(c.original(false).toPath(),unrelated.toPath())
        assertThrows(IOException::class.java){c.retainCompleted(false)}
        assertEquals(staged,hash(c.jpeg))
        assertEquals("unrelated",unrelated.readText())
    }

    @Test fun linkedOriginalIsNotReportedReadyUntilDirectorySyncThenNewHandleRecovers()=testDirectory{dir->
        var failed=false
        val io=object:CameraOriginalIo by JvmCameraOriginalIo{
            override fun syncDirectory(path:File){
                if(path==dir&&!failed){failed=true;throw IOException("injected archive fsync failure")}
                JvmCameraOriginalIo.syncDirectory(path)
            }
        }
        val c=capture(dir,io)
        val before=actualDNG(c.dng);c.enqueue(request);c.start()
        assertThrows(IOException::class.java){c.retainDngOnly()}
        assertTrue(failed)
        assertTrue(Files.isSameFile(c.dng.toPath(),c.original(true).toPath()))
        assertEquals(before,hash(c.dng));assertEquals(before,hash(c.original(true)))
        assertEquals(request,c.readInterrupted())
        val recovered=capture(dir)
        assertEquals(c.original(true),recovered.retainDngOnly())
        assertFalse(c.dng.exists());assertEquals(before,hash(c.original(true)))
        assertEquals(request,recovered.readInterrupted())
    }

    @Test fun failureAfterDurableDestinationBeforeUnlinkKeepsBothNamesAndRetryConverges()=testDirectory{dir->
        val io=object:CameraOriginalIo by JvmCameraOriginalIo{
            override fun unlink(path:File){throw IOException("injected crash before unlink")}
        }
        val c=capture(dir,io);val before=actualJPEG(c.jpeg,1)
        assertThrows(IOException::class.java){c.retainCompleted(false)}
        assertTrue(Files.isSameFile(c.jpeg.toPath(),c.original(false).toPath()))
        assertEquals(before,hash(c.jpeg))
        assertEquals(c.original(false),capture(dir).retainCompleted(false));assertFalse(c.jpeg.exists())
        assertEquals(before,hash(c.original(false)))
    }

    @Test fun failureAfterUnlinkNeverReportsReadyAndRetryResyncsBothDirectories()=testDirectory{dir->
        val io=object:CameraOriginalIo by JvmCameraOriginalIo{
            override fun syncDirectory(path:File){
                if(path.name=="staging")throw IOException("injected staging fsync failure")
                JvmCameraOriginalIo.syncDirectory(path)
            }
        }
        val c=capture(dir,io);val before=actualJPEG(c.jpeg,2)
        assertThrows(IOException::class.java){c.retainCompleted(false)}
        assertFalse(c.jpeg.exists());assertEquals(before,hash(c.original(false)))
        val synced=mutableListOf<File>()
        val retry=object:CameraOriginalIo by JvmCameraOriginalIo{
            override fun syncDirectory(path:File){synced+=path;JvmCameraOriginalIo.syncDirectory(path)}
        }
        assertEquals(c.original(false),capture(dir,retry).retainCompleted(false))
        assertEquals(listOf(dir,c.jpeg.parentFile),synced)
        assertEquals(before,hash(c.original(false)))
    }

    @Test fun concurrentReplacementBetweenLinkAndCleanupKeepsBothIdentitiesPrivate()=testDirectory{dir->
        lateinit var added:File
        var replacement=""
        val io=object:CameraOriginalIo by JvmCameraOriginalIo{
            override fun linkNoReplace(source:File,target:File){
                JvmCameraOriginalIo.linkNoReplace(source,target)
                added=target
                // Independent wrong-owner inode, not a second name for the same file.
                Files.delete(source.toPath())
                replacement=actualJPEG(source,95)
            }
        }
        val c=capture(dir,io);val before=actualJPEG(c.jpeg,1)
        assertThrows(IOException::class.java){c.retainCompleted(false)}
        assertEquals(before,hash(added));assertEquals(replacement,hash(c.jpeg));assertNotEquals(before,replacement)
        assertThrows(IOException::class.java){capture(dir).retainCompleted(false)}
        assertThrows(IOException::class.java){capture(dir).discard()}
        assertEquals(before,hash(added));assertEquals(replacement,hash(c.jpeg))
    }
}

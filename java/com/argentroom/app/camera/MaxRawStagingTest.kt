// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import com.argentroom.app.camera.maxraw.MaxRawStaging
import com.argentroom.app.camera.maxraw.RawSize
import com.argentroom.app.camera.maxraw.rawDigestHex
import com.argentroom.app.camera.maxraw.verifyMaximumBayerDng
import com.argentroom.app.look.ColourIntent
import com.argentroom.app.look.FrameSpec
import com.argentroom.engine.ColorSpace
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.security.DigestOutputStream
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class MaxRawStagingTest {
    private val stem = "Argentroom_20261228_061728_123"
    private val dims = RawSize(32, 24)
    private val payload = ByteArray(1900) { (it*17).toByte() }

    private fun request(size: RawSize = dims, dedicated: Boolean = true) =
        SpCameraCaptureFiles.Request("kodak_portra_400", "MATRIX", .7f, true, appOnly = true,
            shotSettings = CameraShotSettings("kodak_portra_400", "kodak_2383",
                ColourIntent.CLASSIC, ColorSpace.SRGB, 95, FrameSpec.NONE, false, true, false,
                rawFraming = CameraRawFraming(3.4f, listOf(size.width to size.height), 6.4f, true)),
            dedicatedRawOnly = dedicated)

    private fun room(block: (File, SpCameraCaptureFiles, MaxRawStaging) -> Unit) {
        val dir = Files.createTempDirectory("maxraw-proof").toFile()
        try {
            val c = SpCameraCaptureFiles(dir, stem).apply { prepare() }
            block(dir, c, MaxRawStaging(c.dng))
        } finally { dir.deleteRecursively() }
    }

    private fun write(staging: MaxRawStaging, bytes: ByteArray = payload, size: RawSize = dims) {
        staging.begin()
        val digest = MessageDigest.getInstance("SHA-256")
        FileOutputStream(staging.part).use { file ->
            val hashing=DigestOutputStream(file,digest)
            hashing.write(bytes)
            hashing.flush()
            file.fd.sync()
        }
        staging.sealVerified(size,digest.digest().rawDigestHex())
    }

    @Test fun actualWriterCanPublishWithoutRereadingAndNoExtraCopyRemains() = room { _, capture, staging ->
        capture.recordShutter(request())
        write(staging)
        assertEquals(capture.dng, staging.publish())
        assertArrayEquals(payload, capture.dng.readBytes())
        assertFalse(staging.exists())
        assertEquals(request(),capture.readShutter())
        assertNull(capture.readQueued())
    }

    @Test fun restartAfterSealBeforeDngLinkRetainsExactlySameSourcePrivately() = room { dir, capture, staging ->
        capture.recordShutter(request())
        write(staging)
        val reopened = SpCameraCaptureFiles.previousCaptures(dir,"Argentroom",Long.MAX_VALUE).single()
        assertTrue(reopened.recoverMaximumRaw())
        assertArrayEquals(payload, reopened.dng.readBytes())
        assertFalse(reopened.hasMaximumRawStaging())
        assertNull(reopened.readQueued())
        val raw = reopened.retainAvailablePrivate(preferRaw = true)!!
        assertEquals(capture.original(true),raw)
        assertEquals(request(), reopened.readShutter())
        assertEquals(listOf(raw),SpCameraCaptureFiles.retainedOriginals(dir,"Argentroom"))
        assertArrayEquals(payload,raw.readBytes())
    }

    @Test fun restartAfterDngLinkOrAfterArchiveMoveDeduplicatesOnlyProvedSameBytes() {
        for (archived in listOf(false,true)) room { dir, capture, staging ->
            capture.recordShutter(request())
            write(staging)
            Files.createLink(capture.dng.toPath(),staging.part.toPath())
            val survivor=if (archived) capture.retainDngOnly() else capture.dng
            val reopened = SpCameraCaptureFiles.previousCaptures(dir,"Argentroom",Long.MAX_VALUE).single()
            assertTrue(reopened.recoverMaximumRaw())
            assertArrayEquals(payload,survivor.readBytes())
            assertFalse(reopened.hasMaximumRawStaging())
            assertEquals(0,SpCameraCaptureFiles.previousCaptures(dir,"Argentroom",Long.MAX_VALUE)
                .count { it.hasMaximumRawStaging() })
        }
    }

    @Test fun unknownOrAlteredBytesAndConflictingTargetStayPrivateAndDoNotOverwrite() {
        for (failure in 0..6) room { dir,capture,staging ->
            if(failure!=0) capture.recordShutter(if(failure==1) request(dedicated=false)
                else if(failure==2) request(RawSize(30,24)) else request())
            if(failure==3) {
                staging.begin()
                staging.part.writeBytes(payload)
            } else write(staging)
            if(failure==4) staging.part.writeBytes(payload.clone().also { it[0]=99 })
            if(failure==5) capture.dng.writeBytes(byteArrayOf(2,4,8))
            if(failure==6) staging.seal.writeText("version=1\nlength=1900")
            val partBefore=staging.part.readBytes()
            val reopened=SpCameraCaptureFiles.previousCaptures(dir,"Argentroom",Long.MAX_VALUE).single()
            assertFalse("failure $failure",reopened.recoverMaximumRaw())
            assertArrayEquals(partBefore,staging.part.readBytes())
            assertFalse(capture.original(true).exists())
            if(failure!=5) {
                assertFalse(capture.dng.exists())
                reopened.discard()
                assertArrayEquals(partBefore,staging.part.readBytes())
                if(failure in 1..4 || failure==6) assertNotNull(capture.readShutter())
            } else assertArrayEquals(byteArrayOf(2,4,8),capture.dng.readBytes())
            assertNull(capture.readQueued())
        }
    }

    @Test fun fsyncFailureAfterLinkLeavesProofForNextProcess() = room { dir,capture,_ ->
        var calls=0
        val stage = MaxRawStaging(capture.dng, syncDirectory={ if (++calls==2) error("simulated directory fsync failure") })
        capture.recordShutter(request())
        write(stage)
        assertTrue(runCatching { stage.publish() }.isFailure)
        assertTrue(capture.dng.exists())
        assertTrue(stage.seal.exists())
        assertTrue(stage.part.exists())
        val reopened=SpCameraCaptureFiles.previousCaptures(dir,"Argentroom",Long.MAX_VALUE).single()
        assertTrue(reopened.recoverMaximumRaw())
        assertFalse(reopened.hasMaximumRawStaging())
        assertArrayEquals(payload,capture.dng.readBytes())
    }

    @Test fun fullSizeRealUncompressedRawSurvivesInterruptionByteForByte() {
        val original=System.getenv("ARGENTROOM_UNCOMPRESSED_DNG")?.let(::File)
        assumeTrue("optional licensed 4208x3120 real DNG fixture",original?.isFile==true)
        val bytes=checkNotNull(original).readBytes()
        val realDims=RawSize(4208,3120)
        val pattern=listOf(2,1,1,0) // BGGR, directly recorded in this real DNG
        assertTrue(verifyMaximumBayerDng(original,realDims,pattern))
        assertTrue(bytes.size >= realDims.pixels*2)
        room { dir,capture,staging ->
            capture.recordShutter(request(realDims))
            write(staging,bytes,realDims)
            val reopened=SpCameraCaptureFiles.previousCaptures(dir,"Argentroom",Long.MAX_VALUE).single()
            assertTrue(reopened.recoverMaximumRaw())
            val retained=reopened.retainAvailablePrivate(preferRaw=true)!!
            assertEquals(capture.original(true),retained)
            assertEquals(request(realDims),reopened.readShutter())
            assertArrayEquals(bytes,retained.readBytes())
            assertTrue(verifyMaximumBayerDng(retained,realDims,pattern))
            assertFalse(staging.exists())
            assertArrayEquals(bytes,original.readBytes())
        }
    }
}

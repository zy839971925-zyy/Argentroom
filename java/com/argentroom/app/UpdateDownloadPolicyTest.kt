/*
 * Argentroom for Android — in-app update download policy. GPLv3.
 */
package com.argentroom.app

import com.argentroom.app.update.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.MessageDigest
import kotlinx.coroutines.async
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateDownloadPolicyTest {

    private val tag = "v0.12.0"
    private val asset = ApkAsset(
        name = AppUpdater.apkName(tag),
        downloadUrl = AppUpdater.apkDownloadUrl(tag),
        sizeBytes = 10,
        sha256 = UpdateVerifier.sha256Hex(ByteArray(10) { it.toByte() }),
    )

    @Test
    fun onlyTheCanonicalAssetMayStartADownload() {
        assertTrue(UpdateDownloadPolicy.isAllowedStart(asset, tag))
        assertFalse(UpdateDownloadPolicy.isAllowedStart(asset.copy(downloadUrl = "https://evil.test/x.apk"), tag))
        assertFalse(UpdateDownloadPolicy.isAllowedStart(asset, "v0.12.1"))
        assertFalse(UpdateDownloadPolicy.isAllowedStart(asset.copy(name = "other.apk"), tag))
    }

    @Test
    fun everyTransportIsMirroredAndRedirectsAreDisabled() {
        val routes = UpdateMirrors.packages(tag) + UpdateMirrors.notes(tag) +
            ReleaseChannel.entries.flatMap(UpdateMirrors::metadata)
        assertTrue(routes.isNotEmpty())
        for (uri in routes) {
            assertEquals("https", uri.scheme)
            assertNull(uri.userInfo)
            assertNull(uri.fragment)
            assertEquals(-1, uri.port)
            assertTrue(uri.host in setOf("gh-proxy.com", "gh-proxy.org", "ghproxy.net",
                "cdn.jsdelivr.net", "fastly.jsdelivr.net"))
            val connection = object : java.net.HttpURLConnection(uri.toURL()) {
                override fun connect() {}
                override fun disconnect() {}
                override fun usingProxy()=false
            }
            UpdateDownloadPolicy.configure(connection)
            assertFalse(connection.instanceFollowRedirects)
        }
        for (fake in listOf("/path","https://github.com", "v1.2.3#x","v1.2.3?a", "..", "v1.2.3/../../")) {
            assertTrue(runCatching { UpdateMirrors.notes(fake) }.isFailure)
            assertTrue(runCatching { UpdateMirrors.packages(fake) }.isFailure)
        }
    }

    @Test fun officialFallbackAloneMayFollowOneVerifiedCdnRedirect() = kotlinx.coroutines.runBlocking {
        val signed="https://release-assets.githubusercontent.com/github-production-release-asset/123/aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee?token=test"
        assertNotNull(UpdateDownloadPolicy.officialAssetRedirect(302,signed))
        for (bad in listOf(
            signed.replace("https:","http:"),
            signed.replace("release-assets.githubusercontent.com","release-assets.githubusercontent.com.invalid"),
            signed.replace("release-assets.githubusercontent.com","person@release-assets.githubusercontent.com"),
            signed.replace("/github-production-release-asset/","/elsewhere/"),
            signed.substringBefore("?"), signed+"#bad",
            signed.replace("githubusercontent.com","githubusercontent.com:443")
        )) assertNull(UpdateDownloadPolicy.officialAssetRedirect(302,bad))
        val dir=java.nio.file.Files.createTempDirectory("official-fallback").toFile()
        try {
            val tried=mutableListOf<String>()
            val result=UpdateDownloader(dir,kotlinx.coroutines.Dispatchers.IO).download(tag,asset,connectionFor={ uri ->
                tried.add(uri.host)
                object : java.net.HttpURLConnection(uri.toURL()) {
                    override fun connect(){}
                    override fun disconnect(){}
                    override fun usingProxy()=false
                    override fun getResponseCode()=if(uri.host=="release-assets.githubusercontent.com")200 else 302
                    override fun getHeaderField(name:String?)=if(name == "Location") signed else null
                    override fun getContentLengthLong()=10L
                    override fun getInputStream():InputStream=ByteArrayInputStream(ByteArray(10){it.toByte()})
                }
            }){}
            assertTrue(result is DownloadResult.Ok)
            assertEquals(listOf("gh-proxy.com","gh-proxy.org","ghproxy.net","github.com","release-assets.githubusercontent.com"),tried)
        } finally {dir.deleteRecursively()}
        Unit
    }

    @Test
    fun copyExactAcceptsOnlyTheDeclaredByteCount() {
        val bytes = ByteArray(10) { it.toByte() }
        val out = ByteArrayOutputStream()
        val progress = mutableListOf<Long>()
        val sha = UpdateDownloadPolicy.copyExact(ByteArrayInputStream(bytes), out, 10, onProgress = { progress += it })
        val expected = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertEquals(expected, sha)
        assertEquals(10L, progress.last())
        assertTrue(bytes.contentEquals(out.toByteArray()))

        assertNull(UpdateDownloadPolicy.copyExact(ByteArrayInputStream(bytes), ByteArrayOutputStream(), 9))
        assertNull(UpdateDownloadPolicy.copyExact(ByteArrayInputStream(bytes), ByteArrayOutputStream(), 11))
        assertNull(
            UpdateDownloadPolicy.copyExact(ByteArrayInputStream(bytes), ByteArrayOutputStream(), 10, keepGoing = { false }),
        )
        val stalled = object : InputStream() {
            override fun read(): Int = 0
            override fun read(b: ByteArray, off: Int, len: Int): Int = 0
        }
        assertNull(UpdateDownloadPolicy.copyExact(stalled, ByteArrayOutputStream(), 10))
    }

    @Test
    fun aCancelledAttemptStillReadingCannotDeleteTheAttemptThatReplacedIt() = kotlinx.coroutines.runBlocking {
        val dir = java.nio.file.Files.createTempDirectory("updater").toFile()
        val bytes = ByteArray(10) { it.toByte() }
        val firstReading = java.util.concurrent.CountDownLatch(1)
        val releaseFirst = java.util.concurrent.CountDownLatch(1)
        var calls = 0
        val downloader = UpdateDownloader(dir, kotlinx.coroutines.Dispatchers.IO) { uri ->
            val first = calls++ == 0
            object : java.net.HttpURLConnection(uri.toURL()) {
                override fun connect() {}
                override fun disconnect() {}
                override fun usingProxy() = false
                override fun getResponseCode() = 200
                override fun getContentLengthLong() = -1L
                override fun getInputStream(): InputStream =
                    if (!first) ByteArrayInputStream(bytes)
                    else object : InputStream() {
                        // The stale attempt: blocks mid-read, then returns a short body.
                        override fun read(): Int = -1
                        override fun read(b: ByteArray, off: Int, len: Int): Int {
                            firstReading.countDown()
                            releaseFirst.await()
                            return -1
                        }
                    }
            }
        }
        val stale = async(kotlinx.coroutines.Dispatchers.IO) { downloader.download(tag, asset) {} }
        firstReading.await()
        val fresh = downloader.download(tag, asset) {}
        releaseFirst.countDown()
        assertEquals(DownloadResult.Failed, stale.await())
        val file = (fresh as DownloadResult.Ok).file
        assertTrue("the replacement download survives the stale attempt's cleanup", file.isFile)
        assertTrue(bytes.contentEquals(file.readBytes()))
        dir.deleteRecursively()
        Unit
    }
    @Test fun verifiedBytesAreReusedAfterRestartButCorruptBytesAreNeverReturned() = kotlinx.coroutines.runBlocking {
        val dir=java.nio.file.Files.createTempDirectory("release-cache").toFile()
        try {
            val bytes=ByteArray(10){it.toByte()}; var requests=0
            fun loader() = UpdateDownloader(dir,kotlinx.coroutines.Dispatchers.IO) { uri ->
                requests++
                object : java.net.HttpURLConnection(uri.toURL()) {
                    override fun connect() {}; override fun disconnect() {}; override fun usingProxy()=false
                    override fun getResponseCode()=200; override fun getContentLengthLong()=bytes.size.toLong()
                    override fun getInputStream(): InputStream=ByteArrayInputStream(bytes)
                }
            }
            val first=loader().download(tag,asset){} as DownloadResult.Ok
            assertEquals(1,requests); assertEquals(first.file,loader().cached(tag,asset))
            assertEquals(first,loader().download(tag,asset){}); assertEquals(1,requests)
            first.file.writeBytes(ByteArray(10){ 127 }); assertNull(loader().cached(tag,asset))
            val replaced=loader().download(tag,asset){} as DownloadResult.Ok
            assertEquals(2,requests); assertTrue(bytes.contentEquals(replaced.file.readBytes()))
            val other=asset.copy(sha256="b".repeat(64))
            assertEquals(DownloadResult.Failed,loader().download(tag,other){})
        } finally { dir.deleteRecursively() }
        Unit
    }

    @Test fun aTransferLosingItsUnmeteredRoutePublishesNoApk() = kotlinx.coroutines.runBlocking {
        val dir=java.nio.file.Files.createTempDirectory("metered-cancel").toFile()
        try {
            val downloader=UpdateDownloader(dir,kotlinx.coroutines.Dispatchers.IO)
            var permit=true
            val result=downloader.download(tag,asset,connectionFor={uri ->
                object : java.net.HttpURLConnection(uri.toURL()) {
                    override fun connect() {}; override fun disconnect() {}; override fun usingProxy()=false
                    override fun getResponseCode()=200; override fun getContentLengthLong()=10L
                    override fun getInputStream(): InputStream=ByteArrayInputStream(ByteArray(10){it.toByte()})
                }
            },allowed={permit}) { permit=false }
            assertEquals(DownloadResult.Failed,result); assertTrue(dir.list().orEmpty().isEmpty())
        } finally { dir.deleteRecursively() }
        Unit
    }


    @Test fun proxyOnlyEvenAfterRedirectAndCorruptBody() = kotlinx.coroutines.runBlocking {
        val dir=java.nio.file.Files.createTempDirectory("mirror-transport").toFile()
        try {
            val tried=mutableListOf<String>()
            val result=UpdateDownloader(dir,kotlinx.coroutines.Dispatchers.IO).download(tag,asset,connectionFor={ uri ->
                tried.add(uri.host)
                object : java.net.HttpURLConnection(uri.toURL()) {
                    override fun connect() {}
                    override fun disconnect() {}
                    override fun usingProxy()=false
                    override fun getResponseCode():Int { assertFalse(instanceFollowRedirects);return if(tried.size==1)302 else 200 }
                    override fun getHeaderField(key:String?)=if(key == "Location") "https://release-assets.githubusercontent.com/signed" else null
                    override fun getContentLengthLong()=10L
                    override fun getInputStream(): InputStream=ByteArrayInputStream(ByteArray(10) { if(tried.size==2)0 else it.toByte() })
                }
            }){}
            assertTrue(result is DownloadResult.Ok)
            assertEquals(listOf("gh-proxy.com","gh-proxy.org","ghproxy.net"),tried)
            for(channel in ReleaseChannel.entries) assertEquals(tried.take(2),UpdateMirrors.metadata(channel).map{it.host})
            assertTrue(UpdateMirrors.notes(tag).all { it.host.endsWith(".jsdelivr.net") })
        } finally { dir.deleteRecursively() }
        Unit
    }
}

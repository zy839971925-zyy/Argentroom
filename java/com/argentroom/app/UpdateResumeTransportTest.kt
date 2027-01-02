// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import com.argentroom.app.update.*
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URI
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** The production transport must never publish tentative partial bytes. */
class UpdateResumeTransportTest {
    private val tag = "v0.12.0"
    private val bytes = ByteArray(128 * 1024) { (it * 31 + it / 7).toByte() }
    private val asset = ApkAsset(AppUpdater.apkName(tag), AppUpdater.apkDownloadUrl(tag),
        bytes.size.toLong(), UpdateVerifier.sha256Hex(bytes))
    private val offset = 84 * 1024
    private val suffixRange = "bytes $offset-${bytes.lastIndex}/${bytes.size}"

    private class Response(
        uri: URI, private val status: Int, private val length: Long,
        private val range: String? = null, private val encoding: String? = null,
        private val redirect: String? = null,
        private val onRequest: (String?) -> Unit = {},
        private val body: () -> InputStream = { ByteArrayInputStream(byteArrayOf()) },
    ) : HttpURLConnection(uri.toURL()) {
        override fun connect() {}
        override fun disconnect() {}
        override fun usingProxy() = false
        override fun getResponseCode(): Int {
            assertEquals("identity", getRequestProperty("Accept-Encoding"))
            assertFalse(instanceFollowRedirects)
            onRequest(getRequestProperty("Range"))
            return status
        }
        override fun getHeaderField(name: String?) = when(name) {
            "Content-Range" -> range
            "Content-Encoding" -> encoding
            "Location" -> redirect
            else -> null
        }
        override fun getContentLengthLong() = length
        override fun getInputStream() = body()
    }

    private fun interrupted(data: ByteArray) = object : ByteArrayInputStream(data) {
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (available() == 0) throw IOException("simulated broken socket")
            return super.read(b, off, len)
        }
    }

    private fun temporary(block: suspend (File) -> Unit) {
        runBlocking {
            val dir = Files.createTempDirectory("update-resume").toFile()
            try { block(dir) } finally { dir.deleteRecursively() }
        }
    }

    @Test fun brokenMirrorAndCorrectSuffixKeepProgressAndPublishExactWholeDigest() = temporary { dir ->
        val requested = mutableListOf<Pair<String, String?>>()
        val progress = mutableListOf<Long>()
        val downloader = UpdateDownloader(dir, Dispatchers.IO) { uri ->
            val record: (String?) -> Unit = { requested += uri.host to it }
            if (uri.host == "gh-proxy.com") Response(uri, 200, asset.sizeBytes, onRequest=record) {
                interrupted(bytes.copyOfRange(0, offset))
            } else Response(uri, 206, asset.sizeBytes-offset, suffixRange, onRequest=record) {
                ByteArrayInputStream(bytes.copyOfRange(offset, bytes.size))
            }
        }
        val ready = downloader.download(tag, asset, onProgress={progress += it}) as DownloadResult.Ok
        assertArrayEquals(bytes, ready.file.readBytes())
        assertEquals(listOf("gh-proxy.com" to null, "gh-proxy.org" to "bytes=$offset-"), requested)
        assertTrue(progress.zipWithNext().all { (a,b) -> a < b })
        assertEquals(asset.sizeBytes, progress.last())
        assertArrayEquals(arrayOf(ready.file.name), dir.list())
    }

    @Test fun rangeIgnoredRestartsProgressAndNeverConcatenatesFullBodies() = temporary { dir ->
        val progress = mutableListOf<Long>()
        var requests = 0
        val result = UpdateDownloader(dir, Dispatchers.IO) { uri ->
            val first = requests++ == 0
            Response(uri, 200, asset.sizeBytes,
                onRequest={ assertEquals(if(first) null else "bytes=$offset-", it) }) {
                ByteArrayInputStream(if(first) bytes.copyOfRange(0,offset) else bytes)
            }
        }.download(tag,asset,onProgress={progress += it}) as DownloadResult.Ok
        assertEquals(2, requests)
        assertArrayEquals(bytes, result.file.readBytes())
        assertEquals(listOf(offset.toLong(), 0L), progress.windowed(2).first { it[1] == 0L })
    }

    @Test fun corruptedPrefixCannotPoisonAnOtherwiseHealthyNextMirror() = temporary { dir ->
        var requests = 0
        val progress = mutableListOf<Long>()
        val result = UpdateDownloader(dir, Dispatchers.IO) { uri ->
            when(requests++) {
                0 -> Response(uri, 200, asset.sizeBytes) {
                    interrupted(ByteArray(offset) { 99.toByte() })
                }
                1 -> Response(uri, 206, asset.sizeBytes-offset, suffixRange,
                    onRequest={assertEquals("bytes=$offset-", it)}) {
                    ByteArrayInputStream(bytes.copyOfRange(offset, bytes.size))
                }
                else -> Response(uri, 200, asset.sizeBytes, onRequest={assertNull(it)}) {
                    assertEquals("gh-proxy.org", uri.host)
                    ByteArrayInputStream(bytes)
                }
            }
        }.download(tag,asset,onProgress={progress += it}) as DownloadResult.Ok
        assertEquals(3, requests)
        assertArrayEquals(bytes,result.file.readBytes())
        assertTrue(progress.contains(0L))
        assertEquals(1,dir.list()?.size)
    }

    @Test fun invalidRangesAndEncodedSuffixesGetOneCleanRetryWithoutReadingBody() {
        for ((wrongRange,wrongEncoding) in listOf(
            null to null,
            "bytes 0-${bytes.lastIndex}/${bytes.size}" to null,
            "bytes $offset-${bytes.lastIndex}/9999" to null,
            "bytes $offset-${bytes.lastIndex}/*" to null,
            suffixRange to "gzip",
        )) temporary { dir ->
            var requests = 0
            var invalidBodyRead = false
            val result = UpdateDownloader(dir, Dispatchers.IO) { uri ->
                when(requests++) {
                    0 -> Response(uri,200,asset.sizeBytes){interrupted(bytes.copyOfRange(0,offset))}
                    1 -> Response(uri,206,asset.sizeBytes-offset,wrongRange,wrongEncoding) {
                        invalidBodyRead = true
                        ByteArrayInputStream(byteArrayOf())
                    }
                    else -> Response(uri,200,asset.sizeBytes,onRequest={assertNull(it)}){ByteArrayInputStream(bytes)}
                }
            }.download(tag,asset, onProgress={}) as DownloadResult.Ok
            assertEquals(3, requests)
            assertFalse("invalid suffix must not be read", invalidBodyRead)
            assertArrayEquals(bytes,result.file.readBytes())
        }
    }

    @Test fun suffixCanPassOnlyTheValidatedOfficialCdnRedirect() = temporary { dir ->
        val hosts = mutableListOf<String>()
        val signed = "https://release-assets.githubusercontent.com/github-production-release-asset/123/aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee?token=test"
        val result = UpdateDownloader(dir,Dispatchers.IO){uri ->
            hosts += uri.host
            when(uri.host) {
                "gh-proxy.com" -> Response(uri,200,asset.sizeBytes){interrupted(bytes.copyOfRange(0,offset))}
                "gh-proxy.org","ghproxy.net" -> Response(uri,302,0,redirect=signed)
                "github.com" -> Response(uri,302,0,redirect=signed,onRequest={assertEquals("bytes=$offset-",it)})
                "release-assets.githubusercontent.com" -> Response(uri,206,asset.sizeBytes-offset,
                    suffixRange,onRequest={assertEquals("bytes=$offset-",it)}){ByteArrayInputStream(bytes.copyOfRange(offset,bytes.size))}
                else -> error("unexpected host")
            }
        }.download(tag,asset,onProgress={}) as DownloadResult.Ok
        assertEquals(listOf("gh-proxy.com","gh-proxy.org","ghproxy.net","github.com","release-assets.githubusercontent.com"),hosts)
        assertArrayEquals(bytes,result.file.readBytes())
    }

    @Test fun cancellationAndOversizedOrShortFinalBodyNeverPublishAnyPartial() {
        for (cancel in listOf(true,false)) temporary { dir ->
            var permit = true
            var requests = 0
            val result = UpdateDownloader(dir,Dispatchers.IO){uri ->
                if(requests++==0) Response(uri,200,asset.sizeBytes){interrupted(bytes.copyOfRange(0,offset))}
                else Response(uri,206,-1,suffixRange){
                    ByteArrayInputStream(bytes.copyOfRange(offset,bytes.size) + 17.toByte())
                }
            }.download(tag,asset,allowed={permit},onProgress={if(cancel)permit=false})
            assertEquals(DownloadResult.Failed,result)
            assertTrue(dir.list().orEmpty().isEmpty())
            if(cancel)assertEquals(1,requests)
        }
    }
    @Test(timeout = 30_000) fun realLoopbackSocketResumesWithoutRetransmittingPrefix() = temporary { dir ->
        // Real HTTP framing and a deliberately truncated response, entirely on
        // localhost with synthetic bytes. Test-only injection maps the fixed
        // production route identities; no real mirror or APK is contacted.
        val payload = ByteArray(8*1024*1024) { (it*31+17*(it/7)).toByte() }
        val identity = asset.copy(sizeBytes=payload.size.toLong(),sha256=UpdateVerifier.sha256Hex(payload))
        val cut = 5*1024*1024
        val wire = AtomicLong(0)
        val requests = java.util.Collections.synchronizedList(mutableListOf<String?>())
        val server = HttpServer.create(InetSocketAddress("127.0.0.1",0),0)
        server.createContext("/gh-proxy.com") { ex ->
            try {
                requests += ex.requestHeaders.getFirst("Range")
                ex.responseHeaders.add("Connection","close")
                ex.sendResponseHeaders(200,identity.sizeBytes)
                ex.responseBody.write(payload,0,cut)
                ex.responseBody.flush()
                wire.addAndGet(cut.toLong())
            } finally { runCatching { ex.responseBody.close() }; ex.close() }
        }
        server.createContext("/gh-proxy.org") { ex ->
            try {
                val range = ex.requestHeaders.getFirst("Range")
                requests += range
                if(range != "bytes=$cut-") {
                    ex.sendResponseHeaders(400,-1); return@createContext
                }
                ex.responseHeaders.add("Content-Range","bytes $cut-${payload.lastIndex}/${payload.size}")
                ex.sendResponseHeaders(206,(payload.size-cut).toLong())
                ex.responseBody.use {
                    it.write(payload,cut,payload.size-cut)
                    wire.addAndGet((payload.size-cut).toLong())
                }
            } finally { ex.close() }
        }
        server.start()
        try {
            val progress = mutableListOf<Long>()
            val result = UpdateDownloader(dir,Dispatchers.IO){uri ->
                URI("http://127.0.0.1:${server.address.port}/${uri.host}").toURL().openConnection() as HttpURLConnection
            }.download(tag,identity,onProgress={progress += it}) as DownloadResult.Ok
            assertArrayEquals(payload,result.file.readBytes())
            assertEquals(listOf(null,"bytes=$cut-"),requests.toList())
            assertEquals(payload.size.toLong(),wire.get())
            assertTrue(progress.zipWithNext().all { (a,b) -> a<b })
        } finally { server.stop(0) }
    }

}

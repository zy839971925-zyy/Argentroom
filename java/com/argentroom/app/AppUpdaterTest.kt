/*
 * Argentroom for Android — unit tests for the update check. GPLv3.
 * Semver compare, response policy, release notes and APK-asset acceptance; plain JVM.
 */
package com.argentroom.app

import com.argentroom.app.update.*
import java.io.ByteArrayInputStream
import java.io.InputStream
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {

    @Test fun mirrorFreshnessAndDigestDisagreementAreHandledWithoutRepeatingTheFirstReply() {
        fun info(tag:String, notes:String="", digest:Char?='a'):UpdateInfo = UpdateInfo(
            tag,"2.0.3",AppUpdater.releasePageUrl(tag),AppUpdater.isNewer("2.0.3",tag),
            notes,digest?.let { ApkAsset(AppUpdater.apkName(tag),AppUpdater.apkDownloadUrl(tag),22_000_000L,it.toString().repeat(64)) })
        val cached = info("v2.0.3","old")
        val current = info("v2.0.4","fresh")
        assertEquals(current,AppUpdater.chooseMirroredRelease(listOf(cached,current)))
        assertEquals(current,AppUpdater.chooseMirroredRelease(listOf(current,cached)))
        assertEquals(current,AppUpdater.chooseMirroredRelease(listOf(current.copy(notes=""),current)))
        assertEquals(current,AppUpdater.chooseMirroredRelease(listOf(current.copy(apk=null),current)))
        assertNull(AppUpdater.chooseMirroredRelease(listOf(current,current.copy(apk=current.apk!!.copy(sha256="b".repeat(64)))))!!.apk)
        assertEquals(null,AppUpdater.chooseMirroredRelease(emptyList()))
        assertEquals("v2.0.5",AppUpdater.chooseMirroredRelease(listOf(current,info("v2.0.5",digest=null)))!!.latestTag)
        kotlinx.coroutines.runBlocking {
            val seen=mutableListOf<String>()
            val latest=AppUpdater.checkMirrors(ReleaseChannel.STABLE) {
                seen.add(it.host)
                if(it.host=="gh-proxy.com") cached else current
            }
            assertEquals(current,latest)
            assertEquals(2,seen.size)
        }
    }

    @Test fun canonicalApiIsOnlyUsedWhenNeitherMirrorCanAnswer() = kotlinx.coroutines.runBlocking {
        val cached = UpdateInfo("v2.0.3","2.0.3",AppUpdater.releasePageUrl("v2.0.3"),false)
        val called = mutableListOf<String>()
        assertEquals(cached.copy(mirrorNegativeUnconfirmed=true),AppUpdater.checkReleaseTransports(ReleaseChannel.STABLE) {
            called.add(it.host)
            if(it.host=="gh-proxy.org") cached else null
        })
        assertEquals(setOf("gh-proxy.org","gh-proxy.com"),called.toSet())
        // A manual check distinguishes two reachable-but-stale mirrors from no update.
        val fresh = cached.copy(latestTag = "v2.0.4", isNewer = true)
        assertEquals(fresh, AppUpdater.checkReleaseTransports(ReleaseChannel.STABLE, { fresh }) { cached })
        assertEquals(cached.copy(mirrorNegativeUnconfirmed=true),
            AppUpdater.checkReleaseTransports(ReleaseChannel.STABLE, { null }) { cached })
        assertEquals(cached,AppUpdater.checkReleaseTransports(ReleaseChannel.STABLE,{ cached }){cached})
        called.clear()
        assertEquals(cached,AppUpdater.checkReleaseTransports(ReleaseChannel.STABLE) {
            called.add(it.host)
            if(it.host=="api.github.com")cached else null
        })
        assertEquals("api.github.com",called.last())
        assertEquals(3,called.size)
        called.clear()
        val tag="v2.0.4"
        val conflicted=AppUpdater.checkReleaseTransports(ReleaseChannel.STABLE, { error("Conflict must not consult origin") }) {
            called.add(it.host)
            val digest = if(it.host=="gh-proxy.com") "a" else "b"
            UpdateInfo(tag,"2.0.3",AppUpdater.releasePageUrl(tag),true,apk=ApkAsset(
                AppUpdater.apkName(tag),AppUpdater.apkDownloadUrl(tag),22_000_000L,digest.repeat(64)))
        }
        assertEquals(2,called.size)
        assertNull(conflicted!!.apk)
        assertFalse(conflicted.completeMetadata)
        assertTrue(conflicted.metadataConflict)
    }

    @Test fun correctedV2UsesOneCanonicalStableAssetForBothOldVersionsWithoutAnUpdateLoop() {
        val tag="v2.0.1"
        val apk="Argentroom-v2.0.1.apk"
        val url="https://github.com/zy839971925-zyy/Argentroom/releases/download/v2.0.1/$apk"
        // Metadata fixture, not a claim to possess the as-yet unsigned release.
        val body=org.json.JSONObject(validBody(tag=tag)).put("assets",org.json.JSONArray().put(
            apkAsset(name=apk,url=url,size=22_387_411L,digest="sha256:"+"b".repeat(64))
        )).toString().toByteArray(Charsets.UTF_8)
        for(current in listOf("1.4.9","2.0.0","2.0.1")){
            val info=AppUpdater.evaluateResponse(current,200,"application/json",body.size.toLong(),ByteArrayInputStream(body))!!
            assertEquals(current!="2.0.1",info.isNewer)
            assertEquals(tag,info.latestTag)
            if(info.isNewer){
                val asset=info.apk!!
                assertEquals(apk,asset.name);assertEquals(url,asset.downloadUrl)
                assertTrue(UpdateDownloadPolicy.isAllowedStart(asset,tag))
            }
        }
    }

    @Test fun newerByPatchMinorMajor() {
        assertTrue(AppUpdater.isNewer("0.5.0", "v0.5.1"))
        assertTrue(AppUpdater.isNewer("0.5.0", "v0.6.0"))
        assertTrue(AppUpdater.isNewer("0.5.0", "v1.0.0"))
    }

    @Test fun sameOrOlderIsNotNewer() {
        assertFalse(AppUpdater.isNewer("0.5.0", "v0.5.0"))
        assertFalse(AppUpdater.isNewer("0.5.0", "v0.4.9"))
        assertFalse(AppUpdater.isNewer("1.0.0", "v0.9.9"))
    }

    @Test fun tolerantOfPrefixAndShortForms() {
        assertTrue(AppUpdater.isNewer("v0.5", "0.5.1"))      // missing patch = 0
        assertFalse(AppUpdater.isNewer("0.5.0", "0.5.0-rc1")) // pre-release core equal
    }

    @Test fun unparseableIsNotNewer() {
        assertFalse(AppUpdater.isNewer("0.5.0", "nightly"))
        assertFalse(AppUpdater.isNewer("weird", "v9.9.9"))
    }

    @Test
    fun validStableReleaseMetadataIsAcceptedForTheCanonicalBrowserPage() {
        val info = response(
            body = """{
                "tag_name":"v0.9.1",
                "html_url":"https://github.com/zy839971925-zyy/Argentroom/releases/tag/v0.9.1",
                "draft":false,
                "prerelease":false
            }""".trimIndent(),
        )

        assertNotNull(info)
        assertEquals("v0.9.1", info!!.latestTag)
        assertTrue(info.isNewer)
        assertEquals(info.releaseUrl, AppUpdater.browserTarget(info))
    }

    @Test
    fun redirectWrongMediaTypeAndOversizedBodiesFailClosed() {
        val valid = validBody()
        assertNull(response(status = 302, body = valid))
        assertNull(response(contentType = "text/html", body = valid))
        assertNull(response(declaredLength = AppUpdater.MAX_RESPONSE_BYTES + 1L, body = valid))
        assertNull(
            AppUpdater.evaluateResponse(
                currentVersion = "0.9.0",
                statusCode = 200,
                contentType = "application/json",
                declaredLength = -1L,
                body = ByteArrayInputStream(ByteArray(AppUpdater.MAX_RESPONSE_BYTES + 1)),
            ),
        )
    }

    @Test
    fun malformedUtf8AndNonProgressingBodiesFailClosed() {
        assertNull(
            AppUpdater.evaluateResponse(
                currentVersion = "0.9.0",
                statusCode = 200,
                contentType = "application/json",
                declaredLength = -1L,
                body = ByteArrayInputStream(byteArrayOf(0xc3.toByte(), 0x28)),
            ),
        )
        assertNull(
            AppUpdater.evaluateResponse(
                currentVersion = "0.9.0",
                statusCode = 200,
                contentType = "application/json",
                declaredLength = -1L,
                body = object : InputStream() {
                    override fun read(): Int = 0
                    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = 0
                },
            ),
        )
    }

    @Test
    fun maliciousReleaseMetadataCannotChooseAHostPathOrChannel() {
        val badBodies = listOf(
            validBody(url = "http://github.com/zy839971925-zyy/Argentroom/releases/tag/v0.9.1"),
            validBody(url = "https://github.com.evil.test/zy839971925-zyy/Argentroom/releases/tag/v0.9.1"),
            validBody(url = "https://user@github.com/zy839971925-zyy/Argentroom/releases/tag/v0.9.1"),
            validBody(url = "https://github.com/zy839971925-zyy/another-repo/releases/tag/v0.9.1"),
            validBody(url = "https://github.com/zy839971925-zyy/Argentroom/releases/tag/v9.9.9"),
            validBody(url = "https://github.com/zy839971925-zyy/Argentroom/releases/tag/v0.9.1?download=1"),
            validBody(tag = "nightly"),
            validBody(tag = "v${"9".repeat(1_000)}.1.1"),
            validBody(draft = true),
            validBody(prerelease = true),
        )

        badBodies.forEach { assertNull(it, response(body = it)) }
    }

    @Test
    fun browserHandoffRevalidatesEvenCallerConstructedUpdateInfo() {
        val hostile = UpdateInfo(
            latestTag = "v9.9.9",
            currentVersion = "0.9.0",
            releaseUrl = "https://attacker.test/fake.apk",
            isNewer = true,
        )

        assertNull(AppUpdater.browserTarget(hostile))
    }

    @Test
    fun releaseNotesAreKeptWithoutHtmlCommentsAndBounded() {
        val info = response(
            body = withExtras(notes = "<!-- argentroom-release-run:v2:abc -->\r\n## Highlights\r\n- One"),
        )!!
        assertEquals("## Highlights\n- One", info.notes)

        val long = response(body = withExtras(notes = "x".repeat(AppUpdater.MAX_NOTES_CHARS + 50)))!!
        assertTrue(long.notes.length <= AppUpdater.MAX_NOTES_CHARS + 2)
        assertTrue(long.notes.endsWith("…"))

        assertEquals("", response(body = validBody())!!.notes)
    }

    @Test
    fun theCanonicalApkAssetIsAccepted() {
        val info = response(body = withExtras(assets = listOf(apkAsset())))!!
        val apk = info.apk!!
        assertEquals("Argentroom-v0.9.1.apk", apk.name)
        assertEquals(
            "https://github.com/zy839971925-zyy/Argentroom/releases/download/v0.9.1/Argentroom-v0.9.1.apk",
            apk.downloadUrl,
        )
        assertEquals(21_341_655L, apk.sizeBytes)
        assertEquals("a".repeat(64), apk.sha256)
        // Never select instrumentation, even if a maintainer attaches it by accident.
        val withTestApk = response(
            body = withExtras(
                assets = listOf(
                    apkAsset(
                        name = "Argentroom-v0.9.1-engine-boundary-androidTest.apk",
                        url = "https://github.com/zy839971925-zyy/Argentroom/releases/download/v0.9.1/" +
                            "Argentroom-v0.9.1-engine-boundary-androidTest.apk",
                    ),
                    apkAsset(),
                ),
            ),
        )!!
        assertEquals("Argentroom-v0.9.1.apk", withTestApk.apk!!.name)
        // Missing or malformed digests permit a release page, not an APK download.
        assertNull(response(body = withExtras(assets = listOf(apkAsset(digest = "md5:abc"))))!!.apk)
    }

    @Test
    fun canonicalReleaseIsInstallableAlongsideSourceAndChecksums() {
        val root = "https://github.com/zy839971925-zyy/Argentroom/releases"
        val tag = "v1.3.0"
        val name = "Argentroom-$tag.apk"
        val url = "$root/download/$tag/$name"
        val source = "Argentroom-$tag-libraw-source-relink.zip"
        val assets = org.json.JSONArray()
            .put(apkAsset(name = source, url = "$root/download/$tag/$source"))
            .put(apkAsset(name = "SHA256SUMS.txt", url = "$root/download/$tag/SHA256SUMS.txt"))
            .put(apkAsset(name = name, url = url, size = 52_000_000L))
        val body = org.json.JSONObject(validBody(tag = tag)).put("assets", assets)
        val info = response(body = body.toString())!!
        val apk = info.apk!!
        assertEquals(name, apk.name)
        assertEquals(url, apk.downloadUrl)
        assertEquals("$root/tag/$tag", AppUpdater.browserTarget(info))
    }

    @Test
    fun upstreamAttributionDoesNotAuthorizeUpstreamUpdates() {
        val upstream = "https://github.com/thetechgeekko/Spektrafilm-android"
        assertNull(response(body = validBody(url = "$upstream/releases/tag/v0.9.1")))
        val upstreamAsset = apkAsset(url = "$upstream/releases/download/v0.9.1/Argentroom-v0.9.1.apk")
        assertNull(response(body = withExtras(assets = listOf(upstreamAsset)))!!.apk)
    }

    @Test
    fun anApkAssetThatIsNotExactlyTheReleaseApkFallsBackToTheReleasePage() {
        val base = "https://github.com/zy839971925-zyy/Argentroom/releases/download"
        val bad = listOf(
            listOf(apkAsset(url = "https://evil.test/Argentroom-v0.9.1.apk")),
            listOf(apkAsset(url = "http://github.com/zy839971925-zyy/Argentroom/releases/download/v0.9.1/Argentroom-v0.9.1.apk")),
            listOf(apkAsset(url = "$base/v9.9.9/Argentroom-v0.9.1.apk")),
            listOf(apkAsset(url = "$base/v0.9.1/Argentroom-v0.9.1.apk?x=1")),
            listOf(apkAsset(name = "Argentroom-v0.9.2.apk")),
            listOf(apkAsset(size = 0)),
            listOf(apkAsset(size = AppUpdater.MAX_APK_BYTES + 1)),
            listOf(apkAsset(state = "starter")),
            listOf(apkAsset(), apkAsset()),
        )
        bad.forEach { assets ->
            val info = response(body = withExtras(assets = assets))
            assertNotNull(info)
            assertNull(assets.toString(), info!!.apk)
        }
    }

    @Test
    fun webLatestRedirectFallbackAcceptsOnlyCanonicalStableRelease() {
        val valid = AppUpdater.evaluateLatestRedirect(
            currentVersion = "1.3.14",
            statusCode = 302,
            location = "https://github.com/zy839971925-zyy/Argentroom/releases/tag/v1.4.1",
        )
        assertNotNull(valid)
        assertEquals("v1.4.1", valid!!.latestTag)
        assertTrue(valid.isNewer)
        assertNull(valid.apk)
        assertEquals(
            "https://github.com/zy839971925-zyy/Argentroom/releases/tag/v1.4.1",
            AppUpdater.browserTarget(valid),
        )

        val same = AppUpdater.evaluateLatestRedirect(
            currentVersion = "1.4.1",
            statusCode = 302,
            location = "https://github.com/zy839971925-zyy/Argentroom/releases/tag/v1.4.1",
        )
        assertNotNull(same)
        assertFalse(same!!.isNewer)

        assertNull(AppUpdater.evaluateLatestRedirect("1.3.14", 200, "https://github.com/zy839971925-zyy/Argentroom/releases/tag/v1.4.1"))
        assertNull(AppUpdater.evaluateLatestRedirect("1.3.14", 302, "http://github.com/zy839971925-zyy/Argentroom/releases/tag/v1.4.1"))
        assertNull(AppUpdater.evaluateLatestRedirect("1.3.14", 302, "https://evil.test/zy839971925-zyy/Argentroom/releases/tag/v1.4.1"))
        assertNull(AppUpdater.evaluateLatestRedirect("1.3.14", 302, "https://github.com/zy839971925-zyy/Argentroom/releases/tag/v1.4.1?foo=bar"))
        assertNull(AppUpdater.evaluateLatestRedirect("1.3.14", 302, "https://github.com/zy839971925-zyy/Argentroom/releases/tag/nightly"))
        assertNull(AppUpdater.evaluateLatestRedirect("1.3.14", 302, null))
    }

    @Test fun officialFeedFallbackKeepsMarkdownStructureOnlyForExactTagAndRejectsExternalEntities() {
        val tag = "v0.9.1"
        val url = AppUpdater.releasePageUrl(tag)
        val entry = """<entry><link rel="alternate" href="$url"/><content type="html">&lt;h2&gt;中文&lt;/h2&gt;&lt;ul&gt;&lt;li&gt;修复 &amp;amp; 性能&lt;/li&gt;&lt;/ul&gt;</content></entry>"""
        val xml = """<feed xmlns="http://www.w3.org/2005/Atom">$entry</feed>"""
        val notes = ReleaseWebFallback.atomNotes(xml,tag)!!
        assertTrue(notes.contains("## 中文")); assertTrue(notes.contains("- 修复 & 性能"))
        assertNull(ReleaseWebFallback.atomNotes(xml,"v0.9.2"))
        assertNull(ReleaseWebFallback.atomNotes(xml.replace(url,"https://evil.test/other"),tag))
        assertNull(ReleaseWebFallback.atomNotes("""<!DOCTYPE feed SYSTEM "file:///etc/passwd">$xml""",tag))
        assertNull(ReleaseWebFallback.atomNotes(xml.replace(entry,entry+entry),tag))
    }

    @Test fun webAssetFallbackRequiresUniqueExactLinkAndDigestInTheSameAssetRow() {
        val tag="v0.9.1"
        val path=java.net.URI(AppUpdater.apkDownloadUrl(tag)).rawPath
        val a="a".repeat(64); val b="b".repeat(64)
        val good="""<li><a href="$path">APK</a><span>sha256:$a</span><clipboard-copy value="sha256:$a"/></li>"""
        assertEquals(a, ReleaseWebFallback.assetDigest(good,tag))
        assertNull(ReleaseWebFallback.assetDigest(good+good,tag))
        assertNull(ReleaseWebFallback.assetDigest(good.replace(path,"https://evil.test/fake.apk"),tag))
        assertNull(ReleaseWebFallback.assetDigest(good.replace("value=\"sha256:$a", "value=\"sha256:$b"),tag))
        assertNull(ReleaseWebFallback.assetDigest("""<li><a href="$path">APK</a></li><li>sha256:$a</li>""",tag))
        assertNotNull(AppUpdater.evaluateLatestRedirect("0.9.0",302,
            "/zy839971925-zyy/Argentroom/releases/tag/v0.9.1"))
    }

    @Test fun betaIncludesStableAndPrereleaseButNeverDraftsForeignOrAmbiguousAssets() {
        fun release(tag: String, beta: Boolean = true, draft: Boolean = false): org.json.JSONObject =
            org.json.JSONObject(validBody(tag = tag, prerelease = beta, draft = draft))
                .put("assets", org.json.JSONArray().put(apkAsset(name = AppUpdater.apkName(tag),
                    url = AppUpdater.apkDownloadUrl(tag))))
        fun select(vararg entries: org.json.JSONObject): UpdateInfo? {
            val body = org.json.JSONArray(entries.toList()).toString().toByteArray()
            return AppUpdater.evaluateBetaResponse("1.4.6", 200, "application/json", body.size.toLong(),
                ByteArrayInputStream(body))
        }
        val stable = release("v1.4.6", false)
        val beta = release("v1.4.10")
        val foreign = release("v9.0.0").put("html_url", "https://github.com/other/project/releases/tag/v9.0.0")
        val invalid = release("v7.0.0").put("assets", org.json.JSONArray())
        val draft = release("v8.0.0", draft = true)
        val duplicate = release("v6.0.0")
        val suffix = release("v10.0.0-nightly")
        val result = select(beta, release("v1.4.9"), stable, foreign, invalid, draft, duplicate, duplicate, suffix)!!
        assertEquals("v1.4.10", result.latestTag)
        assertTrue(result.prerelease); assertTrue(result.isNewer)
        assertEquals(AppUpdater.apkName("v1.4.10"), result.apk!!.name)
        assertEquals("v1.4.10", select(beta)!!.latestTag) // prerelease-only listing
        assertFalse(select(stable)!!.prerelease) // stable fallback in the list
        assertEquals("v1.5.0", select(beta, release("v1.5.0", false))!!.latestTag)
        assertNull(select(draft, foreign, invalid, duplicate, duplicate, suffix))
        assertFalse(select(release("v1.4.6"))!!.isNewer) // identical promotion needs no install
        assertNull(response(body = beta.toString())) // Stable endpoint never accepts beta
    }

    @Test fun betaResponsesAreBoundedAndCannotAuthorizeOverflowTagsOrMissingDigest() {
        fun evaluate(bytes: ByteArray, length: Long = bytes.size.toLong(), type: String = "application/json") =
            AppUpdater.evaluateBetaResponse("1.4.6", 200, type, length, ByteArrayInputStream(bytes))
        val empty = "[]".toByteArray()
        assertNull(evaluate(empty, AppUpdater.MAX_BETA_RESPONSE_BYTES + 1L))
        assertNull(evaluate(ByteArray(AppUpdater.MAX_BETA_RESPONSE_BYTES + 1), -1L))
        assertNull(evaluate(empty, type = "text/html"))
        assertNull(evaluate("[${(0..AppUpdater.BETA_PAGE_SIZE).joinToString(",") { "{}" }}]".toByteArray()))
        assertFalse(AppUpdater.validTag("v2147483648.1.0"))
        assertEquals(1, AppUpdater.compareVersions("v1.4.10", "v1.4.9"))
        assertEquals(0, AppUpdater.compareVersions("v1.4.10", "1.4.10"))
    }

    private fun apkAsset(
        name: String = "Argentroom-v0.9.1.apk",
        url: String = "https://github.com/zy839971925-zyy/Argentroom/releases/download/v0.9.1/Argentroom-v0.9.1.apk",
        size: Long = 21_341_655L,
        state: String = "uploaded",
        digest: String = "sha256:" + "a".repeat(64),
    ): org.json.JSONObject = org.json.JSONObject()
        .put("name", name)
        .put("browser_download_url", url)
        .put("size", size)
        .put("state", state)
        .put("digest", digest)

    private fun withExtras(
        notes: String? = null,
        assets: List<org.json.JSONObject> = emptyList(),
    ): String = org.json.JSONObject(validBody()).apply {
        if (notes != null) put("body", notes)
        put("assets", org.json.JSONArray(assets))
    }.toString()

    private fun response(
        status: Int = 200,
        contentType: String? = "application/json; charset=utf-8",
        declaredLength: Long? = null,
        body: String,
    ): UpdateInfo? {
        val bytes = body.toByteArray(Charsets.UTF_8)
        return AppUpdater.evaluateResponse(
            currentVersion = "0.9.0",
            statusCode = status,
            contentType = contentType,
            declaredLength = declaredLength ?: bytes.size.toLong(),
            body = ByteArrayInputStream(bytes),
        )
    }

    private fun validBody(
        tag: String = "v0.9.1",
        url: String = "https://github.com/zy839971925-zyy/Argentroom/releases/tag/$tag",
        draft: Boolean = false,
        prerelease: Boolean = false,
    ): String = """{
        "tag_name":"$tag",
        "html_url":"$url",
        "draft":$draft,
        "prerelease":$prerelease
    }""".trimIndent()
}

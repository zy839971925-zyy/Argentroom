/* Argentroom direct distribution policy tests. GPL-3.0-only. */
package com.argentroom.app
import com.argentroom.app.update.*
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

class UpdateDistributionTest {
    @Test fun aPendingConfirmationIsConsumedOnceOnlyByItsLiveSession() {
        val q = InstallApprovalQueue<String>()
        q.offer(8, "unsolicited"); assertNull(q.pending.value)
        q.begin(8); q.offer(8, "real"); val first = q.pending.value!!
        q.offer(8, "duplicate"); assertSame(first, q.pending.value)
        q.begin(9); assertNull(q.take(first)); q.end(8)
        q.offer(8, "old"); assertNull(q.pending.value)
        q.offer(9, "next"); val second = q.pending.value!!
        assertEquals("next", q.take(second)); assertNull(q.take(second))
        q.offer(9, "replay"); assertNull(q.pending.value)
        q.end(9); assertFalse(q.isCurrent(9))
    }

    @Test fun onlyOfficialGitHubPackageAndCompletePermissionDeclarationMayNetwork() {
        val d = UpdateDistribution
        fun allowed(marked:Boolean=true,play:Boolean=false,pkg:String=d.PACKAGE,cert:Set<String> = setOf(d.OFFICIAL_CERT),
            p:Set<String> = d.permissions) = d.allows(marked,play,pkg,cert,p)
        assertTrue(allowed())
        assertFalse(allowed(marked=false)); assertFalse(allowed(play=true)); assertFalse(allowed(pkg="other"))
        assertFalse(allowed(cert=setOf("test"))); assertFalse(allowed(cert=setOf(d.OFFICIAL_CERT,"test")))
        d.permissions.forEach { assertFalse(allowed(p=d.permissions-it)) }
    }
    @Test fun cacheDescriptorCannotOverrideRepositoryAndCannotRequestMalformedOrCurrentVersions() {
        val tag="v1.3.11"; val d=PreparedRelease(tag,400,"a".repeat(64))
        assertEquals(AppUpdater.apkDownloadUrl(tag),d.info("1.3.10")?.apk?.downloadUrl)
        listOf(d.copy(tag="../bad"),d.copy(tag="v1.3.10"),d.copy(tag="v1.3.9"),
            d.copy(tag="v1.3.11-beta"),d.copy(size=-1),d.copy(size=AppUpdater.MAX_APK_BYTES+1),d.copy(sha="x")
        ).forEach { assertNull(it.info("1.3.10")) }
    }
    @Test fun releaseMustShipArm64NativePayloadAndMustFitTheDevice() {
        val f=File.createTempFile("update-policy","apk")
        val libs=listOf("libspektra.so","libsfraw.so","libsfpng.so","libsftiff.so")
        fun make(paths:List<String>, architecture:Int=183){ZipOutputStream(f.outputStream()).use { z ->
            for (path in paths) { z.putNextEntry(ZipEntry(path)); z.write(ByteArray(20).apply {
                byteArrayOf(127,69,76,70,2,1).copyInto(this); this[18]=architecture.toByte()
            }); z.closeEntry() }
        }}
        try {
            val a=libs.map { "lib/arm64-v8a/$it" }
            make(a); assertTrue(UpdateDistribution.compatible(f,arrayOf("arm64-v8a", "armeabi-v7a")))
            assertFalse(UpdateDistribution.compatible(f,arrayOf("armeabi-v7a")))
            make(a,62); assertFalse(UpdateDistribution.compatible(f,arrayOf("arm64-v8a")))
            make(a.drop(1)); assertFalse(UpdateDistribution.compatible(f,arrayOf("arm64-v8a")))
            make(a+"lib/x86_64/libspektra.so"); assertFalse(UpdateDistribution.compatible(f,arrayOf("arm64-v8a")))
            f.writeText("broken"); assertFalse(UpdateDistribution.compatible(f,arrayOf("arm64-v8a")))
        } finally { f.delete() }
    }
}

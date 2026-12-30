// SPDX-License-Identifier: GPL-3.0-only
package com.argentroom.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.argentroom.app.update.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ExternalApkHandoffTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val uri get() = Uri.parse("content://${context.packageName}.officialapk/verified/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa/Argentroom.apk")

    @Test fun preferredAppUsesAndroidResolutionAndOnlyOneTemporaryReadGrant() {
        val i = ExternalApkInstaller.intent(context, uri, InstallerRoute.ANDROID_DEFAULT, "Choose")
        assertEquals(Intent.ACTION_VIEW, i.action)
        assertNull(i.component); assertNull(i.`package`)
        assertEquals(ExternalApkInstaller.MIME, i.type)
        assertEquals(uri, i.data)
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, i.flags)
        assertEquals(1, i.clipData!!.itemCount)
        assertEquals(uri, i.clipData!!.getItemAt(0).uri)
    }
    @Test fun alwaysAskUsesChooserEvenWhenAndroidHasAPreferredHandler() {
        val chooser = ExternalApkInstaller.intent(context, uri, InstallerRoute.ALWAYS_ASK, "Choose")
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val inner = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(Intent.ACTION_VIEW, inner.action)
        assertEquals(uri, inner.data)
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, inner.flags)
    }
    @Test fun uriOnlyRepresentsOurImmutableScopedFileAndNeverThePrivateArchive() {
        val candidates = listOf(uri.toString().replace("officialapk","other"), uri.toString()+"?folder=all",
            uri.toString().replace("Argentroom.apk","other.apk"), "file:///tmp/update.apk", "https://example.com/test.apk")
        for (candidate in candidates) assertFalse(ExternalApkInstaller.validUri(context, Uri.parse(candidate)))
        assertTrue(ExternalApkInstaller.validUri(context, uri))
    }
    @Test fun preparedFileProviderHandoffReadsTheSameBytesAndNeverExposesPrivatePaths() {
        val authority = context.packageName + ".officialapk"
        val info = android.content.pm.ProviderInfo().apply {
            this.authority = authority; name = OfficialApkProvider::class.java.name
            packageName = context.packageName; applicationInfo = context.applicationInfo
            exported = false; grantUriPermissions = true
            metaData = android.os.Bundle().apply { putInt("android.support.FILE_PROVIDER_PATHS", R.xml.official_apk_paths) }
        }
        org.robolectric.Shadows.shadowOf(context.packageManager).addOrUpdateProvider(info)
        val provider = OfficialApkProvider()
        provider.attachInfo(context, info)
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(authority, provider)
        val content = ByteArray(8192) { (it * 7).toByte() }
        val tag = "v2.0.2"
        val digest = UpdateVerifier.sha256Hex(content)
        val asset = ApkAsset(AppUpdater.apkName(tag), AppUpdater.apkDownloadUrl(tag), content.size.toLong(), digest)
        val root = java.io.File(context.noBackupFilesDir, "updater").also { it.mkdirs() }
        val source = java.io.File(root, "$tag-$digest.apk").apply { writeBytes(content) }
        val output = Uri.parse(requireNotNull(ExternalApkInstaller.prepare(context, source, tag, asset)))
        assertEquals(output.toString(), ExternalApkInstaller.prepare(context, source, tag, asset))
        assertTrue(ExternalApkInstaller.validUri(context, output))
        assertArrayEquals(content, requireNotNull(context.contentResolver.openInputStream(output)).use { it.readBytes() })
        assertTrue(runCatching { provider.openFile(output, "rw").close() }.isFailure)
        assertTrue(runCatching { provider.delete(output, null, null) }.isFailure)
        val unrelated = java.io.File(context.cacheDir, "original-photo.dng").apply { writeBytes(content) }
        assertNull(ExternalApkInstaller.prepare(context, unrelated, tag, asset))
    }
    @Test fun preferenceRemembersRouteNotAnInventoryOfInstalledApps() {
        val p = context.getSharedPreferences("route-test", 0)
        p.edit().clear().commit()
        assertEquals(InstallerRoute.ALWAYS_ASK, SharedUpdatePrefs(p).installerRoute)
        SharedUpdatePrefs(p).installerRoute = InstallerRoute.ANDROID_DEFAULT
        assertEquals(InstallerRoute.ANDROID_DEFAULT, SharedUpdatePrefs(p).installerRoute)
        assertEquals(setOf("installer_route"), p.all.keys)
    }
}

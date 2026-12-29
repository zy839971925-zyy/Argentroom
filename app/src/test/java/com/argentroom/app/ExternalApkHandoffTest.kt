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
    private val uri get() = Uri.parse("content://${context.packageName}.officialapk/verified/99a440c4-4a8d-49f6-9428-e00f72b81d58/Argentroom.apk")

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
    @Test fun preferenceRemembersRouteNotAnInventoryOfInstalledApps() {
        val p = context.getSharedPreferences("route-test", 0)
        p.edit().clear().commit()
        assertEquals(InstallerRoute.ALWAYS_ASK, SharedUpdatePrefs(p).installerRoute)
        SharedUpdatePrefs(p).installerRoute = InstallerRoute.ANDROID_DEFAULT
        assertEquals(InstallerRoute.ANDROID_DEFAULT, SharedUpdatePrefs(p).installerRoute)
        assertEquals(setOf("installer_route"), p.all.keys)
    }
}

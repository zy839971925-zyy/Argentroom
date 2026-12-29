// SPDX-License-Identifier: GPL-3.0-only
// Disposable AVD source overlay; never part of an ordinary APK.
package com.argentroom.app.update

import android.app.Activity
import android.os.Bundle
import android.os.Process
import android.net.Uri
import android.util.Log
import android.widget.TextView
import java.io.File

class InstallerHandoffProbeActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val route = InstallerRoute.valueOf(requireNotNull(intent.getStringExtra("route")))
        val label = TextView(this).apply { text = "APK handoff test: no installation will be attempted" }
        setContentView(label)
        // The runner supplies a real public, independently apksigner- and digest-verified
        // ARM64 APK as a transport fixture. The x86 test build cannot install it.
        Thread {
            runCatching {
                val tag = "v2.0.1"
                val digest = requireNotNull(intent.getStringExtra("sha256"))
                val count = intent.getLongExtra("size", -1)
                val asset = ApkAsset(AppUpdater.apkName(tag), AppUpdater.apkDownloadUrl(tag), count, digest)
                val root = File(noBackupFilesDir, "updater").also { check(it.isDirectory || it.mkdirs()) }
                val source = File(root, "$tag-$digest.apk")
                val existed = source.exists()
                if (!existed) {
                    assets.open("test-only-official.apk").use { input ->
                        source.outputStream().use { out ->
                            check(UpdateDownloadPolicy.copyExact(input, out, count) == digest)
                        }
                    }
                }
                // Verify content again even when reusing.
                check(source.inputStream().use { input -> UpdateDownloadPolicy.copyExact(input,
                    object : java.io.OutputStream() { override fun write(b: Int) = Unit
                    override fun write(buf: ByteArray, offset: Int, length: Int) = Unit }, count) } == digest)
                val unrelated = File(cacheDir, "probe-original-photo.dng").apply { writeText("not shared") }
                check(ExternalApkInstaller.prepare(this, unrelated, tag, asset) == null)
                val uri = Uri.parse(requireNotNull(ExternalApkInstaller.prepare(this, source, tag, asset)))
                check(ExternalApkInstaller.canHandle(this, uri))
                val handoff = ExternalApkInstaller.intent(this, uri, route, "Select trusted test APK handler")
                val links = File(cacheDir, "official-installer/$digest").listFiles().orEmpty()
                check(links.size == 1 && links.single().length() == count)
                Log.i("InstallerSenderProbe", "READY uid=${Process.myUid()} route=$route reuse=$existed uri=$uri sha=$digest entries=${links.size}")
                runOnUiThread { startActivity(handoff) }
            }.onFailure { Log.e("InstallerSenderProbe", "FAIL", it); runOnUiThread { label.text = "Probe failed" } }
        }.start()
    }
}

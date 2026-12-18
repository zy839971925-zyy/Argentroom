/*
 * Argentroom — explicit distribution policy for updates. GPL-3.0-only.
 */
package com.argentroom.app.update

import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipFile

internal object UpdateDistribution {
    const val MARKER = "com.argentroom.app.GITHUB_UPDATES"
    const val PACKAGE = "com.argentroom.app"
    // Public SHA-256 fingerprint, identical to the one checked on GitHub at release.
    const val OFFICIAL_CERT = "9e872928865be610c16c5eae357ef37d167074bb368882df122ebb6c487592e4"
    val permissions = setOf("android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE",
        "android.permission.REQUEST_INSTALL_PACKAGES")

    fun allows(marked: Boolean, play: Boolean, packageName: String, signers: Set<String>, declared: Set<String>) =
        marked && !play && packageName == PACKAGE && signers == setOf(OFFICIAL_CERT) &&
            declared.containsAll(permissions)

    @Suppress("DEPRECATION")
    fun enabled(context: Context): Boolean = runCatching {
        val pm = context.packageManager
        val marked = pm.getApplicationInfo(context.packageName, PackageManager.GET_META_DATA)
            .metaData?.getBoolean(MARKER) == true
        if (!marked) return false
        val declared = pm.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions.orEmpty().toSet()
        allows(marked, UpdateInstaller.installedFromPlay(context), context.packageName,
            UpdateInstaller.installedSigners(context), declared)
    }.getOrDefault(false)

    /** Only the shipping single ABI is eligible. Don't hand an incompatible base APK to Android. */
    fun compatible(apk: File, deviceAbis: Array<String>): Boolean = runCatching {
        if ("arm64-v8a" !in deviceAbis) return false
        ZipFile(apk).use { zip ->
            val expected = setOf("libspektra.so", "libsfraw.so", "libsfpng.so", "libsftiff.so")
            val found = mutableSetOf<String>()
            val native = zip.entries()
            while (native.hasMoreElements()) {
                val e = native.nextElement()
                if (e.isDirectory || !e.name.startsWith("lib/") || !e.name.endsWith(".so")) continue
                val pieces = e.name.split('/')
                if (pieces.size != 3 || pieces[1] != "arm64-v8a" || !found.add(pieces[2])) return false
                // Match the release gate's ELF header check, not just a ZIP directory label.
                val header = ByteArray(20)
                zip.getInputStream(e).use { input -> java.io.DataInputStream(input).readFully(header) }
                if (!header.copyOfRange(0, 6).contentEquals(byteArrayOf(0x7f, 0x45, 0x4c, 0x46, 2, 1)) ||
                    header[18] != 183.toByte() || header[19] != 0.toByte()) return false
            }
            found.containsAll(expected)
        }
    }.getOrDefault(false)
}

/** A transfer is pinned to the validated unmetered network it started on; no cellular fallback. */
internal class UnmeteredUpdateRoute private constructor(
    private val manager: ConnectivityManager, private val network: Network,
) : AutoCloseable {
    private val available = AtomicBoolean(true)
    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onLost(lost: Network) { if (lost == network) available.set(false) }
        override fun onCapabilitiesChanged(changed: Network, caps: NetworkCapabilities) {
            if (changed == network && !permits(caps)) available.set(false)
        }
    }
    fun available() = available.get()
    fun open(uri: URI) = network.openConnection(uri.toURL()) as HttpURLConnection
    override fun close() { available.set(false); runCatching { manager.unregisterNetworkCallback(callback) } }

    companion object {
        private fun permits(caps: NetworkCapabilities?) = caps != null &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        fun acquire(context: Context): UnmeteredUpdateRoute? = runCatching {
            if (context.checkSelfPermission(android.Manifest.permission.ACCESS_NETWORK_STATE) !=
                PackageManager.PERMISSION_GRANTED) return null
            val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
            val net = cm.activeNetwork ?: return null
            if (!permits(cm.getNetworkCapabilities(net))) return null
            val route = UnmeteredUpdateRoute(cm, net)
            cm.registerNetworkCallback(NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED).build(), route.callback)
            if (cm.activeNetwork != net || !permits(cm.getNetworkCapabilities(net))) {
                route.close(); return null
            }
            route
        }.getOrNull()
    }
}

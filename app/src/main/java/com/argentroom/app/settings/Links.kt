/*
 * Argentroom for Android — external links + app metadata. GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * Centralizes the project URLs (source, issue tracker, author socials) and a helper
 * to open them with an ACTION_VIEW intent, plus a way to read the installed app
 * version without enabling BuildConfig (uses PackageManager).
 */
package com.argentroom.app.settings

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri

/** Project + author links used by Settings / About / onboarding. */
object Links {
    /** Argentroom's own GitHub repository ("owner/name"); the updater reads releases here. */
    const val REPOSITORY = "zy839971925-zyy/Argentroom"
    const val SOURCE = "https://github.com/$REPOSITORY/"
    const val RELEASES = "https://github.com/$REPOSITORY/releases"
    const val ISSUES = "https://github.com/$REPOSITORY/issues"
    const val NEW_ISSUE = "https://github.com/$REPOSITORY/issues/new"
    /** The Android app Argentroom derives from (GPLv3 §7(b) attribution). */
    const val UPSTREAM_ANDROID = "https://github.com/thetechgeekko/Spektrafilm-android"
    const val AUTHOR_GITHUB = "https://github.com/zy839971925-zyy"
    const val SUPPORT_EMAIL = "zy839971925@gmail.com"
    const val SPEKTRAFILM = "https://github.com/andreavolpato/spektrafilm"
    const val COLOUR_SCIENCE = "https://www.colour-science.org/"
    const val LIBRAW = "https://www.libraw.org/"
    const val LIBRAW_SOURCE = "https://github.com/LibRaw/LibRaw"
    const val LIBRAW_0222_ARCHIVE = "https://www.libraw.org/data/LibRaw-0.22.2.tar.gz"
    const val PIXLS = "https://pixls.us/"
    const val GPLV3 = "https://www.gnu.org/licenses/gpl-3.0.html"

    /** A deliberate click opens a local mail composer; no photo, log, message or
     * attachment is collected or sent by Argentroom. The owner sends it in their client. */
    fun openSupportEmail(ctx: Context): Boolean = runCatching {
        val intent = Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", SUPPORT_EMAIL, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
    }.isSuccess

    /** Open [url] in an external browser/handler. Safe to call from the UI thread. */
    fun open(ctx: Context, url: String) {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(intent)
        }
    }
}

/** The installed app version name (e.g. "0.9.0"), or "?" if unavailable. */
fun appVersionName(ctx: Context): String =
    runCatching {
        @Suppress("DEPRECATION")
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"
    }.getOrDefault("?")

/** The installed app version code, or 0 if unavailable. */
fun appVersionCode(ctx: Context): Long =
    runCatching {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            pi.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            pi.versionCode.toLong()
        }
    }.getOrDefault(0L)

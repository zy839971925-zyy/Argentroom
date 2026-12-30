// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.update

import com.argentroom.app.settings.Links
import java.net.URI

/** GitHub URLs identify a release. Only these fixed HTTPS transports may
 * carry requests. No URL from a response becomes a connection target. */
internal object UpdateMirrors {
    private val proxies = listOf("gh-proxy.com", "gh-proxy.org")
    private val downloads = proxies + "ghproxy.net"

    fun metadata(channel: ReleaseChannel): List<URI> {
        val path = if (channel == ReleaseChannel.BETA) "?per_page=${AppUpdater.BETA_PAGE_SIZE}" else "/latest"
        return proxies.map { URI("https://$it/https://api.github.com/repos/${Links.REPOSITORY}/releases$path") }
    }

    fun packages(tag: String): List<URI> {
        require(AppUpdater.validTag(tag))
        return downloads.map { URI("https://$it/${AppUpdater.apkDownloadUrl(tag)}") }
    }

    fun notes(tag: String): List<URI> {
        require(AppUpdater.validTag(tag))
        return listOf("cdn.jsdelivr.net", "fastly.jsdelivr.net").map {
            URI("https://$it/gh/${Links.REPOSITORY}@$tag/docs/releases/$tag.md")
        }
    }
}

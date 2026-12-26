/*
 * Argentroom for Android — legal-notice metadata tests. GPLv3.
 */
package com.argentroom.app

import com.argentroom.app.settings.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AboutLegalNoticeTest {
    @Test
    fun libRawDisclosureRecordsElectedDistributionRoute() {
        assertEquals("LGPL-2.1-only", LIBRAW_DISTRIBUTION_ROUTE)
        assertEquals(
            "LibRaw Android distribution route: LGPL-2.1-only.",
            LIBRAW_ROUTE_STATUS,
        )
        assertTrue(LIBRAW_LICENSE_STATUS.contains("offered upstream under a choice"))
        assertTrue(
            LIBRAW_LICENSE_STATUS.contains(
                "distributes it under the GNU Lesser General Public License version 2.1 only",
            ),
        )
        assertTrue(LIBRAW_LICENSE_STATUS.contains("bundled for provenance"))
        assertFalse(LIBRAW_LICENSE_STATUS.contains("GPLv3-compatible"))
    }

    @Test
    fun projectLegalLinksUseCanonicalRepository() {
        val canonicalRoot = "https://github.com/zy839971925-zyy/Argentroom"

        assertEquals("$canonicalRoot/", Links.SOURCE)
        assertEquals("$canonicalRoot/releases", Links.RELEASES)
        assertEquals("$canonicalRoot/issues", Links.ISSUES)
        assertEquals("$canonicalRoot/issues/new", Links.NEW_ISSUE)
        assertEquals("https://github.com/zy839971925-zyy", Links.AUTHOR_GITHUB)
        assertEquals("zy839971925@gmail.com", Links.SUPPORT_EMAIL)
        assertEquals("https://github.com/thetechgeekko/Spektrafilm-android", Links.UPSTREAM_ANDROID)
        assertEquals("https://github.com/andreavolpato/spektrafilm", Links.SPEKTRAFILM)
        assertTrue(Links.LIBRAW_SOURCE == "https://github.com/LibRaw/LibRaw")
        assertTrue(
            Links.LIBRAW_0222_ARCHIVE ==
                "https://www.libraw.org/data/LibRaw-0.22.2.tar.gz",
        )
    }

    @Test
    fun projectLegalDocumentsAreBundledForOfflineReview() {
        assertTrue(PROJECT_GPL_ASSET == "legal/argentroom/LICENSE.GPL-3.0")
        assertTrue(PROJECT_NOTICE_ASSET == "legal/argentroom/NOTICE.md")
    }
}

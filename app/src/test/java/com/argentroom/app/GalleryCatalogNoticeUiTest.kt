// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import android.net.Uri
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import com.argentroom.app.library.*
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.ui.SpektraTheme
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="zh-rCN-w320dp-h700dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GalleryCatalogNoticeUiTest {
    @get:Rule(order=0) val host=ComposeHostActivityRule()
    @get:Rule(order=1) val compose=createComposeRule()

    @Test fun actualIncompleteCatalogBannerOpensPickerAndDisappearsAfterFullOrRevokedListing(){
        RuntimeEnvironment.setFontScale(2f)
        val row=LibraryEntry("content://media/external/images/media/1","first.jpg","image/jpeg",1L,100L)
        var truncated=true
        var access=GalleryAccess.FULL
        val model=GalleryViewModel({ GalleryListing(listOf(row),emptyMap(),truncated) },{access},Dispatchers.Unconfined)
        var picks=0
        compose.setContent{
            SpektraTheme(dark=true,dynamicColor=false){
                CompositionLocalProvider(LocalSpReduceMotion provides true,LocalDensity provides Density(1f,2f)){
                    GalleryTab(model,LibraryQuery(),{},null,
                        onPickPhoto={picks++},onPickFile={error("wrong picker")},
                        onAccessUnavailable={},onSlideshow={},onOpenArchive={},onOpen={_,_->error("wrong photo")})
                }
            }
        }
        compose.waitUntil(5000){model.state.value.catalogTruncated}
        val banner=compose.onNodeWithTag("ar_gallery_catalog_more")
        banner.assertIsDisplayed().performTouchInput{click()}
        compose.runOnIdle{assertEquals(1,picks)}
        compose.runOnIdle{truncated=false;model.refresh()}
        compose.waitUntil(5000){!model.state.value.catalogTruncated}
        banner.assertDoesNotExist()
        compose.runOnIdle{truncated=true;model.refresh()}
        compose.waitUntil(5000){model.state.value.catalogTruncated}
        banner.assertIsDisplayed()
        compose.runOnIdle{access=GalleryAccess.NONE;model.refresh()}
        compose.waitUntil(5000){model.state.value.access==GalleryAccess.NONE}
        banner.assertDoesNotExist()
        assertFalse(model.state.value.catalogTruncated)
    }
}

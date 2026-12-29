// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.exifinterface.media.ExifInterface
import com.argentroom.app.library.*
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.ui.SpektraTheme
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="zh-rCN-w360dp-h720dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotoInfoDimensionsUiTest {
    @get:Rule(order=0) val host=ComposeHostActivityRule()
    @get:Rule(order=1) val compose=createComposeRule()

    @Test fun fileMetadataIsNotMislabeledAsDecodedImageAndPartialPairCannotMixAxes(){
        val app=RuntimeEnvironment.getApplication()
        val file=File.createTempFile("metadata-source",".jpg",app.cacheDir)
        val bmp=Bitmap.createBitmap(96,72,Bitmap.Config.ARGB_8888)
        try{
            file.outputStream().use{assertTrue(bmp.compress(Bitmap.CompressFormat.JPEG,91,it))}
            ExifInterface(file).apply{
                setAttribute(ExifInterface.TAG_ORIENTATION,ExifInterface.ORIENTATION_ROTATE_90.toString())
                saveAttributes()
            }
            val uri=Uri.fromFile(file)
            val metadata=readPhotoInfo(app,uri,"metadata.jpg",null,null)
            assertFalse(metadata.dimensionsFromDecode)
            assertEquals(PhotoInfoFormat.dimensions(96,72),metadata.values[PhotoInfoField.DIMENSIONS])
            val partial=readPhotoInfo(app,uri,"metadata.jpg",72,null)
            assertEquals(metadata.values[PhotoInfoField.DIMENSIONS],partial.values[PhotoInfoField.DIMENSIONS])
            val decoded=readPhotoInfo(app,uri,"metadata.jpg",72,96)
            assertTrue(decoded.dimensionsFromDecode)
            assertEquals(PhotoInfoFormat.dimensions(72,96),decoded.values[PhotoInfoField.DIMENSIONS])
            var shown by mutableStateOf(metadata)
            compose.setContent{
                SpektraTheme(dark=true,dynamicColor=false){
                    CompositionLocalProvider(LocalSpReduceMotion provides true){PhotoInfoContent(shown)}
                }
            }
            val stored=app.getString(R.string.photo_info_stored_dimensions)
            val upright=app.getString(R.string.photo_info_decoded_dimensions)
            compose.onNodeWithText(stored,useUnmergedTree=true).performScrollTo().assertIsDisplayed()
            compose.onNodeWithText(upright,useUnmergedTree=true).assertDoesNotExist()
            compose.runOnIdle{shown=decoded;androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()}
            compose.mainClock.advanceTimeByFrame()
            compose.onNodeWithText(upright,useUnmergedTree=true).performScrollTo().assertIsDisplayed()
            compose.onNodeWithText(stored,useUnmergedTree=true).assertDoesNotExist()
        }finally{bmp.recycle();file.delete()}
    }
}

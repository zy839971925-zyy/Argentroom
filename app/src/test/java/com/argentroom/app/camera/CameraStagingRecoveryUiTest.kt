// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.argentroom.app.ComposeHostActivityRule
import com.argentroom.app.R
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
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[35],qualifiers="zh-rCN-w320dp-h600dp-port-mdpi")
class CameraStagingRecoveryUiTest{
    @get:Rule(order=0)val activity=ComposeHostActivityRule()
    @get:Rule(order=1)val compose=createComposeRule()
    private val app get()=RuntimeEnvironment.getApplication()

    @Test fun actualArchiveRecoveryEntryAndCopyOnlyAtTwoTimesText(){
        RuntimeEnvironment.setFontScale(2f)
        bindCameraTestProviders(app)
        // A deliberately unverified partial TIFF prefix, not a real RAW
        // claim. The separate recovery screen must never advertise editing.
        val c=SpCameraCaptureFiles(SpCameraStorage.directory(app),"Argentroom_20261201_123000_123")
        c.prepare()
        c.dng.writeBytes(byteArrayOf(73,73,42,0,1,2))
        CameraStagedRecoveryRuntime.catalog.recordPriorFailure(app,c,System.currentTimeMillis()+10000,StagedRecoveryReason.RETENTION_FAILED)
        var editOpened=false
        try{
            compose.setContent{
                var open by remember{mutableStateOf(true)}
                SpektraTheme(dark=true,dynamicColor=false){
                    Box(Modifier.fillMaxSize()){
                        if(open)CameraOriginalArchiveDialog(onClose={open=false},onOpenInEditor={editOpened=true})
                    }
                }
            }
            val entry=compose.onNodeWithTag("camera.archive.recovery")
            val archiveList=compose.onNodeWithTag("camera.archive.list")
            compose.waitUntil(8000){runCatching{archiveList.performScrollToNode(hasTestTag("camera.archive.recovery"));true}.getOrDefault(false)}
            entry.assertIsDisplayed().performClick()
            val list=compose.onNodeWithTag("camera.recovery.list")
            list.assertExists()
            list.performScrollToNode(hasText(app.getString(R.string.camera_recovery_warning)))
            compose.onNodeWithText(app.getString(R.string.camera_recovery_warning)).assertExists()
            val copyTag="camera.recovery.copy."+c.dng.name
            list.performScrollToNode(hasTestTag(copyTag))
            compose.onNodeWithTag(copyTag).assertIsDisplayed().assertIsEnabled()
            compose.onNodeWithText(app.getString(R.string.camera_proof_edit)).assertDoesNotExist()
            assertFalse(editOpened)
            if(System.getenv("ARGENTROOM_RECOVERY_PROOFS")=="1"){
                val proof=compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
                val file=File("build/reports/desk-proofs/camera-recovery-large.png")
                file.parentFile!!.mkdirs();file.outputStream().use{assertTrue(proof.compress(Bitmap.CompressFormat.PNG,100,it))}
            }
            compose.onNodeWithText(app.getString(R.string.spcam_back)).assertIsDisplayed().performClick()
            archiveList.assertExists()
            assertTrue(c.dng.isFile);assertFalse(c.original(true).exists())
        }finally{
            c.discard()
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.argentroom.app.ComposeHostActivityRule
import com.argentroom.app.export.ExportCache
import com.argentroom.app.source.SharedSourceCopies
import com.argentroom.app.ui.SpektraTheme
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="en-rUS-w720dp-h900dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CameraContactFitUiTest{
    @get:Rule(order=0)val host=ComposeHostActivityRule()
    @get:Rule(order=1)val compose=createComposeRule()
    @Test fun oneVerifiedFitSurvivesThreeOriginalPrintTogglesWithoutOpeningTheFileAgain(){
        val app=RuntimeEnvironment.getApplication()
        val opens=AtomicInteger()
        bindCameraTestProviders(app,object:FileProvider(){
            override fun openFile(uri:Uri,mode:String):ParcelFileDescriptor?{
                opens.incrementAndGet()
                return super.openFile(uri,mode)
            }
        })
        val file=File(File(app.filesDir,SharedSourceCopies.DIR),"contact-fit.jpg")
        file.parentFile!!.mkdirs()
        val full=Bitmap.createBitmap(960,640,Bitmap.Config.ARGB_8888).apply{eraseColor(Color.GREEN)}
        val negative=Bitmap.createBitmap(96,64,Bitmap.Config.ARGB_8888).apply{eraseColor(Color.RED)}
        val thumb=Bitmap.createScaledBitmap(full,96,64,true)
        file.outputStream().use{assertTrue(full.compress(Bitmap.CompressFormat.JPEG,95,it))};full.recycle()
        val data=file.readBytes()
        val originalUri=Uri.parse("content://fixture/original")
        val printUri=FileProvider.getUriForFile(app,SharedSourceCopies.authority(app),file)
        val identity=CameraPrintIdentity(data.size.toLong(),ExportCache.hex(MessageDigest.getInstance("SHA-256").digest(data)))
        val shot=SpCameraShot(id=740L,original=originalUri,name="proof.dng",filmName="800T",
            phase=SpShotPhase.DONE,latent=negative.asImageBitmap(),developed=thumb.asImageBitmap(),
            resultUri=printUri,printIdentity=identity,captureProof=negative.asImageBitmap(),captureProofIsRaw=true)
        var original by mutableStateOf(false)
        var opened by mutableStateOf(true)
        try{
            compose.setContent{
                SpektraTheme(dark=true,dynamicColor=false){
                    if(opened)Box(Modifier.size(512.dp,384.dp)){
                        CameraContactPicture(shot,if(original)negative.asImageBitmap()else thumb.asImageBitmap(),
                            if(original)"Original"else"Print",original,true,Modifier.size(512.dp,384.dp))
                    }
                }
            }
            val high=compose.onNodeWithTag("ar_contact_verified_fit")
            compose.waitUntil(15_000){compose.onAllNodesWithTag("ar_contact_verified_fit").fetchSemanticsNodes().size==1}
            high.assertIsDisplayed()
            assertEquals(1,opens.get())
            repeat(3){
                compose.runOnIdle{original=true}
                high.assertDoesNotExist()
                compose.onNodeWithContentDescription("Original").assertIsDisplayed()
                compose.runOnIdle{original=false}
                high.assertIsDisplayed()
                compose.onNodeWithContentDescription("Print").assertIsDisplayed()
            }
            assertEquals("The same verified JPEG fit is reused",1,opens.get())
            assertArrayEquals(data,file.readBytes())
            compose.runOnIdle{opened=false}
            high.assertDoesNotExist()
            // Replacing the file after leaving this scope cannot create a
            // new verified proof on re-entry. The saved thumbnail remains.
            val changed=data.copyOf().apply{this[90]=(this[90].toInt()xor 1).toByte()}
            file.writeBytes(changed)
            compose.runOnIdle{opened=true}
            compose.waitUntil(15_000){
                compose.onAllNodesWithTag("ar_contact_fit_checked").fetchSemanticsNodes().size==1
            }
            assertEquals("One new verified attempt on re-entry",2,opens.get())
            high.assertDoesNotExist()
            compose.onNodeWithContentDescription("Print").assertIsDisplayed()
        }finally{
            compose.runOnIdle{opened=false};compose.waitForIdle()
            negative.recycle();thumb.recycle();file.delete()
        }
    }
}

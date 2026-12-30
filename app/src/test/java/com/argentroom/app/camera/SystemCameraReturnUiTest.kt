// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.core.app.ActivityOptionsCompat
import androidx.core.content.FileProvider
import com.argentroom.app.ComposeHostActivityRule
import com.argentroom.app.R
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.source.SharedSourceCopies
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

/** Render the actual production dialog, deliver actual ActivityResult contracts through
 * a controlled registry, and read the explicitly selected content URI. This does not
 * emulate shooting on a particular OEM camera. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[35],qualifiers="zh-rCN-w320dp-h600dp-port-mdpi")
class SystemCameraReturnUiTest{
    @get:Rule(order=0)val activity=ComposeHostActivityRule()
    @get:Rule(order=1)val compose=createComposeRule()
    private val app get()=RuntimeEnvironment.getApplication()
    private data class Request(val code:Int,val contract:ActivityResultContract<*,*>,val intent:Intent)
    private val requests=mutableListOf<Request>()
    private var launchFails=false
    private var mounted by mutableStateOf(true)
    private val imports=mutableListOf<Pair<Uri,Boolean>>()
    private val owner=object:ActivityResultRegistryOwner{
        override val activityResultRegistry=object:ActivityResultRegistry(){
            override fun <I,O> onLaunch(requestCode:Int,contract:ActivityResultContract<I,O>,input:I,options:ActivityOptionsCompat?){
                if(launchFails)throw android.content.ActivityNotFoundException()
                requests+=Request(requestCode,contract,contract.createIntent(app,input))
            }
        }
    }
    @Composable
    private fun DialogContent(scale:Float){
        CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner,
            LocalDensity provides Density(1f,scale),LocalSpReduceMotion provides true){
            SpektraTheme(dark=true,dynamicColor=false){
                if(mounted)SystemCameraReturn(close={mounted=false},open={uri,raw->
                    imports+=uri to raw;mounted=false
                })
            }
        }
    }
    private fun mount(scale:Float=1f){
        RuntimeEnvironment.setFontScale(scale)
        compose.setContent{DialogContent(scale)}
    }
    private fun node(id:Int)=compose.onNodeWithText(app.getString(id))
    private fun press(id:Int){
        val n=node(id)
        if(!n.isDisplayed())n.performScrollTo()
        n.assertIsDisplayed().assertIsEnabled().assertHasClickAction().performClick()
    }
    private fun launched(count:Int){
        compose.waitUntil(10_000){requests.size>=count}
        compose.runOnIdle{assertEquals(count,requests.size)}
    }
    private fun answer(result:Int,data:Intent?=null){
        compose.runOnIdle{owner.activityResultRegistry.dispatchResult(requests.last().code,result,data)}
    }
    private fun screenshot(name:String){
        if(System.getenv("ARGENTROOM_SYSTEM_FINDER_PROOFS")!="1")return
        val image=compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
        File("build/reports/system-finder").also{it.mkdirs()}.resolve(name).outputStream().use{
            assertTrue(image.compress(Bitmap.CompressFormat.PNG,100,it))
        }
    }
    @Test fun cancelCameraAndDocumentThenReopenAndSelectAnExplicitDngHeaderAtTwoTimesText(){
        bindCameraTestProviders(app)
        // Header-only browse fixture: dngHeader is a hint, not a successful
        // RAW decode. The camera result's URI is deliberately unrelated.
        val file=File(app.filesDir,"shared-sources/selected-original.bin").apply{
            parentFile!!.mkdirs()
            writeBytes(byteArrayOf(73,73,42,0,8,0,0,0,1,0,18,-58,1,0,4,0,0,0,1,4,0,0))
        }
        val selected=FileProvider.getUriForFile(app,SharedSourceCopies.authority(app),file)
        mount(2f)
        screenshot("initial-320-2x.png")
        press(R.string.camera_system_launch);launched(1)
        assertTrue(requests.last().contract is ActivityResultContracts.StartActivityForResult)
        assertEquals(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA,requests.last().intent.action)
        node(R.string.camera_system_launch).assertIsNotEnabled()
        node(R.string.camera_system_import).assertIsNotEnabled()
        node(android.R.string.cancel).assertIsNotEnabled()
        node(R.string.camera_system_wait_camera).assertExists()
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion,LiveRegionMode.Polite)).assertExists()
        // Back from OEM without shooting: result.data is never an import.
        answer(Activity.RESULT_CANCELED,Intent().setData(selected))
        assertTrue(imports.isEmpty())
        node(R.string.camera_system_return).assertExists()
        node(R.string.camera_system_reopen).assertIsEnabled()
        node(R.string.camera_system_import).assertIsEnabled()
        screenshot("returned-320-2x.png")
        press(R.string.camera_system_import);launched(2)
        assertTrue(requests.last().contract is ActivityResultContracts.OpenDocument)
        assertEquals(Intent.ACTION_OPEN_DOCUMENT,requests.last().intent.action)
        assertFalse(requests.last().intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE,false))
        node(R.string.camera_system_reopen).assertIsNotEnabled()
        node(R.string.camera_system_import).assertIsNotEnabled()
        answer(Activity.RESULT_CANCELED)
        assertTrue(imports.isEmpty())
        press(R.string.camera_system_reopen);launched(3)
        answer(Activity.RESULT_OK,Intent().setData(Uri.parse("content://ignored/camera-result")))
        assertTrue(imports.isEmpty())
        press(R.string.camera_system_import);launched(4)
        answer(Activity.RESULT_OK,Intent().setData(selected).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        compose.waitUntil(10_000){imports.size==1}
        compose.runOnIdle{assertEquals(listOf(selected to true),imports);assertFalse(mounted)}
    }
    @Test fun closingWhileTheNativeOwnerIsHeldNeverStartsExternalCamera(){
        val token=Any()
        mount()
        compose.runOnIdle{assertTrue(NativeOpticOwnership.acquire(token))}
        try{
            press(R.string.camera_system_launch)
            node(R.string.camera_system_wait_release).assertIsDisplayed()
            assertTrue(requests.isEmpty())
            node(R.string.camera_system_launch).assertIsNotEnabled()
            node(R.string.camera_system_import).assertIsNotEnabled()
            press(android.R.string.cancel)
            compose.runOnIdle{assertFalse(mounted);assertTrue(requests.isEmpty())}
        }finally{compose.runOnIdle{NativeOpticOwnership.released(token)}}
        compose.waitForIdle()
        assertTrue(requests.isEmpty())
        assertTrue(imports.isEmpty())
    }
    @Test fun retryWaitsForOwnerThenRejectsNonContentUriWithoutLosingBothActions(){
        val token=Any()
        mount()
        compose.runOnIdle{assertTrue(NativeOpticOwnership.acquire(token))}
        try{
            press(R.string.camera_system_launch)
            node(R.string.camera_system_wait_release).assertIsDisplayed()
            assertTrue(requests.isEmpty())
        }finally{compose.runOnIdle{NativeOpticOwnership.released(token)}}
        launched(1)
        answer(Activity.RESULT_CANCELED)
        press(R.string.camera_system_import);launched(2)
        answer(Activity.RESULT_OK,Intent().setData(Uri.parse("file:///ungranted/raw.dng")))
        node(R.string.camera_system_failed).assertExists()
        node(R.string.camera_system_reopen).assertIsEnabled()
        node(R.string.camera_system_import).assertIsEnabled()
        assertTrue(imports.isEmpty())
        press(android.R.string.cancel)
        compose.runOnIdle{assertFalse(mounted)}
    }
    @Test
    @Config(qualifiers="en-rUS-w320dp-h600dp-port-mdpi")
    fun savedFlightSurvivesCompositionRestorationAndReturnsToBothActions(){
        RuntimeEnvironment.setFontScale(2f)
        val restoration=StateRestorationTester(compose)
        restoration.setContent{DialogContent(2f)}
        screenshot("initial-en-320-2x.png")
        press(R.string.camera_system_launch);launched(1)
        restoration.emulateSavedInstanceStateRestore()
        node(R.string.camera_system_launch).assertIsNotEnabled()
        node(R.string.camera_system_import).assertIsNotEnabled()
        // No implicit relaunch after restoration, only the original result.
        assertEquals(1,requests.size)
        answer(Activity.RESULT_CANCELED)
        node(R.string.camera_system_reopen).assertIsEnabled()
        node(R.string.camera_system_import).assertIsEnabled()
        node(R.string.camera_system_reopen).assertIsDisplayed()
        node(R.string.camera_system_import).assertIsDisplayed()
        screenshot("returned-en-320-2x.png")
        press(R.string.camera_system_import);launched(2)
        restoration.emulateSavedInstanceStateRestore()
        node(R.string.camera_system_reopen).assertIsNotEnabled()
        node(R.string.camera_system_import).assertIsNotEnabled()
        assertEquals(2,requests.size)
        answer(Activity.RESULT_CANCELED)
        node(R.string.camera_system_reopen).assertIsEnabled()
        node(R.string.camera_system_import).assertIsEnabled()
        press(android.R.string.cancel)
        compose.runOnIdle{assertFalse(mounted);assertTrue(imports.isEmpty())}
    }
    @Test fun missingOemActivityIsNotCountedAsAReturnAndCanBeRetried(){
        mount()
        launchFails=true
        press(R.string.camera_system_launch)
        compose.waitUntil(10_000){node(R.string.camera_system_failed).isDisplayed()}
        node(R.string.camera_system_reopen).assertDoesNotExist()
        node(R.string.camera_system_launch).assertIsEnabled()
        node(R.string.camera_system_import).assertIsEnabled()
        screenshot("unavailable-320.png")
        launchFails=false
        press(R.string.camera_system_launch);launched(1)
        answer(Activity.RESULT_CANCELED)
        node(R.string.camera_system_reopen).assertIsDisplayed()
        press(android.R.string.cancel)
        assertTrue(imports.isEmpty())
    }
}

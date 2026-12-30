// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityOptionsCompat
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import com.argentroom.app.ComposeHostActivityRule
import com.argentroom.app.R
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.ui.SpektraTheme
import java.io.File
import java.util.concurrent.CountDownLatch
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="zh-rCN-w320dp-h600dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CameraProjectBatchRestoreUiTest{
    @get:Rule(order=0)val activity=ComposeHostActivityRule()
    @get:Rule(order=1)val compose=createComposeRule()
    private val app get()=RuntimeEnvironment.getApplication()
    private data class Request(val code:Int,val contract:ActivityResultContract<*,*>,val intent:Intent)
    private val requests=mutableListOf<Request>()
    private var editor:Uri?=null
    private val owner=object:ActivityResultRegistryOwner{
        override val activityResultRegistry=object:ActivityResultRegistry(){
            override fun <I,O> onLaunch(requestCode:Int,contract:ActivityResultContract<I,O>,input:I,options:ActivityOptionsCompat?){
                requests+=Request(requestCode,contract,contract.createIntent(app,input))
            }
        }
    }
    private fun mount(){
        when(val state=CameraProjectBatchRuntime.state.value){
            is CameraProjectBatchWork.Finished->CameraProjectBatchRuntime.acknowledge(state.id)
            is CameraProjectBatchWork.RestoreFinished->CameraProjectBatchRuntime.acknowledge(state.id)
            else->Unit
        }
        RuntimeEnvironment.setFontScale(2f)
        compose.setContent{
            SpektraTheme(dark=true,dynamicColor=false){
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner,
                    LocalDensity provides Density(1f,2f),LocalSpReduceMotion provides true){
                    Box(Modifier.fillMaxSize()){
                        CameraOriginalArchiveDialog(onClose={},onOpenInEditor={editor=it})
                    }
                }
            }
        }
    }
    private fun select(){
        val action=hasText(app.getString(R.string.camera_restore_many))
        compose.waitUntil(10_000){runCatching{compose.onNodeWithTag("camera.archive.list").performScrollToNode(action);true}.getOrDefault(false)}
        compose.onNode(action).assertIsDisplayed().performClick()
        val req=requests.last()
        assertTrue(req.contract is ActivityResultContracts.OpenMultipleDocuments)
        assertEquals(Intent.ACTION_OPEN_DOCUMENT,req.intent.action)
        assertTrue(req.intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE,false))
    }
    private fun answer(paths:List<Uri>){
        val clip=ClipData.newRawUri("projects",paths.first())
        paths.drop(1).forEach{clip.addItem(ClipData.Item(it))}
        compose.runOnIdle{owner.activityResultRegistry.dispatchResult(requests.last().code,Activity.RESULT_OK,
            Intent().apply{clipData=clip;addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)})}
    }
    private fun finished():CameraProjectBatchWork.RestoreFinished{
        compose.waitUntil(40_000){CameraProjectBatchRuntime.state.value is CameraProjectBatchWork.RestoreFinished}
        compose.waitForIdle()
        return CameraProjectBatchRuntime.state.value as CameraProjectBatchWork.RestoreFinished
    }
    @Test fun actualMultiplePickerProgressAndResultAtTwoTimesTextThenOpenExactOriginal(){
        bindCameraTestProviders(app)
        val provider=BatchProjectDocuments(app).also{it.install()}
        val originals=batchProjectOriginals(app,real=true)
        val paths=makeRestoreDocuments(app,provider,originals)
        provider.holdReadId=checkNotNull(provider.node(paths[0])).id;provider.holdRead=CountDownLatch(1)
        try{
            mount();select()
            compose.runOnIdle{owner.activityResultRegistry.dispatchResult(requests.last().code,Activity.RESULT_CANCELED,null)}
            assertTrue(CameraProjectBatchRuntime.state.value is CameraProjectBatchWork.Idle)
            select();answer(paths)
            compose.waitUntil(15_000){provider.enteredRead.count==0L}
            compose.onNodeWithText(app.getString(R.string.camera_restore_title)).assertIsDisplayed()
            compose.onNodeWithText(app.getString(R.string.camera_restore_cancel)).assertIsDisplayed()
            if(System.getenv("ARGENTROOM_BATCH_PROOFS")=="1")screenshot("restore-progress.png")
            provider.holdRead!!.countDown()
            val outcome=finished()
            assertEquals(3,outcome.result.restoredCount)
            compose.onNodeWithText(app.getString(R.string.camera_restore_result)).assertIsDisplayed()
            compose.onNodeWithText(app.getString(R.string.camera_restore_counts,3,0,0,0,0)).assertExists()
            if(System.getenv("ARGENTROOM_BATCH_PROOFS")=="1")screenshot("restore-result.png")
            val list=compose.onNodeWithTag("camera.restore.results")
            val actual=outcome.result.items.first()
            // Scroll to the actual first item's edit action, then open only its exact URI.
            val action=hasTestTag("camera.restore.open.0")
            list.performScrollToNode(action)
            compose.onNode(action).assertHasClickAction().performClick()
            assertEquals(actual.original,editor)
        }finally{provider.holdRead?.countDown()}
    }
    @Test fun realCancelButtonThenSelectingAllAgainKeepsCompletedExisting(){
        bindCameraTestProviders(app)
        val provider=BatchProjectDocuments(app).also{it.install()}
        val originals=batchProjectOriginals(app,real=true)
        val paths=makeRestoreDocuments(app,provider,originals)
        val selection=listOf(paths[1],paths[0],paths[2])
        provider.holdReadId=checkNotNull(provider.node(paths[0])).id;provider.holdRead=CountDownLatch(1)
        try{
            mount();select();answer(selection)
            compose.waitUntil(20_000){provider.enteredRead.count==0L}
            compose.onNodeWithText(app.getString(R.string.camera_restore_cancel)).assertIsDisplayed().performClick()
            provider.holdRead!!.countDown()
            val first=finished()
            assertEquals(1,first.result.restoredCount);assertEquals(1,first.result.cancelledCount);assertEquals(1,first.result.notStartedCount)
            compose.onNodeWithText(app.getString(R.string.camera_restore_counts,1,0,0,1,1)).assertExists()
            provider.holdReadId=null
            compose.onNodeWithText(app.getString(R.string.camera_restore_choose_again)).assertIsDisplayed().performClick()
            answer(selection)
            val second=finished()
            assertEquals(2,second.result.restoredCount);assertEquals(1,second.result.existingCount)
            assertEquals(first.result.items[0].original,second.result.items[0].original)
            compose.onNodeWithText(app.getString(R.string.camera_restore_counts,2,1,0,0,0)).assertExists()
            compose.onNodeWithText(app.getString(R.string.camera_batch_back)).performClick()
        }finally{provider.holdRead?.countDown()}
    }
    private fun screenshot(name:String){
        val image=compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
        File("build/reports/project-batch").also{it.mkdirs()}.resolve(name).outputStream().use{
            assertTrue(image.compress(Bitmap.CompressFormat.PNG,100,it))
        }
    }
}

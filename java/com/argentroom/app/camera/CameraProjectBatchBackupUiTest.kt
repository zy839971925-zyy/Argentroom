// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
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
class CameraProjectBatchBackupUiTest{
    @get:Rule(order=0)val activity=ComposeHostActivityRule()
    @get:Rule(order=1)val compose=createComposeRule()
    private val app get()=RuntimeEnvironment.getApplication()
    private data class Request(val code:Int,val contract:ActivityResultContract<*,*>,val intent:Intent)
    private val requests=mutableListOf<Request>()
    private val owner=object:ActivityResultRegistryOwner{
        override val activityResultRegistry=object:ActivityResultRegistry(){
            override fun <I,O> onLaunch(requestCode:Int,contract:ActivityResultContract<I,O>,input:I,options:ActivityOptionsCompat?){
                requests+=Request(requestCode,contract,contract.createIntent(app,input))
            }
        }
    }
    private fun mount(){
        val state=CameraProjectBatchRuntime.state.value
        if(state is CameraProjectBatchWork.Finished)CameraProjectBatchRuntime.acknowledge(state.id)
        RuntimeEnvironment.setFontScale(2f)
        compose.setContent{
            SpektraTheme(dark=true,dynamicColor=false){
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner,
                    LocalDensity provides Density(1f,2f),LocalSpReduceMotion provides true){
                    Box(Modifier.fillMaxSize()){
                        CameraOriginalArchiveDialog(onClose={},onOpenInEditor={error("batch must not open editor")})
                    }
                }
            }
        }
    }
    private fun selectAndChoose(){
        val list=compose.onNodeWithTag("camera.archive.list")
        val select=hasText(app.getString(R.string.camera_batch_enter_selection))
        compose.waitUntil(10_000){runCatching{list.performScrollToNode(select);true}.getOrDefault(false)}
        compose.onNode(select).assertHasClickAction().performClick()
        val all=hasText(app.getString(R.string.camera_batch_select_all,3))
        list.performScrollToNode(all);compose.onNode(all).assertIsDisplayed().performClick()
        compose.onNodeWithText(app.getString(R.string.camera_batch_backup_selected,3))
            .assertIsDisplayed().assertHasClickAction().performClick()
    }
    private fun answer(provider:BatchProjectDocuments){
        val r=requests.last()
        assertTrue(r.contract is ActivityResultContracts.OpenDocumentTree)
        assertEquals(Intent.ACTION_OPEN_DOCUMENT_TREE,r.intent.action)
        compose.runOnIdle{
            owner.activityResultRegistry.dispatchResult(r.code,Activity.RESULT_OK,Intent().setData(provider.tree)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION))
        }
    }
    private fun finished():CameraProjectBatchWork.Finished{
        compose.waitUntil(30_000){CameraProjectBatchRuntime.state.value is CameraProjectBatchWork.Finished}
        compose.waitForIdle()
        return CameraProjectBatchRuntime.state.value as CameraProjectBatchWork.Finished
    }
    @Test fun actualSelectionPickerCancelThenProgressAndVerifiedBatchResultAtLargeText(){
        bindCameraTestProviders(app)
        val originals=batchProjectOriginals(app,real=true)
        val provider=BatchProjectDocuments(app).also{it.holdFirstWrite=CountDownLatch(1);it.install()}
        try{
            mount();selectAndChoose()
            assertEquals(1,requests.size);assertEquals(0,provider.createFiles)
            val cancelled=requests.last()
            compose.runOnIdle{owner.activityResultRegistry.dispatchResult(cancelled.code,Activity.RESULT_CANCELED,null)}
            assertEquals(0,provider.createFiles)
            compose.onNodeWithText(app.getString(R.string.camera_batch_backup_selected,3)).assertIsDisplayed().performClick()
            answer(provider)
            compose.waitUntil(15_000){provider.enteredFirstWrite.count==0L}
            compose.onNodeWithText(app.getString(R.string.camera_batch_title)).assertIsDisplayed()
            compose.onNodeWithText(app.getString(R.string.camera_batch_write)).assertExists()
            compose.onNodeWithText(app.getString(R.string.camera_batch_verified_count,0,3)).assertExists()
            compose.onNodeWithText(app.getString(R.string.camera_batch_cancel)).assertIsDisplayed()
            if(System.getenv("ARGENTROOM_BATCH_PROOFS")=="1")screenshot("backup-progress.png")
            provider.holdFirstWrite!!.countDown()
            val outcome=finished()
            assertEquals(3,outcome.result.verifiedCount)
            assertEquals(originals.map{it.uri}.toSet(),outcome.result.items.map{it.original}.toSet())
            compose.onNodeWithText(app.getString(R.string.camera_batch_result_title)).assertIsDisplayed()
            compose.onNodeWithText(app.getString(R.string.camera_batch_counts,3,0,0,0)).assertExists()
            if(System.getenv("ARGENTROOM_BATCH_PROOFS")=="1")screenshot("backup-result.png")
            compose.onNodeWithText(app.getString(R.string.camera_batch_back)).assertIsDisplayed().performClick()
            compose.onNodeWithText(app.getString(R.string.camera_archive_title)).assertIsDisplayed()
        }finally{provider.holdFirstWrite?.countDown()}
    }
    @Test fun partialDestinationFailureShowsRealCountsAndRetryWritesOnlyTheRemainingTwoProjects(){
        bindCameraTestProviders(app)
        batchProjectOriginals(app)
        val provider=BatchProjectDocuments(app).also{it.failWriteOrdinal=2;it.install()}
        mount();selectAndChoose();answer(provider)
        val first=finished()
        assertEquals(1,first.result.verifiedCount);assertEquals(1,first.result.failedCount);assertEquals(1,first.result.notStartedCount)
        compose.onNodeWithText(app.getString(R.string.camera_batch_counts,1,1,0,1)).assertExists()
        val firstFile=provider.children(checkNotNull(first.result.folderUri)).single().file!!
        val originalBytes=firstFile.readBytes()
        provider.failWriteOrdinal=null
        compose.onNodeWithText(app.getString(R.string.camera_batch_retry,2)).assertIsDisplayed().performClick()
        answer(provider)
        val second=finished()
        assertEquals(2,second.result.verifiedCount);assertEquals(first.result.retryOriginals,second.result.items.map{it.original})
        assertNotEquals(first.result.folderUri,second.result.folderUri);assertArrayEquals(originalBytes,firstFile.readBytes())
        compose.onNodeWithText(app.getString(R.string.camera_batch_counts,2,0,0,0)).assertExists()
        compose.onNodeWithText(app.getString(R.string.camera_batch_back)).performClick()
    }
    @Test fun actualCancelButtonDuringWritePreservesSourcesAndReportsCancellation(){
        bindCameraTestProviders(app)
        val originals=batchProjectOriginals(app)
        val provider=BatchProjectDocuments(app).also{it.holdFirstWrite=CountDownLatch(1);it.install()}
        try{
            mount();selectAndChoose();answer(provider)
            compose.waitUntil(15_000){provider.enteredFirstWrite.count==0L}
            compose.onNodeWithText(app.getString(R.string.camera_batch_cancel))
                .assertIsDisplayed().performClick()
            provider.holdFirstWrite!!.countDown()
            val outcome=finished()
            assertEquals(0,outcome.result.verifiedCount)
            assertEquals(1,outcome.result.cancelledCount)
            assertEquals(2,outcome.result.notStartedCount)
            assertEquals(originals.map{it.uri}.toSet(),outcome.result.retryOriginals.toSet())
            assertTrue(provider.children(checkNotNull(outcome.result.folderUri)).isEmpty())
            assertEquals(originals.map{it.uri}.toSet(),CameraOriginalArchive.list(app).originals.map{it.uri}.toSet())
            compose.onNodeWithText(app.getString(R.string.camera_batch_counts,0,0,1,2)).assertExists()
            compose.onNodeWithText(app.getString(R.string.camera_batch_back)).performClick()
        }finally{provider.holdFirstWrite?.countDown()}
    }
    private fun screenshot(name:String){
        val image=compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
        File("build/reports/project-batch").also{it.mkdirs()}.resolve(name).outputStream().use{
            assertTrue(image.compress(Bitmap.CompressFormat.PNG,100,it))
        }
    }
}

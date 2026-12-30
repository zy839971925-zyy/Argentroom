/* Argentroom — actual version-card source isolation and replace confirmation. GPL-3.0-or-later. */
package com.argentroom.app

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.argentroom.app.library.*
import com.argentroom.app.silverphase.SpText
import com.argentroom.app.ui.SpektraTheme
import java.io.File
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[35],qualifiers="zh-rCN-w360dp-h680dp-port-mdpi")
class VersionsReceiptUiTest {
    @get:Rule(order=0) val host=ComposeHostActivityRule()
    @get:Rule(order=1) val compose=createComposeRule()
    private val app get()=RuntimeEnvironment.getApplication()
    private fun str(id:Int)=app.getString(id)
    private val version=PhotoVersion("v1","夜景",1L,1L,
        """{"filmProfile":"cinestill_800t","printProfile":"kodak_2383","camera":{"exposureCompensationEv":0.75,"filmEdge":{"active":true,"format":"120_645"}},"input":{"crop":true},"output":{"scanFilm":true},"masks":[{}]}""",90)
    @Test fun actualVersionReceiptAndReplacementRequireCorrectSourceAndExplicitAction() {
        SpText.bind(app.resources)
        var expected by mutableStateOf("B")
        var state by mutableStateOf(VersionsUiState("A",listOf(version),false))
        val applied=mutableListOf<String>();val replaced=mutableListOf<String>()
        compose.setContent {
            SpektraTheme(dark=true,dynamicColor=false) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    VersionsSection(state,expected,onSave={},onApply={applied+=it.id},
                        onReplaceWithCurrent={replaced+=it.id},onRename={_,_->},onDelete={})
                }
            }
        }
        compose.onNodeWithText(version.name).assertDoesNotExist()
        compose.onNodeWithText(str(R.string.editor_versions_apply)).assertDoesNotExist()
        compose.runOnIdle{state=VersionsUiState("B",listOf(version),false)}
        val direct=hasText(str(R.string.version_receipt_direct))
        compose.waitUntil(8_000){compose.onAllNodes(direct).fetchSemanticsNodes().isNotEmpty()}
        compose.onNode(direct).assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.version_receipt_masks,1)).assertIsDisplayed()
        if(System.getenv("ARGENTROOM_STUDIO_PROOFS")=="1") {
            val bmp=compose.onRoot().captureToImage().asAndroidBitmap()
            File("build/reports/studio").apply{mkdirs()}.resolve("version-receipt.png")
                .outputStream().use{check(bmp.compress(Bitmap.CompressFormat.PNG,100,it))}
        }
        compose.onNodeWithContentDescription(app.getString(R.string.editor_versions_more,version.name)).performClick()
        compose.onNodeWithText(str(R.string.editor_versions_update)).performClick()
        compose.onNodeWithText(str(R.string.version_receipt_replace_title)).assertIsDisplayed()
        compose.runOnIdle{assertTrue(replaced.isEmpty())}
        compose.onNodeWithText(str(R.string.version_receipt_replace_confirm)).performClick()
        compose.runOnIdle{assertEquals(listOf("v1"),replaced)}
        compose.onNodeWithText(str(R.string.editor_versions_apply)).performClick()
        compose.runOnIdle{assertEquals(listOf("v1"),applied);expected="C"}
        compose.onNodeWithText(version.name).assertDoesNotExist()
    }
}

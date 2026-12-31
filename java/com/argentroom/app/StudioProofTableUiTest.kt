// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.argentroom.app.look.ContactFrames
import com.argentroom.app.silverphase.*
import com.argentroom.app.ui.LocalStudioResolvedDark
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w390dp-h780dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StudioProofTableUiTest {
    @get:Rule(order = 0) val host = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    private val plates get() = listOf(
        ProofPlate("amber","Amber", Bitmap.createBitmap(50,70,Bitmap.Config.ARGB_8888).apply { eraseColor(0xff36301c.toInt()) }.asImageBitmap()),
        ProofPlate("silver","Silver",Bitmap.createBitmap(50,70,Bitmap.Config.ARGB_8888).apply { eraseColor(0xff37536e.toInt()) }.asImageBitmap()),
    )

    @Test fun cancelMeansNoChangeAndOnlyExplicitApplyCommitsOnceAtTwiceType() {
        val writes = mutableListOf<String>()
        val samples = plates
        compose.setContent {
            CompositionLocalProvider(LocalSpReduceMotion provides true, LocalStudioResolvedDark provides false,
                LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                StudioProofTableEntry(samples, "same-source", "amber", true, { true }, writes::add)
            }
        }
        val open=compose.onNodeWithTag("proof-table.open")
        open.performClick()
        compose.onNodeWithTag("proof-table.apply").assertIsNotEnabled()
        compose.onNodeWithTag("proof-table.pick.silver").performScrollTo().performClick()
        compose.runOnIdle { assertTrue(writes.isEmpty()) }
        compose.onNodeWithTag("proof-table.close").performScrollTo().performClick()
        compose.runOnIdle { assertTrue(writes.isEmpty()) }
        open.performClick()
        compose.onNodeWithTag("proof-table.pick.silver").performScrollTo().performClick()
        compose.onNodeWithTag("proof-table.apply").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(listOf("silver"),writes) }
    }

    @Test @Config(qualifiers = "en-rUS-w760dp-h420dp-land-mdpi")
    fun landscapeDeskShowsTheCurrentAndCandidatePrintSideBySideWithoutApplying() {
        val writes = mutableListOf<String>()
        val samples = plates
        compose.setContent {
            CompositionLocalProvider(LocalSpReduceMotion provides true, LocalStudioResolvedDark provides false) {
                StudioProofTableEntry(samples, "same-source", "amber", true, { true }, writes::add)
            }
        }
        compose.onNodeWithTag("proof-table.open").performClick()
        compose.onNodeWithTag("proof-table.pick.silver").performScrollTo().performClick()
        compose.onNodeWithTag("proof-table.reference").assertIsDisplayed()
        compose.onNodeWithText("Amber  /  Silver").assertExists()
        compose.onNodeWithTag("proof-table.apply").assertIsEnabled()
        compose.runOnIdle { assertTrue(writes.isEmpty()) }
        if (System.getenv("ARGENTROOM_STUDIO_PROOFS") == "1") {
            val out = java.io.File("build/reports/studio-proofs/workbench-landscape.png")
            out.parentFile.mkdirs()
            out.outputStream().use { stream -> check(compose.onNode(isDialog()).captureToImage()
                .asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, stream)) }
        }
        compose.onNodeWithTag("proof-table.close").performScrollTo().performClick()
        compose.runOnIdle { assertTrue(writes.isEmpty()) }
    }

    @Test fun themeSwitchLeavesActualPhotographicPixelsUnchanged() {
        val dark = androidx.compose.runtime.mutableStateOf(false)
        val samples=plates
        compose.setContent {
            CompositionLocalProvider(LocalSpReduceMotion provides true, LocalStudioResolvedDark provides dark.value) {
                StudioProofTableDialog(samples, "amber", true, {}, {})
            }
        }
        fun measured(): Int {
            val bmp=compose.onNodeWithContentDescription("Amber").captureToImage().asAndroidBitmap()
            return bmp.getPixel(bmp.width / 2, bmp.height / 2)
        }
        val day=measured()
        compose.runOnIdle { dark.value=true }
        val night=measured()
        assertEquals(0xff36301c.toInt(), day)
        assertEquals(day, night)
    }

    @Test fun invalidatedRevisionAtCommitNeverChangesAnEdit() {
        val writes = mutableListOf<String>()
        var current = true
        val samples=plates
        compose.setContent { StudioProofTableEntry(samples,"source-a", "amber", true, { current }, writes::add) }
        compose.onNodeWithTag("proof-table.open").performClick()
        compose.onNodeWithTag("proof-table.pick.silver").performClick()
        compose.runOnIdle { current = false }
        compose.onNodeWithTag("proof-table.apply").performScrollTo().performClick()
        compose.runOnIdle { assertTrue(writes.isEmpty()) }
    }

    @Test fun animatedProofIsAnExplicitPrivateResultRouteAndCannotCommitTheWrongSession() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val component = android.content.ComponentName(app.packageName, PROOF_GUEST)
        org.robolectric.Shadows.shadowOf(app.packageManager).addActivityIfNotPresent(component)
        val sent = mutableListOf<Pair<Int,android.content.Intent>>()
        val owner = object : androidx.activity.result.ActivityResultRegistryOwner {
            override val activityResultRegistry = object : androidx.activity.result.ActivityResultRegistry() {
                override fun <I,O> onLaunch(requestCode: Int, contract: androidx.activity.result.contract.ActivityResultContract<I,O>,
                    input: I, options: androidx.core.app.ActivityOptionsCompat?) {
                    sent += requestCode to contract.createIntent(app,input)
                }
            }
        }
        val writes = mutableListOf<String>()
        val samples = plates
        compose.setContent {
            CompositionLocalProvider(
                androidx.activity.compose.LocalActivityResultRegistryOwner provides owner,
                LocalSpReduceMotion provides true, LocalStudioResolvedDark provides false,
            ) {
                StudioProofTableEntry(samples, "same-source", "amber", true, { true }, writes::add)
            }
        }
        // Native remains first-class even if the guest exists in this build.
        compose.onNodeWithTag("proof-table.open").performClick()
        compose.onNodeWithTag("proof-table.close").performClick()
        compose.runOnIdle { assertTrue(sent.isEmpty()); assertTrue(writes.isEmpty()) }
        fun start(n:Int): Pair<Int,String> {
            compose.onNodeWithTag("proof-table.motion").performClick()
            compose.waitUntil(timeoutMillis = 8000) { sent.size == n }
            return compose.runOnIdle {
                val (request, launch) = sent.last()
                assertEquals(component, launch.component)
                val token = launch.getStringExtra(PROOF_TOKEN)!!
                val mount = ProofGuestSession.get(token)!!
                assertEquals(listOf("amber","silver"),mount.plates.map { it.id })
                assertTrue(mount.plates.all { it.png.size in 1..300000 })
                request to token
            }
        }
        val (first,t1) = start(1)
        compose.runOnIdle {
            owner.activityResultRegistry.dispatchResult(first,android.app.Activity.RESULT_OK,
                android.content.Intent().putExtra(PROOF_TOKEN,"wrong").putExtra(PROOF_PICK,"silver"))
            assertTrue(writes.isEmpty()); assertNull(ProofGuestSession.get(t1))
        }
        val (second,t2) = start(2)
        compose.runOnIdle {
            owner.activityResultRegistry.dispatchResult(second,android.app.Activity.RESULT_CANCELED,null)
            assertTrue(writes.isEmpty()); assertNull(ProofGuestSession.get(t2))
        }
        val (third,t3) = start(3)
        compose.runOnIdle {
            owner.activityResultRegistry.dispatchResult(third,android.app.Activity.RESULT_OK,
                android.content.Intent().putExtra(PROOF_TOKEN,t3).putExtra(PROOF_PICK,"silver"))
            assertEquals(listOf("silver"),writes); assertNull(ProofGuestSession.get(t3))
        }
    }

    @Test fun onlyBoundedFramesFromTheCurrentCatalogCanCrossTheBridge() {
        val bitmap=plates.first().pixels
        assertTrue(proofPlates(mapOf("a" to "A"),ContactFrames(mapOf("a" to bitmap),true)).isEmpty())
        val ids=(1..8).map(Int::toString)
        val slots=proofPlates(ids.associateWith { it },ContactFrames((ids+"foreign").associateWith { bitmap }))
        assertEquals(ids.take(4),slots.map { it.id })
        val filtered = proofPlates(linkedMapOf("5" to "Five","3" to "Three"), ContactFrames(ids.associateWith { bitmap }))
        assertEquals(listOf("5","3"), filtered.map { it.id }) // screen order, not warm offscreen LRU order
        val first=ProofGuestSession.open(slots.map { ProofGuestSession.Plate(it.id,it.label,byteArrayOf(1)) },"",true,false)
        val second=ProofGuestSession.open(first.plates,"",false,true)
        ProofGuestSession.close(first.token)
        assertNull(ProofGuestSession.get(first.token))
        assertSame(second,ProofGuestSession.get(second.token))
        ProofGuestSession.close(second.token)
        assertNull(ProofGuestSession.get(second.token))
    }
}

/* Argentroom — first-use actions must be explicit and non-blocking. GPLv3. */
package com.argentroom.app

import android.Manifest.permission
import android.app.Activity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.core.app.ActivityOptionsCompat
import com.argentroom.app.settings.StudioSetup
import com.argentroom.app.settings.StudioStyle
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.ui.SpektraTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h600dp")
class StudioSetupUiTest {
    @get:Rule(order = 0) val hostActivity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    private data class Request(val code: Int, val permissions: List<String>)
    private val requests = mutableListOf<Request>()
    private val callbacks = mutableListOf<List<String>>()
    private var exits = 0
    private val owner = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int, contract: ActivityResultContract<I, O>, input: I,
                options: ActivityOptionsCompat?,
            ) {
                check(contract is ActivityResultContracts.RequestMultiplePermissions)
                requests += Request(requestCode, (input as Array<*>).filterIsInstance<String>())
            }
        }
    }

    private var look by mutableStateOf(StudioStyle.GLASS)

    private fun start() {
        compose.setContent {
            val units = LocalDensity.current.density
            CompositionLocalProvider(
                LocalActivityResultRegistryOwner provides owner,
                LocalDensity provides Density(units, 2f),
                LocalSpReduceMotion provides true,
            ) {
                SpektraTheme(dark = false, dynamicColor = false, studioStyle = look) {
                    StudioSetup(
                        onRequested = { callbacks += it }, onFinish = { exits++ },
                    )
                }
            }
        }
        compose.waitForIdle()
        assertTrue(requests.isEmpty())
        assertTrue(callbacks.isEmpty())
    }

    private fun row(id: Int) = compose.onNodeWithText(RuntimeEnvironment.getApplication().getString(id))
    private fun press(id: Int) {
        row(id).performScrollTo().assertIsDisplayed().assertHasClickAction().performClick()
        compose.waitForIdle()
    }

    @Test fun skippingDoesNotLaunchOrRecordAnyGrant() {
        start()
        press(R.string.studio_access_later)
        assertEquals(1, exits)
        assertTrue(requests.isEmpty())
        assertTrue(callbacks.isEmpty())
    }

    @Test fun optOutSurvivesLiveStyleChangeAndDenialNeverBlocksEntry() {
        start()
        press(R.string.studio_access_gps)
        compose.runOnIdle { look = StudioStyle.MATERIAL }
        compose.waitForIdle()
        row(R.string.studio_access_gps).assertIsOff()
        assertTrue(requests.isEmpty())
        press(R.string.studio_access_selection)
        val request = requests.single()
        assertEquals(request.permissions, callbacks.single())
        assertTrue(permission.READ_MEDIA_IMAGES in request.permissions)
        assertTrue(permission.READ_MEDIA_VISUAL_USER_SELECTED in request.permissions)
        assertFalse(permission.ACCESS_MEDIA_LOCATION in request.permissions)
        assertFalse(permission.WRITE_EXTERNAL_STORAGE in request.permissions)
        compose.runOnIdle {
            owner.activityResultRegistry.dispatchResult(request.code, Activity.RESULT_CANCELED, null)
        }
        compose.waitForIdle()
        compose.onAllNodesWithText(RuntimeEnvironment.getApplication().getString(R.string.sp_done))
            .onFirst().performClick()
        compose.waitForIdle()
        assertEquals(1, exits)
        assertEquals(1, requests.size)
    }
}

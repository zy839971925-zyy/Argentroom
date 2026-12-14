/* Photo access is optional. Verify the real Library entry and contracts on a compact phone. */
package com.argentroom.app

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import com.argentroom.app.library.*
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.settings.StudioStyle
import com.argentroom.app.ui.SpektraTheme
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h600dp")
class LibraryStudioUiTest {
    @get:Rule(order = 0) val hostActivity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    private val app get() = RuntimeEnvironment.getApplication()
    private data class Request(val code: Int, val contract: ActivityResultContract<*, *>, val intent: Intent)
    private val requests = mutableListOf<Request>()
    private val opened = mutableListOf<Pair<Uri, List<LibraryEntry>>>()
    private val owner = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int, contract: ActivityResultContract<I, O>, input: I,
                options: ActivityOptionsCompat?,
            ) {
                requests += Request(requestCode, contract, contract.createIntent(app, input))
            }
        }
    }

    private fun start(style: StudioStyle = StudioStyle.GLASS) {
        val library = LibraryViewModel(
            object : LibraryFolderStore {
                override var treeUri: String? = null
                override fun takeGrant(treeUri: String) = false
                override fun releaseUnusedGrants() = Unit
            }, { error("No folder was chosen") }, Dispatchers.Unconfined,
        )
        val gallery = GalleryViewModel(
            { error("Must not list without access") }, { GalleryAccess.NONE }, Dispatchers.Unconfined,
        )
        val albums = AlbumsViewModel(
            object : AlbumStore {
                override fun load() = emptyList<Album>()
                override fun save(albums: List<Album>) = Unit
            }, Dispatchers.Unconfined,
        )
        compose.setContent {
            val density = LocalDensity.current.density
            SpektraTheme(dark = false, dynamicColor = false, studioStyle = style) {
                CompositionLocalProvider(
                    LocalActivityResultRegistryOwner provides owner,
                    LocalDensity provides Density(density, 1.5f),
                    LocalSpReduceMotion provides true,
                ) {
                    LibraryDestination(
                        library, albums, gallery, sharedIn = null, onSharedInTaken = {},
                        currentUri = null, onBack = {}, onOpen = { uri, frames -> opened += uri to frames },
                        onOpenCamera = {}, onOpenSettings = {},
                    )
                }
            }
        }
        compose.waitForIdle()
        assertTrue("Composition must not open the library permission dialog", requests.isEmpty())
    }

    private fun press(id: Int) {
        val button = compose.onNodeWithText(app.getString(id))
        button.performScrollTo().assertIsDisplayed().assertHasClickAction()
        val bounds = button.fetchSemanticsNode().touchBoundsInRoot
        val fab = compose.onNodeWithContentDescription(app.getString(R.string.editor_open_photo))
        assertFalse("Picker action is covered by the add menu", bounds.overlaps(fab.fetchSemanticsNode().touchBoundsInRoot))
        button.performClick()
    }

    @Test fun openOneOrRawWithoutRequestingTheLibrary() {
        start()
        val gallery = compose.onNodeWithText(app.getString(R.string.library_tab_gallery))
        gallery.assertIsSelected()
        val tab = gallery.fetchSemanticsNode().touchBoundsInRoot
        assertTrue(tab.height >= with(compose.density) { 48.dp.toPx() } - .5f)

        press(R.string.studio_pick_photo)
        val photo = requests.single()
        assertTrue(photo.contract is ActivityResultContracts.PickVisualMedia)
        assertEquals("image/*", photo.intent.type)
        compose.runOnIdle { owner.activityResultRegistry.dispatchResult(photo.code, Activity.RESULT_CANCELED, null) }
        assertTrue(opened.isEmpty())

        press(R.string.studio_pick_file)
        val raw = requests[1]
        assertTrue(raw.contract is ActivityResultContracts.OpenDocument)
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, raw.intent.action)
        assertTrue(raw.intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)?.contains("*/*") == true)
        val uri = Uri.parse("content://test/photo.dng")
        compose.runOnIdle {
            owner.activityResultRegistry.dispatchResult(raw.code, Activity.RESULT_OK, Intent().setData(uri))
        }
        compose.waitForIdle()
        assertEquals(2, requests.size)
        assertEquals(uri, opened.single().first)
        assertTrue(opened.single().second.isEmpty())
    }

    @Test fun decliningBrowseStillLeavesAPicker() {
        start(StudioStyle.MATERIAL)
        press(R.string.studio_gallery_request)
        val request = requests.single()
        assertTrue(request.contract is ActivityResultContracts.RequestMultiplePermissions)
        compose.runOnIdle {
            owner.activityResultRegistry.dispatchResult(request.code, Activity.RESULT_CANCELED, null)
        }
        compose.onNodeWithText(app.getString(R.string.studio_gallery_settings)).assertExists()
        press(R.string.studio_pick_photo)
        assertTrue(requests[1].contract is ActivityResultContracts.PickVisualMedia)
        assertTrue(opened.isEmpty())
    }
}

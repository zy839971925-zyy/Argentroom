/* Photo access is optional. Verify the real Library entry and contracts on a compact phone. */
package com.argentroom.app

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.geometry.Offset
import java.io.File
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.material3.Button
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import com.argentroom.app.library.*
import com.argentroom.app.camera.CameraArchiveReturnMemory
import com.argentroom.app.camera.CameraArchiveBrowsePosition
import com.argentroom.app.camera.CameraOriginalArchive
import com.argentroom.app.camera.SpCameraStorage
import com.argentroom.app.camera.archiveJpegFixture
import com.argentroom.app.camera.bindCameraTestProviders
import com.argentroom.app.camera.shaGeometry
import androidx.exifinterface.media.ExifInterface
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
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h600dp")
class LibraryStudioUiTest {
    @get:Rule(order = 0) val hostActivity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    private val app get() = RuntimeEnvironment.getApplication()
    private data class Request(val code: Int, val contract: ActivityResultContract<*, *>, val intent: Intent)
    private val requests = mutableListOf<Request>()
    private val folders = mutableListOf<String>()
    private var pickerUnavailable = false
    private var cameraOpens = 0
    private var resumeClicks = 0
    private val opened = mutableListOf<Pair<Uri, List<LibraryEntry>>>()
    private val owner = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int, contract: ActivityResultContract<I, O>, input: I,
                options: ActivityOptionsCompat?,
            ) {
                if (pickerUnavailable) throw ActivityNotFoundException()
                requests += Request(requestCode, contract, contract.createIntent(app, input))
            }
        }
    }

    private fun start(
        style: StudioStyle = StudioStyle.GLASS,
        fontScale: Float = 1.5f,
        access: GalleryAccess = GalleryAccess.NONE,
        galleryLister: GalleryLister = GalleryLister { error("Must not list without access") },
        dark: Boolean = false,
        resume:LibraryResumeTarget?=null,
        reduceMotion:Boolean=true,
    ) {
        val library = LibraryViewModel(
            object : LibraryFolderStore {
                override var treeUri: String? = null
                override fun takeGrant(treeUri: String) = folders.add(treeUri)
                override fun releaseUnusedGrants() = Unit
            }, { LibraryListing("Roll 08", emptyList()) }, Dispatchers.Unconfined,
        )
        val gallery = GalleryViewModel(
            galleryLister, { access }, Dispatchers.Unconfined,
        )
        val albums = AlbumsViewModel(
            object : AlbumStore {
                override fun load() = emptyList<Album>()
                override fun save(albums: List<Album>) = Unit
            }, Dispatchers.Unconfined,
        )
        compose.setContent {
            val density = LocalDensity.current.density
            SpektraTheme(dark = dark, dynamicColor = false, studioStyle = style) {
                CompositionLocalProvider(
                    LocalActivityResultRegistryOwner provides owner,
                    LocalDensity provides Density(density, fontScale),
                    LocalSpReduceMotion provides reduceMotion,
                ) {
                    LibraryDestination(
                        library, albums, gallery, sharedIn = null, onSharedInTaken = {},
                        currentUri = resume?.let{"content://test/current.dng"}, onBack = {}, onOpen = { uri, frames -> opened += uri to frames },
                        onOpenCamera = { cameraOpens++ }, onOpenSettings = {},
                        resumeTarget=resume,onContinueEditing=if(resume!=null){{resumeClicks++}}else null,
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
        val fab = compose.onNodeWithContentDescription(app.getString(R.string.library_sources_add))
        assertFalse("Picker action is covered by the add menu", bounds.overlaps(fab.fetchSemanticsNode().touchBoundsInRoot))
        button.performClick()
    }

    @Test
    @Config(qualifiers = "zh-rCN-w320dp-h600dp-port-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun originalResumeIsVisibleAtDoubleTypeWithoutGalleryPermission() {
        start(fontScale=2f,resume=LibraryResumeTarget("private/folder/frame.dng",true),dark=true)
        val title=compose.onNodeWithText(app.getString(R.string.library_continue_editing))
        title.performScrollTo().assertIsDisplayed().assertHasClickAction()
        compose.onNodeWithText("frame.dng").assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.library_resume_access)).assertIsDisplayed()
        compose.onAllNodesWithContentDescription(app.getString(R.string.library_continue_editing))
            .assertCountEquals(0) // only the explicit card, no duplicate invisible icon
        val bounds=title.fetchSemanticsNode().touchBoundsInRoot
        assertTrue(bounds.height >= with(compose.density){48.dp.toPx()}-.5f)
        if(System.getenv("ARGENTROOM_DESK_PROOFS")=="1"){
            val out=java.io.File("build/reports/desk-proofs").apply{mkdirs()}
            java.io.File(out,"gallery-current-edit-no-access-2x.png").outputStream().use{
                assertTrue(compose.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG,100,it))}
        }
        title.performClick()
        compose.runOnIdle{assertEquals(1,resumeClicks);assertTrue(requests.isEmpty());assertTrue(opened.isEmpty())}
    }

    @Test
    @Config(qualifiers = "en-rUS-w390dp-h844dp-port-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun loadedGalleryShowsCurrentEditAndIndependentPhotoOpens() {
        bindCameraTestProviders(app)
        val capture=SpCameraStorage.newCapture(app,1798502400000L)
        val image=checkNotNull(android.graphics.BitmapFactory.decodeResource(app.resources,R.drawable.guide_harbour))
        try {capture.jpeg.outputStream().use{check(image.compress(Bitmap.CompressFormat.JPEG,94,it))}}
        finally {image.recycle()}
        val photo=checkNotNull(capture.retainCompleted(false))
        val other=LibraryEntry(SpCameraStorage.uriFor(app,photo).toString(),"Harbour.jpg","image/jpeg",1798502400000L,photo.length())
        start(fontScale=1f,access=GalleryAccess.FULL,galleryLister=GalleryLister{
            GalleryListing(listOf(other),emptyMap())
        },resume=LibraryResumeTarget("Current negative.dng",false))
        compose.waitUntil(10000){compose.onAllNodesWithContentDescription("Harbour.jpg").fetchSemanticsNodes().isNotEmpty()}
        compose.waitUntil(10000){LibraryThumbnails.cached(other.browseFrame())!=null}
        val resume=compose.onNodeWithText(app.getString(R.string.library_continue_editing))
        resume.assertIsDisplayed().assertHasClickAction()
        compose.onNodeWithText("Current negative.dng").assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.library_resume_access)).assertDoesNotExist()
        if(System.getenv("ARGENTROOM_DESK_PROOFS")=="1"){
            val out=java.io.File("build/reports/desk-proofs").apply{mkdirs()}
            java.io.File(out,"gallery-current-edit-loaded.png").outputStream().use{
                assertTrue(compose.onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG,100,it))}
        }
        resume.performClick()
        compose.onNodeWithContentDescription("Harbour.jpg").assertIsDisplayed().performClick()
        compose.runOnIdle{
            assertEquals(1,resumeClicks);assertEquals(other.documentUri,opened.single().first.toString())
            assertTrue(requests.isEmpty())
        }
    }

    @Test
    @Config(qualifiers = "en-rUS-w740dp-h360dp-land-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun shortLandscapeKeepsTheCompactResumeShortcutAndNoExtraCard() {
        start(fontScale=2f,resume=LibraryResumeTarget("Current negative.dng",false))
        compose.onNodeWithText("Current negative.dng").assertDoesNotExist()
        compose.onNodeWithContentDescription(app.getString(R.string.library_continue_editing))
            .assertIsDisplayed().assertHasClickAction().performClick()
        compose.runOnIdle{assertEquals(1,resumeClicks);assertTrue(requests.isEmpty())}
    }

    @Test fun largeGallerySearchKeepsTheSameActualFilteredFramesForOpening(){
        val rows=List(3000){i->
            val name=when(i){0->"alpha.jpg";1->"beta.jpg";else->"other-$i.jpg"}
            LibraryEntry("content://test/large/$i",name,"image/jpeg",(3000-i).toLong(),44L)
        }
        start(style=StudioStyle.MATERIAL,fontScale=1f,access=GalleryAccess.FULL,
            galleryLister=GalleryLister{GalleryListing(rows,emptyMap())})
        compose.waitUntil(10000){compose.onAllNodesWithContentDescription("alpha.jpg").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithTag("ar_library_search").performClick()
        compose.onNodeWithTag("ar_library_search_field").performTextInput("beta")
        compose.waitUntil(10000){compose.onAllNodesWithContentDescription("beta.jpg").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithContentDescription("alpha.jpg").assertDoesNotExist()
        compose.onNodeWithContentDescription("beta.jpg").assertIsDisplayed().performClick()
        compose.runOnIdle{
            assertEquals(rows[1].documentUri,opened.single().first.toString())
            assertEquals(listOf(rows[1]),opened.single().second)
        }
    }

    @Test fun largeGridSwitchesSourcesWithoutKeepingOldInteractiveRows() {
        fun listing(prefix:String) = List(3000) { index ->
            LibraryEntry("content://test/$prefix/$index", "$prefix-$index.jpg", "image/jpeg", 1000L, 1L)
        }
        val first = listing("first")
        val next = listing("next")
        val entries=mutableStateOf(first)
        val query=mutableStateOf(LibraryQuery(sort=LibrarySort.NAME, view=LibraryView.SQUARE))
        val opened=mutableListOf<String>()
        compose.setContent {
            SpektraTheme(dark=true,dynamicColor=false,studioStyle=StudioStyle.MATERIAL) {
                CompositionLocalProvider(LocalSpReduceMotion provides true) {
                    LibraryGrid(entries.value, query.value, emptyMap(), null, emptySet(),
                        onOpen={ opened += it.toString() }, onToggleSelected={})
                }
            }
        }
        fun waitFor(name:String) = compose.waitUntil(10_000) {
            compose.onAllNodesWithContentDescription(name).fetchSemanticsNodes().isNotEmpty()
        }
        waitFor("first-0.jpg")
        compose.onNodeWithContentDescription("first-0.jpg").assertIsDisplayed().performClick()
        compose.runOnIdle {
            entries.value=next
            query.value=query.value.copy(sort=LibrarySort.DATE, view=LibraryView.JUSTIFIED)
        }
        waitFor("next-0.jpg")
        compose.onNodeWithContentDescription("first-0.jpg").assertDoesNotExist()
        compose.onNodeWithContentDescription("next-0.jpg").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(listOf(first.first().documentUri, next.first().documentUri), opened) }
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

    @Test
    @Config(qualifiers = "zh-rCN-w320dp-h600dp-port-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun emptyLimitedAccessNeverClaimsThePhoneIsEmptyOrPromptsWithoutATap() {
        start(access = GalleryAccess.PARTIAL, galleryLister = GalleryLister { GalleryListing(emptyList(), emptyMap()) })
        compose.onNodeWithText(app.getString(R.string.gallery_empty_title)).assertDoesNotExist()
        compose.onNodeWithText(app.getString(R.string.gallery_partial_empty)).assertIsDisplayed()
        // Initial viewport, without performScrollTo: the third action must
        // fit above the floating button even at 1.5x on this 320dp device.
        val screen = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val controls = listOf(R.string.studio_pick_photo, R.string.studio_pick_file, R.string.gallery_partial_change)
        val zone = with(compose.density) { (screen.bottom - 80.dp.toPx()) to 48.dp.toPx() }
        for (label in controls) {
            val bounds = compose.onNodeWithText(app.getString(label)).fetchSemanticsNode().boundsInRoot
            assertTrue("Action clipped: $label · $bounds", bounds.height >= zone.second && bounds.bottom <= zone.first)
        }
        if (System.getenv("ARGENTROOM_DESK_PROOFS") == "1") {
            val image = compose.onRoot().captureToImage().asAndroidBitmap()
            val dir = File("build/reports/desk-proofs").apply { mkdirs() }
            dir.resolve("gallery-partial.png").outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        }
        press(R.string.gallery_partial_change)
        val request = requests.single()
        assertTrue(request.contract is ActivityResultContracts.RequestMultiplePermissions)
        compose.runOnIdle {
            owner.activityResultRegistry.dispatchResult(request.code, Activity.RESULT_CANCELED, null)
        }
        press(R.string.studio_pick_photo)
        assertEquals(2, requests.size)
        assertTrue(requests.last().contract is ActivityResultContracts.PickVisualMedia)
    }

    @Test fun missingPermissionUiKeepsOneShotImportAvailable() {
        start()
        pickerUnavailable = true
        press(R.string.studio_gallery_request)
        compose.onNodeWithText(app.getString(R.string.gallery_access_unavailable)).assertIsDisplayed()
        assertTrue(requests.isEmpty())
        pickerUnavailable = false
        press(R.string.studio_pick_file)
        assertTrue(requests.single().contract is ActivityResultContracts.OpenDocument)
    }

    @Test fun transientListingFailureCanRetryWithoutRequestingMoreAccess() {
        var outage = true
        start(access = GalleryAccess.FULL, galleryLister = GalleryLister {
            if (outage) throw SecurityException("temporarily unavailable")
            GalleryListing(emptyList(), emptyMap())
        })
        compose.onNodeWithText(app.getString(R.string.gallery_failed_title)).assertExists()
        compose.onNodeWithText(app.getString(R.string.studio_pick_photo)).assertHasClickAction()
        outage = false
        press(R.string.library_refresh)
        compose.onNodeWithText(app.getString(R.string.gallery_empty_title)).assertExists()
        compose.onNodeWithText(app.getString(R.string.gallery_failed_title)).assertDoesNotExist()
        assertTrue(requests.isEmpty())
    }

    @Test fun limitedGalleryUsesOneLabelledActionAtLargeType() {
        val row = LibraryEntry("content://test/roll-01", "IMG_01.jpg", "image/jpeg", 1L, 1L)
        start(fontScale = 1.7f, access = GalleryAccess.PARTIAL, galleryLister = GalleryLister {
            GalleryListing(listOf(row), emptyMap())
        })
        val title = app.getString(R.string.gallery_partial) + " · " + app.getString(R.string.gallery_partial_change)
        val scope = compose.onNodeWithText(title).assertIsDisplayed().assertHasClickAction()
        scope.assertHeightIsAtLeast(48.dp)
        val height = scope.fetchSemanticsNode().touchBoundsInRoot.height
        assertTrue("Access button left no room for the grid: $height", height <= with(compose.density) { 120.dp.toPx() })
        scope.performClick()
        assertTrue(requests.single().contract is ActivityResultContracts.RequestMultiplePermissions)
    }

    @Test
    @Config(qualifiers="zh-rCN-w390dp-h780dp-port-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun realLibraryDockDirectionalFramesAndRapidRetargetKeepOneDestination(){
        start(StudioStyle.MATERIAL,fontScale=1f,dark=true,reduceMotion=false)
        fun frame(name:String){
            if(System.getenv("ARGENTROOM_PANE_MOTION_PROOFS")!="1")return
            val dir=File("build/reports/pane-motion").apply{mkdirs()}
            dir.resolve("library-$name.png").outputStream().use{
                assertTrue(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG,100,it))
            }
        }
        val gallery=compose.onNodeWithTag("ar_library_tab_gallery")
        val album=compose.onNodeWithTag("ar_library_tab_albums")
        val folder=compose.onNodeWithTag("ar_library_tab_folder")
        gallery.assertIsSelected()
        frame("before")
        compose.mainClock.autoAdvance=false
        try{
            album.performClick()
            var elapsed=0L
            for(target in listOf(16L,64L,112L,224L,384L)){
                compose.mainClock.advanceTimeBy(target-elapsed)
                elapsed=target
                album.assertIsSelected()
                compose.onNodeWithText(app.getString(R.string.album_none_title)).assertExists()
                frame("album-%03d".format(target))
            }
            folder.performClick()
            compose.mainClock.advanceTimeBy(48)
            folder.assertIsSelected()
            compose.onNodeWithText(app.getString(R.string.album_none_title)).assertDoesNotExist()
            gallery.performClick()
            compose.mainClock.advanceTimeBy(48)
            gallery.assertIsSelected()
            compose.onNodeWithText(app.getString(R.string.album_none_title)).assertDoesNotExist()
            assertTrue(requests.isEmpty())
            assertEquals(0,cameraOpens)
        }finally{compose.mainClock.autoAdvance=true;compose.waitForIdle()}
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun floatingMaterialHomeBarSeparatesCameraAndDestinationsWithoutOverlappingImport() {
        start(StudioStyle.MATERIAL)
        val gallery = compose.onNodeWithTag("ar_library_tab_gallery")
        val album = compose.onNodeWithTag("ar_library_tab_albums")
        val folder = compose.onNodeWithTag("ar_library_tab_folder")
        val camera = compose.onNodeWithTag("ar_library_camera")
        val add = compose.onNodeWithTag("ar_library_add")
        gallery.assertIsSelected().assertIsDisplayed()
        album.assertIsDisplayed()
        folder.assertIsDisplayed()
        camera.assertHasClickAction().assertIsDisplayed()
        add.assertHasClickAction().assertIsDisplayed()
        val surface = compose.onNodeWithTag("ar_library_home_surface", useUnmergedTree = true)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val group = compose.onNodeWithTag("ar_library_home_group", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        assertEquals("Combined dock is centred in the safe content", root.center.x, group.center.x, 1f)
        assertEquals("Outer margins mirror one another", group.left - root.left, root.right - group.right, 1f)
        val minMargin = with(compose.density) { 8.dp.toPx() }
        assertTrue("Dock must float within the window horizontally", surface.left >= root.left + minMargin - .5f)
        assertTrue("Dock must not be a full-width fixed bar", surface.right <= root.right - minMargin + .5f)
        assertTrue("Dock must live at the bottom of the content", surface.top > root.center.y)
        val hit = with(compose.density) { 48.dp.toPx() }
        assertTrue(gallery.fetchSemanticsNode().touchBoundsInRoot.height >= hit - .5f)
        val cameraBounds = camera.fetchSemanticsNode().touchBoundsInRoot
        assertFalse(cameraBounds.overlaps(surface))
        assertFalse(cameraBounds.overlaps(album.fetchSemanticsNode().touchBoundsInRoot))
        assertFalse(cameraBounds.overlaps(folder.fetchSemanticsNode().touchBoundsInRoot))
        assertFalse(add.fetchSemanticsNode().touchBoundsInRoot.overlaps(cameraBounds))
        assertEquals("Camera is an equal-height round control", surface.height, cameraBounds.height, 1f)
        assertEquals("Capsule and camera share the same optical centreline", surface.center.y, cameraBounds.center.y, 1f)
        assertEquals(cameraBounds.height, cameraBounds.width, 1f)
        assertTrue("Independent buttons have a real gap", cameraBounds.left - surface.right >= minMargin - 1f)
        assertTrue(cameraBounds.right <= root.right - minMargin + .5f)
        camera.performClick()
        compose.runOnIdle { assertEquals(1, cameraOpens) }
        gallery.assertIsSelected()
        album.performClick()
        album.assertIsSelected()
        gallery.performClick()
        gallery.assertIsSelected()
        assertTrue(requests.isEmpty())
        if (System.getenv("ARGENTROOM_DESK_PROOFS") == "1") {
            val dir = File("build/reports/desk-proofs").apply { mkdirs() }
            val image = compose.onRoot().captureToImage().asAndroidBitmap()
            dir.resolve("gallery-dual-dock-light.png").outputStream().use {
                check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w320dp-h600dp-port-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun compactDarkHomeDockRetainsAllThreeDestinationsAtLargeTextAndDrag() {
        start(StudioStyle.MATERIAL, fontScale = 2f, dark = true)
        val gallery = compose.onNodeWithTag("ar_library_tab_gallery")
        val album = compose.onNodeWithTag("ar_library_tab_albums")
        val folder = compose.onNodeWithTag("ar_library_tab_folder")
        val camera = compose.onNodeWithTag("ar_library_camera")
        gallery.assertIsDisplayed().assertIsSelected()
        album.assertIsDisplayed()
        folder.assertIsDisplayed()
        camera.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val surface = compose.onNodeWithTag("ar_library_home_surface", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val cameraBounds = camera.fetchSemanticsNode().touchBoundsInRoot
        assertEquals(surface.height, cameraBounds.height, 1f)
        assertFalse(surface.overlaps(cameraBounds))
        // A real drag on the gallery bar, not an injected selected-state property.
        compose.onNodeWithTag("ar_library_bottom_dock", useUnmergedTree = true).performTouchInput {
            swipe(Offset(width / 6f, centerY), Offset(width * 5f / 6f, centerY), durationMillis = 500)
        }
        folder.assertIsSelected()
        assertEquals(0, cameraOpens)
        gallery.performClick()
        gallery.assertIsSelected()
        if (System.getenv("ARGENTROOM_DESK_PROOFS") == "1") {
            val dir = File("build/reports/desk-proofs").apply { mkdirs() }
            val image = compose.onRoot().captureToImage().asAndroidBitmap()
            dir.resolve("gallery-dual-dock-dark.png").outputStream().use {
                check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        }
    }

    @Test
    @Config(qualifiers="zh-rCN-w320dp-h600dp-port-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun loadedGalleryKeepsFullWidthFiltersAndDirectOriginalArchiveAtLargeType(){
        // Use the two actual packaged guide plates through real FileProvider
        // and native thumbnail decoding, not blank fake gallery squares.
        bindCameraTestProviders(app)
        val rows=listOf(R.drawable.guide_harbour,R.drawable.guide_harbour_800t).mapIndexed{index,asset->
            val capture=SpCameraStorage.newCapture(app,1767000000000L+index)
            val image=checkNotNull(android.graphics.BitmapFactory.decodeResource(app.resources,asset))
            try{capture.jpeg.outputStream().use{check(image.compress(Bitmap.CompressFormat.JPEG,94,it))}}
            finally{image.recycle()}
            val file=checkNotNull(capture.retainCompleted(false))
            LibraryEntry(SpCameraStorage.uriFor(app,file).toString(),"Guide-${index+1}.jpg","image/jpeg",
                1767000000000L+index,file.length())
        }
        start(StudioStyle.MATERIAL,fontScale=2f,dark=true,access=GalleryAccess.FULL,
            galleryLister=GalleryLister{GalleryListing(rows,emptyMap())})
        val archive=compose.onNodeWithTag("ar_library_browse_archive").assertIsDisplayed().assertHasClickAction()
        archive.assert(hasContentDescription(app.getString(R.string.camera_archive_title)))
        val filters=compose.onNodeWithTag("ar_library_filters",useUnmergedTree=true).assertIsDisplayed()
        assertFalse(archive.fetchSemanticsNode().touchBoundsInRoot.overlaps(filters.fetchSemanticsNode().boundsInRoot))
        val window=compose.onRoot().fetchSemanticsNode().boundsInRoot
        assertTrue(filters.fetchSemanticsNode().boundsInRoot.width>=window.width*.85f)
        val count=compose.onNodeWithTag("ar_library_visible_count").assertIsDisplayed()
        assertTrue(count.fetchSemanticsNode().boundsInRoot.width>0f)
        compose.onNodeWithTag("ar_library_search").assertIsDisplayed().assertHasClickAction()
        compose.waitUntil(15000){rows.all{LibraryThumbnails.cached(it.browseFrame())!=null}}
        if(System.getenv("ARGENTROOM_DESK_PROOFS")=="1" || System.getenv("ARGENTROOM_STUDIO_PROOFS")=="1"){
            val file=File("build/reports/desk-proofs/gallery-loaded-direct-archive-large.png")
            file.parentFile!!.mkdirs()
            file.outputStream().use{check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG,100,it))}
        }
        archive.performClick()
        compose.onNodeWithTag("camera.archive.list").assertExists()
        compose.onNodeWithText(app.getString(R.string.spcam_back)).performClick()
        compose.onNodeWithTag("ar_library_tab_gallery").assertIsSelected()
        assertTrue(requests.isEmpty())
    }

    @Test
    @Config(qualifiers="en-rUS-w840dp-h650dp-land-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun wideStartHasRealTwoPaneSourcesWithoutOverlappingTheDock(){
        start(StudioStyle.MATERIAL,dark=false)
        val intro=compose.onNodeWithTag("ar_library_start_intro",useUnmergedTree=true).assertIsDisplayed()
        val actions=compose.onNodeWithTag("ar_library_start_actions",useUnmergedTree=true).assertIsDisplayed()
        val photo=compose.onNodeWithTag("ar_library_start_photo").assertIsDisplayed().assertHasClickAction()
        val dock=compose.onNodeWithTag("ar_library_bottom_dock",useUnmergedTree=true)
        assertTrue(intro.fetchSemanticsNode().boundsInRoot.right<=actions.fetchSemanticsNode().boundsInRoot.left+1f)
        assertFalse(photo.fetchSemanticsNode().touchBoundsInRoot.overlaps(dock.fetchSemanticsNode().boundsInRoot))
        if(System.getenv("ARGENTROOM_DESK_PROOFS")=="1"){
            val file=File("build/reports/desk-proofs/gallery-wide-source-workspace.png")
            file.parentFile!!.mkdirs()
            file.outputStream().use{check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG,100,it))}
        }
        photo.performClick()
        assertTrue(requests.single().contract is ActivityResultContracts.PickVisualMedia)
    }

    @Test
    @Config(qualifiers="zh-rCN-w320dp-h600dp-port-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun privateOriginalArchiveIsDirectWithoutGalleryPermissionAtLargeType(){
        start(StudioStyle.MATERIAL,fontScale=2f,dark=true)
        verifyDirectOriginalArchive("gallery-direct-originals-large.png")
    }

    @Test
    @Config(qualifiers="zh-rCN-w320dp-h600dp-port-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun emptyPartialGalleryHasDirectOriginalArchiveAndKeepsRequestedScope(){
        start(StudioStyle.MATERIAL,fontScale=1f,access=GalleryAccess.PARTIAL,
            galleryLister=GalleryLister{GalleryListing(emptyList(),emptyMap())})
        compose.onNodeWithText(app.getString(R.string.gallery_partial_empty)).assertIsDisplayed()
        verifyDirectOriginalArchive("gallery-direct-originals-partial.png")
    }

    private fun verifyDirectOriginalArchive(proofName:String){
        val action=compose.onNodeWithTag("ar_library_start_archive")
        action.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertHasClickAction()
        val dock=compose.onNodeWithTag("ar_library_bottom_dock",useUnmergedTree=true)
        assertFalse(action.fetchSemanticsNode().touchBoundsInRoot.overlaps(dock.fetchSemanticsNode().boundsInRoot))
        if(System.getenv("ARGENTROOM_DESK_PROOFS")=="1"){
            val file=File("build/reports/desk-proofs",proofName)
            file.parentFile!!.mkdirs()
            val image=compose.onRoot().captureToImage().asAndroidBitmap()
            file.outputStream().use{check(image.compress(Bitmap.CompressFormat.PNG,100,it))}
        }
        action.performClick()
        val list=compose.onNodeWithTag("camera.archive.list")
        list.assertExists()
        list.performScrollToNode(hasTestTag("camera.archive.recovery"))
        compose.onNodeWithTag("camera.archive.recovery").assertIsDisplayed().performClick()
        compose.onNodeWithTag("camera.recovery.list").assertExists()
        compose.onNodeWithText(app.getString(R.string.spcam_back)).assertIsDisplayed().performClick()
        list.assertExists()
        compose.onNodeWithText(app.getString(R.string.spcam_back)).assertIsDisplayed().performClick()
        compose.onNodeWithTag("ar_library_tab_gallery").assertIsSelected()
        compose.runOnIdle{
            assertTrue(requests.isEmpty());assertTrue(opened.isEmpty())
            assertEquals(0,cameraOpens)
        }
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

    private fun showSources() {
        compose.onNodeWithContentDescription(app.getString(R.string.library_sources_add))
            .assertIsDisplayed().performClick()
        compose.onNodeWithTag("library.sources").assertIsDisplayed()
    }

    private fun choose(id: Int) {
        val button = compose.onNode(hasText(app.getString(id)) and hasAnyAncestor(hasTestTag("library.sources")))
        button.performScrollTo().assertIsDisplayed().assertHasClickAction()
        assertTrue(button.fetchSemanticsNode().touchBoundsInRoot.height >= with(compose.density) { 48.dp.toPx() } - .5f)
        button.performClick()
        compose.onNodeWithTag("library.sources").assertDoesNotExist()
    }

    @Test fun folderFromTheAddMenuGoesToTheResultOnlyAfterConfirmation() {
        start()
        val gallery = compose.onNodeWithText(app.getString(R.string.library_tab_gallery))
        showSources()
        assertTrue(requests.isEmpty())
        choose(R.string.library_choose_folder)
        val cancel = requests.single()
        assertTrue(cancel.contract is ActivityResultContracts.OpenDocumentTree)
        compose.runOnIdle { owner.activityResultRegistry.dispatchResult(cancel.code, Activity.RESULT_CANCELED, null) }
        gallery.assertIsSelected()
        assertTrue(folders.isEmpty())

        showSources()
        choose(R.string.library_choose_folder)
        val folderUri = Uri.parse("content://photo/tree/roll08")
        compose.runOnIdle {
            owner.activityResultRegistry.dispatchResult(requests[1].code, Activity.RESULT_OK, Intent().setData(folderUri))
        }
        compose.onNodeWithText(app.getString(R.string.library_tab_folder)).assertIsSelected()
        compose.onNodeWithText("Roll 08").assertIsDisplayed()
        assertEquals(listOf(folderUri.toString()), folders)
        assertTrue(opened.isEmpty())
    }

    @Test fun missingPickerDoesNotAskForMoreAccessOrBlockTheOtherRoutes() {
        start(StudioStyle.MATERIAL)
        pickerUnavailable = true
        showSources()
        choose(R.string.editor_source_open_raw)
        compose.onNodeWithText(app.getString(R.string.library_sources_unavailable)).assertIsDisplayed()
        assertTrue(requests.isEmpty())
        pickerUnavailable = false
        showSources()
        choose(R.string.editor_open_photo)
        assertTrue(requests.single().contract is ActivityResultContracts.PickVisualMedia)
    }

    @Test
    @Config(qualifiers = "zh-rCN-w390dp-h844dp-port-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun separateOpenAndImportShowTheDestinationAndDoNotRunOnDismiss() {
        start(fontScale = 1f)
        showSources()
        val album = app.getString(R.string.album_imported)
        compose.onNodeWithText(app.getString(R.string.library_sources_many, album)).assertIsDisplayed()
        if (System.getenv("ARGENTROOM_DESK_PROOFS") == "1") {
            val image = compose.onNodeWithTag("library.sources").captureToImage().asAndroidBitmap()
            val dir = File("build/reports/desk-proofs").apply { mkdirs() }
            dir.resolve("library-sources.png").outputStream().use { out ->
                check(image.compress(Bitmap.CompressFormat.PNG, 100, out))
            }
        }
        compose.onNodeWithContentDescription(app.getString(R.string.screen_close)).performClick()
        compose.onNodeWithTag("library.sources").assertDoesNotExist()
        assertTrue(requests.isEmpty())

        showSources()
        choose(R.string.library_import_photos)
        val photos = requests.single()
        assertTrue(photos.contract is ActivityResultContracts.PickMultipleVisualMedia)
        compose.runOnIdle { owner.activityResultRegistry.dispatchResult(photos.code, Activity.RESULT_CANCELED, null) }
        showSources()
        choose(R.string.library_import_files)
        assertTrue(requests[1].contract is ActivityResultContracts.OpenMultipleDocuments)
        assertTrue(opened.isEmpty())
        assertTrue(folders.isEmpty())
    }

    @Test
    @Config(qualifiers="zh-rCN-w320dp-h600dp-port-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun actualArchiveFilterAndPositionSurviveExplicitLibraryEditorReturnAtDoubleType(){
        bindCameraTestProviders(app)
        val captures=listOf(1_740_000_000_000L,1_740_000_060_000L,1_740_000_120_000L,1_700_000_000_000L)
            .map{SpCameraStorage.newCapture(app,it)}
        val files=captures.map{archiveJpegFixture(app,it,ExifInterface.ORIENTATION_NORMAL)}
        val initialHashes=files.associateWith(::shaGeometry)
        val fixture=System.getenv("ARGENTROOM_STRICT_RAW_FIXTURE")
        if(System.getenv("ARGENTROOM_STRICT_RAW_PROOF")!="1")org.junit.Assume.assumeTrue("Pinned real public DNG",fixture!=null)
        val source=File(requireNotNull(fixture))
        assertEquals("50bc64ee8cfbbfb6c0531e29ab428ff985506a16fe2d1d2e74656f21b54505f6",shaGeometry(source))
        source.copyTo(captures[1].dng)
        val negative=checkNotNull(captures[1].retainCompleted(true))
        val library=LibraryViewModel(object:LibraryFolderStore{
            override var treeUri:String?=null
            override fun takeGrant(treeUri:String)=true
            override fun releaseUnusedGrants()=Unit
        },{LibraryListing("Folder",emptyList())},Dispatchers.Unconfined)
        val gallery=GalleryViewModel(GalleryLister{error("No gallery permission")},{GalleryAccess.NONE},Dispatchers.Unconfined)
        val albums=AlbumsViewModel(object:AlbumStore{
            override fun load()=emptyList<Album>()
            override fun save(albums:List<Album>)=Unit
        },Dispatchers.Unconfined)
        val memory=CameraArchiveReturnMemory()
        var shownLibrary by mutableStateOf(true)
        var resume by mutableStateOf<CameraArchiveBrowsePosition?>(null)
        var sourceUri:Uri?=null
        var roll=emptyList<BrowseFrame>()
        val openedPositions=mutableListOf<CameraArchiveBrowsePosition>()
        var resumeCount=0
        compose.setContent{
            SpektraTheme(dark=true,dynamicColor=false,studioStyle=StudioStyle.MATERIAL){
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner,
                    LocalDensity provides Density(1f,2f),LocalSpReduceMotion provides true){
                    if(shownLibrary){
                        LibraryDestination(library,albums,gallery,sharedIn=null,onSharedInTaken={},currentUri=sourceUri?.toString(),
                            onBack={},onOpen={_,_->error("A selected archive roll must use the exact return route")},
                            archiveResume=resume,onArchiveResumeTaken={resume=null;resumeCount++},
                            onOpenArchiveRoll={uri,entries,position->
                                val frozen=entries.map{it.browseFrame()}
                                memory.record(uri.toString(),frozen,position)
                                sourceUri=uri;roll=frozen;openedPositions+=position;shownLibrary=false
                            })
                    }else Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){
                        Button(onClick={resume=memory.take(sourceUri?.toString(),roll);shownLibrary=true}){
                            Text("Return from editor harness")
                        }
                    }
                }
            }
        }
        val start=compose.onNodeWithTag("ar_library_start_archive")
        start.performScrollTo().assertIsDisplayed().performClick()
        val list=compose.onNodeWithTag("camera.archive.list")
        val jpegFilter=hasTestTag("camera.archive.format.JPEG")
        compose.waitUntil(10_000){runCatching{list.performScrollToNode(jpegFilter);true}.getOrDefault(false)}
        compose.onNode(jpegFilter).assertIsDisplayed().performClick()
        val originals=CameraOriginalArchive.list(app).originals
        val target=originals.single{it.name==files[1].name}
        val date=target.shutter.take(10).replace(':','-')
        val query=hasTestTag("camera.archive.query")
        list.performScrollToNode(query)
        compose.onNode(query).performTextReplacement(date)
        val tag=hasTestTag("camera.archive.original."+target.name)
        val edit=hasText(app.getString(R.string.camera_proof_edit)) and hasAnyAncestor(tag)
        list.performScrollToNode(tag)
        list.performScrollToNode(edit)
        val editNode=compose.onNode(edit)
        editNode.assertIsDisplayed().assertHasClickAction().performClick()
        compose.runOnIdle{
            assertEquals(target.uri,sourceUri)
            assertEquals(3,roll.size)
            assertTrue(roll.none{it.raw||it.uri.endsWith(files.last().name)})
            assertEquals(date,openedPositions.single().query)
            assertEquals("JPEG",openedPositions.single().format)
        }
        // A newly shot photo while the editor is open shifts indices but
        // cannot shift the stable archive anchor. Raw/other-date remain excluded.
        val addition=SpCameraStorage.newCapture(app,1_740_000_180_000L)
        val added=archiveJpegFixture(app,addition,ExifInterface.ORIENTATION_NORMAL)
        compose.onNodeWithText("Return from editor harness").performClick()
        compose.waitUntil(12_000){runCatching{compose.onNode(edit).assertIsDisplayed();true}.getOrDefault(false)}
        // Do not scroll to find the previous target. Its actual restored
        // position must expose the same touch action after asynchronous list.
        compose.onNode(tag and SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription,
            app.getString(R.string.camera_archive_current_edit))).assertExists()
        if(System.getenv("ARGENTROOM_ARCHIVE_RETURN_PROOFS")=="1"){
            val image=compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
            File("build/reports/original-archive").also{it.mkdirs()}.resolve("archive-return-large.png").outputStream().use{
                assertTrue(image.compress(Bitmap.CompressFormat.PNG,100,it))
            }
        }
        compose.onNode(edit).assertIsDisplayed().performClick()
        compose.runOnIdle{
            assertEquals(2,openedPositions.size)
            val first=openedPositions[0];val next=openedPositions[1]
            assertEquals(first.firstVisibleKey,next.firstVisibleKey)
            assertTrue(kotlin.math.abs(first.scrollOffset-next.scrollOffset)<=2)
            assertEquals(first.copy(scrollOffset=next.scrollOffset),next)
            assertEquals(4,roll.size);assertTrue(roll.any{it.uri.endsWith(added.name)})
        }
        compose.onNodeWithText("Return from editor harness").performClick()
        compose.waitUntil(12_000){runCatching{compose.onNode(edit).assertIsDisplayed();true}.getOrDefault(false)}
        list.performScrollToNode(jpegFilter);compose.onNode(jpegFilter).assertIsSelected()
        list.performScrollToNode(query);compose.onNode(query).assertTextContains(date)
        list.performScrollToNode(hasText(app.getString(R.string.camera_archive_results,4,6)))
        compose.onNodeWithText(app.getString(R.string.camera_archive_results,4,6)).assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.spcam_back)).assertIsDisplayed().performClick()
        compose.onNode(isDialog()).assertDoesNotExist()
        compose.runOnIdle{assertEquals(2,resumeCount);assertTrue(requests.isEmpty())}
        initialHashes.forEach{(file,hash)->assertEquals(hash,shaGeometry(file))}
        assertEquals(shaGeometry(source),shaGeometry(negative))
    }
}

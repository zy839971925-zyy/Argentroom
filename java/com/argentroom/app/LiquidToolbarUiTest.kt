/* Argentroom — Liquid Glass action/semantics regression. SPDX-License-Identifier: GPL-3.0-only */
package com.argentroom.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.argentroom.app.library.LibraryTab
import com.argentroom.app.library.LibraryTabs
import com.argentroom.app.settings.StudioStyle
import com.argentroom.app.silverphase.SpEditorTopBar
import com.argentroom.app.silverphase.SpText
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.ui.LiquidToolbar
import com.argentroom.app.ui.LocalStudioChrome
import com.argentroom.app.ui.SpektraTheme
import com.argentroom.app.ui.StudioChrome
import com.argentroom.app.ui.StudioIconAction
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
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LiquidToolbarUiTest {
    @get:Rule(order = 0) val hostActivity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()
    private val style = mutableStateOf(StudioStyle.GLASS)
    private val reduced = mutableStateOf(false)
    private val enabled = mutableStateOf(true)
    private val opaque = mutableStateOf(false)
    private val vertical = mutableStateOf(false)
    private val clicks = mutableListOf<String>()

    private fun launch() {
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false, studioStyle = style.value) {
                // Fix optics to vector fallback. The full physical AGSL lane is device-only.
                CompositionLocalProvider(
                    LocalStudioChrome provides StudioChrome(style.value, opaque = opaque.value),
                    LocalSpReduceMotion provides reduced.value,
                ) {
                    LiquidToolbar(
                        Modifier.testTag("toolbar").background(Color.Black),
                        vertical = vertical.value,
                    ) {
                        if (vertical.value) Column {
                            StudioIconAction({ clicks += "save" }, Modifier.semantics { contentDescription = "save" }, enabled.value) { Text("A") }
                            StudioIconAction({ clicks += "more" }, Modifier.semantics { contentDescription = "more" }) { Text("B") }
                        } else Row {
                            StudioIconAction({ clicks += "save" }, Modifier.semantics { contentDescription = "save" }, enabled.value) { Text("A") }
                            StudioIconAction({ clicks += "more" }, Modifier.semantics { contentDescription = "more" }) { Text("B") }
                        }
                    }
                }
            }
        }
    }

    private fun gap(): Color {
        val pixels = compose.onNodeWithTag("toolbar").captureToImage().toPixelMap()
        return pixels[pixels.width / 2, pixels.height / 2]
    }

    @Test fun fusionChangesThePixelsNotTheTouchTargetAndReleasesOnce() {
        launch()
        val a = compose.onNodeWithContentDescription("save").assertWidthIsEqualTo(48.dp)
        val b = compose.onNodeWithContentDescription("more").assertHeightIsEqualTo(48.dp)
        val gapBefore = gap()
        a.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(200)
        assertNotEquals(gapBefore, gap())
        assertTrue(clicks.isEmpty())
        a.assertWidthIsEqualTo(48.dp).performTouchInput { up() }
        compose.mainClock.advanceTimeBy(500)
        assertEquals(gapBefore, gap())
        b.performClick()
        compose.runOnIdle { assertEquals(listOf("save", "more"), clicks) }
    }

    @Test fun cancelAndDisableDoNotDispatchAndMaterialCanBeRestoredLive() {
        launch()
        val a = compose.onNodeWithContentDescription("save")
        a.performTouchInput { down(center); advanceEventTime(120); cancel() }
        compose.runOnIdle { enabled.value = false }
        a.assertIsNotEnabled()
        compose.runOnIdle { enabled.value = true; style.value = StudioStyle.MATERIAL }
        a.assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(listOf("save"), clicks) }
    }

    @Test fun realEditorSaveAndOverflowStayIndependentlyClickableAsTheirGlassFuses() {
        val resources = RuntimeEnvironment.getApplication().resources
        SpText.bind(resources)
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false, studioStyle = StudioStyle.GLASS) {
                CompositionLocalProvider(LocalStudioChrome provides StudioChrome(StudioStyle.GLASS)) {
                    SpEditorTopBar(
                        onBack = { clicks += "back" }, exportVisible = true, exportEnabled = true,
                        onExport = { clicks += "save" }, onMenu = { clicks += "menu" },
                        onMenuOrigin = {}, onExportOrigin = {},
                        modifier = Modifier.testTag("glassEditorBar").background(Color.Black),
                    )
                }
            }
        }
        val bar = compose.onNodeWithTag("glassEditorBar")
        val save = compose.onNodeWithTag("ar_editor_export").assertHasClickAction().assertWidthIsEqualTo(48.dp)
        val menu = compose.onNodeWithContentDescription(resources.getString(R.string.sp_menu))
            .assertHasClickAction().assertWidthIsEqualTo(48.dp)
        val a = save.fetchSemanticsNode().touchBoundsInRoot
        val b = menu.fetchSemanticsNode().touchBoundsInRoot
        assertFalse(a.overlaps(b))
        val barRect = bar.fetchSemanticsNode().boundsInRoot
        val x = ((a.right + b.left) * .5f - barRect.left).toInt()
        val y = (a.center.y - barRect.top).toInt()
        fun pixel(): Color {
            val shot = bar.captureToImage().toPixelMap()
            return shot[x, y]
        }
        val rest = pixel()
        save.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(200)
        assertNotEquals(rest, pixel())
        assertEquals(a, save.fetchSemanticsNode().touchBoundsInRoot)
        assertEquals(b, menu.fetchSemanticsNode().touchBoundsInRoot)
        compose.runOnIdle { assertTrue(clicks.isEmpty()) }
        save.performTouchInput { up() }
        compose.mainClock.advanceTimeBy(400)
        assertEquals(rest, pixel())
        menu.performSemanticsAction(SemanticsActions.OnClick)
        compose.runOnIdle { assertEquals(listOf("save", "menu"), clicks) }
    }

    @Test fun libraryDockAtTwoHundredPercentRtlKeepsTabsReachableWithoutMovingTheirTargets() {
        val resources = RuntimeEnvironment.getApplication().resources
        val galleryLabel = resources.getString(R.string.library_tab_gallery)
        val albumsLabel = resources.getString(R.string.library_tab_albums)
        val folderLabel = resources.getString(R.string.library_tab_folder)
        val selected = mutableStateOf(LibraryTab.GALLERY)
        var pixels48 = 0f
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false, studioStyle = StudioStyle.GLASS) {
                val density = LocalDensity.current.density
                pixels48 = 48f * density
                CompositionLocalProvider(
                    LocalStudioChrome provides StudioChrome(StudioStyle.GLASS, opaque = true),
                    LocalSpReduceMotion provides true,
                    LocalLayoutDirection provides LayoutDirection.Rtl,
                    LocalDensity provides Density(density, 2f),
                ) {
                    LibraryTabs(tab = selected.value, onTab = { selected.value = it }, floatingDock = true)
                }
            }
        }
        val gallery = compose.onNodeWithText(galleryLabel).assertIsSelected().assertHasClickAction()
        val albums = compose.onNodeWithText(albumsLabel).assertHasClickAction()
        val folder = compose.onNodeWithText(folderLabel).assertHasClickAction()
        val g = gallery.fetchSemanticsNode().boundsInRoot
        val a = albums.fetchSemanticsNode().boundsInRoot
        assertTrue("The first page belongs on the right in RTL", g.center.x > a.center.x)
        assertTrue(g.height + 1f >= pixels48)
        assertFalse(g.overlaps(a))
        // Large labels are allowed to scroll; activating a label always uses its own tab action.
        if (compose.onAllNodes(hasScrollAction()).fetchSemanticsNodes().isNotEmpty()) {
            folder.performScrollTo()
        }
        folder.assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
        folder.assertIsSelected()
        gallery.assertIsNotSelected()
        compose.runOnIdle { assertEquals(LibraryTab.FOLDER, selected.value) }
    }

    @Test fun reducedMotionKeepsOpaqueVerticalGeometryStillWhileActionsWork() {
        reduced.value = true
        opaque.value = true
        vertical.value = true
        launch()
        val before = gap()
        val a = compose.onNodeWithContentDescription("save")
        a.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(180)
        assertEquals(before, gap())
        a.performTouchInput { up() }
        compose.runOnIdle { assertEquals(listOf("save"), clicks) }
    }
}

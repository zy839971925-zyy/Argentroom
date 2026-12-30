/* Argentroom · paired preview inspection, drawing and read-lease lifetime. GPLv3. */
package com.argentroom.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.argentroom.app.editor.CompareSlider
import com.argentroom.app.editor.PreviewRegion
import com.argentroom.app.library.PhotoSwipeNeighbours
import com.argentroom.app.render.acquirePreviewLease
import com.argentroom.app.render.retirePreviewBitmap
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.SpText
import com.argentroom.app.ui.SpektraTheme
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w390dp-h844dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CompareDetailUiTest {
    @get:Rule(order = 0) val hostActivity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    private val res get() = RuntimeEnvironment.getApplication().resources
    private fun action(id: Int) = compose.onNodeWithContentDescription(res.getString(id))
    private fun zoom(level: Int) = compose.onNodeWithContentDescription(
        res.getString(R.string.tool_viewer_detail_zoom, level),
    )
    private fun slider() = action(R.string.tool_viewer_compare_desc)
    private fun toggle() = action(R.string.tool_viewer_detail_hide)
    private fun position(x: Int, y: Int) {
        val state = toggle().fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        assertEquals(res.getString(R.string.tool_viewer_detail_position, x, y), state)
    }

    @Before fun bind() = SpText.bind(res)

    private fun plate(first: Boolean): Bitmap {
        val bitmap = Bitmap.createBitmap(400, 200, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint()
        canvas.drawColor(android.graphics.Color.BLACK)
        paint.color = if (first) android.graphics.Color.RED else android.graphics.Color.BLUE
        canvas.drawRect(200f, 0f, 400f, 100f, paint)
        paint.color = if (first) android.graphics.Color.GREEN else android.graphics.Color.YELLOW
        canvas.drawRect(0f, 100f, 200f, 200f, paint)
        return bitmap
    }

    private val before by lazy { plate(true) }
    private var after by mutableStateOf<Bitmap?>(null)
    private var peek by mutableStateOf(false)
    private var adjusted by mutableStateOf(false)
    private var visible by mutableStateOf(true)

    private fun mount(font: Float = 1f, rtl: Boolean = false, reduce: Boolean = true) {
        after = plate(false)
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                val density = LocalDensity.current.density
                CompositionLocalProvider(
                    LocalSpReduceMotion provides reduce,
                    LocalDensity provides Density(density, font),
                    LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
                ) {
                    Box(Modifier.fillMaxSize().testTag("screen")) {
                        if (visible) CompareSlider(before, after!!, showOriginal = peek,beforeIncludesArtisticBalance=adjusted)
                    }
                }
            }
        }
    }

    private fun pairedColors(left: Color, right: Color) {
        val row = toggle().fetchSemanticsNode().boundsInRoot
        val root = compose.onNodeWithTag("screen")
        val y = (row.bottom - root.fetchSemanticsNode().boundsInRoot.top).toInt() + 16
        val pixels = root.captureToImage().toPixelMap()
        assertEquals(left, pixels[pixels.width / 4, y])
        assertEquals(right, pixels[pixels.width * 3 / 4, y])
    }

    @Test fun tapAndDragMoveBothPlatesTogetherAndPeekingRestoresThePoint() {
        mount()
        position(50, 50)
        zoom(4).assertIsSelected()
        slider().performTouchInput { click(Offset(width * .75f, height * .2f)) }
        position(75, 20)
        pairedColors(Color.Red, Color.Blue)
        zoom(2).performClick().assertIsSelected()
        pairedColors(Color.Red, Color.Blue)
        slider().performTouchInput {
            swipe(Offset(width * .75f, height * .2f), Offset(width * .25f, height * .8f))
        }
        position(25, 80)
        pairedColors(Color.Green, Color.Yellow)
        compose.runOnIdle { peek = true }
        action(R.string.sp_state_original).assertIsDisplayed()
        toggle().assertDoesNotExist()
        zoom(2).assertDoesNotExist()
        compose.runOnIdle { peek = false }
        position(25, 80)
        zoom(2).assertIsSelected()
        pairedColors(Color.Green, Color.Yellow)
    }

    @Test fun honestAdjustedInputKeepsTheWipeAndActualHoldSemantics(){
        mount()
        slider().performSemanticsAction(SemanticsActions.SetProgress){assertTrue(it(.23f))}
        compose.runOnIdle{adjusted=true}
        slider().assertDoesNotExist()
        val adjustedSlider=action(R.string.tool_viewer_adjusted_compare_desc).assertIsDisplayed()
        assertEquals(.23f,adjustedSlider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current,.001f)
        compose.runOnIdle{peek=true}
        action(R.string.tool_viewer_adjusted_basis_desc).assertIsDisplayed()
        action(R.string.sp_state_original).assertDoesNotExist()
        compose.runOnIdle{peek=false}
        assertEquals(.23f,adjustedSlider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current,.001f)
        compose.runOnIdle{adjusted=false}
        slider().assertIsDisplayed()
        assertEquals(.23f,slider().fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current,.001f)
    }

    @Test fun lowerLeftPixelIsNotCoveredByEitherCloseUpCaption() {
        mount()
        slider().performTouchInput { click(Offset(width * .02f, height * .97f)) }
        position(2, 97)
        val bounds = toggle().fetchSemanticsNode().boundsInRoot
        val root = compose.onNodeWithTag("screen")
        val y = (bounds.bottom - root.fetchSemanticsNode().boundsInRoot.top).toInt() + 88
        val pixels = root.captureToImage().toPixelMap()
        assertEquals(Color.Green, pixels[32, y])
        assertEquals(Color.Yellow, pixels[pixels.width / 2 + 24, y])
    }

    @Test fun controlsAreSeparateFromTheWipeAndProvideKeyboardAndTalkBackMotion() {
        mount()
        val wipe = slider()
        wipe.performSemanticsAction(SemanticsActions.RequestFocus)
        wipe.performKeyInput { pressKey(Key.DirectionDown); pressKey(Key.DirectionLeft) }
        position(45, 55)
        fun custom(id: Int) {
            val actions = toggle().fetchSemanticsNode().config[SemanticsActions.CustomActions]
            val action = actions.single { it.label == res.getString(id) }
            compose.runOnIdle { assertTrue(action.action()) }
        }
        custom(R.string.tool_viewer_detail_up)
        position(45, 45)
        custom(R.string.tool_viewer_detail_down)
        position(45, 55)
        toggle().performClick()
        action(R.string.tool_viewer_detail_show).assertIsDisplayed()
        wipe.performTouchInput { click(Offset(width * .7f, height * .2f)) }
        zoom(2).performClick()
        position(70, 55) // Keep the previous row when the detail strip is closed.
        zoom(4).assertIsNotSelected()
        val reset = wipe.fetchSemanticsNode().config[SemanticsActions.CustomActions]
            .single { it.label == res.getString(R.string.tool_viewer_compare_split_half) }
        compose.runOnIdle { assertTrue(reset.action()) }
        position(50, 50)
    }

    @Test @Config(qualifiers = "zh-rCN-w320dp-h600dp-port-mdpi")
    fun compactLargeTextKeepsFullTouchTargetsAndPhysicalLeftOriginalUnderRtl() {
        mount(font = 1.8f, rtl = true)
        val photo = slider().fetchSemanticsNode().boundsInRoot
        val actions = listOf(toggle(), zoom(2), zoom(4))
            .map { it.assertIsDisplayed().fetchSemanticsNode().touchBoundsInRoot }
        assertTrue(actions.all { it.top > photo.bottom && it.width >= 48f && it.height >= 48f })
        assertTrue(actions.zipWithNext().none { it.first.overlaps(it.second) })
        slider().performTouchInput { click(Offset(width * .75f, height * .2f)) }
        position(75, 20)
        pairedColors(Color.Red, Color.Blue)
    }

    @Test @Config(qualifiers = "en-rUS-w844dp-h390dp-land-mdpi")
    fun landscapeWithoutLetterboxKeepsTheOrdinaryUnobscuredWipe() {
        mount()
        toggle().assertDoesNotExist()
        zoom(4).assertDoesNotExist()
        slider().assertIsDisplayed().performTouchInput { click(centerRight) }
        val progress = slider().fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        assertTrue(progress.current > .95f)
    }

    @Test fun aPendingSplitDoesNotStealTheOnlyVisiblePhotoThenThePairedDividerOwnsTheSwipe() {
        var original by mutableStateOf<Bitmap?>(null)
        val moves = mutableListOf<Int>()
        val neighbours = PhotoSwipeNeighbours("frame", null, null, true, true) { moves += it }
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                CompositionLocalProvider(LocalSpReduceMotion provides true) {
                    Box(Modifier.fillMaxSize().testTag("photo")) {
                        PreviewRegion(
                            zoomRequests = emptyFlow(), preview = after, placeholder = null, before = original,
                            busy = false, decoding = false, exporting = false, renderErr = null,
                            compareMode = true, showHistogram = false, showClipping = false,
                            gpuEnabled = false, gpuProxy = null, gpuLut = null, gpuGain = 1f,
                            onPointPicked = { _, _ -> }, onOpenMagnifier = {},
                            renderKey = 0, roiOverlay = null, onRoiSettled = {}, onRoiCleared = {},
                            swipe = neighbours,
                        )
                    }
                }
            }
        }
        slider().assertDoesNotExist()
        val photo = compose.onNodeWithTag("photo")
        // No frame or stand-in yet. Even a full-width drag must do nothing.
        photo.performTouchInput { swipeLeft() }
        compose.runOnIdle {
            assertTrue(moves.isEmpty())
            after = plate(false)
        }
        action(R.string.editor_preview_desc_film).assertIsDisplayed()
        photo.performTouchInput { swipeLeft() }
        compose.runOnIdle { assertEquals(listOf(1), moves) }

        // Starting on one photo does not reserve a page change over a split
        // view that became ready before the finger left the screen.
        photo.performTouchInput {
            down(centerRight - Offset(20f, 0f))
            moveTo(center)
        }
        compose.runOnIdle { original = before }
        slider().assertIsDisplayed()
        photo.performTouchInput { up() }
        compose.runOnIdle { assertEquals(listOf(1), moves) }
        slider().performTouchInput { swipeRight() }
        val progress = slider().fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        assertTrue("Drag the divider, not the picture", progress.current > .8f)
        compose.runOnIdle { assertEquals(listOf(1), moves) }
    }

    @Test fun aSwipeSettlingOnTheOldPhotoCannotCommitBehindANewOne() {
        after = plate(false)
        var key by mutableStateOf("old")
        val moves = mutableListOf<String>()
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                CompositionLocalProvider(LocalSpReduceMotion provides false) {
                    Box(Modifier.fillMaxSize().testTag("photo")) {
                        val owner = key
                        PreviewRegion(
                            zoomRequests = emptyFlow(), preview = after, placeholder = null, before = null,
                            busy = false, decoding = false, exporting = false, renderErr = null,
                            compareMode = false, showHistogram = false, showClipping = false,
                            gpuEnabled = false, gpuProxy = null, gpuLut = null, gpuGain = 1f,
                            onPointPicked = { _, _ -> }, onOpenMagnifier = {},
                            renderKey = 0, roiOverlay = null, onRoiSettled = {}, onRoiCleared = {},
                            swipe = PhotoSwipeNeighbours(owner, null, null, true, false) { moves += owner },
                        )
                    }
                }
            }
        }
        val photo = compose.onNodeWithTag("photo")
        photo.assertIsDisplayed()
        compose.mainClock.autoAdvance = false
        photo.performTouchInput { swipeLeft() }
        compose.mainClock.advanceTimeByFrame()
        compose.runOnUiThread { key = "new" }
        compose.mainClock.advanceTimeBy(600L)
        compose.mainClock.autoAdvance = true
        compose.runOnIdle { assertTrue("A stale release committed $moves", moves.isEmpty()) }
        photo.performTouchInput { swipeLeft() }
        compose.runOnIdle { assertEquals(listOf("new"), moves) }
    }

    @Test fun announceOnlyWhatTheActualFrameCanDoBeforeDuringAndAfterASplit() {
        var original by mutableStateOf<Bitmap?>(null)
        val callbacks = mutableListOf<String>()
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                Box(Modifier.fillMaxSize()) {
                    PreviewRegion(
                        zoomRequests = emptyFlow(), preview = after, placeholder = before, before = original,
                        busy = false, decoding = false, exporting = false, renderErr = null,
                        compareMode = true, showHistogram = false, showClipping = false,
                        gpuEnabled = false, gpuProxy = null, gpuLut = null, gpuGain = 1f,
                        onPointPicked = { _, _ -> callbacks += "toggle" },
                        onOpenMagnifier = { callbacks += "magnifier" },
                        renderKey = 0, roiOverlay = null, onRoiSettled = {}, onRoiCleared = {},
                        peekOriginal = peek,
                    )
                }
            }
        }
        action(R.string.sp_state_preview).assertIsDisplayed()
        action(R.string.editor_preview_desc_compare).assertDoesNotExist()
        compose.runOnIdle { after = plate(false) }
        action(R.string.editor_preview_desc_compare).assertDoesNotExist()
        val actions = action(R.string.editor_preview_desc_film).assertIsDisplayed()
            .fetchSemanticsNode().config[SemanticsActions.CustomActions]
        listOf(R.string.editor_toggle_chrome, R.string.editor_preview_action_magnifier).forEach { id ->
            val single = actions.single { it.label == res.getString(id) }
            compose.runOnIdle { assertTrue(single.action()) }
        }
        assertEquals(listOf("toggle", "magnifier"), callbacks)
        compose.runOnIdle { original = before }
        action(R.string.editor_preview_desc_compare).assertIsDisplayed()
        slider().assertIsDisplayed()
        compose.runOnIdle { peek = true }
        action(R.string.tool_viewer_original_desc).assertIsDisplayed()
        action(R.string.editor_preview_desc_compare).assertDoesNotExist()
        slider().assertDoesNotExist()
        compose.runOnIdle { peek = false }
        slider().assertIsDisplayed()
    }

    @Test fun resizingTheRealPreviewForAPanelDropsDetailWithoutStartingAnRoiOrMovingTheDivider() {
        var panel by mutableStateOf(0.dp)
        after = plate(false)
        val callbacks = mutableListOf<String>()
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                Box(Modifier.fillMaxSize().testTag("screen")) {
                    PreviewRegion(
                        zoomRequests = emptyFlow(), preview = after, placeholder = null, before = before,
                        busy = false, decoding = false, exporting = false, renderErr = null,
                        compareMode = true, showHistogram = false, showClipping = true,
                        gpuEnabled = true, gpuProxy = null, gpuLut = null, gpuGain = 1f,
                        onPointPicked = { _, _ -> callbacks += "sample" },
                        onOpenMagnifier = { callbacks += "magnifier" },
                        renderKey = 0, roiOverlay = null, onRoiSettled = { callbacks += "render" },
                        onRoiCleared = { callbacks += "clear" }, controlsBottomInset = panel,
                    )
                }
            }
        }
        slider().performTouchInput { click(Offset(width * .75f, height * .2f)) }
        zoom(2).performClick()
        position(75, 20)
        pairedColors(Color.Red, Color.Blue)
        compose.runOnIdle { panel = 460.dp }
        toggle().assertDoesNotExist()
        zoom(2).assertDoesNotExist()
        slider().performTouchInput { click(Offset(width * .25f, height * .8f)) }
        compose.runOnIdle { panel = 0.dp }
        position(25, 20)
        zoom(2).assertIsSelected()
        slider().performTouchInput { click(Offset(width * .25f, height * .8f)) }
        position(25, 80)
        pairedColors(Color.Green, Color.Yellow)
        assertTrue(callbacks.isEmpty())
    }

    @Test fun aRetiredFrameLivesUntilReplacementEvenDuringZoomAndIsNotRetainedByAFade() {
        mount(reduce = false)
        val old = after!!
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        zoom(2).performClick()
        compose.mainClock.advanceTimeByFrame()
        compose.runOnIdle {
            retirePreviewBitmap(old)
            assertFalse(old.isRecycled)
            assertNull(acquirePreviewLease(old))
            after = plate(false)
        }
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeBy(240)
        compose.mainClock.autoAdvance = true
        compose.runOnIdle {
            assertTrue(old.isRecycled)
            retirePreviewBitmap(before)
            retirePreviewBitmap(after!!)
            assertFalse(before.isRecycled)
            assertFalse(after!!.isRecycled)
        }
        slider().performTouchInput { click(Offset(width * .75f, height * .2f)) }
        pairedColors(Color.Red, Color.Blue)
        compose.runOnIdle { visible = false }
        compose.runOnIdle { assertTrue(before.isRecycled && after!!.isRecycled) }
    }
}

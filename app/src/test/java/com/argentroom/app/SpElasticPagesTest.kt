// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.IntSize
import com.argentroom.app.editor.EditorWorkspace
import com.argentroom.app.editor.LocalEditorWorkspace
import com.argentroom.app.library.LibraryTab
import com.argentroom.app.library.LibraryTabs
import com.argentroom.app.silverphase.*
import com.argentroom.app.ui.SpektraTheme
import java.io.File
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

class SpPagePullTest {
    private val size = IntSize(320, 52)
    private fun pull(rtl: Boolean = false) = PagePull(size, 7, 64f, 64, rtl, Offset(160f, 26f), 18f)

    @Test fun panInBothDirectionsWithScrolledOriginAndMirrorInRtl() {
        for (rtl in listOf(false, true)) {
            val p = pull(rtl)
            fun read(x: Int, y: Int) = requireNotNull(p.sample(Offset(x.toFloat(), y.toFloat()), size, 64, true))
            assertEquals(3, read(160, 26).page)
            assertFalse(read(176, 26).commit)
            assertEquals(4, read(160, -20).page)
            assertEquals(2, read(160, 60).page)
            assertEquals(6, read(160, -110).page)
            assertEquals(if (rtl) 0 else 6, read(500, -200).page)
            assertFalse(read(160, 26).commit)
        }
    }

    @Test fun onePixelOfDriftAtDividerDoesNotReverseVerticalNavigation() {
        for (rtl in listOf(false, true)) {
            fun at(x: Int, y: Int) = Offset((if (rtl) size.width - x else x).toFloat(), y.toFloat())
            fun pullFrom(x: Int, to: Int, dy: Int): PullSample {
                val drag = PagePull(size, 7, 64f, 64, rtl, at(x, 26), 18f)
                return requireNotNull(drag.sample(at(to, 26 + dy), size, 64, true))
            }
            // Divider 128 separates pages 2 and 3 in the reading direction.
            assertEquals(1, pullFrom(127, 129, 30).page)
            assertEquals(4, pullFrom(129, 127, -40).page)
            assertEquals(4, pullFrom(129, 117, -15).page)
            assertFalse(pullFrom(129, 117, -13).commit)
            assertEquals(3, pullFrom(127, 145, 48).page)
            assertEquals(2, pullFrom(129, 111, -48).page)
        }
    }

    @Test fun nameTagStaysInBoundsAndNeverJumpsOverTheThumb() {
        val screen = IntSize(390, 844)
        val badge = Size(92f, 38f)
        for (start in listOf(44f, 346f)) {
            var last: Offset? = null
            for (y in 200 downTo -8) {
                val x = if (y % 2 == 0) 194f else 196f
                val pos = requireNotNull(pullBadge(screen, Offset(x, y.toFloat()), start, badge, 9f, 42f))
                assertTrue(pos.x in 9f..289f && pos.y in 9f..797f)
                last?.let { assertTrue((it - pos).getDistance() < 9f) }
                if (y == 49) assertTrue(pos.x + 92f < x - 20f || pos.x > x + 20f)
                last = pos
            }
        }
        assertNull(pullBadge(IntSize(80, 51), Offset.Zero, 0f, badge, 9f, 42f))
    }

    @Test fun viewportAndPointerOwnershipAreAtomic() {
        for (i in 0..4) {
            val p = pull()
            val at = when (i) {
                2 -> Offset(Float.NaN, 55f)
                3 -> Offset(Float.POSITIVE_INFINITY, 1f)
                else -> Offset.Zero
            }
            assertNull(p.sample(at, if (i == 1) IntSize(301, 52) else size, if (i == 4) 65 else 64, i != 0))
            assertNull(p.sample(Offset(30f, 250f), size, 64, true))
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w390dp-h844dp-port-mdpi")
class SpElasticPagesTest {
    @get:Rule(order = 0) val host = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()
    private val app get() = RuntimeEnvironment.getApplication()
    private val picked = mutableListOf<SpStage>()
    private val tabs = mutableListOf<LibraryTab>()
    private var enabled by mutableStateOf(true)
    private val rail get() = compose.onNodeWithTag("rail")

    @Before fun bind() = SpText.bind(app.resources)

    private fun mount(reduce: Boolean = false) {
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                CompositionLocalProvider(
                    LocalEditorWorkspace provides EditorWorkspace(true, true) {},
                    LocalSpReduceMotion provides reduce,
                ) {
                    Box(Modifier.fillMaxSize().background(SpStyle.canvas)) {
                        LibraryTabs(LibraryTab.GALLERY, onTab = { tabs += it })
                        SpProcessTabs(
                            SpStage.FILM, enabled, reduce, { picked += it },
                            Modifier.align(Alignment.BottomCenter).testTag("rail"),
                        )
                    }
                }
            }
        }
    }

    private fun proof() {
        if (System.getenv("ARGENTROOM_DESK_PROOFS") != "1") return
        val file = File("build/reports/desk-proofs/page-pull.png")
        file.parentFile?.mkdirs()
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        file.outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    private fun grab() {
        rail.performTouchInput { down(Offset(width / 8f, centerY)) }
        compose.mainClock.advanceTimeBy(950)
    }

    @Test fun aLongTranslationStaysVisibleAndReducedMotionKeepsItsBadgeStill() {
        val spring = PageSpring()
        compose.setContent {
            SpektraTheme(dark = true, dynamicColor = false) {
                Box(
                    Modifier.fillMaxSize().background(SpStyle.canvas)
                        .pullReadout(spring, listOf("Dunkelkammer ".repeat(24)), reduce = true),
                )
            }
        }
        fun frame() = compose.onRoot().captureToImage().asAndroidBitmap()
        val empty = frame()
        compose.runOnIdle { spring.show(PullSample(Offset(12f, 600f), 0, true, Offset.Zero, 12f)) }
        val held = frame()
        assertFalse("A long label disappeared", held.sameAs(empty))
        compose.runOnIdle { spring.show(PullSample(Offset(301f, 40f), 0, true, Offset(1f, -1f), 12f)) }
        assertTrue("Reduced motion followed the pointer", held.sameAs(frame()))
        compose.runOnIdle { spring.show(null) }
        assertTrue(empty.sameAs(frame()))
    }

    @Test fun heldRailCanLeaveTheStripAndOnlyCommitsOnceOnRelease() {
        mount()
        grab()
        // Simple now has five equal slots. Colour is centred at 50%, and
        // the old four-slot target at 62.5% is inside Composition.
        rail.performTouchInput { moveTo(Offset(centerX, -195f)) }
        compose.mainClock.advanceTimeBy(350)
        proof()
        assertTrue(picked.isEmpty())
        rail.performTouchInput { up() }
        compose.runOnIdle { assertEquals(listOf(SpStage.OUTPUT), picked) }
        grab()
        rail.performTouchInput { moveTo(Offset(width * .625f, -195f)) }
        compose.mainClock.advanceTimeBy(350)
        compose.runOnIdle { assertEquals(listOf(SpStage.OUTPUT), picked) }
        rail.performTouchInput { up() }
        compose.runOnIdle { assertEquals(listOf(SpStage.OUTPUT, SpStage.GEOMETRY), picked) }
    }

    @Test fun returningAndDisablingAndCancellingNeverSendAPage() {
        mount(true)
        grab()
        rail.performTouchInput {
            moveTo(Offset(width * .88f, -280f))
            moveTo(Offset(width / 8f, centerY))
            up()
        }
        grab()
        rail.performTouchInput { moveTo(Offset(width / 8f, -100f)); cancel() }
        grab()
        rail.performTouchInput { moveTo(Offset(width * .88f, -240f)) }
        compose.runOnIdle { enabled = false }
        rail.performTouchInput { up() }
        compose.runOnIdle { assertTrue(picked.isEmpty()) }
    }

    @Test fun libraryStillTapsAndCanPullDownToPreviousWithoutTouchingEditor() {
        mount(true)
        val root = compose.onRoot()
        val p = compose.onNodeWithText(app.getString(R.string.library_tab_gallery))
            .fetchSemanticsNode().boundsInRoot.center
        root.performTouchInput { down(p) }
        compose.mainClock.advanceTimeBy(950)
        root.performTouchInput { moveTo(p + Offset(0f, 45f)); up() }
        compose.runOnIdle { assertEquals(listOf(LibraryTab.FOLDER), tabs) }
        compose.onNodeWithText(app.getString(R.string.library_tab_albums)).performClick()
        compose.runOnIdle {
            assertEquals(listOf(LibraryTab.FOLDER, LibraryTab.ALBUMS), tabs)
            assertTrue(picked.isEmpty())
        }
    }
}

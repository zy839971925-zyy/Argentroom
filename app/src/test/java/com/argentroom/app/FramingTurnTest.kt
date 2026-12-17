// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import android.graphics.Bitmap
import androidx.compose.runtime.snapshots.Snapshot
import com.argentroom.app.editor.CropCommit
import com.argentroom.app.editor.CropDraft
import com.argentroom.app.editor.CropSurface
import com.argentroom.app.editor.EditorSession
import com.argentroom.app.editor.SourceRotation
import com.argentroom.app.editor.commitFraming
import com.argentroom.app.masks.BlendMode
import com.argentroom.app.masks.BoundSemantic
import com.argentroom.app.masks.LocalAdjustment
import com.argentroom.app.masks.Mask
import com.argentroom.app.masks.MaskComponent
import com.argentroom.app.masks.FrameMap
import com.argentroom.app.masks.SemanticClass
import com.argentroom.app.masks.SemanticField
import com.argentroom.app.masks.TierADelta
import com.argentroom.app.render.GradeCache
import com.argentroom.libraw.WhiteBalance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FramingTurnTest {
    private fun session() = EditorSession(document = null, rotationDegrees = 0)
    private val draft = CropCommit(true, .4f to .3f, .4f to .2f, 2.25f)
    private val ellipse = MaskComponent.Radial(.29f, .66f, .11f, .08f, feather = .5f, angleDeg = 35f)
    private val painted = LocalAdjustment(
        Mask(
            listOf(
                Mask.Component(BlendMode.ADD, ellipse),
                Mask.Component(BlendMode.SUBTRACT, MaskComponent.Linear(.12f, .15f, .63f, .94f), true, .35f),
            ),
            invert = true, opacity = .72f,
        ),
        TierADelta(exposureEv = -.75f),
    )

    @Test fun pendingFrameAndAllMasksTurnTogetherNotOnTheFollowingRender() {
        val s = session()
        s.params.localAdjustments = listOf(painted)
        // Flush prior unrelated changes. The three-part edit must publish as a unit.
        Snapshot.sendApplyNotifications()
        val observations = mutableListOf<Pair<SourceRotation, Boolean>>()
        val handle = Snapshot.registerApplyObserver { changed, _ ->
            if (s.rotation in changed) observations.add(s.rotation.value to s.params.crop)
        }
        try {
            assertTrue(s.commitFraming(draft, turnClockwise = true))
            Snapshot.sendApplyNotifications()
        } finally {
            handle.dispose()
        }
        assertTrue(observations.isNotEmpty())
        assertTrue(observations.all { it.first == SourceRotation.CW90 && it.second })
        val p = s.params
        assertEquals(2.25f, p.straightenDegrees, 0f)
        val turned = CropDraft(800f, 1200f, p.crop, p.cropCenter, p.cropSize, p.straightenDegrees).rect
        assertEquals(.55f, turned.left, .00001f)
        assertEquals(.20f, turned.top, .00001f)
        assertEquals(.85f, turned.right, .00001f)
        assertEquals(.60f, turned.bottom, .00001f)
        assertEquals(240f, 800f * turned.width, .001f)
        assertEquals(480f, 1200f * turned.height, .001f)
        val newMask = p.localAdjustments.single()
        assertEquals(painted.delta, newMask.delta)
        val radial = newMask.mask.components.first().shape
        assertEquals(1f, radial.alphaAt(1 - ellipse.cy, ellipse.cx), 0f)
        for (i in 0..86) for (j in 0..69) {
            val x = i / 86f
            val y = j / 69f
            assertEquals(painted.mask.alphaAt(x, y), newMask.mask.alphaAt(1 - y, x), 1e-5f)
        }
    }

    @Test fun undoRedoAndReopeningDoNotTransformSavedCoordinatesAgain() {
        val s = session()
        s.params.localAdjustments = listOf(painted)
        s.commitFraming(draft, turnClockwise = false)
        val old = s.snapshot()
        s.history.push(old)
        assertTrue(s.commitFraming(null, turnClockwise = true))
        val turn = s.snapshot()
        assertEquals(90, turn.rotationDegrees)
        val moved = s.params.localAdjustments
        assertEquals(old, s.undo())
        assertEquals(SourceRotation.NONE, s.rotation.value)
        assertEquals(draft.center, s.params.cropCenter)
        assertEquals(listOf(painted), s.params.localAdjustments)
        assertEquals(turn, s.redo())
        for (restored in listOf(s, session().apply { restore(turn) })) {
            assertEquals(SourceRotation.CW90, restored.rotation.value)
            assertEquals(.7f to .4f, restored.params.cropCenter)
            assertEquals(.2f to .4f, restored.params.cropSize)
            assertEquals(moved, restored.params.localAdjustments)
        }
    }

    @Test fun fourQuickTurnsCloseAndSemanticClassesStayBoundToPixelsNotShapes() {
        val s = session()
        val skin = MaskComponent.Semantic(setOf(SemanticClass.FACE_SKIN, SemanticClass.BODY_SKIN))
        val smart = painted.copy(mask = Mask(listOf(Mask.Component(BlendMode.ADD, skin))))
        val oldFrame = SemanticField(2, 2, mapOf(SemanticClass.FACE_SKIN to floatArrayOf(1f, 0f, 0f, 0f)))
        val oldBinding = BoundSemantic(skin, oldFrame, FrameMap.IDENTITY)
        val bound = painted.copy(mask = Mask(listOf(Mask.Component(BlendMode.ADD, oldBinding))))
        s.params.localAdjustments = listOf(painted, smart, bound)
        val center = s.params.cropCenter
        val size = s.params.cropSize
        repeat(4) {
            s.commitFraming(null, turnClockwise = true)
            assertSame(skin, s.params.localAdjustments.last().mask.components.single().shape)
            assertEquals(listOf(smart, smart), s.params.localAdjustments.drop(1))
            assertFalse(s.params.crop)
            assertEquals(center, s.params.cropCenter)
            assertEquals(size, s.params.cropSize)
        }
        assertEquals(SourceRotation.NONE, s.rotation.value)
        val restored = s.params.localAdjustments.first().mask
        for (i in 0..100) for (j in 0..100) {
            val x = i * .01f
            val y = j * .01f
            assertEquals(painted.mask.alphaAt(x, y), restored.alphaAt(x, y), 2e-5f)
        }
        assertFalse(s.commitFraming(null, turnClockwise = false))
    }

    @Test fun previousSquareCannotAcceptTheNextTurnsCrop() {
        val a = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        val b = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        val key = GradeCache.DecodeKey(
            "content://photo/1", "RAW", WhiteBalance.AS_SHOT, 5300f, 0f, 0f, 0f, "D", 90, 1200,
            straightenDegrees = 2.25f,
        )
        val surface = CropSurface(a, key)
        fun current(
            frame: Bitmap? = a, rotation: SourceRotation = SourceRotation.CW90,
            uri: String? = key.uri, kind: String = key.kind, angle: Float = key.straightenDegrees,
        ) = surface.current(frame, uri, kind, rotation, angle)
        assertSame(a, current())
        assertNull(current(b))
        assertNull(current(null))
        assertNull(current(rotation = SourceRotation.CW270))
        assertNull(current(rotation = SourceRotation.NONE))
        assertNull(current(uri = "content://photo/2"))
        assertNull(current(kind = "JPEG"))
        assertNull(current(angle = -2.25f))
        a.recycle()
        assertNull(current())
        b.recycle()
    }
}

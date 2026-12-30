// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import com.argentroom.app.editor.EditorSession
import com.argentroom.app.editor.MasksSection
import com.argentroom.app.editor.withPrimaryShape
import com.argentroom.app.masks.BlendMode
import com.argentroom.app.masks.LocalAdjustment
import com.argentroom.app.masks.LuminanceRange
import com.argentroom.app.masks.Mask
import com.argentroom.app.masks.MaskComponent
import com.argentroom.app.masks.SemanticClass
import com.argentroom.app.masks.TierADelta
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w390dp-h780dp-port-mdpi")
class MaskIntegrityTest {
    @get:Rule(order = 0) val activity = ComposeHostActivityRule()
    @get:Rule(order = 1) val compose = createComposeRule()

    private val ellipse = MaskComponent.Radial(.34f, .55f, .25f, .12f, angleDeg = 35f)
    private val line = MaskComponent.Linear(.10f, .60f, .92f, .35f)
    private val skin = MaskComponent.Semantic(setOf(SemanticClass.FACE_SKIN), .27f, -.22f)
    private fun layer(first: MaskComponent) = LocalAdjustment(
        Mask(
            components = listOf(
                Mask.Component(BlendMode.ADD, first, true, .6f),
                Mask.Component(BlendMode.SUBTRACT, line, value = .45f),
                Mask.Component(BlendMode.INTERSECT, ellipse, true),
            ),
            invert = true,
            opacity = .83f,
            luminanceRange = LuminanceRange.fromSample(.2f, .2f, .2f),
        ),
        TierADelta(exposureEv = .65f),
    )

    private fun verifySlider(initial: MaskComponent, id: Int, expected: MaskComponent) {
        val s = EditorSession(document = null, rotationDegrees = 0)
        val other = layer(ellipse.copy(angleDeg = 19f))
        s.params.localAdjustments = listOf(other, layer(initial))
        val before = s.snapshot()
        compose.setContent {
            MaterialTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    MasksSection(s.params, 1, {})
                }
            }
        }
        val label = RuntimeEnvironment.getApplication().getString(id)
        compose.onNodeWithContentDescription(label).performScrollTo()
            .performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(.5f)) }
        compose.runOnIdle {
            val result = s.params.localAdjustments
            assertEquals(listOf(other, layer(expected)), result)
            val next = s.snapshot()
            assertNotEquals(before.paramsJson, next.paramsJson)
            val restored = EditorSession(document = null, rotationDegrees = 0)
            restored.restore(next)
            assertEquals(result, restored.params.localAdjustments)
        }
    }

    @Test fun ellipseDoesNotEraseSubtractionAndIntersection() =
        verifySlider(ellipse, R.string.tool_masks_position_x, ellipse.copy(cx = .5f))

    @Test fun gradientDoesNotEraseSubtractionAndIntersection() =
        verifySlider(line, R.string.tool_masks_start_x, line.copy(x0 = .5f))

    @Test fun retiredLegacyMaskIsVisibleButReadOnlyAndNoNewAiButtonExists() {
        val s=EditorSession(document=null,rotationDegrees=0)
        val old=com.argentroom.app.masks.MaskJson.fromJson(
            com.argentroom.app.masks.MaskJson.toJson(listOf(layer(skin)))).single()
        s.params.localAdjustments=listOf(old)
        compose.setContent { MaterialTheme { Column(Modifier.verticalScroll(rememberScrollState())) {
            MasksSection(s.params,0,{})
        } } }
        val label=RuntimeEnvironment.getApplication().getString(R.string.legacy_person_mask_inactive)
        compose.onNodeWithText(label).performScrollTo().assertExists()
        compose.onNodeWithText("皮肤（AI）").assertDoesNotExist()
        compose.runOnIdle { assertSame(old,s.params.localAdjustments.single()) }
    }

    @Test fun onPhotoAndSliderGeometryRespectEmptyMasksAndIdentity() {
        val empty = Mask(invert = true, opacity = .33f)
        val add = empty.withPrimaryShape(line)
        assertEquals(empty.copy(components = listOf(Mask.Component(BlendMode.ADD, line))), add)
        assertSame(add, add.withPrimaryShape(line))
        assertEquals(layer(line).mask, layer(ellipse).mask.withPrimaryShape(line))
    }
}

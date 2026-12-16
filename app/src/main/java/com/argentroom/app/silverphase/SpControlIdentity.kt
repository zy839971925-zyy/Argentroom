// SPDX-License-Identifier: GPL-3.0-only
package com.argentroom.app.silverphase

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.semantics.testTagsAsResourceId

/** Stable identities for the matching phone controls. UI Automator gets a
 * resource id, TalkBack still gets the translated label and the real value.
 * No timing overrides, measurement switch or benchmark-only action. */
@OptIn(ExperimentalComposeUiApi::class)
internal fun Modifier.spControlId(id: String?): Modifier = if (id == null) this else semantics {
    testTagsAsResourceId = true
    testTag = id
}

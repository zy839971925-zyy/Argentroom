// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.argentroom.app.R

/** A tap/AT equivalent of holding Compare. Intentionally neither saved nor in the recipe.
 * The old source's callbacks can only update its discarded holder, never the next photo. */
internal class ReferenceViewAccess(val enabled: Boolean) {
    var showing by mutableStateOf(false)
        private set
    fun toggle() { if (enabled) showing = !showing }
    fun clear() { showing = false }

    fun actionRes(adjusted: Boolean, split: Boolean): Int = when {
        showing && split -> R.string.ref_return_compare
        showing -> R.string.ref_return_developed
        adjusted -> R.string.ref_show_input
        else -> R.string.ref_show_original
    }

    @Composable fun action(adjusted: Boolean, split: Boolean) = stringResource(actionRes(adjusted, split))

    @Composable
    fun description(adjusted: Boolean, split: Boolean) = stringResource(when {
        showing && adjusted -> R.string.ref_state_input
        showing -> R.string.sp_state_original
        split -> R.string.ref_state_split
        else -> R.string.ref_state_developed
    })
}

@Composable internal fun rememberReferenceViewAccess(source: Any?, registeredOriginal: Any?, enabled: Boolean, split: Boolean) =
    remember(source, registeredOriginal, enabled, split) { ReferenceViewAccess(enabled) }

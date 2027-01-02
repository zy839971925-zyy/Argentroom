// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.editor

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import com.argentroom.app.ui.SpectraIcons
import com.argentroom.app.silverphase.LocalSpReduceMotion
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.argentroom.app.R

internal data class RawReferenceBrightnessControl(
    val busy: Boolean, val enabled: Boolean, val onClick: () -> Unit,
)

/** Explicit action, not another automatically selected metering method.
 * No fixed label height or forced single line at large accessibility text. */
@Composable
internal fun RawReferenceBrightnessButton(busy: Boolean, enabled: Boolean, onClick: () -> Unit) {
    OutlinedButton(onClick=onClick,enabled=enabled||busy) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            if (busy && !LocalSpReduceMotion.current) CircularProgressIndicator(Modifier.size(16.dp),strokeWidth=2.dp)
            else Icon(if(busy) SpectraIcons.Cancel else SpectraIcons.Input,contentDescription=null,modifier=Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(if(busy) R.string.raw_reference_cancel else R.string.raw_reference_match),
                style=MaterialTheme.typography.labelLarge)
        }
    }
}

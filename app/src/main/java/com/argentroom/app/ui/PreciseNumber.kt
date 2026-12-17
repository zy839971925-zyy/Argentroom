/*
 * Argentroom — exact number entry shared by the film ruler and material sliders.
 * GPL-3.0-or-later.
 */
package com.argentroom.app.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import com.argentroom.app.R

/** Normalize digits and decimal signs used by phone keyboards. Never strip grouping or noise. */
internal fun String.editorNumber(): String {
    val text = trim()
    return buildString(text.length) {
        for (c in text) {
            when (c) {
                '−', '－' -> append('-')
                '＋' -> append('+')
                ',', '，', '．', '٫' -> append('.')
                in '0'..'9', '-', '+', '.', 'e', 'E' -> append(c)
                else -> append(c.digitToIntOrNull() ?: return "")
            }
        }
    }
}

/** Only normalize a minus on a readout already rounded to zero. Do not snap the recipe. */
internal fun String.unsignedZero(): String {
    if (length < 2 || (first() != '-' && first() != '−')) return this
    var digits = false
    for (i in 1 until length) {
        val c = get(i)
        if (c == '.' || c == ',' || c == '٫') continue
        if (c.digitToIntOrNull() != 0) return this
        digits = true
    }
    return if (digits) substring(1) else this
}

internal fun selectedNumber(text: String) = TextFieldValue(text, selection = TextRange(0, text.length))

internal fun toggledNumber(input: String): TextFieldValue {
    val plain = input.trim()
    val text = when (plain.firstOrNull()) {
        '-', '−', '－' -> plain.drop(1)
        '+', '＋' -> "-" + plain.drop(1)
        else -> "-$plain"
    }
    return TextFieldValue(text, selection = TextRange(text.length))
}

@Composable
internal fun PreciseNumberField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    negative: Boolean,
    invalid: Boolean,
    onDone: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    val toggle = stringResource(R.string.widget_numeric_entry_sign_toggle)
    val sign: @Composable () -> Unit = {
        IconButton(
            onClick = { onValueChange(toggledNumber(value.text)) },
            modifier = Modifier.semantics { contentDescription = toggle },
        ) { Text("±") }
    }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        label = { Text(stringResource(R.string.widget_numeric_entry_field_label)) },
        isError = invalid,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        modifier = Modifier.fillMaxWidth().focusRequester(focus),
        trailingIcon = if (negative) sign else null,
    )
    LaunchedEffect(focus) { focus.requestFocus() }
}

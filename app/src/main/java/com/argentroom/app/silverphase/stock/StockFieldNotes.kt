/* Argentroom — offline, sourced film and print-material field notes. GPL-3.0-or-later. */
package com.argentroom.app.silverphase

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.argentroom.app.R
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

internal data class StockFieldNote(
    val basis: String, val en: String, val zh: String, val citation: String, val url: String,
)
internal object StockFieldNotes {
    private const val FILE = "silverphase/stock_field_notes.json"
    @Volatile private var cache: Map<String, StockFieldNote>? = null
    fun lookup(context: Context, id: String): StockFieldNote? {
        val notes = cache ?: synchronized(this) {
            cache ?: try {
                val root = context.applicationContext.assets.open(FILE).bufferedReader(Charsets.UTF_8).use { JSONObject(it.readText()) }
                if (root.optInt("schema") != 1) return null
                val sources = root.getJSONObject("sources")
                val entries = root.getJSONObject("entries")
                entries.keys().asSequence().associateWith { key ->
                    val rec = entries.getJSONObject(key)
                    val pub = sources.getJSONObject(rec.getString("source"))
                    StockFieldNote(rec.getString("basis"), rec.getString("en"), rec.getString("zh"), pub.getString("title"), pub.getString("url"))
                }.also { cache = it }
            } catch (_: IOException) { return null } catch (_: JSONException) { return null }
        }
        return notes[id]
    }
}

/** This 48 dp button is a sibling of the stock's selection target, never an onPick shortcut. */
@Composable
internal fun StockNoteButton(stock: SpStock, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val label = stringResource(R.string.stock_note_action, stock.name)
    val color = LocalStockDeskTones.current.secondary
    Box(modifier.size(SpDesign.hitSize).testTag("stock.note." + stock.id)
        .semantics { contentDescription = label }.spPressable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(19.dp)) {
            val d = size.minDimension
            drawCircle(color = color, radius = d * .415f, style = Stroke(d * .063f))
            drawCircle(color = color, radius = d * .062f, center = Offset(center.x, d * .34f))
            drawLine(color, Offset(center.x, d * .48f), Offset(center.x, d * .68f), d * .077f, StrokeCap.Round)
        }
    }
}

@Composable
internal fun StockNoteDialog(stock: SpStock, onClose: () -> Unit) {
    val ctx = LocalContext.current.applicationContext
    var complete by remember(stock.id) { mutableStateOf(false) }
    var note by remember(stock.id) { mutableStateOf<StockFieldNote?>(null) }
    LaunchedEffect(ctx, stock.id) {
        note = withContext(Dispatchers.IO) { StockFieldNotes.lookup(ctx, stock.id) }
        complete = true
    }
    val chinese = LocalConfiguration.current.locales[0]?.language == "zh"
    val uriHandler = LocalUriHandler.current
    var linkFailed by remember(stock.id) { mutableStateOf(false) }
    AlertDialog(
        modifier = Modifier.testTag("stock.note.dialog"),
        onDismissRequest = onClose,
        title = { Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(stringResource(R.string.stock_note_heading), style = MaterialTheme.typography.labelMedium,
                 color = MaterialTheme.colorScheme.primary)
            Text(stock.name, style = MaterialTheme.typography.headlineSmall)
        } },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val n = note
                if (n == null) Text(stringResource(if (complete) R.string.stock_note_unavailable else R.string.stock_note_loading))
                else {
                    val grade = when (n.basis) {
                        "family" -> R.string.stock_note_family
                        "process" -> R.string.stock_note_process
                        "variant" -> R.string.stock_note_variant
                        "lab" -> R.string.stock_note_lab
                        else -> R.string.stock_note_origin
                    }
                    Text(stringResource(grade), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    SelectionContainer { Text(if (chinese) n.zh else n.en, style = MaterialTheme.typography.bodyLarge) }
                    Text(stringResource(R.string.stock_note_source), style = MaterialTheme.typography.labelSmall)
                    SelectionContainer { Text(n.citation, style = MaterialTheme.typography.bodySmall) }
                    // No HTTP client or prefetch. Only an explicit, labelled tap may hand an HTTPS link to the system.
                    if (n.url.startsWith("https://")) TextButton(onClick = {
                        try { uriHandler.openUri(n.url) } catch (_: IllegalArgumentException) { linkFailed = true }
                        catch (_: android.content.ActivityNotFoundException) { linkFailed = true }
                        catch (_: SecurityException) { linkFailed = true }
                    }) { Text(stringResource(R.string.stock_note_open)) }
                    if (linkFailed) {
                        Text(stringResource(R.string.stock_note_cannot_open), style = MaterialTheme.typography.bodySmall)
                        SelectionContainer { Text(n.url, style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.stock_note_close)) } },
    )
}

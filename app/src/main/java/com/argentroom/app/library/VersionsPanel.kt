/*
 * Argentroom for Android. GPLv3.
 * Film modeling powered by spektrafilm (GPLv3).
 *
 * The Versions section of the Presets panel: save the current look of THIS photo under a name,
 * and put any saved look back. State and storage live in [VersionsViewModel]; this file is
 * presentation only.
 */
package com.argentroom.app.library

import com.argentroom.app.R
import com.argentroom.app.*
import com.argentroom.app.look.*
import com.argentroom.app.settings.*
import com.argentroom.app.ui.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.argentroom.app.silverphase.SpCatalog
import com.argentroom.app.silverphase.SpLiveRows
import com.argentroom.app.silverphase.SpReveal
import com.argentroom.app.silverphase.SpCover
import com.argentroom.app.silverphase.SpGlyph
import com.argentroom.app.silverphase.SpStock
import com.argentroom.app.look.FilmicLcStandard
import kotlinx.coroutines.withContext

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date

private data class ReceiptView(val receipt: VersionReceipt, val film: SpStock?, val paperLabel: String?)

@Composable
internal fun VersionsSection(
    ui: VersionsUiState,
    expectedKey: String?,
    onSave: (name: String) -> Unit,
    onApply: (PhotoVersion) -> Unit,
    onReplaceWithCurrent: (PhotoVersion) -> Unit,
    onRename: (PhotoVersion, String) -> Unit,
    onDelete: (PhotoVersion) -> Unit,
) {
    Text(
        stringResource(R.string.editor_versions_heading),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.semantics { heading() },
    )
    if (expectedKey == null) {
        Text(
            stringResource(R.string.editor_versions_unavailable),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    // bind() arrives asynchronously from the editor. Never show a previous
    // source's actionable crop/masks in the next photo during that interval.
    if (ui.key != expectedKey) {
        Text(stringResource(R.string.version_receipt_loading), style=MaterialTheme.typography.bodySmall,
            color=MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    Text(
        stringResource(R.string.editor_versions_help),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    val prefix = stringResource(R.string.editor_versions_default_prefix)
    var naming by remember(expectedKey) { mutableStateOf<String?>(null) }
    val inputs = ui.versions.map { it.id to it.paramsJson }
    // Parse only for this open panel. No full ParamsState/GPU decode, no photo loads,
    // no render, and no synchronous parsing of masks on the UI thread.
    val context = LocalContext.current.applicationContext
    var receipts by remember(expectedKey, inputs) { mutableStateOf(emptyMap<String, ReceiptView>()) }
    LaunchedEffect(expectedKey, inputs) {
        receipts = withContext(ProcessDispatchers.io) {
            if (inputs.isEmpty()) return@withContext emptyMap()
            val films = SpCatalog.all(context).associateBy { it.id }
            val catalog = StockCatalog.stocks(context)
            inputs.associate { (id, json) ->
                val info = VersionReceipt.parse(json)
                id to ReceiptView(info, info.filmId?.let(films::get),
                    info.printId?.let { catalog[it]?.displayName ?: it })
            }
        }
    }
    if (ui.loading) Text(stringResource(R.string.version_receipt_loading), style=MaterialTheme.typography.bodySmall,
        color=MaterialTheme.colorScheme.onSurfaceVariant)
    val full = ui.versions.size >= PhotoVersionCodec.MAX_VERSIONS
    // Tonal: this sits in the Presets panel under its filled "Save preset".
    FilledTonalButton(
        onClick = { naming = PhotoVersionCodec.defaultName(ui.versions, prefix) },
        enabled = !full && !ui.loading,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(R.string.editor_versions_save))
    }
    if (full) {
        Text(
            stringResource(R.string.editor_versions_full, PhotoVersionCodec.MAX_VERSIONS),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }

    // One grouped list, the same segmented rows as Settings and Photo info.
    // Keyed by photo: another photo's list is simply there, only edits to this one animate.
    key(expectedKey) {
      SpLiveRows(ui.versions, key = { it.id }, gap = SEGMENT_GAP) { i, version ->
        VersionRow(
            version = version,
            receiptView = receipts[version.id],
            shape = segmentShape(i, ui.versions.size.coerceAtLeast(i + 1)),
            onApply = { onApply(version) },
            onReplaceWithCurrent = { onReplaceWithCurrent(version) },
            onRename = { name -> onRename(version, name) },
            onDelete = { onDelete(version) },
        )
      }
    }

    naming?.let { initial ->
        NameDialog(
            title = stringResource(R.string.editor_versions_save_title),
            initial = initial,
            confirm = stringResource(R.string.editor_versions_save_confirm),
            onDismiss = { naming = null },
            onConfirm = { name -> naming = null; onSave(name) },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VersionRow(
    version: PhotoVersion,
    receiptView: ReceiptView?,
    shape: androidx.compose.ui.graphics.Shape,
    onApply: () -> Unit,
    onReplaceWithCurrent: () -> Unit,
    onRename: (String) -> Unit,
    onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var replacing by remember { mutableStateOf(false) }
    val when_ = remember(version.updatedAtMillis) {
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(version.updatedAtMillis))
    }
    val receipt=receiptView?.receipt
    val film=receiptView?.film
    val filmLabel=film?.name ?: receipt?.filmId
    val paperLabel=receiptView?.paperLabel
    val colors = MaterialTheme.colorScheme
    Surface(shape = shape, color = colors.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth().testTag("version.${version.id}")) {
        Column(Modifier.fillMaxWidth().padding(start=12.dp,end=4.dp,top=6.dp,bottom=4.dp),
            verticalArrangement=Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                if (filmLabel != null) SpCover(film?.coverAsset, SpGlyph.FILM,
                    Modifier.width(64.dp).height(40.dp).clip(RoundedCornerShape(6.dp)), reqWidth=64.dp)
                Column(Modifier.weight(1f), verticalArrangement=Arrangement.spacedBy(2.dp)) {
                    Text(version.name, style=MaterialTheme.typography.titleMedium,
                        maxLines=2, overflow=TextOverflow.Ellipsis)
                    if (filmLabel != null) {
                        Text(if (receipt?.displayLook == FilmicLcStandard.ID)
                            stringResource(R.string.version_receipt_display_look, filmLabel) else filmLabel,
                            style=MaterialTheme.typography.bodySmall,color=colors.primary)
                    }
                }
                Box {
                    IconButton(onClick = { menu = true }, modifier = Modifier.minimumInteractiveComponentSize()) {
                        Icon(SpectraIcons.MoreVert, contentDescription = stringResource(R.string.editor_versions_more, version.name))
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.editor_versions_update)) },
                            onClick = { menu = false; replacing = true },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.editor_versions_rename)) },
                            onClick = { menu = false; renaming = true },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.editor_versions_delete)) },
                            onClick = { menu = false; onDelete() },
                        )
                    }
                }
            }
            SpReveal(receipt, spacing = 4.dp) { receipt ->
                val route = when {
                    receipt.directScan -> stringResource(R.string.version_receipt_direct)
                    receipt.digitalIntermediate && film?.isPositive != true -> stringResource(R.string.version_receipt_di)
                    else -> paperLabel
                }
                if (route != null) Text(route, style=MaterialTheme.typography.bodySmall,color=colors.onSurfaceVariant,
                    modifier=Modifier.padding(end=8.dp))
                FlowRow(horizontalArrangement=Arrangement.spacedBy(5.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                    receipt.filmExposureEv?.takeIf { kotlin.math.abs(it) >= .005 }?.let {
                        ReceiptTag(stringResource(R.string.version_receipt_film_exposure, it))
                    }
                    if (receipt.cropped) ReceiptTag(stringResource(R.string.version_receipt_crop))
                    if (receipt.masks>0) ReceiptTag(stringResource(R.string.version_receipt_masks,receipt.masks))
                    if (receipt.filmEdge!=null) ReceiptTag(stringResource(R.string.version_receipt_edge,
                        receipt.filmEdge.replace("120_","").replace("135_","135 ")))
                    if (version.rotationDegrees!=0) ReceiptTag(stringResource(R.string.version_receipt_rotation,version.rotationDegrees))
                }
            }
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                Text(when_,style=MaterialTheme.typography.labelSmall,color=colors.onSurfaceVariant,
                    modifier=Modifier.weight(1f))
                TextButton(onClick=onApply) { Text(stringResource(R.string.editor_versions_apply)) }
            }
        }
    }
    if (replacing) AlertDialog(onDismissRequest={replacing=false},
        title={Text(stringResource(R.string.version_receipt_replace_title))},
        text={Text(stringResource(R.string.version_receipt_replace_note,version.name))},
        confirmButton={TextButton(onClick={replacing=false;onReplaceWithCurrent()}) {
            Text(stringResource(R.string.version_receipt_replace_confirm))
        }},
        dismissButton={TextButton(onClick={replacing=false}){Text(stringResource(android.R.string.cancel))}})
    if (renaming) {
        NameDialog(
            title = stringResource(R.string.editor_versions_rename_title),
            initial = version.name,
            confirm = stringResource(R.string.editor_versions_rename_confirm),
            onDismiss = { renaming = false },
            onConfirm = { name -> renaming = false; onRename(name) },
        )
    }
}

@Composable
private fun ReceiptTag(text: String) {
    Surface(shape=RoundedCornerShape(6.dp),color=MaterialTheme.colorScheme.surfaceContainerHighest) {
        Text(text,Modifier.padding(horizontal=6.dp,vertical=3.dp),
            style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun NameDialog(
    title: String,
    initial: String,
    confirm: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    val cleaned = PhotoVersionCodec.cleanName(text)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { if (it.length <= PhotoVersionCodec.MAX_NAME_CHARS) text = it },
                singleLine = true,
                label = { Text(stringResource(R.string.editor_versions_name_label)) },
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(cleaned) }, enabled = cleaned.isNotEmpty()) { Text(confirm) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}

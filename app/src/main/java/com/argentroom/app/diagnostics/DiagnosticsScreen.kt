/*
 * Argentroom for Android — Diagnostics screen. GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * Shows a bounded, redacted crash record and an on-demand redacted logcat snapshot.
 * Nothing leaves the device until the user explicitly copies or shares it.
 */
package com.argentroom.app.diagnostics

import com.argentroom.app.R
import com.argentroom.app.*
import com.argentroom.app.export.ExportEncodedProbe
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.argentroom.app.silverphase.SpReveal
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun DiagnosticsScreen() {
    val ctx = LocalContext.current
    val dispatchers = rememberAppDispatchers()
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var crash by remember { mutableStateOf<String?>(null) }
    var log by remember { mutableStateOf<String?>(null) }
    var engineCache by remember { mutableStateOf<String?>(null) }
    var device by remember { mutableStateOf<String?>(null) }
    var deviceOpen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var cacheOpen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var cacheRefresh by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    var cacheLoadedGeneration by remember { androidx.compose.runtime.mutableIntStateOf(-1) }
    LaunchedEffect(deviceOpen) {
        if(deviceOpen && device==null) device=withContext(dispatchers.io) {
            runCatching { DeviceSummary.text(ctx) }.getOrDefault("")
        }
    }
    LaunchedEffect(cacheOpen,cacheRefresh) {
        if (cacheOpen && cacheLoadedGeneration != cacheRefresh) {
            engineCache = withContext(dispatchers.default) { Diagnostics.engineCacheSnapshot() }
            cacheLoadedGeneration = cacheRefresh
        }
    }
    var exits by remember { mutableStateOf<String?>(null) }
    var camera by remember { mutableStateOf<String?>(null) }
    var cameraLoading by remember { mutableStateOf(false) }
    var events by remember { mutableStateOf<String?>(null) }
    // Read the persisted crash off the main thread (file IO).
    LaunchedEffect(Unit) {
        crash = withContext(dispatchers.io) { Diagnostics.lastCrash(ctx) }
        exits = withContext(dispatchers.io) { ExitHistory.read(ctx) }
        events = withContext(dispatchers.io) { DiagLog.read(ctx, 16 * 1024) }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(R.string.screen_diag_app_version, Diagnostics.appVersion(ctx)),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            stringResource(R.string.screen_diag_privacy_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // --- share full report ---
        Button(
            onClick = {
                scope.launch {
                    val report = withContext(dispatchers.io) { Diagnostics.buildReport(ctx) }
                    Diagnostics.shareAsFile(ctx, report)
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.screen_diag_share_report)) }

        SessionExportCard()

        val edgeProbeRequest by ExportEncodedProbe.pendingRequest.collectAsState()
        val edgeProbeArmed = edgeProbeRequest != null
        SectionHeading(stringResource(R.string.diag_edge_probe_heading))
        Text(
            stringResource(R.string.diag_edge_probe_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(
            onClick = { if (edgeProbeArmed) ExportEncodedProbe.disarm() else ExportEncodedProbe.arm() },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(if (edgeProbeArmed) R.string.diag_edge_probe_cancel else R.string.diag_edge_probe_arm)) }
        if (edgeProbeArmed) Text(
            stringResource(R.string.diag_edge_probe_pending),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )

        // --- 1.0.1: device and GPU ---
        SectionHeading(stringResource(R.string.diag_device_heading))
        val deviceHeading=stringResource(R.string.diag_device_heading)
        OutlinedButton(onClick={deviceOpen=!deviceOpen},modifier=Modifier.semantics { contentDescription=deviceHeading }) {
            Text(stringResource(if(deviceOpen)R.string.widget_section_collapse else R.string.widget_section_expand))
        }
        SpReveal(device.takeIf { deviceOpen }) { MonoBlock(it) }

        SectionHeading(stringResource(R.string.diag_camera_heading))
        Text(
            stringResource(R.string.diag_camera_note), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(enabled = !cameraLoading, onClick = {
            cameraLoading = true
            scope.launch {
                try {
                    camera = withContext(dispatchers.io) {
                        runCatching { CameraCapabilitySnapshot.text(ctx) }.getOrDefault("unavailable")
                    }
                } finally {
                    cameraLoading = false
                }
            }
        }) { Text(stringResource(if (cameraLoading) R.string.diag_camera_loading else R.string.diag_camera_read)) }
        SpReveal(camera) { MonoBlock(it) }

        // --- 1.0.1: why earlier sessions ended (Android's own record) ---
        SectionHeading(stringResource(R.string.diag_exits_heading))
        Text(
            stringResource(R.string.diag_exits_note), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val exitText = exits
        if (exitText.isNullOrBlank()) {
            Text(
                stringResource(R.string.diag_exits_none), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            MonoBlock(exitText.takeLast(12 * 1024))
        }

        // --- 1.0.1: the persistent event log (last 16 KB shown; the export carries 600 KB) ---
        SectionHeading(stringResource(R.string.diag_events_heading))
        Text(
            stringResource(R.string.diag_events_note), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SpReveal(events?.takeIf { it.isNotBlank() }) { MonoBlock(it) }
        // --- last crash ---
        SectionHeading(stringResource(R.string.screen_diag_last_crash))
        val crashText = crash
        if (crashText == null) {
            Text(
                stringResource(R.string.screen_diag_no_crash), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            MonoBlock(crashText)
            // The short copy label gets a precise spoken description.
            val copyDesc = stringResource(R.string.screen_diag_copy_crash_desc)
            OutlinedButton(
                onClick = { clipboard.setText(AnnotatedString(crashText)) },
                modifier = Modifier.semantics { contentDescription = copyDesc },
            ) { Text(stringResource(R.string.screen_diag_copy)) }
        }

        // --- bounded native cache state ---
        SectionHeading(stringResource(R.string.screen_diag_cache_heading))
        Text(
            stringResource(R.string.screen_diag_cache_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val cacheHeading=stringResource(R.string.screen_diag_cache_heading)
        OutlinedButton(onClick={cacheOpen=!cacheOpen},modifier=Modifier.fillMaxWidth().semantics { contentDescription=cacheHeading }) {
            Text(stringResource(if(cacheOpen) R.string.widget_section_collapse else R.string.widget_section_expand))
        }
        if(cacheOpen){
            SpReveal(engineCache) { MonoBlock(it) }
            if(engineCache==null) Text(stringResource(R.string.screen_diag_cache_loading),
                style=MaterialTheme.typography.bodySmall,
                modifier=Modifier.semantics { liveRegion=LiveRegionMode.Polite })
            else OutlinedButton(onClick={cacheRefresh++},modifier=Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.screen_diag_refresh_cache))
            }
        }

        // --- logcat snapshot ---
        SectionHeading(stringResource(R.string.screen_diag_logcat_heading))
        // Outlined: "Share report" above is the screen's one filled (primary) action.
        OutlinedButton(onClick = {
            scope.launch { val l = withContext(dispatchers.io) { Diagnostics.captureLogcat() }; log = l }
        }, modifier = Modifier.fillMaxWidth()) {
            val labelRes =
                if (log == null) R.string.screen_diag_capture_logcat
                else R.string.screen_diag_recapture_logcat
            Text(stringResource(labelRes))
        }
        SpReveal(log) { MonoBlock(it) }

        DiagnosticMaintenanceActions(
            hasCrash = crash != null,
            onClearEvents = {
                scope.launch {
                    withContext(dispatchers.io) { DiagLog.clear(ctx); ExitHistory.clear(ctx) }
                    events = withContext(dispatchers.io) { DiagLog.read(ctx, 16 * 1024) }
                    exits = ""
                }
            },
            onClearCrash = {
                scope.launch {
                    withContext(dispatchers.io) { Diagnostics.clearLastCrash(ctx) }
                    crash = null
                }
            },
        )
    }
}

private enum class DiagnosticClearTarget { EVENTS, CRASH }

/** Keep destructive maintenance separate from the primary share action.
 * Confirmation is local UI state; dismissal does not clear anything. */
@Composable
internal fun DiagnosticMaintenanceActions(
    hasCrash: Boolean, onClearEvents: () -> Unit, onClearCrash: () -> Unit,
) {
    var target by remember { mutableStateOf<DiagnosticClearTarget?>(null) }
    SectionHeading(stringResource(R.string.diag_maintenance_heading))
    OutlinedButton(onClick = { target = DiagnosticClearTarget.EVENTS }, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.diag_clear_logs), color = MaterialTheme.colorScheme.error)
    }
    if (hasCrash) OutlinedButton(onClick = { target = DiagnosticClearTarget.CRASH }, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.screen_diag_clear_crash_desc), color = MaterialTheme.colorScheme.error)
    }
    target?.let { pending ->
        AlertDialog(
            onDismissRequest = { target = null },
            title = { Text(stringResource(R.string.diag_clear_confirm_title)) },
            text = { Text(stringResource(if (pending == DiagnosticClearTarget.EVENTS)
                R.string.diag_clear_confirm_events else R.string.diag_clear_confirm_crash)) },
            confirmButton = {
                TextButton(onClick = {
                    target = null
                    if (pending == DiagnosticClearTarget.EVENTS) onClearEvents() else onClearCrash()
                }) { Text(stringResource(R.string.screen_diag_clear), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { target = null }) { Text(stringResource(R.string.editor_cancel)) }
            },
        )
    }
}

@Composable
private fun SectionHeading(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 8.dp).semantics { heading() },
    )
}

@Composable
private fun MonoBlock(text: String) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(12.dp),
        )
    }
}

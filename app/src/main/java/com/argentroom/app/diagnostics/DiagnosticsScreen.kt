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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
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
    var exits by remember { mutableStateOf<String?>(null) }
    var camera by remember { mutableStateOf<String?>(null) }
    var cameraLoading by remember { mutableStateOf(false) }
    var events by remember { mutableStateOf<String?>(null) }
    // Read the persisted crash off the main thread (file IO).
    LaunchedEffect(Unit) {
        crash = withContext(dispatchers.io) { Diagnostics.lastCrash(ctx) }
        engineCache = withContext(dispatchers.default) { Diagnostics.engineCacheSnapshot() }
        device = withContext(dispatchers.io) { runCatching { DeviceSummary.text(ctx) }.getOrDefault("") }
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
        SpReveal(device) { MonoBlock(it) }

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
        OutlinedButton(
            onClick = {
                scope.launch {
                    withContext(dispatchers.io) { DiagLog.clear(ctx); ExitHistory.clear(ctx) }
                    events = withContext(dispatchers.io) { DiagLog.read(ctx, 16 * 1024) }
                    exits = ""
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.diag_clear_logs)) }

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
            // Short visible labels ("Copy"/"Clear") get a fuller spoken description of what they act on.
            val copyDesc = stringResource(R.string.screen_diag_copy_crash_desc)
            val clearDesc = stringResource(R.string.screen_diag_clear_crash_desc)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { clipboard.setText(AnnotatedString(crashText)) },
                    modifier = Modifier.semantics { contentDescription = copyDesc },
                ) { Text(stringResource(R.string.screen_diag_copy)) }
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            withContext(dispatchers.io) { Diagnostics.clearLastCrash(ctx) }
                            crash = null
                        }
                    },
                    modifier = Modifier.semantics { contentDescription = clearDesc },
                ) { Text(stringResource(R.string.screen_diag_clear)) }
            }
        }

        // --- bounded native cache state ---
        SectionHeading(stringResource(R.string.screen_diag_cache_heading))
        Text(
            stringResource(R.string.screen_diag_cache_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        engineCache?.let { MonoBlock(it) }
            ?: Text(
                stringResource(R.string.screen_diag_cache_loading),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        OutlinedButton(
            onClick = {
                scope.launch(dispatchers.default) {
                    val snapshot = Diagnostics.engineCacheSnapshot()
                    withContext(dispatchers.main) { engineCache = snapshot }
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.screen_diag_refresh_cache)) }

        // --- logcat snapshot ---
        SectionHeading(stringResource(R.string.screen_diag_logcat_heading))
        // Outlined: "Share report" below is the screen's one filled (primary) action.
        OutlinedButton(onClick = {
            scope.launch { val l = withContext(dispatchers.io) { Diagnostics.captureLogcat() }; log = l }
        }, modifier = Modifier.fillMaxWidth()) {
            val labelRes =
                if (log == null) R.string.screen_diag_capture_logcat
                else R.string.screen_diag_recapture_logcat
            Text(stringResource(labelRes))
        }
        SpReveal(log) { MonoBlock(it) }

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

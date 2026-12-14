/* Argentroom — optional first-use permission review. GPLv3. */
package com.argentroom.app.settings

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.argentroom.app.R
import com.argentroom.app.silverphase.SpGlyph
import com.argentroom.app.silverphase.SpGlyphIcon
import com.argentroom.app.ui.MaterialSymbols

/**
 * One explicit action opens Android's real permission dialogs. Neither composition nor resuming
 * the app launches anything. The rows describe access, not switches for enabling GPS export.
 * Read actual grants on return (an empty/cancelled callback is not proof of denial).
 */
@Composable
internal fun StudioSetup(
    firstRun: Boolean,
    style: StudioStyle,
    onStyle: (StudioStyle) -> Unit,
    onRequested: (List<String>) -> Unit,
    onFinish: () -> Unit,
) {
    val context = LocalContext.current
    val access = remember(context) {
        studioAccessFor(
            Build.VERSION.SDK_INT,
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY),
        )
    }
    fun grants() = access.flatMap { it.permissions }.filterTo(mutableSetOf()) {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }
    var granted by remember(context, access) { mutableStateOf(grants()) }
    var reviewed by rememberSaveable { mutableStateOf(false) }
    var failed by rememberSaveable { mutableStateOf(false) }
    var exclusions by rememberSaveable { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { granted = grants() }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        reviewed = true
        granted = grants()
    }
    val skipped = StudioCapability.entries.filterTo(mutableSetOf()) { exclusions and (1 shl it.ordinal) != 0 }
    val pending = pendingStudioPermissions(access, granted, skipped)
    val canReview = !reviewed && pending.isNotEmpty()
    fun proceed() {
        // Include fresh grants here as well: a permission can change between frames.
        if (reviewed) return onFinish()
        val request = pendingStudioPermissions(access, grants(), skipped)
        if (request.isEmpty()) return onFinish()
        reviewed = true // A second tap cannot queue a second batch of dialogs.
        val launched = runCatching { launcher.launch(request.toTypedArray()) }.isSuccess
        if (launched) onRequested(request) else failed = true
    }
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.fillMaxSize().background(colors.surface).safeDrawingPadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(Modifier.widthIn(max = 540.dp).fillMaxSize().padding(horizontal = 20.dp)) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SpGlyphIcon(SpGlyph.APERTURE, colors.primary, Modifier.size(23.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(R.string.app_name), style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                TextButton(onClick = onFinish, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(if (firstRun && canReview) R.string.screen_welcome_skip else R.string.sp_done))
                }
            }
            Column(
                Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
                    .padding(top = 12.dp, bottom = 16.dp),
            ) {
                if (firstRun) {
                    Text(
                        stringResource(R.string.studio_setup_title), style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() },
                    )
                    Spacer(Modifier.height(16.dp))
                    StudioStylePicker(style = style, onStyle = onStyle)
                    Spacer(Modifier.height(24.dp))
                }
                Text(
                    stringResource(R.string.studio_access), style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() },
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    stringResource(R.string.studio_access_note), color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(14.dp))
                Surface(color = colors.surfaceContainer, shape = RoundedCornerShape(22.dp)) {
                    Column {
                        access.forEachIndexed { index, row ->
                            if (index != 0) HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 16.dp),
                                color = colors.outlineVariant.copy(alpha = .5f),
                            )
                            AccessRow(
                                feature = row.feature, level = row.level(granted), reviewed = reviewed,
                                included = row.feature !in skipped,
                                onToggle = { exclusions = exclusions xor (1 shl row.feature.ordinal) },
                            )
                        }
                    }
                }
                if (failed || reviewed) {
                    Text(
                        stringResource(if (failed) R.string.studio_access_failed else R.string.studio_access_result),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (failed) colors.error else colors.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                Spacer(Modifier.height(18.dp))
                Button(onClick = ::proceed, modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp)) {
                    Text(stringResource(when {
                        canReview && skipped.isEmpty() -> R.string.studio_access_review
                        canReview -> R.string.studio_access_selection
                        firstRun -> R.string.screen_welcome_get_started
                        else -> R.string.sp_done
                    }))
                }
                if (firstRun && canReview) {
                    TextButton(onClick = onFinish, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.studio_access_later))
                    }
                }
                if (!firstRun || reviewed || granted.isNotEmpty()) {
                    TextButton(
                        onClick = {
                            val intent = Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", context.packageName, null),
                            )
                            failed = runCatching { context.startActivity(intent) }.isFailure
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) { Text(stringResource(R.string.studio_access_manage)) }
                }
            }
        }
    }
}

@Composable
private fun AccessRow(
    feature: StudioCapability,
    level: AccessLevel,
    reviewed: Boolean,
    included: Boolean,
    onToggle: () -> Unit,
) {
    val (title, purpose) = when (feature) {
        StudioCapability.PHOTOS -> R.string.studio_access_photos to R.string.studio_access_photos_note
        StudioCapability.CAMERA -> R.string.studio_access_camera to R.string.studio_access_camera_note
        StudioCapability.WRITE_PICTURES -> R.string.studio_access_save to R.string.studio_access_save_note
        StudioCapability.PHOTO_LOCATION -> R.string.studio_access_gps to R.string.studio_access_gps_note
        StudioCapability.NOTIFICATIONS -> R.string.studio_access_notifications to R.string.studio_access_notifications_note
    }
    val canChange = level == AccessLevel.OFF && !reviewed
    val action = if (canChange) {
        Modifier.toggleable(included, role = Role.Checkbox, onValueChange = { onToggle() })
    } else Modifier.semantics(mergeDescendants = true) {}
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).then(action)
            .padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
            Text(
                stringResource(purpose), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!canChange) Text(
                stringResource(when (level) {
                    AccessLevel.ALLOWED -> R.string.studio_access_allowed
                    AccessLevel.SELECTED -> R.string.studio_access_some
                    AccessLevel.OFF -> R.string.studio_access_off
                }),
                style = MaterialTheme.typography.labelMedium,
                color = if (level == AccessLevel.OFF) MaterialTheme.colorScheme.onSurfaceVariant
                    else MaterialTheme.colorScheme.primary,
            )
        }
        if (canChange) {
            Checkbox(checked = included, onCheckedChange = null)
        } else if (level != AccessLevel.OFF) {
            Icon(MaterialSymbols.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.argentroom.app.R
import com.argentroom.app.silverphase.SpDesign
import com.argentroom.app.silverphase.SpStyle
import com.argentroom.app.silverphase.spPressable

/** Only the public developed item, never a private DNG or a copied editor URI. */
internal fun cameraGalleryViewIntent(print: Uri, mime: String = "image/jpeg"): Intent {
    require(print.scheme == "content" && print.authority == "media")
    require(mime.startsWith("image/"))
    return Intent(Intent.ACTION_VIEW).setDataAndType(print, mime)
        .addCategory(Intent.CATEGORY_DEFAULT)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        .apply { clipData = ClipData.newRawUri("Argentroom developed photo", print) }
}

/** The current app also handles VIEW for the editor. Exclude our own activity
 * even when it is the system default. Opening another viewer never rewrites
 * the camera navigation stack. If no viewer resolves, return false and let
 * the calling screen show a read-only local preview. */
internal fun openCameraGalleryPreview(context: Context, print: Uri, mime: String = "image/jpeg"): Boolean =
    runCatching {
        val intent = cameraGalleryViewIntent(print, mime)
        val pm = context.packageManager
        val options = pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            .mapNotNull { it.activityInfo }
        val external = options.filter { it.packageName != context.packageName && it.exported && it.enabled }
            .map { ComponentName(it.packageName, it.name) }.distinct()
        if (external.isEmpty()) return@runCatching false
        val preferred = pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.let {
            ComponentName(it.packageName, it.name)
        }
        val target = when {
            preferred != null && preferred in external -> intent.setComponent(preferred)
            external.size == 1 -> intent.setComponent(external.single())
            else -> Intent.createChooser(intent, null).apply {
                val excluded = options.filter { it.packageName == context.packageName }
                    .map { ComponentName(it.packageName,it.name) }.distinct().toTypedArray()
                putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, excluded)
            }
        }
        val activity = context.findActivity()
        if (activity == null) target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        (activity ?: context).startActivity(target)
        true
    }.getOrDefault(false)

/** Explicit fallback/private archive. A normal thumbnail tap can only view
 * the available print; the long-press original review has a separate Edit button. */
internal data class CameraGalleryReview(
    val original: Uri?,
    val name: String,
    val image: ImageBitmap?,
    val message: Int,
    val allowEdit: Boolean = false,
)

@Composable
internal fun CameraGalleryReviewDialog(
    review: CameraGalleryReview,
    onClose: () -> Unit,
    onEdit: (Uri) -> Unit,
    onArchive: (() -> Unit)? = null,
) = Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
    Column(
        Modifier.padding(16.dp).widthIn(max = 460.dp).fillMaxWidth()
            .clip(RoundedCornerShape(24.dp)).background(SpStyle.canvas)
            .verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.camera_gallery_review), style = SpDesign.panelTitle, color = SpStyle.primary)
        review.image?.let { photo ->
            Image(photo, stringResource(R.string.camera_gallery_review),
                Modifier.fillMaxWidth().heightIn(max = 340.dp).clip(RoundedCornerShape(12.dp))
                    .background(SpStyle.ink), contentScale = ContentScale.Fit)
        }
        if (review.name.isNotBlank()) Text(review.name, style = SpDesign.label, color = SpStyle.secondaryText)
        Text(stringResource(review.message), style = SpDesign.label, color = SpStyle.primary)
        if (review.allowEdit && review.original != null) {
            Box(Modifier.fillMaxWidth().heightIn(min = SpDesign.hitSize).clip(RoundedCornerShape(14.dp))
                .background(SpStyle.accent).spPressable { onEdit(review.original) }.padding(10.dp),
                contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.camera_proof_edit), style = SpDesign.panelTitle, color = SpStyle.ink)
            }
        }
        if (onArchive != null) {
            Box(Modifier.fillMaxWidth().heightIn(min = SpDesign.hitSize).clip(RoundedCornerShape(14.dp))
                .background(SpStyle.well).spPressable(onClick = onArchive).padding(10.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.camera_archive_title), style = SpDesign.label, color = SpStyle.primary)
            }
        }
        Box(Modifier.fillMaxWidth().heightIn(min = SpDesign.hitSize).clip(RoundedCornerShape(14.dp))
            .background(SpStyle.well).spPressable(onClick = onClose).padding(10.dp), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.spcam_back), style = SpDesign.label, color = SpStyle.primary)
        }
    }
}

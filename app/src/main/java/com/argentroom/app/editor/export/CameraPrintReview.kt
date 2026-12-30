// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.editor

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.argentroom.app.R
import com.argentroom.app.camera.CameraPrintLedger
import com.argentroom.app.camera.CameraPrintIdentity
import com.argentroom.app.camera.fitPreview
import com.argentroom.app.camera.SpCameraDevelop
import com.argentroom.app.render.rememberOwnedPreviewBitmap
import com.argentroom.app.render.rememberLeasedImage
import com.argentroom.app.silverphase.SpDesign
import com.argentroom.app.silverphase.SpStyle
import com.argentroom.app.silverphase.spPressable
import com.argentroom.app.source.SharedSourceCopies
import com.argentroom.app.source.readSourceMetadata
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive

internal enum class PrintChoice { CLOSE, NEGATIVE, NEW_IMAGE }

/** A read-only print is never an editor input until the user explicitly chooses NEW_IMAGE.
 * Verify the exact print and negative again on acceptance: either can disappear while the
 * dialog is up. No stale or failed verification falls through to a second film pass. */
internal suspend fun reviewCameraPrint(
    context: Context,
    imported: SharedSourceCopies.Imported,
    io: CoroutineDispatcher,
    isCurrent: () -> Boolean,
    ask: suspend (editable: Boolean) -> PrintChoice,
): SharedSourceCopies.Imported? {
    val match = imported.cameraPrint ?: return imported
    var original = match.original
    while (isCurrent()) {
        when (ask(original != null)) {
            PrintChoice.CLOSE -> return null
            PrintChoice.NEW_IMAGE -> return imported.takeIf { isCurrent() }
            PrintChoice.NEGATIVE -> {
                val target = original ?: return null
                if (!isCurrent()) return null
                val verified = withContext(io) {
                    val ledger = CameraPrintLedger(context)
                    val incoming = SharedSourceCopies.originOf(imported.source) ?: imported.source
                    val latest = ledger.lookupSelection(imported.source, incoming, isCurrent)
                        ?: return@withContext null
                    if (latest.original != target || !isCurrent()) return@withContext null
                    ledger.restoreMissingVersion(latest)
                    if (!isCurrent()) return@withContext null
                    SharedSourceCopies.Imported(
                        target, readSourceMetadata(context.contentResolver, target),
                        copied = false, copyFailed = false,
                    )
                }
                if (verified != null) return verified.takeIf { isCurrent() }
                original = null
            }
        }
    }
    return null
}

internal class CameraPrintQuestion(
    val print: Uri,
    val editable: Boolean,
    private val cancelled: AtomicBoolean,
    val identity:CameraPrintIdentity?=null,
) {
    private val reply = CompletableDeferred<PrintChoice>()
    var checking by mutableStateOf(false)
        private set

    suspend fun awaitChoice(): PrintChoice = reply.await()

    fun choose(action: PrintChoice) {
        if (action == PrintChoice.CLOSE) cancelled.set(true)
        if (action == PrintChoice.NEGATIVE && !editable) return
        if (reply.complete(action)) checking = action == PrintChoice.NEGATIVE
    }
}

/** Gallery light table. No native simulation, implicit handoff or automatic film preview. */
@Composable
internal fun CameraPrintReview(question: CameraPrintQuestion, io: CoroutineDispatcher) = key(question.print) {
    val app = LocalContext.current.applicationContext
    val title = stringResource(R.string.camera_print_title)
    val image=rememberOwnedPreviewBitmap(question.print to question.identity,io){
        val identity=question.identity
        if(identity==null){
            // A legacy/unlinked print has no stored immutable digest. The
            // existing review remains labelled as such and adoption rechecks.
            SpCameraDevelop.decodeThumb(app,question.print,1024)?.asAndroidBitmap()
        }else{
            val context=currentCoroutineContext()
            // Do not display a different file behind a recognized print URI.
            identity.fitPreview(app,question.print,1024){context.isActive}
        }
    }
    val close = { question.choose(PrintChoice.CLOSE) }
    Dialog(
        onDismissRequest = close,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        val corners = RoundedCornerShape(22.dp)
        BoxWithConstraints(
            Modifier.padding(12.dp).widthIn(max = 440.dp).fillMaxWidth().clip(corners)
                .background(SpStyle.canvas).border(1.dp, SpStyle.primary.copy(alpha = .15f), corners)
                .semantics { paneTitle = title },
        ) {
            // Give larger text the extra lines, not the thumbnail. Keep a floor
            // for recognising the frame and an independent scroll fallback.
            val typeScale = LocalDensity.current.fontScale.coerceIn(1f, 1.85f)
            val pictureHeight = (maxHeight * (.39f / typeScale)).coerceIn(112.dp, 328.dp)
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    title, modifier = Modifier.semantics { heading() },
                    style = SpDesign.panelTitle.copy(fontSize = 18.sp), color = SpStyle.primary,
                )
                Box(
                    Modifier.fillMaxWidth().height(pictureHeight).clip(RoundedCornerShape(12.dp))
                        .background(SpStyle.ink),
                    contentAlignment = Alignment.Center,
                ) {
                    val picture=image?.let{rememberLeasedImage(it)}
                    if(picture!=null){
                        Image(
                            picture, stringResource(R.string.camera_drive_print_thumb),
                            Modifier.fillMaxSize(), contentScale = ContentScale.Fit,
                        )
                    } else {
                        Text(stringResource(R.string.camera_drive_print_thumb), color = SpStyle.secondary)
                    }
                }
                val hint = when {
                    question.checking -> R.string.camera_print_checking
                    question.editable -> R.string.camera_print_linked
                    else -> R.string.camera_print_unlinked
                }
                Text(
                    stringResource(hint), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = SpDesign.label.copy(fontSize = 14.sp, lineHeight = 20.sp),
                    color = SpStyle.primary.copy(alpha = .84f),
                )
                if (question.editable) {
                    PrintButton(R.string.camera_proof_edit, primary = true, enabled = !question.checking) {
                        question.choose(PrintChoice.NEGATIVE)
                    }
                }
                PrintButton(R.string.camera_print_new, primary = false, enabled = !question.checking) {
                    question.choose(PrintChoice.NEW_IMAGE)
                }
                PrintButton(R.string.spcam_back, primary = false, enabled = true, onClick = close)
            }
        }
    }
}

@Composable
private fun PrintButton(label: Int, primary: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().heightIn(min = SpDesign.hitSize).clip(RoundedCornerShape(16.dp))
            .background(if (primary) SpStyle.accent else SpStyle.well)
            .spPressable(enabled = enabled, onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            stringResource(label), textAlign = TextAlign.Center, style = SpDesign.panelTitle,
            color = (if (primary) SpStyle.ink else SpStyle.primary).copy(alpha = if (enabled) 1f else .65f),
        )
    }
}

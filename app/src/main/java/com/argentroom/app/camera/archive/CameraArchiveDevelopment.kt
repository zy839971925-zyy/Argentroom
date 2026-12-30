// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.content.Context
import com.argentroom.app.*
import com.argentroom.app.editor.SourceRotation
import com.argentroom.app.export.*
import com.argentroom.app.look.*
import com.argentroom.app.render.EngineHolder
import com.argentroom.app.source.SourceKind
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext

/** A manifest-free local work list; no new copies of originals are made. */
internal data class ArchiveDevelopRow(val name: String, val outcome: ArchiveDevelopOutcome = ArchiveDevelopOutcome.WAITING)
internal enum class ArchiveDevelopOutcome { WAITING, PUBLISHED, MISSING_ORIGINAL, CHANGED_ORIGINAL, NO_RECIPE, MISSING_MATERIAL, FAILED, NOT_RUN }
internal class ArchiveDevelopException(val outcome: ArchiveDevelopOutcome): IOException(outcome.name)

/** Never export an invisible item after a filter refresh and never guess a
 * photo by filename or substitute the matching camera's public print. */
internal fun archiveDevelopSelection(visible: List<CameraOriginalEntry>, selected: Set<String>): List<CameraOriginalEntry>? {
    if (selected.isEmpty() || selected.size > CameraProjectBatchBackup.MAX_ITEMS) return null
    val snapshot = visible.filter { it.uri.toString() in selected }.distinctBy { it.uri }
    return snapshot.takeIf { it.size == selected.size }
}

internal fun archiveDevelopSources(entries: List<CameraOriginalEntry>): List<BatchExportSource> =
    entries.map { entry ->
        BatchExportSource(entry.uri, entry.name, if (entry.raw) SourceKind.RAW else SourceKind.PHOTO,
            archiveOriginal = entry)
    }

/** Snapshot identity of the actual private file and exact complete bytes
 * before decoding. The existing CameraPrintPublication additionally compares
 * this digest against the retained original before reserving a public row. */
internal fun archiveDevelopDigest(context: Context, entry: CameraOriginalEntry, current: () -> Boolean): Pair<String, Long> {
    fun ensureCurrent() { if (!current()) throw CancellationException("archive development cancelled") }
    ensureCurrent()
    if (!SpCameraStorage.isRetainedOriginal(context, entry.uri))
        throw ArchiveDevelopException(ArchiveDevelopOutcome.MISSING_ORIGINAL)
    if (entry.uri.lastPathSegment != entry.name || SpCameraStorage.isDng(context, entry.uri) != entry.raw)
        throw ArchiveDevelopException(ArchiveDevelopOutcome.CHANGED_ORIGINAL)
    val file = File(SpCameraStorage.directory(context), entry.name)
    fun unchanged() = file.isFile && file.length() == entry.bytes && file.lastModified() == entry.modifiedMs
    if (!unchanged()) throw ArchiveDevelopException(ArchiveDevelopOutcome.CHANGED_ORIGINAL)
    val sha = try {
        file.inputStream().use { cameraPayloadSha256(it, entry.bytes, current) }
    } catch (cancelled: CancellationException) { throw cancelled }
      catch (_: IOException) { null }
    ensureCurrent()
    if (sha == null || !unchanged() || !SpCameraStorage.isRetainedOriginal(context, entry.uri))
        throw ArchiveDevelopException(ArchiveDevelopOutcome.CHANGED_ORIGINAL)
    return sha to entry.bytes
}

/** This action means each SAVED edit, not "current defaults for everything".
 * A missing, reset, corrupt or unreadable recipe is not an approval to guess
 * the user's film, crop, paper or meter. Nor substitute a missing stock. */
internal fun archiveDevelopEdit(document: RecipeDocument?, profiles: List<String>): BatchPhotoEdit {
    val recipe = document ?: throw ArchiveDevelopException(ArchiveDevelopOutcome.NO_RECIPE)
    val params = recipe.params
    val film = params.optString("filmProfile").takeIf { it.isNotBlank() }
    val print = params.optString("printProfile").takeIf { it.isNotBlank() }
    if (film == null || print == null)
        throw ArchiveDevelopException(ArchiveDevelopOutcome.NO_RECIPE)
    if (film !in profiles || print !in profiles)
        throw ArchiveDevelopException(ArchiveDevelopOutcome.MISSING_MATERIAL)
    val state = ParamsState()
    Presets.decode(params, state)
    if (state.filmProfile != film || state.printProfile != print)
        throw ArchiveDevelopException(ArchiveDevelopOutcome.MISSING_MATERIAL)
    return BatchPhotoEdit(state, SourceRotation.fromDegrees(recipe.manualRotationDeg), state.localAdjustments.toList())
}

/** First archive batch contract: bitmap JPEG/PNG only, which can both carry
 * the actual saved post-engine frame. Other formats remain in single export. */
internal fun archiveDevelopSupports(format: ExportFormat): Boolean =
    format == ExportFormat.JPEG || format == ExportFormat.PNG

internal fun archiveDevelopFrame(options: ExportOptions, state: ParamsState): FrameSpec =
    options.withFrame(state.cameraOutputFrame ?: FrameSpec.NONE).effectiveFrame(engineFilmEdge = state.filmEdge.active)

internal fun archiveDevelopVersionRecipe(state: ParamsState, frame: FrameSpec): String =
    Presets.encode(state).apply {
        getJSONObject("camera").put("captureOutputFrame", org.json.JSONObject()
            .put("style", frame.style.name).put("look", frame.look.toJson()))
    }.toString(2)

/** Once admitted, uses the same single full-resolution worker and MediaStore
 * writer as other exports. Reads the newest saved recipe at each item's turn
 * through the existing FIFO; freezes it for that item. Never saves recipes. */
internal fun startCameraArchiveDevelopment(
    context: Context, entries: List<CameraOriginalEntry>, options: ExportOptions, keepGps: Boolean,
): Long? {
    require(entries.isNotEmpty() && entries.size <= CameraProjectBatchBackup.MAX_ITEMS &&
        entries.distinctBy { it.uri }.size == entries.size && archiveDevelopSupports(options.format))
    val app = context.applicationContext
    require(entries.all { SpCameraStorage.isRetainedReference(app, it.uri) && it.uri.lastPathSegment == it.name })
    val sources = archiveDevelopSources(entries.toList())
    val recipes = app.appContainer.recipes
    val io = ProcessDispatchers.io
    val started = System.currentTimeMillis()
    return ExportWorkRuntime.launchBatch(app, options.format, started,
        BatchExportStart(sources.size, sources.first().name, archiveRows = entries.map { ArchiveDevelopRow(it.name) })) { progress ->
        val engine = withContext(io) { EngineHolder.get(app) }
        val profiles = withContext(io) { engine.listProfiles() }
        val edits = BatchEditSource.OwnEdits { source ->
            val key = Recipes.keyFor(source.uri) ?: throw ArchiveDevelopException(ArchiveDevelopOutcome.NO_RECIPE)
            val doc = RecipeWorkRuntime.submit { recipes.peek(key) }.await()
            archiveDevelopEdit(doc, profiles)
        }
        runBatchExport(app, engine, sources, edits,
            options.withFrame(FrameSpec.NONE), keepGps, started, progress)
    }
}

/** Mark only settled items; a user cancellation does not erase an already
 * committed gallery photo. Keep queued rows explicit when setup or cancellation wins. */
internal fun settleArchiveDevelopRows(rows: List<ArchiveDevelopRow>?, outcome: ArchiveDevelopOutcome): List<ArchiveDevelopRow>? =
    rows?.map { if (it.outcome == ArchiveDevelopOutcome.WAITING) it.copy(outcome = outcome) else it }

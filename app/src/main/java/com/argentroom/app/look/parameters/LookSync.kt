/*
 * Argentroom for Android -- paste one photo's look onto many (Library multi-select). GPLv3.
 * Film modeling powered by spektrafilm.
 *
 * Lightroom's "Sync settings": select frames in the Library and give them the look of the photo
 * open in the editor. Only the portable artistic LOOK travels:
 * film, print, creative exposure, grain and grading replace the target's. Sensor white balance,
 * source decode identity, capture/frame metadata, crop, mask, and rotation remain local.
 * A target with no recipe uses its own source defaults, not another capture's settings.
 *
 * Every target is read and written under its per-key operation gate with the generation it was
 * read at, so a delete or editor save racing the paste is never silently overwritten, and a
 * recipe that cannot be read (corrupt, a future version, an IO error) is skipped and counted, not
 * replaced: the paste must never be the thing that destroys an edit it could not see.
 */
package com.argentroom.app.look

import com.argentroom.app.AtomicJsonStore
import com.argentroom.app.diagnostics.*
import java.security.MessageDigest
import org.json.JSONObject

internal object LookSync {
    private const val MAX_UNDO_JSON_BYTES = 8 * 1024 * 1024
    private const val MAX_UNDO_RECORDS = 4096
    /** These values describe the target original and output geometry, not artistic colour. */
    private val LOCAL_ROOT_KEYS = listOf("masks", "raw")
    private val LOCAL_INPUT_KEYS = listOf(
        "crop", "cropCenter", "cropSize", "straighten", "inputColorSpace",
        "inputCctfDecoding", "upscaleFactor",
    )
    private val LOCAL_CAMERA_KEYS = listOf(
        "captureOutputFrame", "captureJpegBaseOnly", "filmEdge", "dateStamp", "meteringAnchor",
    )

    /**
     * Copy global development, never the source's sensor/encoded-input routing or shot-local
     * frame metadata. Retain a target's equivalent fields, including absent keys. This is
     * intentionally separate from the existing single-photo personal-preset decode path.
     */
    fun merge(source: JSONObject, target: JSONObject?): JSONObject {
        val merged = AtomicJsonStore.parseObject(source.toString())
        copyLocal(merged, target, LOCAL_ROOT_KEYS)
        for ((group, keys) in listOf("input" to LOCAL_INPUT_KEYS, "camera" to LOCAL_CAMERA_KEYS)) {
            val local = target?.optJSONObject(group)
            val output = merged.optJSONObject(group) ?: JSONObject().also { merged.put(group, it) }
            copyLocal(output, local, keys)
        }
        val sourceCamera=source.optJSONObject("camera")
        val targetCamera=target?.optJSONObject("camera")
        if(sourceCamera?.optString("autoExposureMethod")=="spot_point"||
            targetCamera?.optJSONObject("meteringAnchor")!=null){
            val camera=merged.optJSONObject("camera")?:JSONObject().also{merged.put("camera",it)}
            copyLocal(camera,targetCamera,listOf("autoExposureMethod","autoExposure"))
        }
        return merged
    }

    private fun copyLocal(merged: JSONObject, target: JSONObject?, keys: List<String>) {
        for (key in keys) {
            merged.remove(key)
            target?.opt(key)?.takeIf { it != JSONObject.NULL }?.let { value ->
                // The central parser preserves precise numeric lexemes even in nested masks.
                merged.put(key, AtomicJsonStore.parseObject(JSONObject().put("value", value).toString()).get("value"))
            }
        }
    }

    data class Snapshot(val name: String, val rotation: Int, val timestamp: Long, val json: String) {
        fun document(key: String) = RecipeDocument(key, name, timestamp, rotation, AtomicJsonStore.parseObject(json))
    }
    private fun snapshot(document: RecipeDocument) = Snapshot(
        document.sourceName, document.manualRotationDeg, document.updatedAtMillis, document.params.toString(),
    )
    private data class Identity(val name: String, val rotation: Int, val timestamp: Long, val hash: String)
    private fun identity(document: RecipeDocument): Identity {
        val hash = MessageDigest.getInstance("SHA-256").digest(document.params.toString().toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return Identity(document.sourceName, document.manualRotationDeg, document.updatedAtMillis, hash)
    }
    class Undo internal constructor(internal val receipts: List<Receipt>) {
        val count: Int get() = receipts.size
    }
    class Receipt internal constructor(
        internal val key: String, internal val generation: Long, internal val before: Snapshot?,
        private val committedName: String, private val committedRotation: Int,
        private val committedTimestamp: Long, private val committedHash: String,
    ) {
        internal fun matches(current: RecipeDocument): Boolean {
            val actual = identity(current)
            return actual.name == committedName && actual.rotation == committedRotation &&
                actual.timestamp == committedTimestamp && actual.hash == committedHash
        }
    }
    data class UndoResult(val restored: Int, val skipped: Int)

    /** Restore only this operation's exact still-current recipe. Subsequent edits/deletes win. */
    fun undo(repo: RecipeRepository, undo: Undo): UndoResult {
        var restored = 0
        var skipped = 0
        for (receipt in undo.receipts.asReversed()) {
            val ok = runCatching {
                repo.atomically(receipt.key) {
                    if (repo.generation(receipt.key) != receipt.generation) return@atomically false
                    val current = repo.peek(receipt.key)
                        ?: return@atomically false
                    if (!receipt.matches(current)) return@atomically false
                    repo.restoreBatchSnapshot(receipt.key, receipt.before?.document(receipt.key), receipt.generation)
                }
            }.onFailure { Diag.w("look undo failed: ${it.javaClass.simpleName}") }.getOrDefault(false)
            if (ok) restored++ else skipped++
        }
        return UndoResult(restored, skipped)
    }

    /** One frame to paste onto. */
    data class Target(val documentUri: String, val name: String)

    data class Result(val applied: Int, val skipped: Int, val noSource: Boolean = false, val undo: Undo? = null)

    /**
     * Pastes the look saved for [sourceUri] onto [targets]. Blocking file IO: call off the main
     * thread. The source itself is never a target (the editor holds its live state). Targets run
     * in a stable order so a repeated paste is reproducible.
     */
    fun paste(repo: RecipeRepository, sourceUri: String, targets: List<Target>): Result {
        val sourceKey = Recipes.keyFor(android.net.Uri.parse(sourceUri)) ?: return Result(0, 0, noSource = true)
        val source = (repo.readResult(sourceKey) as? RecipeReadResult.Loaded)?.document?.params
            ?: return Result(0, 0, noSource = true)
        return pasteParams(repo, source, sourceKey, targets) { uri -> Recipes.keyFor(android.net.Uri.parse(uri)) }
    }

    /** [paste] after the source is resolved; [keyOf] is injectable so the JVM tests need no Uri. */
    fun pasteParams(
        repo: RecipeRepository,
        source: JSONObject,
        sourceKey: String,
        targets: List<Target>,
        keyOf: (String) -> String?,
    ): Result {
        var applied = 0
        var skipped = 0
        var undoBytes = 0L
        val seen = HashSet<String>()
        val receipts = ArrayList<Receipt>()
        for (target in targets.distinctBy { it.documentUri }.sortedBy { it.documentUri }) {
            val key = keyOf(target.documentUri)
            if (key == null || key == sourceKey || !seen.add(key)) {
                if (key == null || (key != sourceKey)) skipped++
                continue
            }
            val ok = runCatching {
                repo.atomically(key) {
                    val generation = repo.generation(key)
                    val before = when (val read = repo.readResult(key)) {
                        RecipeReadResult.Missing -> null
                        is RecipeReadResult.Loaded -> read.document
                        else -> return@atomically false
                    }
                    val paramsJson = merge(source, before?.params).toString()
                    val beforeSnapshot = before?.let(::snapshot)
                    val receiptBytes = (beforeSnapshot?.json?.length ?: 0).toLong() * 2 + 512
                    // Bounded in-memory undo. Large batches may have a smaller undo range;
                    // the UI states this count instead of silently promising all images.
                    val canReceipt = receipts.size < MAX_UNDO_RECORDS &&
                        undoBytes + receiptBytes <= MAX_UNDO_JSON_BYTES
                    if (!repo.saveJson(key, paramsJson, target.name,
                            rotationDegrees = before?.manualRotationDeg ?: 0,
                            expectedGeneration = generation)) return@atomically false
                    if (canReceipt) {
                        // Readback is optional evidence for undo, not a second write. If this
                        // fails, the successful save still counts and is reported honestly.
                        val committed = runCatching { repo.peek(key) }
                            .getOrNull()
                        if (committed != null && repo.generation(key) == generation) {
                            val verified = identity(committed)
                            receipts += Receipt(key, generation, beforeSnapshot,
                                verified.name, verified.rotation, verified.timestamp, verified.hash)
                            undoBytes += receiptBytes
                        }
                    }
                    true
                }
            }.onFailure { Diag.w("look paste failed: ${it.javaClass.simpleName}") }.getOrDefault(false)
            if (ok) applied++ else skipped++
        }
        return Result(applied, skipped, undo = receipts.takeIf { it.isNotEmpty() }?.let { Undo(it.toList()) })
    }
}

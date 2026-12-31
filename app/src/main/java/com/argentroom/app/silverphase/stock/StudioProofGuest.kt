// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.silverphase

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import com.argentroom.app.ui.LocalStudioResolvedDark
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One explicit product-internal hand-off. No disk, URI, original, camera or engine reference.
 * All preview bytes are dropped if source changes, a second session replaces this, user exits,
 * or the process dies. Token stays in an unexported same-package Activity. */
internal object ProofGuestSession {
    data class Plate(val id: String, val label: String, val png: ByteArray)
    data class Mount(val token: String, val plates: List<Plate>, val current: String, val dark: Boolean, val reduced: Boolean)
    @Volatile private var active: Mount? = null
    @Synchronized fun open(plates: List<Plate>, current: String, dark: Boolean, reduced: Boolean): Mount {
        require(plates.size in 2..4 && plates.map { it.id }.distinct().size == plates.size &&
            plates.all { it.png.size in 1..300_000 } && plates.sumOf { it.png.size } <= 1_200_000)
        return Mount(UUID.randomUUID().toString(), plates, current, dark, reduced).also { active = it }
    }
    fun get(token: String?): Mount? = active?.takeIf { it.token == token }
    @Synchronized fun close(token: String?) { if (token != null && active?.token == token) active = null }
}

internal const val PROOF_GUEST = "com.argentroom.app.lab.ProofTableActivity"
internal const val PROOF_TOKEN = "proofToken"
internal const val PROOF_PICK = "proofPick"

@Composable
internal fun rememberProofGuest(
    generation: Any?, current: String, valid: () -> Boolean,
    commit: (String) -> Unit, fallback: (List<ProofPlate>) -> Unit,
): ((List<ProofPlate>) -> Unit)? {
    val ctx = LocalContext.current
    val component = remember(ctx) { ComponentName(ctx.packageName, PROOF_GUEST) }
    val available = remember(component) { runCatching { ctx.packageManager.getActivityInfo(component, 0) }.getOrNull() != null }
    if (!available) return null // Default build: native dialog, no Flutter dependency.
    val dark = LocalStudioResolvedDark.current
    val reduced = LocalSpReduceMotion.current
    val scope = rememberCoroutineScope()
    val stillValid by rememberUpdatedState(valid)
    val applySelected by rememberUpdatedState(commit)
    val nativeFallback by rememberUpdatedState(fallback)
    val revision by rememberUpdatedState(generation)
    var token by remember { mutableStateOf<String?>(null) }
    var preparing by remember { mutableStateOf(false) }
    DisposableEffect(generation) { onDispose { ProofGuestSession.close(token); token = null } }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val id = result.data?.getStringExtra(PROOF_PICK)
        val pending = ProofGuestSession.get(token)
        val accepted = pending != null && result.resultCode == Activity.RESULT_OK &&
            result.data?.getStringExtra(PROOF_TOKEN) == pending.token &&
            id != null && pending.plates.any { it.id == id } && stillValid()
        ProofGuestSession.close(token); token = null
        if (accepted && id != null) applySelected(id)
    }
    return { plates ->
        if (!preparing && token == null && stillValid() && plates.size in 2..4) {
            preparing = true
            val captured = generation
            scope.launch {
                try {
                    val pngs = withContext(Dispatchers.Default) {
                        plates.map {
                            val image = it.pixels.asAndroidBitmap()
                            check(image.width in 1..256 && image.height in 1..256)
                            val out = ByteArrayOutputStream()
                            check(image.compress(Bitmap.CompressFormat.PNG, 100, out))
                            ProofGuestSession.Plate(it.id, it.label, out.toByteArray())
                        }
                    }
                    if (revision === captured && stillValid()) {
                        val mount = ProofGuestSession.open(pngs, current, dark, reduced)
                        token = mount.token
                        launcher.launch(Intent().setComponent(component).putExtra(PROOF_TOKEN, mount.token))
                    }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) {
                    ProofGuestSession.close(token); token = null
                    if (revision === captured && stillValid()) nativeFallback(plates)
                } catch (_: OutOfMemoryError) {
                    ProofGuestSession.close(token); token = null
                    if (revision === captured && stillValid()) nativeFallback(plates)
                } finally { preparing = false }
            }
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.flow.MutableStateFlow

private const val RECENT_COMPLETED_SHOTS = 24

/** Keep the recent roll and the metadata of EVERY unfinished journal.
 *
 * Recovery may submit more than the ordinary eight-shot limit at process
 * startup. Dropping an older waiting entry would understate the real queue
 * and let its terminal write lose the state that owns its original.
 * Only the newest visible shot owns live image references. */
internal fun compactCameraRoll(shots: List<SpCameraShot>): List<SpCameraShot> {
    var completed = 0
    return buildList {
        for (index in shots.indices.reversed()) {
            val shot = shots[index]
            // Keeping a finished budget separate from the active queue also
            // lets RollNotices observe an older job's terminal failure.
            if (!shot.phase.inProgress && completed++ >= RECENT_COMPLETED_SHOTS) continue
            add(if (index == shots.lastIndex ||
                shot.latent == null && shot.developed == null && shot.captureProof == null) shot
                else shot.copy(latent = null, developed = null, captureProof = null))
        }
    }.asReversed()
}

/** Publish an independently allocated bitmap only when its shot is still the
 * newest and eligible. A concurrent shutter or stronger RAW proof can win
 * before CAS; recycle only a bitmap that was NEVER published, never one that
 * a Compose image or archive contact job might still be reading. */
internal fun publishLatestCameraBitmap(
    roll: MutableStateFlow<List<SpCameraShot>>,
    id: Long,
    bitmap: Bitmap,
    replace: (SpCameraShot, ImageBitmap) -> SpCameraShot?,
): Boolean {
    var published = false
    try {
        val image = bitmap.asImageBitmap()
        while (true) {
            val before = roll.value
            val newest = before.lastOrNull()?.takeIf { it.id == id } ?: return false
            val after = replace(newest, image) ?: return false
            if (after.latent !== image && after.developed !== image && after.captureProof !== image) return false
            // The replacement is a pure construction; a failed CAS means a
            // new receipt may have changed eligibility. Reevaluate it.
            if (roll.compareAndSet(before, before.dropLast(1) + after)) {
                published = true
                return true
            }
        }
    } finally {
        if (!published) bitmap.recycle()
    }
}

/** Only this optional review work should stop when another shutter takes
 * ownership. A new photo must never cancel the older photo's development. */
internal class ObsoleteCameraProof : RuntimeException(null, null, false, false)

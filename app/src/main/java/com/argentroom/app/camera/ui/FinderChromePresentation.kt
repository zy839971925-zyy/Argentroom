// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.argentroom.app.silverphase.SpMotion
import kotlinx.coroutines.delay

/** Always take the adjacent quarter turn, including the 270° → 0° boundary.
 * Only chrome rotates; this cannot change capture orientation or RAW geometry. */
@Composable
internal fun rememberFinderControlRotation(deviceRotation: Int, displayRotation: Int, reduced: Boolean): Float {
    val unwrapped = remember { FloatArray(1) }
    val target = (quarterDegrees(deviceRotation) - quarterDegrees(displayRotation)).toFloat()
    val nearest = remember(target) {
        val current = unwrapped[0]
        (current + Math.IEEEremainder((target - current).toDouble(), 360.0).toFloat())
            .also { unwrapped[0] = it }
    }
    return animateFloatAsState(nearest, if (reduced) tween(0) else SpMotion.easeOut(220), label = "finderControlRotation").value
}

@Immutable
internal data class FinderTeaching(val finder: Boolean, val contact: Boolean)

/** A user who already opened the review does not need the contact-strip hint.
 * Do not spend either hint's visibility window behind a paused camera or a review sheet.
 * A real completed development is the sole trigger for the contact-strip invitation. */
@Composable
internal fun rememberFinderTeaching(
    proofId: Long?, phase: SpShotPhase?, reviewing: Boolean, resumed: Boolean, streaming: Boolean,
): FinderTeaching {
    var reviewTaught by remember { mutableStateOf(false) }
    var contact by remember { mutableStateOf(false) }
    val visible = resumed && !reviewing
    LaunchedEffect(proofId, phase, reviewing, resumed) {
        contact = false
        if (reviewing) reviewTaught = true
        if (visible && proofId != null && phase == SpShotPhase.DONE && !reviewTaught) {
            delay(850)
            contact = true
            delay(3_600)
            contact = false
            reviewTaught = true
        }
    }
    var finder by remember { mutableStateOf(false) }
    LaunchedEffect(visible, streaming) {
        finder = visible && streaming
        if (finder) {
            delay(4_200)
            finder = false
        }
    }
    return FinderTeaching(finder = visible && streaming && finder, contact = visible && contact)
}

/** Count only the journal's accepted original. A press, an exposure or a failed
 * file save leaves the displayed film frame at the previous accepted number. */
@Composable
internal fun rememberAcceptedFrameNumber(previous: Long?, phase: SpDrivePhase, shotId: Long?): Long {
    var number by remember { mutableLongStateOf(previous ?: 0L) }
    LaunchedEffect(phase, shotId) {
        if (phase == SpDrivePhase.QUEUED && shotId != null) number = shotId
    }
    return number
}

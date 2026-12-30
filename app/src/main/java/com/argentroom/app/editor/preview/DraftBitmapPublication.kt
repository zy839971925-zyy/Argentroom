// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.editor

import android.graphics.Bitmap
import androidx.annotation.MainThread
import com.argentroom.app.render.RenderPublicationGate
import com.argentroom.app.render.RenderPublicationTicket

/**
 * Complete the main-turn ownership handoff with no suspension between claim
 * and publication. An unclaimed bitmap is discarded exactly here; after
 * publication its lifetime belongs to the editor, not to the render job.
 */
@MainThread
internal fun publishDraftBitmap(
    bitmap:Bitmap,gate:RenderPublicationGate,ticket:RenderPublicationTicket,
    authorized:Boolean,publish:(Bitmap)->Unit,
):Boolean {
    if(!authorized||!gate.tryClaim(ticket)){
        if(!bitmap.isRecycled)bitmap.recycle()
        return false
    }
    publish(bitmap)
    return true
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.net.Uri
import com.argentroom.app.library.VersionReceipt

/** Only index facts, never proof until selection. No image buffers persist. */
internal data class DeskPrintCandidate(
    val row:Uri,
    val identity:CameraPrintIdentity,
    val binding:String?,
    val recordedAtMillis:Long?,
    val observedPublic:Boolean,
)
internal enum class DeskPrintStatus {
    VERIFIED, UNAVAILABLE, CHANGED, UNVERIFIED, SOURCE_MISSING, PREVIEW_UNAVAILABLE
}
internal data class DeskPrintProof(val status:DeskPrintStatus,val recipe:VersionReceipt?=null)

internal data class DeskPrintSelection(val a:Uri?,val b:Uri?){
    fun select(slotA:Boolean,row:Uri):DeskPrintSelection=when{
        slotA&&row==b -> DeskPrintSelection(row,a)
        slotA -> copy(a=row)
        row==a -> DeskPrintSelection(b,row)
        else -> copy(b=row)
    }
    companion object{
        fun initial(candidates:List<DeskPrintCandidate>):DeskPrintSelection{
            // Newest observed public candidates first. This cheap observation
            // does not grant a preview; each chosen item is separately verified.
            val candidatesOrdered=candidates.filter{it.observedPublic}
            return DeskPrintSelection(candidatesOrdered.getOrNull(0)?.row,candidatesOrdered.getOrNull(1)?.row)
        }
    }
}

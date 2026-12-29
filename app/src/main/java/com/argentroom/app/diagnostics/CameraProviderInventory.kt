// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.diagnostics

/** Last local CameraX inventory, obtained while its provider was already
 * active. The actual IDs never leave process memory or enter this report.
 * A partial vendor read can only prove positive entries, never absences. */
internal class CameraProviderInventory {
    class Observation internal constructor(
        private val ids:Set<String>,val complete:Boolean,
        private val observedElapsedMs:Long,
    ){
        fun offered(logicalId:String):Boolean? = when{
            !validId(logicalId)->null
            logicalId in ids->true
            complete->false
            else->null
        }
        fun ageSeconds(nowElapsedMs:Long):Long? =
            if(observedElapsedMs<0||nowElapsedMs<observedElapsedMs)null else (nowElapsedMs-observedElapsedMs)/1000L
    }

    @Volatile private var current:Observation?=null
    fun record(actualLogicalIds:List<String?>,elapsedMs:Long):Observation{
        val bounded=actualLogicalIds.take(MAX_ROUTES)
        val readable=bounded.filterNotNull().filter(::validId)
        return Observation(readable.toSet(),elapsedMs>=0&&bounded.size==actualLogicalIds.size&&readable.size==bounded.size,
            elapsedMs).also{current=it}
    }
    fun latest():Observation?=current

    companion object {
        private const val MAX_ROUTES=64
        private fun validId(s:String)=s.isNotBlank()&&s.length<=128&&s.none{it.isISOControl()}
    }
}
internal val cameraXProviderInventory=CameraProviderInventory()

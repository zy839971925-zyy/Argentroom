// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

/** One immutable observation, not an Image or CaptureResult, belonging to a
 * particular CameraX binding. The transition count preserves positive
 * physical continuity even when the UI skips intermediate observations. */
internal data class FinderOpticsWitness(
    val generation:Long,
    val observation:CameraOpticsObservation,
    val physicalTransitions:Long,
)

/** The UI only needs the newest optic labels; the actual shutter and optical
 * route decisions must not wait for the UI queue. Retain that independent
 * witness under one lock and bound the UI queue to a single callback.
 * This bridge does not consume or coalesce physical RAW/still frame facts.
 */
internal class FinderOpticsHandoff(
    private val generation:Long,
    private val requestedPhysicalId:String?,
    private val schedule:(() -> Unit)->Boolean,
    private val publish:(FinderOpticsWitness)->Unit,
):AutoCloseable {
    private var closed=false
    private var queued=false
    private var current:FinderOpticsWitness?=null
    private var delivered:FinderOpticsWitness?=null
    private var lastPhysical:Pair<String,String>?=null
    private var physicalTransitions=0L

    @Synchronized
    fun latest():FinderOpticsWitness?=current

    fun offer(observation:CameraOpticsObservation):Boolean {
        val post=synchronized(this){
            if(closed)return false
            val logical=observation.logicalCameraId
            val physical=observation.physicalId
            // For Auto the active-physical result is positive identity.
            // For explicit pinning the logical active module can differ
            // from the requested output; only its own physical result proves it.
            if(logical!=null&&physical!=null&&(requestedPhysicalId==null||
                    (physical==requestedPhysicalId&&observation.physicalOutputResultId==physical))){
                val next=logical to physical
                if(lastPhysical!=null&&lastPhysical!=next)physicalTransitions++
                lastPhysical=next
            }
            val previous=current
            if(previous==null||previous.observation!=observation||previous.physicalTransitions!=physicalTransitions)
                current=FinderOpticsWitness(generation,observation,physicalTransitions)
            if(queued||current==delivered)false else {queued=true;true}
        }
        if(post&&!schedule(::deliver)){
            // Losing an optional UI post does not erase actual evidence.
            // A later frame, including an identical result, can retry UI delivery.
            synchronized(this){queued=false}
            return false
        }
        return true
    }

    @Synchronized
    private fun deliver(){
        queued=false
        val witness=current
        // Serialize with binding close. Once close returns, no old owner can
        // assign its optic state, even if this callback was already queued.
        if(!closed&&witness!=null&&witness!=delivered){
            delivered=witness
            publish(witness)
        }
    }

    @Synchronized
    override fun close(){
        closed=true
        queued=false
        current=null
        delivered=null
        lastPhysical=null
    }
}

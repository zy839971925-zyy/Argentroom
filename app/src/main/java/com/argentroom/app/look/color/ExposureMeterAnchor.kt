// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.look

import org.json.JSONObject

/** A source-local measurement already made in scene-linear pixels.
 * Its EV is intentionally frozen after the user chooses the region (or
 * explicitly locks an adaptive meter), so resizing/rotating/cropping,
 * exports and reopened recipes never change that prior exposure decision.
 * Coordinates are descriptive, not instructions to re-meter a proxy. */
data class ExposureMeterAnchor(
    val method:String,val ev:Float,val x:Float?=null,val y:Float?=null,
    val rotation:Int?=null,
){
    init{
        require(method in setOf("adaptive_matrix","spot_point"))
        require(ev.isFinite()&&ev in -6f..6f)
        require((x==null&&y==null)||(x!=null&&y!=null&&x.isFinite()&&y.isFinite()&&x in 0f..1f&&y in 0f..1f))
        require(method!="spot_point"||x!=null&&y!=null)
        require(rotation==null||rotation in setOf(0,90,180,270))
    }
    fun json()=JSONObject().put("method",method).put("ev",ev.toDouble())
        .put("x",x?.toDouble()?:JSONObject.NULL).put("y",y?.toDouble()?:JSONObject.NULL)
        .put("rotation",rotation?:JSONObject.NULL)
    companion object{
        fun read(j:JSONObject)=runCatching{
            ExposureMeterAnchor(j.getString("method"),j.getDouble("ev").toFloat(),
                if(j.isNull("x"))null else j.getDouble("x").toFloat(),
                if(j.isNull("y"))null else j.getDouble("y").toFloat(),
                if(j.isNull("rotation"))null else j.getInt("rotation"))
        }.getOrNull()
    }
}

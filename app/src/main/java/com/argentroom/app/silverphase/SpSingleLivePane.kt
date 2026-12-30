// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.silverphase

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

internal data class SpPaneFrame(val alpha:Float,val translation:Float)

internal fun spPaneDirection(previous:Int,next:Int,rtl:Boolean):Int {
    if(previous<0||next<0||previous==next)return 0
    return (if(next>previous)1 else -1)*(if(rtl)-1 else 1)
}

/** Soft directional arrival, never an initial blank or a rubber-band overshoot.
 * Geometry and alpha are a single phase; Reduce Motion is a real snap. */
internal fun spPaneFrame(progress:Float,direction:Int,distance:Float,reduce:Boolean):SpPaneFrame {
    if(reduce||direction==0)return SpPaneFrame(1f,0f)
    val p=progress.coerceIn(0f,1f)
    return SpPaneFrame(.76f+.24f*p,direction*distance*(1f-p))
}

private class SpPaneCommit<T>(var target:T,var index:Int)
private class SpPaneArrival(initial:Float,val direction:Int){
    val progress=Animatable(initial)
}

/**
 * Only the current destination is composed, immediately actionable and
 * accessible. No old controls, permissions launchers, scroll jobs or live
 * recipe readers are retained just to make an exit fade. The spring's one
 * progress value is read in the draw layer, never through composition or
 * layout. Direction comes from the visible rail order, not enum ordinal.
 */
@Composable
internal fun <T> SpSingleLivePane(
    target:T,index:Int,reduceMotion:Boolean,
    modifier:Modifier=Modifier,
    distance:Dp=14.dp,
    additionalOpacity:()->Float={1f},
    contentModifier:Modifier=Modifier.fillMaxSize(),
    content:@Composable BoxScope.(T)->Unit,
){
    val rtl=LocalLayoutDirection.current==LayoutDirection.Rtl
    val still=reduceMotion||LocalInspectionMode.current
    val previous=remember{SpPaneCommit(target,index)}
    val arrival=remember(target,index,still,rtl){
        val direction=if(still||previous.target==target)0 else spPaneDirection(previous.index,index,rtl)
        SpPaneArrival(if(direction==0)1f else 0f,direction)
    }
    // The previously committed destination is a non-snapshot record. A
    // switch coalesced before a frame cannot invent an intermediate pane;
    // a resize or accessibility toggle never replays the entrance.
    SideEffect{previous.target=target;previous.index=index}
    LaunchedEffect(arrival){
        if(arrival.direction!=0)arrival.progress.animateTo(1f,SpMotion.smooth028(.005f))
    }
    Box(modifier.clipToBounds()){
        key(target){
            Box(contentModifier.graphicsLayer{
                val frame=spPaneFrame(arrival.progress.value,arrival.direction,distance.toPx(),still)
                alpha=frame.alpha*additionalOpacity().coerceIn(0f,1f)
                translationX=frame.translation
            }){content(target)}
        }
    }
}

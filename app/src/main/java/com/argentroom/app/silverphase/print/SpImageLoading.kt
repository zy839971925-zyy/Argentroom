/* Silverphase Android port — request-scoped async image state. GPLv3. */
package com.argentroom.app.silverphase

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.ensureActive

/** Read the cache now and publish only the exact async request. */
@Composable
internal fun <K : Any, V : Any> rememberSpLoadedValue(
    request: K?,
    cached: (K) -> V?,
    load: suspend (K) -> V?,
): V? = rememberSpLoadedValue(request,cached,load){_,_->false}

/** A separately proven source identity may retain its already displayed
 * raster while a new size is decoded. That display fallback must never
 * satisfy the new exact load or outlive a different source/revision. */
@Composable
internal fun <K : Any,V : Any> rememberSpLoadedValue(
    request:K?,cached:(K)->V?,load:suspend(K)->V?,
    retainWhileLoading:(previous:K,next:K)->Boolean,
):V?{
    var loaded by remember{mutableStateOf<SpLoadedFor<K,V>?>(null)}
    val exact=loaded.valueFor(request)?:request?.let(cached)
    val shown=exact?:loaded?.takeIf{request!=null&&retainWhileLoading(it.key,request)}?.value
    LaunchedEffect(request){
        if(request==null){
            loaded=null
            return@LaunchedEffect
        }
        if(loaded?.let{it.key!=request&&!retainWhileLoading(it.key,request)}==true)loaded=null
        val value=exact?:load(request)
        ensureActive()
        if(value!=null)loaded=SpLoadedFor(request,value)
    }
    return shown
}

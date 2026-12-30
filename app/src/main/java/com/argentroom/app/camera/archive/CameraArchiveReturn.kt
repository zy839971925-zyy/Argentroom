// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import com.argentroom.app.library.BrowseFrame

/** Volatile browsing presentation only. Never written into source receipts,
 * recipes, preferences, saved UI bundle, or diagnostic logs. */
internal data class CameraArchiveBrowsePosition(
    val format:String,
    val query:String,
    val firstVisibleKey:String?,
    val scrollOffset:Int,
    val openedUri:String,
    val showDetails:Boolean=false,
){
    /** The selected image still exists in the filtered roll if an earlier
     * anchor disappeared. A newly inserted photo never shifts a stable key. */
    fun restoredItem(keys:List<String>):Pair<Int,Int>{
        val first=firstVisibleKey?.let(keys::indexOf)?:-1
        if(first>=0)return first to scrollOffset.coerceAtLeast(0)
        val selected=keys.indexOf(openedUri)
        return selected.coerceAtLeast(0) to 0
    }
}

/** One explicit archive->editor->library route, not a global library
 * preference. The existing immutable browse-list instance is a route
 * generation marker, not an image/file content identity. A new navigation
 * may create the same list values but must not inherit this presentation. */
internal class CameraArchiveReturnMemory{
    private data class Entry(val frames:List<BrowseFrame>,val position:CameraArchiveBrowsePosition)
    private var entry:Entry?=null
    fun record(opened:String,frames:List<BrowseFrame>,position:CameraArchiveBrowsePosition){
        entry=if(position.openedUri==opened&&frames.any{it.uri==opened})
            Entry(frames,position) else null
    }
    fun take(current:String?,frames:List<BrowseFrame>):CameraArchiveBrowsePosition?{
        val saved=entry;entry=null
        if(saved==null||saved.frames!==frames||current==null||frames.none{it.uri==current})return null
        // Swiping within the frozen roll deliberately changed the active
        // photo. Keep the same filter, but return to that newly chosen row.
        return if(current==saved.position.openedUri)saved.position else
            saved.position.copy(firstVisibleKey=current,scrollOffset=0,openedUri=current)
    }
    fun clear(){entry=null}
}

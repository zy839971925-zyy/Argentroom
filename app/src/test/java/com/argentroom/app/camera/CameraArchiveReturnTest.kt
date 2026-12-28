// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import com.argentroom.app.library.BrowseFrame
import org.junit.Assert.*
import org.junit.Test

class CameraArchiveReturnTest{
    private val a="content://private/a.dng"
    private val b="content://private/b.dng"
    private val frames=listOf(BrowseFrame(a,true),BrowseFrame(b,true))
    private val position=CameraArchiveBrowsePosition("RAW","2026",a,27,a,showDetails=true)

    @Test fun exactExplicitRollReturnIsSingleUseAndSameVisibleKeyWins(){
        val memory=CameraArchiveReturnMemory()
        memory.record(a,frames,position)
        assertEquals(position,memory.take(a,frames))
        assertNull(memory.take(a,frames))
        val keys=listOf("archive.header","archive.size","archive.format","archive.search","new",a,b)
        assertEquals(5 to 27,position.restoredItem(keys))
        assertEquals(1 to 0,position.copy(firstVisibleKey="gone").restoredItem(listOf("archive.header",a,b)))
        assertEquals(0 to 0,position.restoredItem(listOf("archive.header","archive.empty")))
    }

    @Test fun editorialSwipeWithinSameRollKeepsFilterButReturnsToTheActualNewOriginal(){
        val memory=CameraArchiveReturnMemory()
        memory.record(a,frames,position)
        val next=checkNotNull(memory.take(b,frames))
        assertEquals(position.copy(firstVisibleKey=b,scrollOffset=0,openedUri=b),next)
        assertEquals(4 to 0,next.restoredItem(listOf("header","size","filter",a,b)))
    }

    @Test fun ordinaryImportsExternalNavigationAndDifferentRollCannotReplayPrivateQuery(){
        val memory=CameraArchiveReturnMemory()
        memory.record(a,frames,position)
        assertNull(memory.take("content://ordinary/photo",frames))
        assertNull(memory.take(a,frames))
        memory.record(a,frames,position)
        val newFrameList=frames.toList()
        assertNotSame(frames,newFrameList)
        assertEquals(frames,newFrameList)
        assertNull(memory.take(a,newFrameList))
        memory.record(a,frames,position)
        memory.clear()
        assertNull(memory.take(a,frames))
        memory.record(a,frames,position.copy(openedUri=b))
        assertNull(memory.take(a,frames))
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.argentroom.app.library.*
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.ui.SpektraTheme
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="en-rUS-w390dp-h844dp-port-mdpi")
class LibraryQueryProjectionUiTest{
    @get:Rule(order=0)val host=ComposeHostActivityRule()
    @get:Rule(order=1)val compose=createComposeRule()

    private class Queue:CoroutineDispatcher(){
        private val work=ConcurrentLinkedQueue<Runnable>()
        override fun dispatch(context:CoroutineContext,block:Runnable){work.add(block)}
        fun drain(){while(true)(work.poll()?:return).run()}
        fun pending()=work.isNotEmpty()
    }
    private fun listing(prefix:String)=List(3000){i->
        val name=when(i){0->"alpha.jpg";1->"beta.jpg";else->"other-$i.jpg"}
        LibraryEntry("content://test/$prefix/$i",name,"image/jpeg",i.toLong(),44L)
    }

    @Test fun realGalleryHidesOldRowsDuringQueryAndAccessChangesAndOpensOnlyCurrentProjection(){
        val queue=Queue()
        var current=listing("A")
        var access=GalleryAccess.FULL
        val model=GalleryViewModel({GalleryListing(current,emptyMap())},{access},Dispatchers.Unconfined)
        var query by mutableStateOf(LibraryQuery(text="alpha",view=LibraryView.SQUARE))
        val opened=mutableListOf<Pair<String,List<String>>>()
        compose.setContent{
            val state by model.state.collectAsStateWithLifecycle()
            val projected=rememberLibraryQueryProjection(state.entries,query,queue)
            SpektraTheme(dark=true,dynamicColor=false){
                CompositionLocalProvider(LocalSpReduceMotion provides true){
                    GalleryTab(model,query,{query=it},null,onPickPhoto={},onPickFile={},
                        onAccessUnavailable={},onSlideshow={},onOpenArchive={},
                        onOpen={uri,frames->opened+=uri.toString() to frames.map{it.documentUri}},
                        projection=projected)
                }
            }
        }
        compose.waitUntil(10000){model.state.value.entries.size==3000 && queue.pending()}
        compose.onNodeWithContentDescription("alpha.jpg").assertDoesNotExist()
        compose.onNodeWithTag("ar_library_browse_archive").assertIsDisplayed()
        compose.runOnIdle{queue.drain()}
        compose.waitUntil(10000){compose.onAllNodesWithContentDescription("alpha.jpg").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithContentDescription("alpha.jpg").assertIsDisplayed().performClick()
        compose.runOnIdle{assertEquals(listOf("content://test/A/0" to listOf("content://test/A/0")),opened)}
        compose.runOnIdle{query=query.copy(text="beta")}
        compose.waitForIdle()
        assertTrue("Filter changed to ${query.text} and must dispatch a new projection",queue.pending())
        compose.onNodeWithContentDescription("alpha.jpg").assertDoesNotExist()
        compose.onNodeWithContentDescription("beta.jpg").assertDoesNotExist()
        compose.onNodeWithTag("ar_library_browse_archive").assertIsDisplayed()
        compose.runOnIdle{access=GalleryAccess.NONE;model.refresh()}
        compose.waitUntil(10000){model.state.value.access==GalleryAccess.NONE}
        compose.runOnIdle{queue.drain()}
        compose.onNodeWithContentDescription("alpha.jpg").assertDoesNotExist()
        compose.onNodeWithContentDescription("beta.jpg").assertDoesNotExist()
        compose.runOnIdle{
            access=GalleryAccess.FULL;current=listing("B");model.refresh()
            query=query.copy(text="other-2999")
        }
        compose.waitUntil(10000){model.state.value.entries.size==3000 && queue.pending()}
        compose.runOnIdle{query=query.copy(text="beta")}
        compose.waitForIdle()
        compose.runOnIdle{queue.drain()}
        compose.waitUntil(10000){compose.onAllNodesWithContentDescription("beta.jpg").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithContentDescription("other-2999.jpg").assertDoesNotExist()
        compose.onNodeWithContentDescription("beta.jpg").assertIsDisplayed().performClick()
        compose.runOnIdle{
            assertEquals("content://test/B/1" to listOf("content://test/B/1"),opened.last())
            assertEquals(2,opened.size)
        }
    }

    @Test fun pendingLargeQueryHidesActualBatchActionsAndExportUsesOnlyMatchingSelection(){
        val queue=Queue()
        val rows=listing("actions")
        val gallery=GalleryViewModel({GalleryListing(rows,emptyMap())},{GalleryAccess.FULL},Dispatchers.Unconfined)
        val folder=LibraryViewModel(object:LibraryFolderStore{
            override var treeUri:String?=null
            override fun takeGrant(treeUri:String)=true
            override fun releaseUnusedGrants()=Unit
        },{LibraryListing(null,emptyList())},Dispatchers.Unconfined)
        folder.setQuery(LibraryQuery(text="alpha",view=LibraryView.SQUARE))
        val albums=AlbumsViewModel(object:AlbumStore{
            override fun load()=emptyList<Album>()
            override fun save(albums:List<Album>)=Unit
        },Dispatchers.Unconfined)
        val exported=mutableListOf<List<String>>()
        compose.setContent{
            val scope=rememberCoroutineScope()
            val snackbar=remember{SnackbarHostState()}
            SpektraTheme(dark=true,dynamicColor=false){
                CompositionLocalProvider(LocalSpReduceMotion provides true){
                    LibraryFolderAndAlbums(
                        vm=folder,albumsVm=albums,galleryVm=gallery,albums=emptyList(),currentUri=null,
                        tab=LibraryTab.GALLERY,onTab={},onOpenAlbum={},snackbar=snackbar,scope=scope,
                        onBack={},onOpen={_,_->error("selection should not open editor")},
                        importInto={_,_->},onSlideshow={},
                        onExport={frames,started->exported+=frames.map{it.documentUri};started()},
                        queryWorker=queue,
                    )
                }
            }
        }
        compose.waitUntil(10000){gallery.state.value.entries.size==3000 && queue.pending()}
        compose.runOnIdle{queue.drain()}
        compose.waitUntil(10000){compose.onAllNodesWithContentDescription("alpha.jpg").fetchSemanticsNodes().isNotEmpty()}
        compose.onNodeWithContentDescription("alpha.jpg").performTouchInput{longClick()}
        val export=compose.onNodeWithText(
            org.robolectric.RuntimeEnvironment.getApplication().getString(R.string.tool_export_action))
        compose.waitUntil(10000){gallery.selection.value==setOf(rows[0].documentUri)}
        export.assertIsDisplayed()
        compose.runOnIdle{
            assertEquals(setOf(rows[0].documentUri),gallery.selection.value)
            folder.setQuery(folder.query.value.copy(text="beta"))
        }
        compose.waitForIdle()
        assertTrue("Current query must have queued a new projection",queue.pending())
        export.assertDoesNotExist()
        compose.onNodeWithContentDescription("alpha.jpg").assertDoesNotExist()
        compose.onNodeWithContentDescription("beta.jpg").assertDoesNotExist()
        // The real destination may reattach GalleryTab when the selection
        // chrome changes, causing its legitimate resume refresh to enqueue
        // another projection. Drive only this injected dispatcher through the
        // resulting UI turns, then demand real current rows and pruned selection.
        repeat(6){
            compose.waitForIdle()
            if(queue.pending())compose.runOnIdle{queue.drain()}
        }
        compose.waitForIdle()
        println("after exact query: pending=${queue.pending()}, selected=${gallery.selection.value}, beta=${compose.onAllNodesWithContentDescription("beta.jpg").fetchSemanticsNodes().size}")
        compose.waitUntil(10000){compose.onAllNodesWithContentDescription("beta.jpg").fetchSemanticsNodes().isNotEmpty() &&
            gallery.selection.value.isEmpty()}
        export.assertDoesNotExist()
        compose.onNodeWithContentDescription("beta.jpg").performTouchInput{longClick()}
        compose.waitUntil(10000){gallery.selection.value==setOf(rows[1].documentUri)}
        export.assertIsDisplayed().performClick()
        compose.runOnIdle{assertEquals(listOf(listOf(rows[1].documentUri)),exported)}
    }

    @Test fun sourceMetadataRefreshKeepsScrolledLargeGalleryViewportWhileOldRowsAreUnavailable(){
        val queue=Queue()
        var current=listing("viewport")
        var access=GalleryAccess.FULL
        val model=GalleryViewModel({GalleryListing(current,emptyMap())},{access},Dispatchers.Unconfined)
        var query by mutableStateOf(LibraryQuery(view=LibraryView.SQUARE))
        compose.setContent{
            val state by model.state.collectAsStateWithLifecycle()
            val projection=rememberLibraryQueryProjection(state.entries,query,queue)
            SpektraTheme(dark=true,dynamicColor=false){
                CompositionLocalProvider(LocalSpReduceMotion provides true){
                    GalleryTab(model,query,{},null,onPickPhoto={},onPickFile={},
                        onAccessUnavailable={},onSlideshow={},onOpenArchive={},
                        onOpen={_,_->},projection=projection)
                }
            }
        }
        val scroll=compose.onNode(hasScrollToIndexAction())
        compose.waitUntil(10000){model.state.value.entries.size==3000 && queue.pending()}
        compose.runOnIdle{queue.drain()}
        compose.waitUntil(10000){compose.onAllNodes(hasScrollToIndexAction()).fetchSemanticsNodes().isNotEmpty()}
        scroll.performScrollToIndex(80)
        fun offset()=scroll.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange].value()
        val before=offset()
        assertTrue("Scrolled to a late actual lazy row",before>=75f)
        // Only a metadata/revision change; order and criteria remain exact.
        compose.runOnIdle{
            current=current.mapIndexed{i,e->if(i==1500)e.copy(sourceRevision=LibraryRevision(987654L))else e}
            model.refresh()
        }
        compose.waitForIdle()
        assertTrue(queue.pending())
        compose.onNode(hasScrollToIndexAction()).assertDoesNotExist()
        repeat(6){compose.waitForIdle(); if(queue.pending())compose.runOnIdle{queue.drain()}}
        compose.waitUntil(10000){compose.onAllNodes(hasScrollToIndexAction()).fetchSemanticsNodes().isNotEmpty()}
        val after=offset()
        println("actual large gallery viewport before=$before after=$after")
        assertEquals("Same unchanged order must not return the reader to the first photo",before,after,.01f)
        // A genuinely new query has its own viewport, not the old index.
        compose.runOnIdle{query=query.copy(text="other-2999")}
        compose.waitForIdle();assertTrue(queue.pending())
        scroll.assertDoesNotExist()
        compose.runOnIdle{queue.drain()}
        compose.waitUntil(10000){compose.onAllNodesWithContentDescription("other-2999.jpg").fetchSemanticsNodes().isNotEmpty()}
        assertEquals(0f,offset(),.01f)
        compose.runOnIdle{query=query.copy(text="")}
        compose.waitForIdle();assertTrue(queue.pending())
        compose.runOnIdle{queue.drain()}
        compose.waitUntil(10000){compose.onAllNodes(hasScrollToIndexAction()).fetchSemanticsNodes().isNotEmpty()}
        assertEquals(0f,offset(),.01f)
        scroll.performScrollToIndex(80)
        // A revoked permission never carries its old viewport into a new grant.
        compose.runOnIdle{access=GalleryAccess.NONE;model.refresh()}
        compose.waitUntil(10000){model.state.value.access==GalleryAccess.NONE}
        scroll.assertDoesNotExist()
        compose.runOnIdle{access=GalleryAccess.FULL;model.refresh()}
        compose.waitUntil(10000){model.state.value.entries.size==3000 && queue.pending()}
        compose.runOnIdle{queue.drain()}
        compose.waitUntil(10000){compose.onAllNodes(hasScrollToIndexAction()).fetchSemanticsNodes().isNotEmpty()}
        assertEquals(0f,offset(),.01f)
    }
}

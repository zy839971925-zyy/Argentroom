// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import com.argentroom.app.editor.SourceRotation
import com.argentroom.app.export.*
import com.argentroom.app.look.*
import com.argentroom.app.source.SourceKind
import java.io.File
import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CameraArchiveDevelopTest {
    private val app get() = RuntimeEnvironment.getApplication()
    @Before fun prepare() = bindCameraTestProviders(app)
    private fun entries() = batchProjectOriginals(app)
    private fun file(entry: CameraOriginalEntry) = File(SpCameraStorage.directory(app), entry.name)
    private fun expect(outcome: ArchiveDevelopOutcome, block: () -> Any?) {
        assertEquals(outcome, (runCatching(block).exceptionOrNull() as? ArchiveDevelopException)?.outcome)
    }
    @Test fun frozenSelectionNeverGuessesHiddenOriginalAndKeepsRawJpegSeparate() {
        val entries = entries()
        val picked = setOf(entries[2].uri.toString(), entries[0].uri.toString())
        assertEquals(listOf(entries[0], entries[2]),archiveDevelopSelection(entries,picked))
        assertNull(archiveDevelopSelection(entries.take(2),picked))
        assertNull(archiveDevelopSelection(entries,emptySet()))
        val sources = archiveDevelopSources(entries)
        for(i in entries.indices) {
            assertEquals(entries[i].uri,sources[i].uri)
            assertEquals(entries[i].uri,sources[i].metadataUri)
            assertEquals(if(entries[i].raw)SourceKind.RAW else SourceKind.PHOTO,sources[i].kind)
            assertEquals(entries[i],sources[i].archiveOriginal)
        }
    }
    @Test fun originalSnapshotRejectsDeletedChangedAndCancelledFiles() {
        val entries = entries()
        val raw = entries.first()
        val source = file(raw)
        val bytes = source.readBytes()
        assertEquals(cameraPayloadSha256(bytes.inputStream(),bytes.size.toLong()){true} to bytes.size.toLong(),
            archiveDevelopDigest(app,raw){true})
        assertTrue(runCatching{archiveDevelopDigest(app,raw){false}}.exceptionOrNull() is CancellationException)
        assertArrayEquals(bytes,source.readBytes())
        source.appendBytes(byteArrayOf(1,2,3))
        expect(ArchiveDevelopOutcome.CHANGED_ORIGINAL){archiveDevelopDigest(app,raw){true}}
        assertTrue(source.delete())
        expect(ArchiveDevelopOutcome.MISSING_ORIGINAL){archiveDevelopDigest(app,raw){true}}
        assertTrue(SpCameraStorage.isRetainedReference(app,raw.uri))
    }
    @Test fun eachRecipeKeepsItsOwnNegativePaperCropAndExposureWithoutGlobalFallback() {
        val entries = entries()
        val a = entries[0]; val b = entries[2]
        val first = ParamsState().apply {
            filmProfile="fujifilm_velvia_100"; printProfile="kodak_2383"; exposureCompensationEv=.7f
            crop=true;cropCenter=.42f to .61f;cropSize=.7f to .74f
            cameraOutputFrame=FrameSpec(FilmBorder.STRIP_135)
        }
        val second = ParamsState().apply {
            filmProfile="kodak_portra_400"; printProfile="kodak_portra_endura";exposureCompensationEv=-.3f
            cameraOutputFrame=FrameSpec(FilmBorder.PRINT_WHITE)
        }
        val profiles=listOf(first.filmProfile,first.printProfile,second.filmProfile,second.printProfile)
        val options=ExportOptions(ExportFormat.JPEG,95,ExportSize.SMALL,2048,"",
            border=FilmBorder.ROLL_120,useGlobalFrame=true)
        val encoded=listOf(Presets.toJsonString(first),Presets.toJsonString(second))
        for((i,entry) in listOf(a,b).withIndex()){
            val key=checkNotNull(Recipes.keyFor(entry.uri))
            assertTrue(Recipes.saveJson(app,key,encoded[i],entry.name,if(i==0)90 else 180))
            val doc=checkNotNull(Recipes.peek(app,key))
            val snapshot=archiveDevelopEdit(doc,profiles)
            assertEquals(encoded[i],Presets.toJsonString(snapshot.state))
            assertEquals(if(i==0)SourceRotation.CW90 else SourceRotation.fromDegrees(180),snapshot.rotation)
            assertEquals(if(i==0)FilmBorder.STRIP_135 else FilmBorder.PRINT_WHITE,
                archiveDevelopFrame(options,snapshot.state).style)
            assertEquals(encoded[i],Recipes.peek(app,key)!!.params.toString(2))
            expect(ArchiveDevelopOutcome.MISSING_MATERIAL){archiveDevelopEdit(doc,emptyList())}
        }
        val cleared=checkNotNull(Recipes.keyFor(entries[1].uri))
        Recipes.delete(app,cleared)
        expect(ArchiveDevelopOutcome.NO_RECIPE){archiveDevelopEdit(Recipes.peek(app,cleared),profiles)}
        assertEquals(setOf(ExportFormat.JPEG,ExportFormat.PNG),ExportFormat.entries.filter(::archiveDevelopSupports).toSet())
    }
    @Test fun backgroundArchiveResultSurvivesNormalExportAndAcknowledgement() {
        val archived = BatchExportProgress(771L,1,1,0,null,true,archiveRows=
            listOf(ArchiveDevelopRow("one.dng",ArchiveDevelopOutcome.PUBLISHED)))
        val ordinary = BatchExportProgress(772L,1,1,0,null,true)
        BatchExportTracker.publish(archived)
        // Same shared-progress acknowledgement the editor snackbar performs.
        assertTrue(BatchExportTracker.acknowledge(archived))
        assertEquals(archived,BatchExportTracker.archiveState.value)
        BatchExportTracker.publish(ordinary)
        assertEquals(ordinary,BatchExportTracker.state.value)
        assertEquals(archived,BatchExportTracker.archiveState.value)
        assertTrue(BatchExportTracker.acknowledge(ordinary))
        assertNull(BatchExportTracker.state.value)
        assertEquals(archived,BatchExportTracker.archiveState.value)
        assertTrue(BatchExportTracker.acknowledgeArchive(archived))
        assertNull(BatchExportTracker.archiveState.value)
    }
    @Test fun stoppingCannotUnpublishCommittedRowsOrRewriteFailures() {
        val rows=listOf(ArchiveDevelopRow("a",ArchiveDevelopOutcome.PUBLISHED),
            ArchiveDevelopRow("b",ArchiveDevelopOutcome.NO_RECIPE),ArchiveDevelopRow("c"))
        assertEquals(listOf(ArchiveDevelopOutcome.PUBLISHED,ArchiveDevelopOutcome.NO_RECIPE,ArchiveDevelopOutcome.NOT_RUN),
            settleArchiveDevelopRows(rows,ArchiveDevelopOutcome.NOT_RUN)!!.map{it.outcome})
        assertEquals(ArchiveDevelopOutcome.WAITING,rows.last().outcome)
        assertNull(settleArchiveDevelopRows(null,ArchiveDevelopOutcome.FAILED))
    }
}

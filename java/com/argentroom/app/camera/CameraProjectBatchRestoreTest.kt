// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.content.Context
import android.net.Uri
import com.argentroom.app.look.Presets
import com.argentroom.app.look.Recipes
import com.argentroom.app.look.ParamsState
import java.io.File
import java.security.MessageDigest
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private fun source(app:Context,uri:Uri)=File(SpCameraStorage.directory(app),checkNotNull(uri.lastPathSegment))
private fun digest(f:File)=MessageDigest.getInstance("SHA-256").digest(f.readBytes())
private fun key(uri:Uri)=checkNotNull(Recipes.keyFor(uri))

internal fun makeRestoreDocuments(app:Context,provider:BatchProjectDocuments,
    originals:List<CameraOriginalEntry>):List<Uri>{
    val backup=CameraProjectBatchBackup.run(app,originals.map{it.uri},provider.tree)
    check(backup.verifiedCount==originals.size)
    return backup.items.map{checkNotNull(it.destination)}
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CameraProjectBatchRestoreTest{
    private val app get()=RuntimeEnvironment.getApplication()
    private lateinit var provider:BatchProjectDocuments
    @Before fun install(){
        bindCameraTestProviders(app)
        provider=BatchProjectDocuments(app).also{it.install()}
    }
    private fun originals()=batchProjectOriginals(app,real=true)
    private fun restoreAll(originals:List<CameraOriginalEntry>)=makeRestoreDocuments(app,provider,originals)
    @Test fun actualThreeProjectsRestoreAndVerifiedRepeatDoesNotWriteEvenWithZeroAvailableSpace(){
        val originals=originals()
        val paths=restoreAll(originals)
        val originalHashes=originals.map{digest(source(app,it.uri))}
        val packageHashes=paths.map{digest(checkNotNull(provider.node(it)?.file))}
        val progress=mutableListOf<CameraBatchRestoreProgress>()
        val first=CameraProjectBatchRestore.run(app,paths,progress=progress::add)
        assertEquals(CameraBatchRestoreStop.NONE,first.stop)
        assertEquals(3,first.restoredCount)
        assertEquals(listOf(CameraBatchRestoreState.RESTORED_EDITED,CameraBatchRestoreState.RESTORED_RESET,
            CameraBatchRestoreState.RESTORED_ORIGINAL_ONLY),first.items.map{it.state})
        val restored=first.items.map{checkNotNull(it.original)}
        assertEquals(3,restored.distinct().size)
        restored.forEachIndexed{index,uri->
            assertNotEquals(originals[index].uri,uri)
            assertArrayEquals(originalHashes[index],digest(source(app,uri)))
        }
        val state=ParamsState()
        assertTrue(Recipes.load(app,key(restored[0]),state))
        assertEquals(.6f,state.exposureCompensationEv,.0001f)
        assertEquals(13f,state.creativeWbTemp,.0001f)
        assertEquals(90,Recipes.peek(app,key(restored[0]))?.manualRotationDeg)
        assertTrue(Recipes.wasCleared(app,key(restored[1])))
        assertFalse(Recipes.exists(app,key(restored[2])))
        state.exposureCompensationEv=1.4f
        assertTrue(Recipes.saveJson(app,key(restored[0]),Presets.toJsonString(state),"current edit",180))
        val edited=Recipes.peek(app,key(restored[0]))!!.params.toString()
        val before=CameraOriginalArchive.list(app).originals.map{it.uri}.toSet()
        var spaceChecks=0
        val repeat=CameraProjectBatchRestore.run(app,paths,freeSpace={spaceChecks++;0L})
        assertEquals(0,spaceChecks) // verified existing originals require no new temporary file
        assertEquals(3,repeat.existingCount);assertEquals(0,repeat.restoredCount)
        assertEquals(restored,repeat.items.map{it.original});assertEquals(before,CameraOriginalArchive.list(app).originals.map{it.uri}.toSet())
        assertEquals(edited,Recipes.peek(app,key(restored[0]))!!.params.toString())
        assertEquals(180,Recipes.peek(app,key(restored[0]))?.manualRotationDeg)
        originals.forEachIndexed{index,o->assertArrayEquals(originalHashes[index],digest(source(app,o.uri)))}
        paths.forEachIndexed{index,p->assertArrayEquals(packageHashes[index],digest(checkNotNull(provider.node(p)?.file)))}
        for(i in 1..3){
            val stages=progress.filter{it.itemNumber==i}.mapNotNull{it.io}
            assertTrue(stages.any{it.stage==CameraProjectRestoreStage.READ_CONTAINER&&it.bytes==originals[i-1].bytes})
            assertTrue(stages.any{it.stage==CameraProjectRestoreStage.CHECK_PRIVATE_ORIGINAL&&it.bytes==originals[i-1].bytes})
            assertTrue(stages.any{it.stage==CameraProjectRestoreStage.PUBLISH})
        }
    }
    @Test fun sameRawDifferentRecipeAndExplicitSingleCopyAreIndependent(){
        val raw=originals().first()
        val a=restoreAll(listOf(raw)).single()
        val state=ParamsState()
        assertTrue(Recipes.load(app,key(raw.uri),state))
        state.exposureCompensationEv=1.25f
        assertTrue(Recipes.saveJson(app,key(raw.uri),Presets.toJsonString(state),raw.name,270))
        val b=restoreAll(listOf(raw)).single()
        assertFalse(digest(checkNotNull(provider.node(a)?.file)).contentEquals(digest(checkNotNull(provider.node(b)?.file))))
        val result=CameraProjectBatchRestore.run(app,listOf(a,b))
        val r=result.items.map{checkNotNull(it.original)}
        assertEquals(2,result.restoredCount);assertNotEquals(r[0],r[1])
        assertArrayEquals(digest(source(app,r[0])),digest(source(app,r[1])))
        val one=ParamsState();val two=ParamsState()
        assertTrue(Recipes.load(app,key(r[0]),one));assertTrue(Recipes.load(app,key(r[1]),two))
        assertEquals(.6f,one.exposureCompensationEv,.0001f);assertEquals(1.25f,two.exposureCompensationEv,.0001f)
        assertEquals(90,Recipes.peek(app,key(r[0]))?.manualRotationDeg)
        assertEquals(270,Recipes.peek(app,key(r[1]))?.manualRotationDeg)
        val repeat=CameraProjectBatchRestore.run(app,listOf(a,b))
        assertEquals(2,repeat.existingCount)
        assertEquals(r,repeat.items.map{it.original})
        // Existing single-file import explicitly supports creating another version.
        val another=CameraPortableProject.restore(app,a)
        assertFalse(another in r);assertArrayEquals(digest(source(app,r[0])),digest(source(app,another)))
    }
    private fun alternativeEncoding(data:ByteArray):ByteArray{
        val old=ByteBuffer.wrap(data,8,4).order(ByteOrder.BIG_ENDIAN).int
        val header=byteArrayOf(32,10)+data.copyOfRange(12,12+old)
        val body=data.copyOfRange(0,8)+ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(header.size).array()+
            header+data.copyOfRange(12+old,data.size-32)
        return body+MessageDigest.getInstance("SHA-256").digest(body)
    }
    @Test fun differentLegalContainerEncodingRemainsSeparateAndChangedSecondReadNeverPublishes(){
        val raw=originals().first()
        val a=restoreAll(listOf(raw)).single()
        val b=restoreAll(listOf(raw)).single()
        val c=restoreAll(listOf(raw)).single()
        val af=checkNotNull(provider.node(a)?.file);val bf=checkNotNull(provider.node(b)?.file)
        val cf=checkNotNull(provider.node(c)?.file)
        val canonical=af.readBytes()
        assertArrayEquals(canonical,bf.readBytes());assertArrayEquals(canonical,cf.readBytes())
        val different=alternativeEncoding(canonical);assertFalse(canonical.contentEquals(different))
        bf.writeBytes(different)
        val first=CameraProjectBatchRestore.run(app,listOf(a,b))
        assertEquals(2,first.restoredCount);assertEquals(0,first.existingCount)
        assertNotEquals(first.items[0].original,first.items[1].original)
        assertArrayEquals(digest(source(app,checkNotNull(first.items[0].original))),
            digest(source(app,checkNotNull(first.items[1].original))))
        val repeat=CameraProjectBatchRestore.run(app,listOf(a,b),freeSpace={error("no duplicate temporary files")})
        assertEquals(2,repeat.existingCount)
        assertEquals(first.items.map{it.original},repeat.items.map{it.original})
        // The modern receipt index is a 130-byte hint, full recipe validation
        // happens only for a matching incoming manifest.
        first.items.forEach { item->
            val name=checkNotNull(item.original?.lastPathSegment)
            val root=SpCameraStorage.directory(app)
            assertEquals(130L,File(root,"portable-identities/$name.sha").length())
            assertTrue(File(root,"portable-recipes/$name.json").length()>130L)
        }
        // Third legal, non-identical encoding triggers a full second read.
        // A mutable provider swaps the bytes for another complete, valid
        // project at that exact time: digest comparison must refuse it.
        cf.writeBytes(alternativeEncoding(different))
        val node=checkNotNull(provider.node(c));val before=provider.reads[node.id]?:0
        provider.onRead={entry,ordinal->if(entry.id==node.id&&ordinal==before+2)cf.writeBytes(canonical)}
        val archive=CameraOriginalArchive.list(app).originals.map{it.uri}.toSet()
        val changed=CameraProjectBatchRestore.run(app,listOf(c))
        assertEquals(1,changed.failedCount);assertEquals(0,changed.restoredCount);assertEquals(0,changed.existingCount)
        assertEquals(before+2,provider.reads[node.id])
        assertEquals(archive,CameraOriginalArchive.list(app).originals.map{it.uri}.toSet())
        assertTrue(File(SpCameraStorage.directory(app),"portable-import").listFiles().orEmpty().isEmpty())
    }
    @Test fun previousSourceChangedOrMissingDoesNotCountAsDuplicate(){
        val raw=originals().first()
        val p=restoreAll(listOf(raw)).single()
        val first=checkNotNull(CameraProjectBatchRestore.run(app,listOf(p)).items.single().original)
        val previous=source(app,first)
        java.io.RandomAccessFile(previous,"rw").use{it.seek(150L);val x=it.read();it.seek(150L);it.write(x xor 1)}
        val damaged=digest(previous)
        val recovered=CameraProjectBatchRestore.run(app,listOf(p))
        assertEquals(1,recovered.restoredCount);assertEquals(0,recovered.existingCount)
        val second=checkNotNull(recovered.items.single().original)
        assertNotEquals(first,second);assertArrayEquals(damaged,digest(previous))
        assertArrayEquals(digest(source(app,raw.uri)),digest(source(app,second)))
        assertTrue(source(app,second).delete())
        val third=CameraProjectBatchRestore.run(app,listOf(p))
        assertEquals(1,third.restoredCount);assertEquals(0,third.existingCount)
        assertNotEquals(second,third.items.single().original)
        assertArrayEquals(digest(source(app,raw.uri)),digest(source(app,checkNotNull(third.items.single().original))))
    }
    @Test fun interruptedPublicationReceiptAndLegacyCanonicalImportCanBothSkipWithoutAnotherCopy(){
        val raw=originals().first()
        val p=restoreAll(listOf(raw)).single()
        val before=CameraOriginalArchive.list(app).originals.map{it.uri}.toSet()
        assertTrue(runCatching{CameraPortableProject.restore(app,p,afterPublish={error("simulated process interruption after link")})}.isFailure)
        val published=(CameraOriginalArchive.list(app).originals.map{it.uri}.toSet()-before).single()
        assertArrayEquals(digest(source(app,raw.uri)),digest(source(app,published)))
        val repeated=CameraProjectBatchRestore.run(app,listOf(p),freeSpace={error("no new write expected")})
        assertEquals(1,repeated.existingCount);assertEquals(published,repeated.items.single().original)
        // Real old-style receipt remains readable; calculate the entire
        // canonical container from its actual immutable original.
        val id=File(SpCameraStorage.directory(app),"portable-identities/${published.lastPathSegment}.sha")
        assertTrue(id.delete())
        val legacy=CameraProjectBatchRestore.run(app,listOf(p),freeSpace={error("legacy duplicate must not allocate")})
        assertEquals(1,legacy.existingCount);assertEquals(published,legacy.items.single().original)
        assertTrue(CameraPortableProject.restoreMissing(app,published))
        val state=ParamsState();assertTrue(Recipes.load(app,key(published),state))
        assertEquals(.6f,state.exposureCompensationEv,.0001f)
    }
    @Test fun invalidFilesDoNotPublishAndStorageGateStopsOnlyUnfinished(){
        val originals=originals();val paths=restoreAll(originals)
        val corrupt=checkNotNull(provider.node(paths[1])?.file)
        java.io.RandomAccessFile(corrupt,"rw").use{it.seek(it.length()-1);val b=it.read();it.seek(it.length()-1);it.write(b xor 1)}
        val before=CameraOriginalArchive.list(app).originals.map{it.uri}.toSet()
        val attempt=CameraProjectBatchRestore.run(app,listOf(Uri.parse("file:///unselected.argentroom"),
            provider.uri(provider.prior.id),paths[1],paths[0]))
        assertEquals(3,attempt.failedCount);assertEquals(1,attempt.restoredCount)
        assertEquals(1,(CameraOriginalArchive.list(app).originals.map{it.uri}.toSet()-before).size)
        // First exact duplicate needs no new allocation; the new second
        // project stops when the private free-space reading is insufficient.
        val other=restoreAll(originals.drop(1))
        val low=CameraProjectBatchRestore.run(app,listOf(paths[0],other[0],other[1]),freeSpace={0L})
        assertEquals(CameraBatchRestoreStop.STORAGE_FAILED,low.stop)
        assertEquals(1,low.existingCount);assertEquals(1,low.failedCount);assertEquals(1,low.notStartedCount)
        assertEquals(CameraBatchRestoreState.STORAGE_FAILED,low.items[1].state)
        assertTrue(File(SpCameraStorage.directory(app),"portable-import").listFiles().orEmpty().isEmpty())
        assertEquals("Existing user document",provider.prior.file!!.readText())
    }
    @Test fun cancellationDuringActualRawTransferKeepsCompletedJpegAndNoStaging(){
        val originals=originals();val paths=restoreAll(originals)
        var current=true
        val before=CameraOriginalArchive.list(app).originals.map{it.uri}.toSet()
        val selection=listOf(paths[1],paths[0],paths[2])
        val result=CameraProjectBatchRestore.run(app,selection,{current},progress={p->
            if(p.itemNumber==2&&p.io?.stage==CameraProjectRestoreStage.READ_CONTAINER&&p.io.bytes>0)current=false
        })
        assertEquals(CameraBatchRestoreStop.CANCELLED,result.stop)
        assertEquals(1,result.restoredCount);assertEquals(1,result.cancelledCount);assertEquals(1,result.notStartedCount)
        val complete=checkNotNull(result.items[0].original)
        assertEquals(setOf(complete),CameraOriginalArchive.list(app).originals.map{it.uri}.toSet()-before)
        assertArrayEquals(digest(source(app,originals[1].uri)),digest(source(app,complete)))
        assertTrue(File(SpCameraStorage.directory(app),"portable-import").listFiles().orEmpty().isEmpty())
        val retry=CameraProjectBatchRestore.run(app,selection)
        assertEquals(1,retry.existingCount);assertEquals(2,retry.restoredCount)
        assertEquals(complete,retry.items[0].original)
    }
}

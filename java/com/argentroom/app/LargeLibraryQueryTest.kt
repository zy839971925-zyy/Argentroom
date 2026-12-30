// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import com.argentroom.app.library.*
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Test

class LargeLibraryQueryTest {
    private fun rows(n:Int=50_000):List<LibraryEntry> = List(n){i->
        val raw=i%7==0
        val id=i+1L
        val name=if(raw)"IMG_${(i*41771)%n}_camera.dng" else "IMG_${(i*41771)%n}_photo.jpg"
        val date=1_800_000_000_000L-(i/30)*1000
        LibraryEntry("content://media/external/images/media/$id",name,
            if(raw)"image/x-adobe-dng"else "image/jpeg",date,1_000_000L+(i*7717)%1_000_000,
            edited=i%13==0,sourceRevision=LibraryRevision(date,id,"epoch","external_primary"))
    }

    private fun digest(entries:List<LibraryEntry>):String{
        val sha=MessageDigest.getInstance("SHA-256")
        entries.forEach{sha.update((it.documentUri+"\n").toByteArray())}
        return sha.digest().joinToString(""){"%02x".format(Locale.ROOT,it)}
    }

    @Test fun fiftyThousandRowsRetainTheExactPreviousQueryOrders(){
        val entries=rows()
        // Frozen independent before-change actual Kotlin results.
        val fixtures=listOf(
            Triple(LibraryQuery(),50000,"5426f261a144fe09b838d284c83fda5fc1b30a179c5e1e2ed7ca03b3300369b5"),
            Triple(LibraryQuery(sort=LibrarySort.NAME),50000,"fb2e085c156a70c9cac64b1d0c070af780b8108edc42ded1cf905c71d71cd494"),
            Triple(LibraryQuery(sort=LibrarySort.SIZE),50000,"6f39813a77565c53b129e2649c0dd894c582e1fdae996a1fd6e16e778e0d7149"),
            Triple(LibraryQuery(text="IMG_1"),11111,"a7077e15cf1020b069d30e6a9e99eb7d1fe0effa84bf3d420edf02a780d5efb9"),
            Triple(LibraryQuery(filter=LibraryFilter.RAW),7143,"125b535f5a2b360f73aa4dbb5d27209809c0962fbd3787483abac422a934e8bd"),
            Triple(LibraryQuery(filter=LibraryFilter.NOT_EDITED),46153,"273344d5cecb6daf2077dbe18ba18e49bda4374a28aab0ef91ac8f12265bf315"),
        )
        for((query,count,sha) in fixtures){
            var checkpoints=0
            val result=applyLibraryQuery(entries,query){checkpoints++}
            assertEquals(count,result.size);assertEquals(sha,digest(result))
            assertTrue(checkpoints>2)
        }
    }

    @Test fun metadataIdenticalRefreshKeepsProjectionIdentityButChangedRevisionCannotReuseIt(){
        val previous=rows(5000)
        val equivalent=previous.map{it.copy()}
        assertNotSame(previous,equivalent)
        assertSame(previous,reuseEqualLibraryRows(previous,equivalent))
        val changed=equivalent.mapIndexed{i,row->if(i==2731)row.copy(sourceRevision=LibraryRevision(7L))else row}
        assertSame(changed,reuseEqualLibraryRows(previous,changed))
        val edited=equivalent.mapIndexed{i,row->if(i==3333)row.copy(edited=!row.edited)else row}
        assertSame(edited,reuseEqualLibraryRows(previous,edited))
        var checkpoints=0
        assertThrows(CancellationException::class.java){
            reuseEqualLibraryRows(previous,equivalent){if(++checkpoints==4)throw CancellationException()}
        }
    }

    @Test fun supersededSortAndFilteringCanCancelBeforeReturningAnyProjection(){
        val entries=rows(5000)
        for(query in listOf(LibraryQuery(sort=LibrarySort.NAME),LibraryQuery(text="IMG"))){
            var checkpoints=0
            assertThrows(CancellationException::class.java){
                applyLibraryQuery(entries,query){if(++checkpoints==3)throw CancellationException("superseded")}
            }
            assertEquals(3,checkpoints)
        }
    }

    @Test fun selectionPruningMatchesFullSortedFilteringWithReplacedIdentities(){
        val previous=rows(500)
        val next=previous.mapIndexed{i,row->
            if(i%3==0)row.copy(sourceRevision=LibraryRevision(9999L))else row
        }
        val selected=previous.filterIndexed{i,_->i%2==0}.mapTo(LinkedHashSet()){it.documentUri}
        val queries=LibraryFilter.entries.flatMap{f->listOf(
            LibraryQuery(filter=f),LibraryQuery(sort=LibrarySort.SIZE,filter=f,text="IMG_1"),
        )}+LibraryQuery()
        for(q in queries){
            val wanted=retainedSelection(selected,applyLibraryQuery(next,q),previous)
            assertEquals(wanted,retainedSelectionForQuery(selected,next,q,previous))
        }
    }
}

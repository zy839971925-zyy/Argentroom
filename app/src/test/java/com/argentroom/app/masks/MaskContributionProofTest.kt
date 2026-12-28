// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.masks

import com.argentroom.engine.ColorSpace
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Properties
import org.junit.Assert.*
import org.junit.Test

/**
 * Exact baseline/candidate A/B. The workflow switches only the six changed
 * production DSP files to the verified parent, then restores the candidate.
 * The same tests, inputs, build runner and Kotlin/LibRaw-free output stage run
 * twice. Performance excludes input preparation and is host-only.
 */
class MaskContributionProofTest{
    private val root=System.getenv("ARGENTROOM_MASK_AB_ROOT")?.let(::File)
    private val mode=System.getenv("ARGENTROOM_MASK_AB_MODE")
    private fun radial(x:Float,y:Float,rx:Float,ry:Float,angle:Float)=
        Mask.Component(BlendMode.ADD,MaskComponent.Radial(x,y,rx,ry,.73f,angle))
    private val sparse=Mask(listOf(radial(.31f,.42f,.15f,.11f,17f),radial(.75f,.52f,.08f,.05f,-30f)),
        opacity=.91f,colorRange=ColorRange(.37f,.61f,.46f,.25f,.13f),
        luminanceRange=LuminanceRange(.05f,.83f,.12f))
    private val global=Mask(invert=true,opacity=.77f)
    private val rich=TierADelta(.7f,21f,-14f,18f,29f,-67f,14f,-11f,31f,37f,-23f,-19f,29f)
    private val tonal=rich.copy(clarity=0f,sharpness=0f,texture=0f,highlights=0f,shadows=0f)
    private val subtract=Mask(listOf(
        radial(.5f,.5f,.4f,.3f,30f),
        Mask.Component(BlendMode.SUBTRACT,MaskComponent.Linear(.2f,.1f,.8f,.9f),value=.6f),
        Mask.Component(BlendMode.INTERSECT,MaskComponent.Radial(.55f,.5f,.7f,.6f,1f,0f),invert=false)),
        opacity=.76f,colorRange=ColorRange(.9f,.1f,.5f,.3f,.1f,invert=true),
        luminanceRange=LuminanceRange(.24f,.62f,.04f,invert=true))
    private val oldAI=Mask(listOf(Mask.Component(BlendMode.ADD,MaskComponent.Semantic(setOf(SemanticClass.FACE_SKIN)))),invert=true)
    private fun bytes(w:Int,h:Int):ByteArray{
        val data=ByteBuffer.allocate(w*h*12).order(ByteOrder.nativeOrder())
        var seed=0x1234abcd
        repeat(w*h*3){i->
            seed=seed*1664525+1013904223
            val r=((seed ushr 8) and 0x00ffffff).toFloat()/16777215f
            val v=when(i%31){0->0f;1->1f;2->-.02f;3->1.25f;4->-0f;else->r}
            data.putFloat(v)
        }
        return data.array()
    }
    private fun sha(a:ByteBuffer):String{
        val digest=MessageDigest.getInstance("SHA-256")
        val b=a.duplicate();b.position(0);b.limit(a.capacity());val block=ByteArray(64*1024)
        while(b.hasRemaining()){val n=minOf(b.remaining(),block.size);b.get(block,0,n);digest.update(block,0,n)}
        return digest.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
    }
    private fun render(w:Int,h:Int,cs:ColorSpace,encoded:Boolean,mask:List<LocalAdjustment>,direct:Boolean):String{
        val input=bytes(w,h);val guard=20
        val all=(if(direct)ByteBuffer.allocateDirect(input.size+guard*2)else ByteBuffer.allocate(input.size+guard*2)).order(ByteOrder.nativeOrder())
        repeat(guard){all.put(0x5a.toByte())};all.put(input);repeat(guard){all.put(0xa5.toByte())}
        all.position(guard);all.limit(guard+input.size)
        MaskCompositor.applyInPlace(all,w,h,cs,encoded,mask)
        assertEquals(guard,all.position());assertEquals(guard+input.size,all.limit());assertEquals(ByteOrder.nativeOrder(),all.order())
        val full=all.duplicate();full.clear()
        repeat(guard){assertEquals(0x5a.toByte(),full.get(it));assertEquals(0xa5.toByte(),full.get(guard+input.size+it))}
        return sha(all)
    }
    @Test fun exactCorpusAndMeasuredSpanTransfer(){
        if(root==null||mode !in setOf("baseline","candidate"))return
        root.mkdirs()
        val values=Properties()
        val adjustments=listOf(
            listOf(LocalAdjustment(sparse,tonal)),
            listOf(LocalAdjustment(global,rich)),
            listOf(LocalAdjustment(sparse,rich),LocalAdjustment(subtract,tonal.copy(exposureEv=-1.2f,hue=111f))),
            listOf(LocalAdjustment(oldAI,rich),LocalAdjustment(Mask(),rich),LocalAdjustment(subtract,rich.copy(temp=-35f,tint=41f))),
        )
        var index=0
        for((w,h) in listOf(1 to 1,1 to 37,41 to 1,7 to 9,37 to 29,673 to 41,257 to 213)){
            for(cs in ColorSpace.entries)for(encoded in listOf(false,true))for((i,stack) in adjustments.withIndex()){
                val key="small.${index++}.$w.$h.$cs.$encoded.$i"
                values[key]=render(w,h,cs,encoded,stack,direct=index%2==0)
            }
        }
        // Real allocation model evidence, not a heap estimate. One extra
        // accounted RGB row; existing per-radius/shared reservations intact.
        fun plan(w:Int,h:Int,key:String){
            val p=MaskScratchPlan.create(w,h,listOf(intArrayOf(3,11,25),intArrayOf(2,9)))
            values["bytes.$key"]=p.reservedBytes.toString()
        }
        plan(1920,1080,"1920");plan(3072,2048,"3072")
        val perf=mutableListOf<String>()
        fun bench(w:Int,h:Int,key:String,stack:List<LocalAdjustment>){
            val src=bytes(w,h);val buffer=ByteBuffer.allocateDirect(src.size).order(ByteOrder.nativeOrder())
            repeat(2){buffer.clear();buffer.put(src).flip();MaskCompositor.applyInPlace(buffer,w,h,ColorSpace.SRGB,true,stack)}
            var out=""
            val elapsed=LongArray(3){round->
                buffer.clear();buffer.put(src).flip()
                val t=System.nanoTime()
                MaskCompositor.applyInPlace(buffer,w,h,ColorSpace.SRGB,true,stack)
                val ns=System.nanoTime()-t
                val result=sha(buffer);if(round==0)out=result else assertEquals(out,result)
                ns
            }.sorted()
            values["perf.hash.$key"]=out
            perf+="$key ${w}x$h median_ms=${elapsed[1]/1e6} all_ms=${elapsed.map{it/1e6}}"
        }
        bench(1920,1080,"sparse-tonal",adjustments.first())
        bench(3072,2048,"sparse-six-mp",adjustments.first())
        bench(1920,1080,"global-spatial",adjustments[1])
        val expected=File(root,"baseline.properties")
        if(mode=="baseline")expected.outputStream().use{values.store(it,null)}
        else{
            val prior=Properties().apply{expected.inputStream().use{load(it)}}
            assertEquals(prior.stringPropertyNames(),values.stringPropertyNames())
            for(key in prior.stringPropertyNames()){
                if(key.startsWith("bytes.")){
                    val width=key.removePrefix("bytes.").toLong()
                    assertEquals("accounted single extra RGB row only",prior.getProperty(key).toLong()+width*3*4+32,values.getProperty(key).toLong())
                }else assertEquals("exact output bytes $key",prior.getProperty(key),values.getProperty(key))
            }
            File(root,"candidate.properties").outputStream().use{values.store(it,null)}
        }
        File(root,"$mode-performance.txt").writeText((listOf("small-corpus=$index, exact SHA256 includes guard bytes") + perf).joinToString("\n"))
        println("Mask contribution $mode corpus=$index")
        perf.forEach(::println)
    }

    @Test fun skippedHolesRetainEvenNonCanonicalBitPatterns(){
        val w=55;val h=7
        val buffer=ByteBuffer.allocateDirect(w*h*12).order(ByteOrder.nativeOrder())
        repeat(w*h*3){buffer.putFloat(.25f)}
        val k=(3*w+27)*12
        val bits=intArrayOf(0x7fa01234,0xffc0abcd.toInt(),0x80000000.toInt())
        bits.forEachIndexed{i,b->buffer.putInt(k+4*i,b)}
        buffer.clear()
        val mask=Mask(listOf(radial(.2f,.5f,.12f,.4f,0f),radial(.8f,.5f,.12f,.4f,0f)))
        MaskCompositor.applyInPlace(buffer,w,h,ColorSpace.LINEAR_SRGB,false,listOf(LocalAdjustment(mask,TierADelta(exposureEv=.5f))))
        val got=IntArray(3){buffer.getInt(k+4*it)}
        assertArrayEquals("Alpha-zero holes in a bulk span must preserve exact input bits",bits,got)
    }
}

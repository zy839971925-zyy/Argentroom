// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.night

import com.argentroom.app.camera.maxraw.MaxRawStaging
import com.argentroom.app.camera.maxraw.RawSize
import java.io.File
import java.io.FileOutputStream
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.Properties
import kotlin.math.abs

/** All values come from the same actual total/physical capture result. */
internal data class NightExposureFrame(
    val timestampNs:Long,val exposureNs:Long,val iso:Int,val durationNs:Long,
    val focusBits:Int,val focalBits:Int,val gains:List<Int>,val transform:List<Int>,
    val aeLocked:Boolean,val awbLocked:Boolean,
) {
    val valid get()=timestampNs>0&&exposureNs in 1L..2_000_000_000L&&iso>0&&durationNs>=exposureNs&&
        Float.fromBits(focusBits).let{it.isFinite()&&it>=0f}&&
        Float.fromBits(focalBits).let{it.isFinite()&&it>0f}&&
        gains.size==4&&gains.all{Float.fromBits(it).let{v->v.isFinite()&&v>0f}}&&
        transform.size==18&&transform.filterIndexed{i,_->i%2==1}.all{it!=0}&&aeLocked&&awbLocked
    fun sameRadiometry(other:NightExposureFrame):Boolean = valid&&other.valid&&
        exposureNs==other.exposureNs&&iso==other.iso&&focusBits==other.focusBits&&
        focalBits==other.focalBits&&gains==other.gains&&transform==other.transform
}

internal data class NightBurstPlan(val frameCount:Int,val width:Int,val height:Int,
    val physicalId:String?,val focalMm:Float,val orientation:Int,val logicalId:String){
    init{
        require(frameCount in 3..5&&width in 256..8192&&height in 256..8192&&
            width%2==0&&height%2==0&&width.toLong()*height<=20_000_000L&&
            focalMm.isFinite()&&focalMm>0f&&orientation in setOf(1,3,6,8)&&
            (physicalId==null||physicalId.length in 1..80)&&logicalId.length in 1..80)
    }
    val pixels get()=width.toLong()*height
    // One full RAW image is admitted at a time; disk must cover all sealed
    // originals plus a native-code, linear scratch and derivative output.
    val diskBytes get()=pixels*(frameCount*4L+6L)+96L*1024*1024
}

internal data class NightBurstRetained(val index:Int,val file:File,val sha256:String,val bytes:Long)

internal data class NightBurstOriginal(val index:Int,val file:File,val sha256:String,
    val bytes:Long,val facts:NightExposureFrame)

internal class NightBurstSequence(val plan:NightBurstPlan) {
    private var frozen:NightExposureFrame?=null
    private val originals=mutableListOf<NightBurstOriginal>()
    var cancelled=false
        private set
    fun lock(evidence:NightExposureFrame):Boolean {
        if(cancelled||frozen!=null||!evidence.valid||
            abs(Float.fromBits(evidence.focalBits)-plan.focalMm)>=.05f)return false
        frozen=evidence;return true
    }
    fun accept(index:Int,frame:NightExposureFrame,original:NightBurstOriginal):Boolean{
        val base=frozen?:return false
        if(cancelled||index!=originals.size||index>=plan.frameCount||original.index!=index||original.facts!=frame||
            !base.sameRadiometry(frame)||frame.timestampNs<= (originals.lastOrNull()?.facts?.timestampNs?:base.timestampNs)||
            original.bytes<plan.pixels*2||!original.sha256.matches(Regex("[0-9a-f]{64}")) ||
            originals.any{it.sha256==original.sha256||it.file==original.file})return false
        originals+=original;return true
    }
    fun abort(){cancelled=true}
    val count get()=originals.size
    fun originals()=originals.toList()
    fun lockEvidence()=frozen
    fun complete():List<NightBurstOriginal>?=originals().takeIf{!cancelled&&it.size==plan.frameCount}
}

/**
 * App-private freshly created burst directory. It never becomes a develop
 * queue by inference. Only .complete with every matching sealed source/receipt
 * constitutes a finished capture. Interrupted/unverified frame bytes remain
 * private for explicit recovery/listing; this class never deletes originals.
 */
internal class NightBurstJournal(
    val directory:File,val plan:NightBurstPlan,
    private val sync:(File)->Unit={dir->FileChannel.open(dir.toPath(),StandardOpenOption.READ).use{it.force(true)}},
) {
    private val admission=File(directory,"admitted.properties")
    private val completion=File(directory,"complete.properties")
    private fun requireOwnedDir(){
        require(directory.isDirectory&&!Files.isSymbolicLink(directory.toPath()))
    }
    fun frame(index:Int):File{
        require(index in 0 until plan.frameCount);return File(directory,"frame-%02d.dng".format(java.util.Locale.ROOT,index))
    }
    private fun record(index:Int)=File(directory,"frame-%02d.properties".format(java.util.Locale.ROOT,index))
    private fun writeOnce(target:File,p:Properties){
        requireOwnedDir()
        val tmp=File(directory,target.name+".part")
        check(!target.exists()&&tmp.createNewFile()){"record conflict"}
        var linked=false
        try{
            FileOutputStream(tmp).use{p.store(it,null);it.fd.sync()}
            Files.createLink(target.toPath(),tmp.toPath());linked=true;sync(directory);tmp.delete()
        }finally{if(!linked)tmp.delete()}
    }
    private fun Properties.base(){
        setProperty("schema","2");setProperty("logical",plan.logicalId);setProperty("count",plan.frameCount.toString());setProperty("width",plan.width.toString())
        setProperty("height",plan.height.toString());setProperty("physical",plan.physicalId?:"")
        setProperty("focal",plan.focalMm.toBits().toString());setProperty("orientation",plan.orientation.toString())
    }
    private fun matchesBase(p:Properties):Boolean {
        val expected=Properties().apply{base()}
        return expected.stringPropertyNames().all{p.getProperty(it)==expected.getProperty(it)}
    }
    fun begin(){
        requireOwnedDir()
        check(directory.listFiles()?.isEmpty()==true&&directory.usableSpace>=plan.diskBytes){"burst directory occupied or low space"}
        writeOnce(admission,Properties().apply{base()})
    }
    private fun load(file:File):Properties?=runCatching{
        requireOwnedDir()
        check(file.isFile&&!Files.isSymbolicLink(file.toPath())&&file.length() in 1..16_384)
        Properties().apply{file.inputStream().use{load(it)}}
    }.getOrNull()
    private fun property(facts:NightExposureFrame,p:Properties){
        p["timestamp"]=facts.timestampNs.toString();p["exposure"]=facts.exposureNs.toString()
        p["iso"]=facts.iso.toString();p["duration"]=facts.durationNs.toString()
        p["focus"]=facts.focusBits.toString();p["focalBits"]=facts.focalBits.toString()
        p["gains"]=facts.gains.joinToString(",");p["transform"]=facts.transform.joinToString(",")
        p["ae"]=facts.aeLocked.toString();p["awb"]=facts.awbLocked.toString()
    }
    private fun parseFacts(p:Properties):NightExposureFrame{
        fun s(k:String)=requireNotNull(p.getProperty(k))
        return NightExposureFrame(s("timestamp").toLong(),s("exposure").toLong(),s("iso").toInt(),s("duration").toLong(),
            s("focus").toInt(),s("focalBits").toInt(),s("gains").split(',').map(String::toInt),
            s("transform").split(',').map(String::toInt),s("ae").toBooleanStrict(),s("awb").toBooleanStrict())
    }
    /** Called only from the actual sealed DngCreator writer, which hashed its
     * exact bytes as they were synced. Recovery independently rehashes. */
    fun seal(original:NightBurstOriginal){
        require(original.facts.valid)
        writeFrame(NightBurstRetained(original.index,original.file,original.sha256,original.bytes),original.facts)
    }
    /** A correctly sealed DNG with insufficient same-frame 3A evidence still
     * belongs to the photographer; record its real SHA without granting any
     * burst completion or automatic develop authority. */
    fun retain(original:NightBurstRetained)=writeFrame(original,null)
    private fun writeFrame(original:NightBurstRetained,facts:NightExposureFrame?){
        require(matchesBase(requireNotNull(load(admission)))&&original.file==frame(original.index)&&
            original.file.isFile&&!Files.isSymbolicLink(original.file.toPath())&&original.file.length()==original.bytes&&
            original.bytes>=plan.pixels*2&&original.sha256.matches(Regex("[0-9a-f]{64}")))
        writeOnce(record(original.index),Properties().apply{
            base();setProperty("index",original.index.toString());setProperty("sha",original.sha256)
            setProperty("bytes",original.bytes.toString());setProperty("hasFacts",(facts!=null).toString())
            if(facts!=null)property(facts,this)
        })
    }
    fun finish(source:List<NightBurstOriginal>,locked:NightExposureFrame){
        require(source.size==plan.frameCount&&source.map{it.index}==(0 until plan.frameCount).toList()&&
            source.map{it.sha256}.distinct().size==source.size)
        require(locked.valid&&abs(Float.fromBits(locked.focalBits)-plan.focalMm)<.05f&&
            source.all{locked.sameRadiometry(it.facts)&&it.facts.timestampNs>locked.timestampNs})
        require(source.zipWithNext().all{(a,b)->a.facts.sameRadiometry(b.facts)&&a.facts.timestampNs<b.facts.timestampNs})
        require(source.all{readFrame(it.index,rehash=false)==it})
        // The ordered *receipt* bytes bind locked baseline, ISO, interval,
        // focus/WB and all metadata, not merely the DNG hashes.
        writeOnce(completion,Properties().apply{
            base();property(locked,this)
            setProperty("sources",source.joinToString(","){it.sha256})
            setProperty("records",source.joinToString(","){digest(record(it.index))})
        })
    }
    private fun digest(file:File):String{
        val sha=MessageDigest.getInstance("SHA-256");file.inputStream().use{input->
            val block=ByteArray(64*1024);while(true){val n=input.read(block);if(n<0)break;sha.update(block,0,n)}
        }
        return sha.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
    }
    private fun readRetained(index:Int,rehash:Boolean,p:Properties):NightBurstRetained{
        require(matchesBase(p)&&p.getProperty("index").toInt()==index)
        val file=frame(index);val len=p.getProperty("bytes").toLong();val sha=p.getProperty("sha")
        require(file.isFile&&!Files.isSymbolicLink(file.toPath())&&file.length()==len&&len>=plan.pixels*2&&
            sha.matches(Regex("[0-9a-f]{64}")))
        if(rehash)require(digest(file)==sha)
        return NightBurstRetained(index,file,sha,len)
    }
    private fun readFrame(index:Int,rehash:Boolean):NightBurstOriginal?=runCatching{
        val p=requireNotNull(load(record(index)));val retained=readRetained(index,rehash,p)
        require(p.getProperty("hasFacts")=="true")
        val facts=parseFacts(p);require(facts.valid)
        NightBurstOriginal(index,retained.file,retained.sha256,retained.bytes,facts)
    }.getOrNull()
    fun recoveredRetainedFiles():List<NightBurstRetained>{
        if(load(admission)?.let(::matchesBase)!=true)return emptyList()
        return (0 until plan.frameCount).mapNotNull{index->
            val existing=runCatching{readRetained(index,true,requireNotNull(load(record(index))))}.getOrNull()
            if(existing!=null){
                val stage=MaxRawStaging(frame(index),sync)
                if(stage.exists())runCatching{stage.confirmRetained(RawSize(plan.width,plan.height),existing.bytes,existing.sha256)}
                existing
            } else {
                val stage=MaxRawStaging(frame(index),sync)
                stage.recoverRetained(RawSize(plan.width,plan.height))?.let{proof->
                    val kept=NightBurstRetained(index,proof.file,proof.sha256,proof.length)
                    // A surviving DNG with the writer proof but without a
                    // durable 3A receipt is recovered only as a private image.
                    // If a corrupt receipt already exists, leave both proofs.
                    if(!record(index).exists())runCatching{
                        retain(kept)
                        stage.confirmRetained(RawSize(plan.width,plan.height),kept.bytes,kept.sha256)
                    }
                    kept
                }
            }
        }
    }
    fun recoveredOriginals():List<NightBurstOriginal>{
        if(load(admission)?.let(::matchesBase)!=true)return emptyList()
        return (0 until plan.frameCount).mapNotNull{readFrame(it,rehash=true)}
    }
    fun recoveredComplete():List<NightBurstOriginal>?{
        // A linked completion after an interrupted directory fsync is not
        // a durable result until recovery can actually sync the directory
        // and revalidate all same-frame receipts and source bytes.
        val p=load(completion)?.takeIf(::matchesBase)?:return null
        if(runCatching{sync(directory)}.isFailure)return null
        val lock=runCatching{parseFacts(p)}.getOrNull()?.takeIf{it.valid}?:return null
        val out=recoveredOriginals()
        return out.takeIf{it.size==plan.frameCount&&it.joinToString(","){src->src.sha256}==p.getProperty("sources")&&
            it.joinToString(","){src->digest(record(src.index))}==p.getProperty("records")&&
            abs(Float.fromBits(lock.focalBits)-plan.focalMm)<.05f&&
            it.all{src->lock.sameRadiometry(src.facts)&&src.facts.timestampNs>lock.timestampNs}&&
            it.zipWithNext().all{(a,b)->a.facts.sameRadiometry(b.facts)&&a.facts.timestampNs<b.facts.timestampNs}}
    }
}

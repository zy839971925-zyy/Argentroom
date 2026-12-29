// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.night

import com.argentroom.app.camera.cameraOriginalIo
import com.argentroom.app.camera.maxraw.MaxRawStaging
import com.argentroom.app.camera.maxraw.RawSize
import java.io.File
import java.io.FileOutputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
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
    private val shutterBytes:ByteArray?=null,
    val captureStem:String?=null,
    private val expectedShutterHash:String?=shutterBytes?.let(::hashBytes),
    private val sync:(File)->Unit=cameraOriginalIo()::syncDirectory,
) {
    private val admission=File(directory,"admitted.properties")
    private val completion=File(directory,"complete.properties")
    val frozenShutter=File(directory,"shutter.properties")
    private val derivativeRecord=File(directory,"derivative.properties")
    private val shutterHash=expectedShutterHash
    init {
        require((captureStem==null)==(expectedShutterHash==null))
        if(captureStem!=null)require(captureStem.matches(Regex("[A-Za-z0-9_-]{1,180}")) &&
            expectedShutterHash!!.matches(Regex("[0-9a-f]{64}")))
        if(shutterBytes!=null)require(shutterBytes.size in 1..524288&&hashBytes(shutterBytes)==expectedShutterHash)
    }
    /** A corrupted recipe must not hide or delete separately sealed true
     * originals. Only editing with the frozen recipe requires this proof. */
    fun verifiedShutterFile():File?=runCatching{
        val expected=checkNotNull(shutterHash)
        check(frozenShutter.isFile&&!Files.isSymbolicLink(frozenShutter.toPath())&&frozenShutter.length() in 1..524288)
        check(hashBytes(frozenShutter.readBytes())==expected)
        frozenShutter
    }.getOrNull()
    companion object {
        private fun hashBytes(data:ByteArray):String=MessageDigest.getInstance("SHA-256").digest(data)
            .joinToString(""){"%02x".format(it.toInt() and 255)}
        /** Reopen a real existing private group, never infer its dimensions,
         * sensor/recipe or ownership from camera filenames and directory size. */
        fun open(directory:File,sync:(File)->Unit=cameraOriginalIo()::syncDirectory):NightBurstJournal?=runCatching{
            check(directory.isDirectory&&!Files.isSymbolicLink(directory.toPath()))
            val admitted=File(directory,"admitted.properties")
            check(admitted.isFile&&!Files.isSymbolicLink(admitted.toPath())&&admitted.length() in 1..16384)
            val p=Properties().apply{admitted.inputStream().use{load(it)}}
            fun s(k:String)=requireNotNull(p.getProperty(k))
            val plan=NightBurstPlan(s("count").toInt(),s("width").toInt(),s("height").toInt(),
                s("physical").ifEmpty{null},Float.fromBits(s("focal").toInt()),s("orientation").toInt(),s("logical"))
            val capture=p.getProperty("captureStem")
            val expected=p.getProperty("shutterSha")
            check((capture==null)==(expected==null))
            val bytes=if(capture!=null)runCatching{
                val shutter=File(directory,"shutter.properties")
                check(shutter.isFile&&!Files.isSymbolicLink(shutter.toPath())&&shutter.length() in 1..524288)
                shutter.readBytes().also{check(it.size in 1..524288&&hashBytes(it)==expected)}
            }.getOrNull()else null
            NightBurstJournal(directory,plan,bytes,capture,expected,sync).takeIf{it.matchesBase(p)}
        }.getOrNull()
    }
    private fun requireOwnedDir(){
        require(directory.isDirectory&&!Files.isSymbolicLink(directory.toPath()))
    }
    fun frame(index:Int):File{
        require(index in 0 until plan.frameCount);return File(directory,"frame-%02d.dng".format(java.util.Locale.ROOT,index))
    }
    private fun record(index:Int)=File(directory,"frame-%02d.properties".format(java.util.Locale.ROOT,index))
    private fun frameStaging(index:Int):MaxRawStaging{
        val dest=frame(index)
        val stem=dest.nameWithoutExtension
        return MaxRawStaging(dest,sync){source,target->
            NightPrivateCommit.inGroup(directory){
                check(load(admission)?.let(::matchesBase)==true)
                check((source.name=="$stem.maxraw-seal-tmp"&&target.name=="$stem.maxraw-seal")||
                    (source.name=="$stem.maxraw-part"&&target==dest)){"not this night frame"}
                NightPrivateCommit.publish(directory,source,target,sync)
            }
        }
    }

    /** The live writer owns only this frame, until both writer proof and
     * journal receipt finish. Reopened archive recovery cannot claim it early. */
    fun <T> withFrameWriter(index:Int,write:(MaxRawStaging)->T):T =
        NightPrivateCommit.inGroup(directory){
            check(load(admission)?.let(::matchesBase)==true)
            write(frameStaging(index))
        }

    private fun writeOnce(target:File,p:Properties){
        val bytes=ByteArrayOutputStream().use{out->p.store(out,null);out.toByteArray()}
        writeOnce(target,bytes)
    }
    private fun writeOnce(target:File,bytes:ByteArray)=NightPrivateCommit.inGroup(directory){
        requireOwnedDir()
        val tmp=File(directory,target.name+".part")
        check(!target.exists()&&tmp.createNewFile()){"record conflict"}
        try{
            FileOutputStream(tmp).use{it.write(bytes);it.fd.sync()}
            NightPrivateCommit.publish(directory,tmp,target,sync)
        }finally{
            // This invocation exclusively created the part. After rename it
            // has vanished; a directory sync failure never erases the final.
            tmp.delete()
        }
    }
    private fun Properties.base(){
        setProperty("schema","2");setProperty("logical",plan.logicalId);setProperty("count",plan.frameCount.toString());setProperty("width",plan.width.toString())
        setProperty("height",plan.height.toString());setProperty("physical",plan.physicalId?:"")
        setProperty("focal",plan.focalMm.toBits().toString());setProperty("orientation",plan.orientation.toString())
        if(captureStem!=null){setProperty("captureStem",captureStem);setProperty("shutterSha",requireNotNull(shutterHash))}
    }
    private fun matchesBase(p:Properties):Boolean {
        val expected=Properties().apply{base()}
        return expected.stringPropertyNames().all{p.getProperty(it)==expected.getProperty(it)}
    }
    fun begin()=NightPrivateCommit.inGroup(directory){
        requireOwnedDir()
        check(directory.listFiles()?.isEmpty()==true&&directory.usableSpace>=plan.diskBytes){"burst directory occupied or low space"}
        if(captureStem!=null)writeOnce(frozenShutter,checkNotNull(shutterBytes))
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
    private fun digest(file:File,checkpoint:()->Unit={}):String{
        val sha=MessageDigest.getInstance("SHA-256");file.inputStream().use{input->
            val block=ByteArray(64*1024);while(true){checkpoint();val n=input.read(block);if(n<0)break;sha.update(block,0,n)}
        }
        return sha.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
    }
    private fun readRetained(index:Int,rehash:Boolean,p:Properties,checkpoint:()->Unit={}):NightBurstRetained{
        require(matchesBase(p)&&p.getProperty("index").toInt()==index)
        val file=frame(index);val len=p.getProperty("bytes").toLong();val sha=p.getProperty("sha")
        require(file.isFile&&!Files.isSymbolicLink(file.toPath())&&file.length()==len&&len>=plan.pixels*2&&
            sha.matches(Regex("[0-9a-f]{64}")))
        if(rehash)require(digest(file,checkpoint)==sha)
        return NightBurstRetained(index,file,sha,len)
    }
    private fun readFrame(index:Int,rehash:Boolean,checkpoint:()->Unit={}):NightBurstOriginal?=runCatching{
        val p=requireNotNull(load(record(index)));val retained=readRetained(index,rehash,p,checkpoint)
        require(p.getProperty("hasFacts")=="true")
        val facts=parseFacts(p);require(facts.valid)
        NightBurstOriginal(index,retained.file,retained.sha256,retained.bytes,facts)
    }.getOrNull()
    fun recoveredRetainedFiles(checkpoint:()->Unit={}):List<NightBurstRetained> = NightPrivateCommit.inGroup(directory){
        if(load(admission)?.let(::matchesBase)!=true)return@inGroup emptyList()
        (0 until plan.frameCount).mapNotNull{index->
            checkpoint()
            val existing=runCatching{readRetained(index,true,requireNotNull(load(record(index))),checkpoint)}.getOrNull()
            checkpoint()
            if(existing!=null){
                val stage=frameStaging(index)
                if(stage.exists())runCatching{stage.confirmRetained(RawSize(plan.width,plan.height),existing.bytes,existing.sha256)}
                existing
            } else {
                val stage=frameStaging(index)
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
    fun recoveredOriginals(checkpoint:()->Unit={}):List<NightBurstOriginal>{
        if(load(admission)?.let(::matchesBase)!=true)return emptyList()
        return (0 until plan.frameCount).mapNotNull{checkpoint();readFrame(it,rehash=true,checkpoint=checkpoint)}.also{checkpoint()}
    }
    fun recoveredComplete(checkpoint:()->Unit={}):List<NightBurstOriginal>?{
        // A renamed completion after an interrupted directory fsync is not
        // a durable result until recovery can actually sync the directory
        // and revalidate all same-frame receipts and source bytes.
        val p=load(completion)?.takeIf(::matchesBase)?:return null
        if(runCatching{sync(directory)}.isFailure)return null
        val lock=runCatching{parseFacts(p)}.getOrNull()?.takeIf{it.valid}?:return null
        val out=recoveredOriginals(checkpoint)
        return out.takeIf{it.size==plan.frameCount&&it.joinToString(","){src->src.sha256}==p.getProperty("sources")&&
            it.joinToString(","){src->digest(record(src.index))}==p.getProperty("records")&&
            abs(Float.fromBits(lock.focalBits)-plan.focalMm)<.05f&&
            it.all{src->lock.sameRadiometry(src.facts)&&src.facts.timestampNs>lock.timestampNs}&&
            it.zipWithNext().all{(a,b)->a.facts.sameRadiometry(b.facts)&&a.facts.timestampNs<b.facts.timestampNs}}
    }
    /** A fused DNG is a new file, not one of the sensor originals. Its
     * independent receipt must survive before the ordinary camera pipeline
     * can consume a byte-verified derivative. */
    fun recordDerivative(value:NightDngContract.Derived,receipt:NightDngContract.NativeReceipt){
        val expected=File(directory,"merged-v2.dng")
        require(value.file==expected&&value.algorithm==2&&value.originals==receipt.originals&&
            value.reference==receipt.reference&&value.width==plan.width&&value.height==plan.height&&
            value.sha256.matches(Regex("[0-9a-f]{64}"))&&expected.isFile&&!Files.isSymbolicLink(expected.toPath())&&
            expected.length()>=plan.pixels*2&&digest(expected)==value.sha256)
        val completed=checkNotNull(recoveredComplete())
        require(completed.map{it.sha256}==receipt.originals&&receipt.reference in completed.indices&&
            receipt.totalCells==plan.pixels/4&&receipt.supportedCells in receipt.totalCells/10..receipt.totalCells&&
            receipt.shiftCells.size==completed.size&&receipt.shiftCells[receipt.reference]==(0 to 0)&&
            receipt.shiftCells.all{(y,x)->y in -32..32&&x in -32..32}&&
            receipt.codeSha256.matches(Regex("[0-9a-f]{64}")))
        writeOnce(derivativeRecord,Properties().apply{
            base();setProperty("algorithm","2");setProperty("sha",value.sha256)
            setProperty("bytes",expected.length().toString());setProperty("reference",receipt.reference.toString())
            setProperty("sources",receipt.originals.joinToString(","));setProperty("support",receipt.supportedCells.toString())
            setProperty("cells",receipt.totalCells.toString());setProperty("codeSha",receipt.codeSha256)
            setProperty("shifts",receipt.shiftCells.joinToString(","){(y,x)->"$y:$x"})
        })
    }
    fun recoveredDerivative(checkpoint:()->Unit={}):NightDngContract.Derived?=runCatching{
        val p=checkNotNull(load(derivativeRecord));check(matchesBase(p)&&p.getProperty("algorithm")=="2")
        val files=checkNotNull(recoveredComplete(checkpoint))
        val sources=files.map{it.sha256}
        check(sources.joinToString(",")==p.getProperty("sources"))
        val index=p.getProperty("reference").toInt();check(index in files.indices)
        val cells=p.getProperty("cells").toLong();val support=p.getProperty("support").toLong()
        val shifts=p.getProperty("shifts").split(',').map{it.split(':').let{x->check(x.size==2);x[0].toInt() to x[1].toInt()}}
        check(cells==plan.pixels/4&&support in cells/10..cells&&shifts.size==files.size&&shifts[index]==(0 to 0)&&
           shifts.all{(y,x)->y in -32..32&&x in -32..32}&&p.getProperty("codeSha").matches(Regex("[0-9a-f]{64}")))
        val file=File(directory,"merged-v2.dng");val bytes=p.getProperty("bytes").toLong();val sha=p.getProperty("sha")
        check(file.isFile&&!Files.isSymbolicLink(file.toPath())&&file.length()==bytes&&bytes>=plan.pixels*2&&
            sha.matches(Regex("[0-9a-f]{64}"))&&digest(file,checkpoint)==sha)
        sync(directory)
        NightDngContract.Derived(file,sha,sources,index,plan.width,plan.height,algorithm=2)
    }.getOrNull()

}

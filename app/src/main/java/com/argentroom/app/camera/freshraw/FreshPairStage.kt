// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.freshraw

import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.Properties

/** Experimental API26+ private staging. The camera's existing exact shutter
 * admission remains a distinct prerequisite; this only proves that a complete
 * writer produced the bytes for the expected capture path. A known part is
 * recoverable after an interruption, but no part authorizes album publication. */
internal class FreshPairStage(val destination: File,val kind: Kind,
    private val syncDirectory:(File)->Unit={ directory->
        FileChannel.open(directory.toPath(),StandardOpenOption.READ).use{it.force(true)}
    },private val publishOwned:((File,File)->Unit)?=null) {
    private fun publishName(source:File,target:File){
        if(publishOwned!=null)publishOwned.invoke(source,target)
        else Files.createLink(target.toPath(),source.toPath())
    }
    enum class Kind(val extension:String){RAW("dng"),JPEG("jpg")}
    data class Proof(val timestamp:Long,val width:Int,val height:Int,val orientation:Int,
        val bytes:Long,val sha256:String){
        fun valid(kind:Kind)=timestamp>0&&width in 1..32768&&height in 1..32768&&
            width.toLong()*height<=120_000_000L&&orientation in listOf(1,3,6,8)&&
            bytes in 8L..(if(kind==Kind.RAW)512L*1024*1024 else 128L*1024*1024)&&
            sha256.matches(Regex("[0-9a-f]{64}"))
    }
    private val dir=requireNotNull(destination.parentFile)
    private val prefix=destination.name+".fresh"
    val part=File(dir,"$prefix-part")
    val seal=File(dir,"$prefix-seal")
    private val sealTmp=File(dir,"$prefix-seal-tmp")
    private var writerProof:Proof?=null
    init{require(destination.extension==kind.extension&&destination.nameWithoutExtension.matches(Regex("[A-Za-z0-9_-]{1,120}")))}
    fun hasMarkers()=part.exists()||seal.exists()||sealTmp.exists()
    fun occupied()=hasMarkers()||destination.exists()
    fun begin():File {
        require(dir.isDirectory&&dir.canonicalFile==dir.absoluteFile)
        check(!occupied()&&part.createNewFile()){"fresh capture stage occupied"}
        return part
    }
    /** Only after the exact same-shutter successful encoder, final metadata
     * and its file sync. Normal writer needs no second multi-megabyte RAW hash. */
    fun sealFromWriter(file:File,proof:Proof){
        check(file==part&&proof.valid(kind)&&part.isFile&&part.length()==proof.bytes)
        check(!destination.exists()&&!seal.exists()&&sealTmp.createNewFile())
        val p=Properties().apply{
            setProperty("version","1");setProperty("target",destination.name)
            setProperty("kind",kind.name);setProperty("timestamp",proof.timestamp.toString())
            setProperty("width",proof.width.toString());setProperty("height",proof.height.toString())
            setProperty("orientation",proof.orientation.toString());setProperty("bytes",proof.bytes.toString())
            setProperty("sha256",proof.sha256)
        }
        sealTmp.outputStream().use{p.store(it,null);it.fd.sync()}
        publishName(sealTmp,seal)
        syncDirectory(dir)
        sealTmp.delete()
        writerProof=proof
    }
    fun publishWriter():File {
        val proof=checkNotNull(writerProof)
        check(seal.isFile&&part.isFile&&part.length()==proof.bytes)
        publishName(part,destination) // NEVER replace target
        syncDirectory(dir)
        // The target link is already durable. Cleanup failure must not
        // turn a genuinely completed source into a false capture failure.
        runCatching{clearProven()}
        return destination
    }
    /** No live writer; caller has independently found the exact shutter
     * admission. Re-read fully after a crash. Unknown/malformed/conflicting
     * files stay untouched and private. */
    fun recover(archived:File?=null):Proof?{
        val proof=readProof()?:return null
        val known=listOfNotNull(destination,archived).filter{it.exists()}
        if(known.size>1)return null
        val existing=known.singleOrNull()
        if(existing!=null){
            if(existing==archived&&(archived.name!=destination.name||archived.parentFile!=dir.parentFile))return null
            if(!matches(existing,proof))return null
            if(part.exists()&&!Files.isSameFile(existing.toPath(),part.toPath())&&!matches(part,proof))return null
        }else{
            if(!matches(part,proof))return null
            publishName(part,destination)
        }
        syncDirectory(dir)
        runCatching{clearProven()}
        return proof
    }
    private fun readProof():Proof?=runCatching{
        require(seal.isFile&&seal.length() in 1..4096)
        val p=Properties().apply{seal.inputStream().use(::load)}
        require(p.getProperty("version")=="1"&&p.getProperty("target")==destination.name&&p.getProperty("kind")==kind.name)
        Proof(p.getProperty("timestamp").toLong(),p.getProperty("width").toInt(),p.getProperty("height").toInt(),
            p.getProperty("orientation").toInt(),p.getProperty("bytes").toLong(),p.getProperty("sha256"))
            .takeIf{it.valid(kind)}
    }.getOrNull()
    private fun matches(file:File,p:Proof)=runCatching{
        file.isFile&&file.length()==p.bytes&&digest(file,p.bytes)==p.sha256&&file.length()==p.bytes
    }.getOrDefault(false)
    private fun clearProven(){
        // A failure to remove leftovers is harmless. A surviving exact
        // receipt can prove the known final path on the next recovery.
        if(part.exists()&&!part.delete())return
        if(sealTmp.exists()&&!sealTmp.delete())return
        if(seal.exists()&&!seal.delete())return
        syncDirectory(dir)
    }
    companion object{
        fun digest(file:File,expected:Long,cancelled:()->Boolean={false}):String{
            val md=MessageDigest.getInstance("SHA-256");var total=0L;val b=ByteArray(65536)
            file.inputStream().use{src->while(true){
                if(cancelled())throw java.util.concurrent.CancellationException()
                val n=src.read(b);if(n<0)break;if(n==0)throw IOException("stalled capture read")
                total+=n;require(total<=expected);md.update(b,0,n)
            }}
            require(total==expected&&file.length()==expected)
            return md.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
        }
    }
}

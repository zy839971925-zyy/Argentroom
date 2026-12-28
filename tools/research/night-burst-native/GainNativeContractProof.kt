// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.night
import java.io.File
import java.security.MessageDigest
private fun digest(file:File):String{
    val sha=MessageDigest.getInstance("SHA-256")
    file.inputStream().use{input->val b=ByteArray(65536);while(true){val n=input.read(b);if(n<0)break;sha.update(b,0,n)}}
    return sha.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
}
private fun reject(label:String,body:()->Unit){check(runCatching(body).isFailure){label};println("expected refusal: $label")}
fun main(args:Array<String>){
    val scene="0127_20161018_111029_303";val root=File(args[0]);val proof=File(args[1])
    val sources=File(root,scene).listFiles()!!.filter{it.name.matches(Regex("payload_N[0-9]+[.]dng"))}.sortedBy{it.name}
        .map{NightDngContract.Sealed(it,digest(it))}
    val ref=2
    reject("unchanged default rejects GainMap"){NightDngContract.validate(sources,ref)}
    val all=NightDngContract.validate(sources,ref,allowGainMap=true);val c=all[ref]
    check(all.map{requireNotNull(it.gainMap)}.all{it.sameGeometry(c.gainMap!!)})
    check(c.gainMap!!.bytes().contentEquals(File(proof,"$scene-2.opcode").readBytes()))
    // The exact bytes are copied. No mutable Java array can rewrite the
    // retained reference calibration after validation.
    val returned=c.gainMap.bytes();returned[0]=77
    check(c.gainMap.bytes()[0].toInt()==0)
    val raw=File(proof,"$scene-64.raw");val sha=digest(raw)
    val log=File(proof,"$scene-64.log").readLines()
    val support=Regex("supported ([0-9]+)/([0-9]+)").find(log.first{it.contains("supported")})!!.groupValues
    val shifts=log.filter{it.startsWith("shift ")}.map{line->line.substringAfter("shift ").split(",").map(String::toInt).let{it[0] to it[1]}}
    val receipt=NightDngContract.NativeReceipt(sources.map{it.sha256},ref,c.width,c.height,support[1].toLong(),support[2].toLong(),shifts,sha)
    val dst=File(proof,"gain-aware-v3.dng")
    fun write(target:File=dst,r:NightDngContract.NativeReceipt=receipt,opt:Boolean=true,cancel:()->Boolean={false})=
        raw.inputStream().use{NightDngContract.writeNative(sources,r,it,target,cancel,opt)}
    val derived=write()
    check(derived.algorithm==3&&digest(dst)==derived.sha256&&derived.originals==receipt.originals)
    println("native v3 GainMap derivative ${dst.length()} ${derived.sha256}; native code SHA $sha")
    val bad=File(proof,"gain-refused.dng")
    reject("no overwrite"){write()}
    reject("ordinary caller cannot write gain derivative"){write(bad,opt=false)}
    reject("cancelled"){write(bad,cancel={true})}
    reject("wrong source identity"){write(bad,receipt.copy(originals=receipt.originals.reversed()))}
    reject("wrong native code digest"){write(bad,receipt.copy(codeSha256="0".repeat(64)))}
    check(!bad.exists()&&sources.all{digest(it.file)==it.sha256})
    val payload=c.gainMap.bytes()
    for(n in payload.indices)rejectSilent{NightGainMap.parse(payload.copyOf(n),c.width,c.height)}
    for(at in listOf(7,11,15,33,43,55,60,94))rejectSilent{NightGainMap.parse(payload.copyOf().also{it[at]=(-1).toByte()},c.width,c.height)}
    println("Kotlin independently rejected ${payload.size} truncations and 8 boundary mutations")
}
private fun rejectSilent(body:()->Unit){check(runCatching(body).isFailure)}

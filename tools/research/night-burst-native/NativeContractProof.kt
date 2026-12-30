package com.argentroom.app.camera.night
import java.io.File
import java.security.MessageDigest
private fun digest(file:File):String {
    val sha=MessageDigest.getInstance("SHA-256")
    file.inputStream().use{input->val b=ByteArray(65536);while(true){val n=input.read(b);if(n<0)break;sha.update(b,0,n)}}
    return sha.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
}
private fun seal(f:File)=NightDngContract.Sealed(f,digest(f))
private fun reject(label:String,body:()->Unit){check(runCatching(body).isFailure){label};println("expected refusal: $label")}
fun main(args:Array<String>){
 val root=File(args[0]);val out=File(args[1]);check(out.mkdirs())
 val dynamic=if(args.getOrNull(2)=="dynamic")listOf("0030_20151214_101221_477") else emptyList()
 for(scene in listOf("0006_20160727_200154_366","0043_20160825_193900_964")+dynamic){
    val sources=File(root,scene).listFiles()!!.filter{it.name.matches(Regex("payload_N[0-9]+[.]dng"))}.sortedBy{it.name}.map(::seal)
    val ref=if(scene in dynamic)0 else sources.size/2;val c=NightDngContract.validate(sources,ref)[ref]
    val raw=File(root,"native/$scene-64.raw");val sha=digest(raw)
    val log=File(root,"native/$scene-64.log").readLines()
    val support=Regex("supported ([0-9]+)/([0-9]+)").find(log.first{it.contains("supported")})!!.groupValues
    val shifts=log.filter{it.startsWith("shift ")}.map{line->line.substringAfter("shift ").split(",").map(String::toInt).let{it[0] to it[1]}}
    val receipt=NightDngContract.NativeReceipt(sources.map{it.sha256},ref,c.width,c.height,support[1].toLong(),support[2].toLong(),shifts,sha)
    val dest=File(out,"$scene.dng")
    fun write(nativeReceipt:NightDngContract.NativeReceipt=receipt,target:File=dest,stop:()->Boolean={false})=raw.inputStream().use{
       NightDngContract.writeNative(sources,nativeReceipt,it,target,cancel=stop)
    }
    val d=write();check(d.algorithm==2&&digest(d.file)==d.sha256&&d.originals==receipt.originals)
    println("NATIVE V2 $scene ${d.file.length()} ${d.sha256}; source mosaic $sha")
    reject("no overwrite"){write()};check(digest(dest)==d.sha256)
    val bad=File(out,"bad-$scene.dng")
    reject("unaligned reference"){write(receipt.copy(shiftCells=shifts.mapIndexed{i,p->if(i==ref)1 to 0 else p}),bad)}
    reject("wrong source identities"){write(receipt.copy(originals=receipt.originals.reversed()),bad)}
    reject("wrong native SHA"){write(receipt.copy(codeSha256="0".repeat(64)),bad)}
    reject("cancelled"){write(receipt,bad){true}}
    reject("truncated native"){raw.inputStream().use{NightDngContract.writeNative(sources,receipt,it.readNBytes(1024).inputStream(),bad)}}
    check(!bad.exists()&&out.listFiles()!!.none{it.name.endsWith(".part")})
    check(sources.all{digest(it.file)==it.sha256})
 }
 val gain=File(root,"0127_20161018_111029_303").listFiles()!!.filter{it.name.matches(Regex("payload_N[0-9]+[.]dng"))}.sortedBy{it.name}.map(::seal)
 reject("GainMap still unmapped"){NightDngContract.validate(gain,2)}
}

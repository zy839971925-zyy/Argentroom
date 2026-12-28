// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.night
import java.io.File
import java.security.MessageDigest
private fun digest(f:File):String=f.inputStream().use{input->
    val sha=MessageDigest.getInstance("SHA-256");val buffer=ByteArray(65536)
    while(true){val n=input.read(buffer);if(n<0)break;sha.update(buffer,0,n)}
    sha.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
}
fun main(args:Array<String>){
    val scene="0127_20161018_111029_303";val root=File(args[0]);val dest=File(args[1])
    val sources=File(root,scene).listFiles()!!.filter{it.name.matches(Regex("payload_N[0-9]+[.]dng"))}.sortedBy{it.name}
        .map{NightDngContract.Sealed(it,digest(it))}
    val ref=2;val c=NightDngContract.validate(sources,ref,allowGainMap=true)[ref]
    val raw=if(args.size>2)File(args[2]) else sources[ref].file.resolveSibling(sources[ref].file.nameWithoutExtension+".raw")
    val cells=c.width.toLong()*c.height/4
    // Intentional serialization CONTROL only: default exact reference
    // raw samples; a separate explicit input can carry an intentionally
    // gain-unaware research fusion for A/B. Never used by the runtime.
    val r=NightDngContract.NativeReceipt(sources.map{it.sha256},ref,c.width,c.height,cells,cells,List(sources.size){0 to 0},digest(raw))
    val result=raw.inputStream().use{NightDngContract.writeNative(sources,r,it,dest,allowGainMap=true)}
    check(result.algorithm==3)
    println("TEST ONLY serialization control ${result.sha256}")
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.night
import java.io.File
import java.security.MessageDigest
private fun sha(f:File):String=f.inputStream().use{input->
    val digest=MessageDigest.getInstance("SHA-256");val bytes=ByteArray(65536)
    while(true){val n=input.read(bytes);if(n<0)break;digest.update(bytes,0,n)}
    digest.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
}
fun main(args:Array<String>){
    val root=File(args[0]);val evidence=File(args[1])
    for(name in if(args.size>2)listOf(args[2]) else listOf("pixel6pro","iphone_xs")){
        val original=File(root,"$name.dng")
        val source=NightDngContract.Sealed(original,sha(original))
        val expected=if(name=="pixel6pro")"3a859e917a91698a3e15ce3b3721a48a1fb1296873e0697d3bf7c2793297200d"
            else "50bc64ee8cfbbfb6c0531e29ab428ff985506a16fe2d1d2e74656f21b54505f6"
        check(source.sha256==expected)
        check(runCatching{NightDngContract.inspect(source)}.isFailure)
        check(runCatching{NightDngContract.inspect(source,allowGainMap=true)}.isFailure)
        val c=NightDngContract.inspect(source,allowGainMap=true,allowCanonical=true)
        println("$name actual ${c.width}x${c.height} CFA ${c.cfa} black ${c.black} white ${c.white} noise ${c.noise} orientation ${c.orientation} gain ${c.gainMap!=null}")
        val native=File(evidence,"$name.raw")
        val dest=File(evidence,"$name-reference-control.dng")
        val codeSha=sha(native)
        val d=native.inputStream().use{NightDngContract.writeCanonicalReferenceControl(source,codeSha,it,dest)}
        check(d.algorithm==4&&d.originals==listOf(source.sha256)&&sha(dest)==d.sha256&&sha(original)==source.sha256)
        println("$name reference CONTROL ONLY SHA ${d.sha256} native code SHA $codeSha length ${dest.length()}")
        val bad=File(evidence,"$name-refused.dng")
        check(runCatching{native.inputStream().use{NightDngContract.writeCanonicalReferenceControl(source,"0".repeat(64),it,bad)}}.isFailure)
        check(!bad.exists()&&sha(original)==source.sha256)
    }
}

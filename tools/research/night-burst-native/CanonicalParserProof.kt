// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.night

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.UUID
private fun sha(bytes:ByteArray):String=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt() and 255)}
private class Fixture(val bytes:ByteArray){
    val b=ByteBuffer.wrap(bytes).order(if(bytes[0]==73.toByte())ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)
    val root=b.getInt(4)
    fun entry(ifd:Int,id:Int):Int=(0 until (b.getShort(ifd).toInt() and 65535)).map{ifd+2+12*it}
        .single{(b.getShort(it).toInt() and 65535)==id}
    fun location(ifd:Int,id:Int):Int{
        val e=entry(ifd,id);val ty=b.getShort(e+2).toInt() and 65535;val n=b.getInt(e+4)
        val sz=n*(when(ty){1,2,7->1;3->2;4,9,11,13->4;5,10,12->8;else->error("type")})
        return if(sz<=4)e+8 else b.getInt(e+8)
    }
    val raw get()=b.getInt(location(root,330))
    fun payload(ifd:Int,id:Int):ByteArray{
        val e=entry(ifd,id);return bytes.copyOfRange(location(ifd,id),location(ifd,id)+b.getInt(e+4))
    }
}
private fun expectFailure(label:String,body:()->Unit){check(runCatching(body).isFailure){label};println("rejected: $label")}
fun main(args:Array<String>){
    val root=File(args[0]);val evidence=File(args[1])
    val pixel=File(root,"pixel6pro.dng").readBytes()
    val xs=File(root,"iphone_xs.dng").readBytes()
    check(sha(pixel)=="3a859e917a91698a3e15ce3b3721a48a1fb1296873e0697d3bf7c2793297200d")
    check(sha(xs)=="50bc64ee8cfbbfb6c0531e29ab428ff985506a16fe2d1d2e74656f21b54505f6")
    val p=Fixture(pixel);val x=Fixture(xs)
    val warp=p.payload(p.raw,51022);val vignette=x.payload(x.raw,51022)
    for((name,op) in listOf("Pixel 6 Pro warp" to warp,"iPhone XS vignette" to vignette)){
        NightStage3Optics.validate(op)
        for(n in op.indices)check(runCatching{NightStage3Optics.validate(op.copyOf(n))}.isFailure)
        for(at in listOf(3,7,11,15,19)){
            val v=op.copyOf();v[at]=(-1).toByte()
            check(runCatching{NightStage3Optics.validate(v)}.isFailure)
        }
        val nan=op.copyOf()
        ByteBuffer.wrap(nan).order(ByteOrder.BIG_ENDIAN).putDouble(if(op.size==88)24 else 20,Double.NaN)
        expectFailure("$name NaN"){NightStage3Optics.validate(nan)}
        val center=op.copyOf();ByteBuffer.wrap(center).order(ByteOrder.BIG_ENDIAN).putDouble(op.size-8,1.1)
        expectFailure("$name invalid optical centre"){NightStage3Optics.validate(center)}
    }
    val tangential=warp.copyOf();ByteBuffer.wrap(tangential).putDouble(24+4*8,.001)
    expectFailure("unmapped tangential warp"){NightStage3Optics.validate(tangential)}
    val fold=warp.copyOf();ByteBuffer.wrap(fold).putDouble(32,-1.5)
    expectFailure("radial fold"){NightStage3Optics.validate(fold)}
    val negative=vignette.copyOf();ByteBuffer.wrap(negative).putDouble(20,-32.0)
    expectFailure("unbounded vignette"){NightStage3Optics.validate(negative)}
    val gain=p.payload(p.raw,51009);val actual=NightGainMap.parse(gain,4080,3072)
    val allOptional=gain.copyOf()
    val op=ByteBuffer.wrap(allOptional).order(ByteOrder.BIG_ENDIAN);var at=4
    repeat(4){op.putInt(at+8,1);at+=16+op.getInt(at+12)}
    check(at==allOptional.size)
    val optional=NightGainMap.parse(allOptional,4080,3072)
    check(!optional.sameGeometry(actual))
    for(y in listOf(0,777,1535))for(xp in listOf(0,1001,2039))for(c in 0..3)
        check(actual.at(y,xp,c).toRawBits()==optional.at(y,xp,c).toRawBits())
    val badList=gain.copyOf();ByteBuffer.wrap(badList).putInt(0,5)
    expectFailure("unmapped extra opcode"){NightGainMap.parse(badList,4080,3072)}
    fun mutated(name:String,original:ByteArray=pixel,mutate:(Fixture)->Unit){
        val f=File(evidence,".canonical-parser-test-"+UUID.randomUUID()+".dng")
        try{
            val v=Fixture(original.copyOf());mutate(v);f.writeBytes(v.bytes)
            expectFailure(name){NightDngContract.inspect(NightDngContract.Sealed(f,sha(v.bytes)),allowGainMap=true,allowCanonical=true)}
        }finally{check(f.delete()||!f.exists())}
    }
    mutated("cyclic SubIFD"){v->v.b.putInt(v.location(v.root,330),v.root)}
    mutated("multiple SubIFDs"){v->v.b.putInt(v.entry(v.root,330)+4,2)}
    mutated("preview strip aliasing RAW tile"){v->v.b.putInt(v.location(v.root,273),v.b.getInt(v.location(v.raw,324)))}
    mutated("raw tile aliasing IFD"){v->v.b.putInt(v.location(v.raw,324),v.raw)}
    mutated("non-full active origin"){v->v.b.putInt(v.location(v.raw,50829),2)}
    mutated("default crop outside RAW"){v->v.b.putInt(v.location(v.raw,50719),100000)}
    mutated("root/raw noise metadata disagree"){v->v.b.putDouble(v.location(v.raw,51041),.00001)}
    mutated("warped opcode identity unknown"){v->ByteBuffer.wrap(v.bytes).putInt(v.location(v.raw,51022)+4,19)}
    mutated("zero preview width"){v->v.b.putShort(v.location(v.root,256),0)}
    mutated("scalar black count wrong",xs){v->v.b.putInt(v.entry(v.raw,50714)+4,2)}
    mutated("scalar noise count wrong",xs){v->v.b.putInt(v.entry(v.raw,51041)+4,3)}
    print("Actual two opcode payloads, all ${warp.size+vignette.size} truncations, 36 gain points, eleven mutated real containers refused. ")
    check(sha(pixel)==sha(File(root,"pixel6pro.dng").readBytes())&&sha(xs)==sha(File(root,"iphone_xs.dng").readBytes()))
    println("Both original source files unchanged.")
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Host-only public fixture validation/serialization. Never production capture.
package com.argentroom.app.camera.night
import java.io.File
import java.security.MessageDigest
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
private fun hash(f:File):String {
    val d=MessageDigest.getInstance("SHA-256"); f.inputStream().use { i->
        val b=ByteArray(65536); while(true){ val n=i.read(b);if(n<0)break;d.update(b,0,n) }
    };return d.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
}
fun main(args:Array<String>){
    require(args.size in 3..4)
    val source=File(args[0]);val out=File(args[1]);val phase=args[2];val ref=1
    val frames=source.listFiles()!!.filter{it.name.matches(Regex("payload_N[0-9]+[.]dng"))}.sortedBy{it.name}
    require(frames.size==3)
    val s=frames.map{NightDngContract.Sealed(it,hash(it))}
    check(runCatching{NightDngContract.validate(s,ref)}.isFailure)
    val all=NightDngContract.validate(s,ref,allowGainMap=true,allowCanonical=true)
    val c=all[ref];check(all.all{it.gainMap!=null})
    println("verified same RAW/calibration/exposure/optics: ${c.width}x${c.height} CFA ${c.cfa}, orientation ${c.orientation}; reference=${s[ref].sha256}")
    out.mkdirs()
    if(phase=="config"){
        val config=buildList{
            add("${c.width} ${c.height} ${s.size} $ref")
            add(c.cfa.joinToString(" "))
            add((c.black+c.white).joinToString(" "))
            add(c.noise.joinToString(" "))
            for((j,p) in frames.withIndex()){
                val raw=File(source,p.nameWithoutExtension+".raw")
                require(raw.length()==c.width.toLong()*c.height*2)
                val op=File(out,"gain-$j.opcode");op.writeBytes(all[j].gainMap!!.bytes())
                add("\"${p.absolutePath}\" \"${raw.absolutePath}\" \"${op.absolutePath}\"")
            }
        }
        File(out,"burst.txt").writeText(config.joinToString("\n",postfix="\n"));return
    }
    if(phase=="identity"){
        // Only hash-verified public fixtures, never modify an original.
        // The test-only copies get their own hashes and are removed.
        fun checkMutation(tag:Int,expect:String,change:(RandomAccessFile,Long,ByteBuffer)->Unit){
            val copy=File.createTempFile("identity-", ".dng",out)
            try{
                frames.first().copyTo(copy,overwrite=true)
                RandomAccessFile(copy,"rw").use{r->
                    val h=ByteArray(8);r.readFully(h)
                    val order=if(h[0]==73.toByte())ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
                    val off=ByteBuffer.wrap(h).order(order).getInt(4).toLong() and 0xffffffffL
                    r.seek(off); val c=ByteArray(2);r.readFully(c)
                    val count=ByteBuffer.wrap(c).order(order).short.toInt() and 65535
                    var found=false
                    for(i in 0 until count){
                        val at=off+2+12L*i; r.seek(at);val e=ByteArray(12);r.readFully(e)
                        val b=ByteBuffer.wrap(e).order(order)
                        if((b.getShort(0).toInt() and 65535)==tag){change(r,at,b);found=true;break}
                    }
                    check(found)
                }
                val changed=s.toMutableList();changed[0]=NightDngContract.Sealed(copy,hash(copy))
                val err=runCatching{NightDngContract.validate(changed,ref,allowGainMap=true,allowCanonical=true)}.exceptionOrNull()
                check(err?.message==expect){"expected $expect, got $err"}
                println("expected refusal $tag: $expect")
            }finally{check(copy.delete())}
        }
        checkMutation(50781,"invalid RawDataUniqueID"){r,at,b->
            r.seek(at+4);r.write(ByteBuffer.allocate(4).order(b.order()).putInt(15).array())
        }
        // Positive changed neutral (not malformed): still valid independent
        // source but not same calibrated burst.
        checkMutation(50728,"burst calibration changed"){r,_,b->
            check((b.getShort(2).toInt() and 65535)==5&&b.getInt(4)==3)
            val loc=b.getInt(8).toLong() and 0xffffffffL
            r.seek(loc);val q=ByteArray(4);r.readFully(q)
            val n=ByteBuffer.wrap(q).order(b.order()).int
            check(n in 1..Int.MAX_VALUE/2)
            r.seek(loc);r.write(ByteBuffer.allocate(4).order(b.order()).putInt(n+1).array())
        }
        check(s.all{hash(it.file)==it.sha256})
        return
    }
    require(phase=="serialize"&&args.size==4);val raw=File(args[3])
    val lines=File(out,"native-64.log").readLines()
    val support=Regex("supported ([0-9]+)/([0-9]+)").find(lines.first{it.contains("supported")})!!.groupValues
    val shifts=lines.filter{it.startsWith("shift ")}.map{it.substringAfter("shift ").split(",").map(String::toInt).let{a->a[0] to a[1]}}
    val receipt=NightDngContract.NativeReceipt(s.map{it.sha256},ref,c.width,c.height,support[1].toLong(),support[2].toLong(),shifts,hash(raw))
    val dst=File(out,"fused-derivative-native-code.dng")
    val der=raw.inputStream().use{NightDngContract.writeNative(s,receipt,it,dst,allowGainMap=true,allowCanonical=true)}
    check(der.algorithm==4&&hash(dst)==der.sha256)
    val originalCodes=File(source,frames[ref].nameWithoutExtension+".raw")
    val reference=File(out,"promoted-reference-native-code.dng")
    val ctrl=originalCodes.inputStream().use{NightDngContract.writeCanonicalReferenceControl(s[ref],hash(originalCodes),it,reference)}
    check(ctrl.algorithm==4&&hash(reference)==ctrl.sha256&&s.all{hash(it.file)==it.sha256})
    println("calibrated derivative ${der.sha256} / no-fusion control ${ctrl.sha256}; unchanged three originals")
}

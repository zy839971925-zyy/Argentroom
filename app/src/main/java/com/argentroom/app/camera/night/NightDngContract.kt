// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.night

import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.UUID

/**
 * Narrow ordinary Bayer burst derivative contract. Not a general DNG decoder.
 * Only a single classic TIFF raw IFD (16-bit storage, ordinary Bayer) with
 * verified unchanged calibration is admitted. Source files must be previously
 * sealed in the app's own immutable capture workspace. Never edits a source.
 * The floating temporary is in 2x2 Bayer cells RGGB-position order, not RGB.
 * Unmapped lens-shading/linearity/other opcode transforms fail closed.
 */
internal object NightDngContract {
    internal data class Sealed(val file:File,val sha256:String)
    internal data class Derived(val file:File,val sha256:String,val originals:List<String>,val reference:Int,
        val width:Int,val height:Int,val algorithm:Int=1)
    internal data class Calibration(val width:Int,val height:Int,val cfa:List<Int>,
        val black:List<Float>,val white:Float,val noise:List<Float>,
        val orientation:Int,val sourceSha:String,val gainMap:NightGainMap?=null,val canonical:Boolean=false)
    private data class Tag(val type:Int,val count:Int,val bytes:ByteArray) {
        fun same(other:Tag?)=other!=null&&type==other.type&&count==other.count&&bytes.contentEquals(other.bytes)
    }
    private data class Header(val tags:Map<Int,Tag>,val exif:Map<Int,Tag>,val order:ByteOrder,val calibration:Calibration)
    private val keep=setOf(254,256,257,258,262,271,272,274,277,284,33421,33422,50706,50707,50708,50710,50711,
        50713,50714,50717,50718,50719,50720,50721,50722,50723,50724,50727,50728,50730,50731,50732,
        50733,50734,50738,50739,50778,50779,50780,50931,50932,50936,50941,50964,50965,50829,51125)
    private val keepExif=setOf(33434,33437,34855,36864,37377,37378,37386,40960,40961,40962,40963)
    private val stable = keep + setOf(51041)
    // Storage bookkeeping and explicitly non-radiometric identity metadata
    // may be replaced/omitted. Unknown DNG calibration is not silently lost
    // in a new derivative; all source files remain intact.
    private val rawRootTags=stable+keepExif+setOf(259,270,273,278,279,282,283,296,305,306,315,322,323,324,325,
        33432,34665,36867,37398,50735,50736,50741,50781,50972,51111)
    private val forbidden=setOf(330,50712,50715,50716,51008,51009,51022,
        50933,50937,50938,50939,50940,50966,50967,50968,50969,50970,50971,50972,50973,50974,50975)
    private const val MAX_SOURCE=512L*1024*1024
    private const val MAX_METADATA=1_048_576
    private val units=mapOf(1 to 1,2 to 1,3 to 2,4 to 4,5 to 8,6 to 1,7 to 1,8 to 2,9 to 4,10 to 8,11 to 4,12 to 8,13 to 4)
    private fun need(ok:Boolean,reason:String){require(ok){reason}}
    private fun sha(bytes:ByteArray)=bytes.joinToString(""){"%02x".format(it.toInt() and 255)}
    private fun fileDigest(file:File,cancel:()->Boolean):String{
        val digest=MessageDigest.getInstance("SHA-256")
        file.inputStream().use{input->
            val block=ByteArray(65536)
            while(true){
                if(cancel())throw InterruptedException("cancelled")
                val n=input.read(block);if(n<0)break
                digest.update(block,0,n)
            }
        }
        return sha(digest.digest())
    }
    private fun Tag.numbers(order:ByteOrder,limit:Int=64):List<Double>{
        need(count in 1..limit,"numeric tag count")
        val b=ByteBuffer.wrap(bytes).order(order)
        return List(count){
            when(type){
                1->(b.get().toInt() and 255).toDouble()
                3->(b.short.toInt() and 65535).toDouble()
                4,13->(b.int.toLong() and 0xffffffffL).toDouble()
                5->(b.int.toLong() and 0xffffffffL).toDouble()/(b.int.toLong() and 0xffffffffL).toDouble()
                8->b.short.toDouble()
                9->b.int.toDouble()
                10->b.int.toDouble()/b.int.toDouble()
                11->b.float.toDouble()
                12->b.double
                else->error("numeric tag type")
            }.also{need(it.isFinite(),"invalid numeric tag")}
        }
    }
    private fun read(s:Sealed,cancel:()->Boolean,allowGainMap:Boolean=false,allowCanonical:Boolean=false):Header{
        need(s.sha256.matches(Regex("[0-9a-f]{64}"))&&s.file.isFile&&s.file.length() in 8..MAX_SOURCE,"sealed source")
        need(!Files.isSymbolicLink(s.file.toPath()),"source symlink")
        val header=RandomAccessFile(s.file,"r").use{f->
            val length=f.length()
            fun part(offset:Long,bytes:Int):ByteArray{
                need(offset>=0&&bytes>=0&&offset<=length-bytes,"TIFF range")
                val out=ByteArray(bytes);f.seek(offset);f.readFully(out);return out
            }
            val h=part(0,8)
            val order=when{
                h[0]==73.toByte()&&h[1]==73.toByte()->ByteOrder.LITTLE_ENDIAN
                h[0]==77.toByte()&&h[1]==77.toByte()->ByteOrder.BIG_ENDIAN
                else->error("TIFF byte order")
            }
            fun bb(v:ByteArray)=ByteBuffer.wrap(v).order(order)
            val first=bb(h);first.position(2)
            need(first.short.toInt()==42,"classic TIFF only")
            val root=first.int.toLong() and 0xffffffffL
            var total=0
            val metadataSpans=mutableListOf(0L to 8L)
            val seenDirectories=mutableSetOf<Long>()
            fun directory(offset:Long):Map<Int,Tag>{
                need(offset>=8&&seenDirectories.add(offset),"IFD location or cycle")
                val count=bb(part(offset,2)).short.toInt() and 65535
                need(count in 1..256,"IFD entries")
                val bytes=bb(part(offset+2,count*12+4))
                metadataSpans.add(offset to offset+2+count*12L+4)
                val tags=mutableMapOf<Int,Tag>()
                repeat(count){
                    val id=bytes.short.toInt() and 65535
                    val type=bytes.short.toInt() and 65535
                    val n=bytes.int.toLong() and 0xffffffffL
                    val storage=ByteArray(4);bytes.get(storage)
                    val size=n*(units[type]?:error("unknown TIFF tag type"))
                    // Bound every entry, not just the tags we happen to copy.
                    need(n>0&&size in 1..MAX_METADATA.toLong(),"IFD value length")
                    total+=size.toInt();need(total<=MAX_METADATA,"total metadata")
                    val data=if(size<=4)storage.copyOf(size.toInt()) else {
                        val location=bb(storage).int.toLong() and 0xffffffffL
                        val value=part(location,size.toInt())
                        metadataSpans.add(location to location+size)
                        value
                    }
                    need(tags.put(id,Tag(type,n.toInt(),data))==null,"duplicate tag")
                }
                need(bytes.int==0,"multiple IFD unsupported")
                return tags
            }
            val rootTags=directory(root)
            val previewSpans=mutableListOf<Pair<Long,Long>>()
            // The one supported canonical layout contains a small root JPEG
            // or RGB preview and exactly one complete native raw SubIFD.
            // No IFD chain, multiple RAW candidates, undocumented color
            // transforms, or offset guessing. The original is never rewritten.
            val all=if(rootTags.containsKey(330)&&allowCanonical){
                fun rn(id:Int)=requireNotNull(rootTags[id]){"missing preview tag $id"}.numbers(order)
                fun ri(id:Int)=rn(id).single().let{need(it==it.toInt().toDouble(),"preview integer");it.toInt()}
                val previewOnly=setOf(254,256,257,258,259,262,273,277,278,279,284,322,323,324,325,
                    529,530,531,532,330,34853)
                need(rootTags.keys.all{it in previewOnly||it in rawRootTags},
                    "unknown preview or shared calibration metadata")
                need(rootTags.keys.intersect(forbidden).all{it==330},"unsupported shared calibration")
                need(ri(254)==1&&ri(256) in 1..4096&&ri(257) in 1..4096&&ri(262) in setOf(2,6)&&
                    ri(277)==3&&ri(259) in setOf(1,7)&&rn(258)==listOf(8.0,8.0,8.0),"root not a unique reduced RGB preview")
                need(rootTags[330]?.type in setOf(4,13)&&rootTags[330]?.count==1,"multiple or invalid SubIFD")
                need(rootTags.keys.intersect(setOf(322,323,324,325)).isEmpty(),"unsupported tiled preview")
                val offsets=rn(273);val counts=rn(279)
                need(offsets.size==counts.size&&offsets.isNotEmpty()&&offsets.size<=64&&
                    (ri(257)+ri(278).also{need(it in 1..ri(257),"preview rows")}-1)/ri(278)==offsets.size,"preview strip coverage")
                offsets.zip(counts).forEach{(a,b)->
                    need(a==a.toLong().toDouble()&&b==b.toLong().toDouble()&&a>=8&&b>0&&a<length&&b<=length-a,
                         "preview extent")
                    previewSpans+=a.toLong() to a.toLong()+b.toLong()
                }
                need(previewSpans.sortedBy{it.first}.zipWithNext().all{(a,b)->a.second<=b.first},"preview strip overlap")
                val sub=directory(rn(330).single().toLong())
                need(sub[254]?.numbers(order)?.single()==0.0,"SubIFD not a full RAW")
                need(!sub.containsKey(330)&&!sub.containsKey(34665)&&!sub.containsKey(34853),"nested or competing metadata")
                val shared=rootTags.filterKeys{it !in previewOnly}.toMutableMap()
                for((id,tag) in sub){
                    need(shared[id]==null||tag.same(shared[id]),"shared and RAW metadata disagree: $id")
                    shared[id]=tag
                }
                shared
            }else rootTags
            val unsupported=all.keys.intersect(forbidden).filterNot{(allowGainMap&&it==51009)||(allowCanonical&&it==51022)}
            need(unsupported.isEmpty(),"unmapped RAW calibration/opcode or subIFD")
            need(all.keys.all{it in rawRootTags||(allowGainMap&&it==51009)||(allowCanonical&&it==51022)},"unknown RAW metadata")
            // DNG RawDataUniqueID is optional image identity (Byte[16]),
            // not calibration. A new fused RAW must never inherit the
            // reference image's unique identifier. The unchanged originals
            // remain bound to their independent full-file SHA-256 values.
            all[50781]?.let{need(it.type==1&&it.count==16,"invalid RawDataUniqueID")}
            fun n(id:Int)=requireNotNull(all[id]){"missing tag $id"}.numbers(order)
            fun one(id:Int)=n(id).single()
            fun int(id:Int):Int=one(id).let{need(it==it.toInt().toDouble(),"integer tag");it.toInt()}
            val w=int(256);val height=int(257)
            need(w in 256..8192&&height in 256..8192&&w%2==0&&height%2==0&&w.toLong()*height<=20_000_000,"ordinary sensor dimensions")
            need(int(258)==16&&int(262)==32803&&int(277)==1&&int(284)==1&&int(259) in setOf(1,7),"ordinary raw storage")
            val blackRepeat=all[50713]?.numbers(order)?:if(allowCanonical)listOf(1.0,1.0) else error("missing BlackLevelRepeatDim")
            need(n(33421)==listOf(2.0,2.0)&&(blackRepeat==listOf(2.0,2.0)||
                allowCanonical&&blackRepeat==listOf(1.0,1.0)),"Bayer repeat")
            if(allowCanonical){
                all[50829]?.let{need(it.numbers(order)==listOf(0.0,0.0,height.toDouble(),w.toDouble()),"non-full active area")}
                val origin=all[50719]?.numbers(order)?:listOf(0.0,0.0)
                val size=all[50720]?.numbers(order)?:listOf(w.toDouble(),height.toDouble())
                need(origin.size==2&&size.size==2&&origin.all{it>=0}&&size.all{it>0}&&
                    origin[0]+size[0]<=w&&origin[1]+size[1]<=height,"default crop outside full active area")
                all[51022]?.let{need(it.type==7,"warp type");NightStage3Optics.validate(it.bytes)}
            }
            val gain=all[51009]?.let{tag->
                need(allowGainMap&&tag.type==7,"gain map type")
                NightGainMap.parse(tag.bytes,w,height)
            }
            val cfa=n(33422).map{need(it==it.toInt().toDouble(),"CFA integer");it.toInt()}
            need(cfa in listOf(listOf(0,1,1,2),listOf(1,0,2,1),listOf(1,2,0,1),listOf(2,1,1,0))&&
                n(50710)==listOf(0.0,1.0,2.0)&&(all[50711]?.let{int(50711)==1}?:allowCanonical),"ordinary RGB Bayer")
            // A correct header/receipt cannot stand in for a full raw data
            // extent. Reject truncated or aliased storage before decoding.
            // Compressed data still requires a separate complete LibRaw unpack.
            val compression=int(259)
            val tiles=all.containsKey(324)||all.containsKey(325)
            need(!(tiles&&(all.containsKey(273)||all.containsKey(279))),"ambiguous RAW storage")
            fun ranges(id:Int)=requireNotNull(all[id]).numbers(order,32768).map{
                need(it==it.toLong().toDouble()&&it>0.0,"RAW extent integer");it.toLong()
            }
            val offsets=ranges(if(tiles)324 else 273)
            val lengths=ranges(if(tiles)325 else 279)
            val expected:Int
            if(tiles){
                val tw=int(322);val th=int(323)
                need(tw in 1..8192&&th in 1..8192,"RAW tile size")
                expected=((w+tw-1)/tw)*((height+th-1)/th)
                if(compression==1)need(lengths.all{it==tw.toLong()*th*2},"uncompressed tile length")
            }else{
                val rows=int(278);need(rows in 1..height,"RAW rows per strip")
                expected=(height+rows-1)/rows
                if(compression==1)need(lengths.withIndex().all{(i,l)->l==w.toLong()*minOf(rows,height-i*rows)*2},"uncompressed strip length")
            }
            need(expected in 1..32768&&offsets.size==expected&&lengths.size==expected,"RAW coverage")
            val spans=offsets.zip(lengths).sortedBy{it.first}
            need(spans.all{(o,l)->o>=8&&o<length&&l in 1..(length-o)}&&
                spans.zipWithNext().all{(a,b)->a.first+a.second<=b.first},"RAW extent overlap or truncation")
            need(n(50706).size==4&&n(50706).first()==1.0&&n(50707).size==4,"DNG version")
            val white=one(50717)
            val blackValues=n(50714)
            val black=if(allowCanonical&&blackRepeat==listOf(1.0,1.0)){
                need(blackValues.size==1,"scalar black level count");List(4){blackValues.single()}
            }else{need(blackRepeat==listOf(2.0,2.0)&&blackValues.size==4,"black level repeat count");blackValues}
            val noiseValues=n(51041)
            val noise=if(allowCanonical&&noiseValues.size==2)List(3){noiseValues}.flatten() else noiseValues
            val orientation=int(274)
            need(orientation in setOf(1,3,6,8)&&white in 1.0..65535.0&&
                 black.size==4&&black.all{it>=0&&it<white}&&noise.size==6&&
                 noise.withIndex().all{(i,v)->if(i%2==0)v>=0 else v>0},"RAW radiometry")
            need(n(50721).size==9&&n(50728).size==3&&n(50728).all{it>0}&&int(50778)>0,"camera colour calibration")
            // Camera2 DngCreator often places these directly in IFD0; real
            // public burst fixtures use an Exif IFD. Preserve only actual
            // basic exposure metadata, never private GPS or source identity.
            val exif=all[34665]?.numbers(order)?.single()?.let{directory(it.toLong())}.orEmpty()
            need(spans.none{(start,bytes)->(metadataSpans+previewSpans).any{(mStart,mEnd)->start<mEnd&&mStart<start+bytes}},
                "RAW payload overlaps TIFF metadata or preview")
            need(previewSpans.none{(start,end)->metadataSpans.any{(mStart,mEnd)->start<mEnd&&mStart<end}},
                "preview payload overlaps TIFF metadata")
            fun metadata(id:Int)=exif[id]?:all[id]
            val ex=keepExif.mapNotNull{id->metadata(id)?.let{id to it}}.toMap()
            for(id in listOf(33434,34855,37386)){
                val v=requireNotNull(ex[id]){"missing exposure metadata $id"}.numbers(order).single()
                need(v>0,"invalid exposure metadata")
            }
            Header(all.filterKeys{it in stable||(allowGainMap&&it==51009)||(allowCanonical&&it==51022)},ex,order,
                Calibration(w,height,cfa,black.map(Double::toFloat),white.toFloat(),noise.map(Double::toFloat),
                    orientation,s.sha256,gain,canonical=allowCanonical))
        }
        need(fileDigest(s.file,cancel)==s.sha256,"source changed")
        return header
    }
    fun inspect(s:Sealed,cancel:()->Boolean={false},allowGainMap:Boolean=false,allowCanonical:Boolean=false):Calibration=
        read(s,cancel,allowGainMap,allowCanonical).calibration
    fun validate(sources:List<Sealed>,reference:Int,cancel:()->Boolean={false},allowGainMap:Boolean=false,allowCanonical:Boolean=false):List<Calibration>{
        return validatedHeaders(sources,reference,cancel,allowGainMap,allowCanonical).map{it.calibration}
    }
    private fun validatedHeaders(sources:List<Sealed>,reference:Int,cancel:()->Boolean,allowGainMap:Boolean=false,allowCanonical:Boolean=false):List<Header>{
        need(sources.size in 3..5&&reference in sources.indices&&sources.map{it.sha256}.distinct().size==sources.size,"burst source identity")
        val h=sources.map{read(it,cancel,allowGainMap,allowCanonical)};val r=h[reference]
        for(v in h){
            need(v.order==r.order&&v.tags.keys==r.tags.keys&&v.tags.all{(id,tag)->
                (allowGainMap&&id==51009)||tag.same(r.tags[id])
            },"burst calibration changed")
            val candidate=v.calibration.gainMap;val refMap=r.calibration.gainMap
            need((candidate==null&&refMap==null)||(allowGainMap&&candidate!=null&&refMap!=null&&candidate.sameGeometry(refMap)),
                "gain grid geometry changed")
            for(id in listOf(33434,33437,34855,37386)){
                val a=v.exif[id];val b=r.exif[id]
                need((a==null&&b==null)||(a!=null&&a.same(b)),"burst exposure/optics changed")
            }
        }
        return h
    }
    private fun writeHeader(ref:Header,referenceHash:String,sourceHashes:List<String>,algorithm:Int=1):ByteArray{
        val order=ref.order;fun bytes(size:Int)=ByteBuffer.allocate(size).order(order)
        fun long(v:Int)=Tag(4,1,bytes(4).putInt(v).array())
        fun short(v:Int)=Tag(3,1,bytes(2).putShort(v.toShort()).array())
        fun ascii(v:String)=v.toByteArray(Charsets.US_ASCII).let{Tag(2,it.size+1,it.copyOf(it.size+1))}
        val c=ref.calibration
        val t=ref.tags.filterKeys{it in keep||((algorithm==3||algorithm==4)&&it==51009)||
            (algorithm==4&&it==51022)}.toMutableMap()
        need((algorithm==4)==c.canonical&&(algorithm==4||(algorithm==3)==(c.gainMap!=null)),"derivative calibration identity")
        t[259]=short(1);t[273]=long(0);t[278]=long(c.height);t[279]=long(Math.multiplyExact(Math.multiplyExact(c.width,c.height),2))
        t[270]=ascii("Argentroom Night RAW DERIVATIVE v$algorithm; reference $referenceHash; "+sourceHashes.joinToString(",")+"; NOT a camera original.")
        t[305]=ascii("Argentroom Night RAW")
        t[34665]=long(0)
        val ex=ref.exif
        val ifd0=8;val ifd1=ifd0+6+t.size*12
        val begin=(ifd1+6+ex.size*12+7) and -8
        val metadataBytes=(t.values+ex.values).sumOf{if(it.bytes.size>4)(it.bytes.size+1) and -2 else 0}
        val payload=(Math.addExact(begin,metadataBytes)+7) and -8
        need(payload in 8..MAX_METADATA,"derivative header limit")
        val out=bytes(payload);out.put(if(order==ByteOrder.LITTLE_ENDIAN)73.toByte() else 77.toByte());out.put(out.get(0))
        out.putShort(42);out.putInt(ifd0)
        var dataOffset=begin
        fun directory(offset:Int,entries:Map<Int,Tag>){
            out.position(offset);out.putShort(entries.size.toShort())
            for((id,tag) in entries.toSortedMap()){
                val value=when(id){273->long(payload);34665->long(ifd1);else->tag}
                out.putShort(id.toShort());out.putShort(value.type.toShort());out.putInt(value.count)
                if(value.bytes.size<=4)out.put(value.bytes.copyOf(4))else{
                    out.putInt(dataOffset);val previous=out.position()
                    out.position(dataOffset);out.put(value.bytes)
                    dataOffset+=(value.bytes.size+1) and -2;out.position(previous)
                }
            }
            out.putInt(0)
        }
        directory(ifd0,t);directory(ifd1,ex);need(dataOffset<=payload,"header overlap")
        return out.array()
    }
    /**
     * Scratch is the exact validated fusion result, little-endian FP32
     * normalized per Bayer cell [TL,TR,BL,BR]. Quantize only once back into
     * the reference's actual native range/black coding; no artificial 16-bit
     * promotion, no fake noise-profile or original-image digest.
     */
    fun write(sources:List<Sealed>,reference:Int,merged:Sealed,destination:File,
        cancel:()->Boolean={false},syncDirectory:(File)->Unit={dir->
            FileChannel.open(dir.toPath(),StandardOpenOption.READ).use{it.force(true)}
        }):Derived{
        val headers=validatedHeaders(sources,reference,cancel);val h=headers[reference];val c=h.calibration
        need(merged.sha256.matches(Regex("[0-9a-f]{64}"))&&merged.file.isFile&&
            merged.file.length()==c.width.toLong()*c.height*4&&!Files.isSymbolicLink(merged.file.toPath()),"merged linear scratch")
        val dir=requireNotNull(destination.parentFile);need(dir.isDirectory&&!Files.isSymbolicLink(dir.toPath())&&destination.name.endsWith(".dng"),"destination")
        need(!destination.exists()&&dir.usableSpace>=c.width.toLong()*c.height*2+MAX_METADATA,"destination occupied or insufficient storage")
        val header=writeHeader(h,c.sourceSha,sources.map{it.sha256})
        val temp=File(dir,".night-derivative-"+UUID.randomUUID()+".part")
        need(temp.createNewFile(),"exclusive derivative")
        var synced=false
        var linked=false
        try{
            val outputDigest=MessageDigest.getInstance("SHA-256");val scratchDigest=MessageDigest.getInstance("SHA-256")
            RandomAccessFile(merged.file,"r").use{input->
                FileOutputStream(temp).use{stream->
                    val output=DigestOutputStream(stream,outputDigest);output.write(header)
                    val cellBytes=ByteArray(c.width*8)
                    val cells=ByteBuffer.wrap(cellBytes).order(ByteOrder.LITTLE_ENDIAN)
                    val rows=ByteBuffer.allocate(c.width*4).order(h.order)
                    repeat(c.height/2){
                        if(cancel())throw InterruptedException("cancelled")
                        input.readFully(cellBytes);scratchDigest.update(cellBytes);cells.clear();rows.clear()
                        for(x in 0 until c.width/2){
                            repeat(4){channel->
                                val value=cells.float
                                need(value.isFinite()&&value in -1f..2f,"invalid merged code")
                                val restored=value*(c.white-c.black[channel])+c.black[channel]
                                // IEEE ties-to-even matches the reference prototype.
                                val code=Math.rint(restored.toDouble()).toInt().coerceIn(0,65535)
                                rows.putShort(((channel/2*c.width)+(x*2+channel%2))*2,code.toShort())
                            }
                        }
                        output.write(rows.array())
                    }
                    need(input.read()==-1&&sha(scratchDigest.digest())==merged.sha256,"merged scratch changed")
                    if(cancel())throw InterruptedException("cancelled")
                    output.flush();stream.fd.sync()
                }
            }
            need(temp.length()==header.size+c.width.toLong()*c.height*2,"derivative length")
            val digest=sha(outputDigest.digest())
            if(cancel())throw InterruptedException("cancelled")
            // No destination replacement, even if another writer races.
            Files.createLink(destination.toPath(),temp.toPath());linked=true
            syncDirectory(dir);synced=true
            return Derived(destination,digest,sources.map{it.sha256},reference,c.width,c.height)
        }finally{if(synced||!linked)temp.delete()}
    }

    /** Native common-scale Stage1 algorithm, never interchangeable with the
     * archived per-phase normalized research scratch in [write]. */
    internal data class NativeReceipt(
        val originals:List<String>,val reference:Int,val width:Int,val height:Int,
        val supportedCells:Long,val totalCells:Long,val shiftCells:List<Pair<Int,Int>>,
        val codeSha256:String,
    )
    fun writeNative(sources:List<Sealed>,receipt:NativeReceipt,merged:InputStream,destination:File,
        cancel:()->Boolean={false},allowGainMap:Boolean=false,allowCanonical:Boolean=false,syncDirectory:(File)->Unit={dir->
            FileChannel.open(dir.toPath(),StandardOpenOption.READ).use{it.force(true)}
        }):Derived{
        val headers=validatedHeaders(sources,receipt.reference,cancel,allowGainMap,allowCanonical)
        val h=headers[receipt.reference];val c=h.calibration
        // Explicit new derivative generation, never silently interpreted
        // as an older gain-free fused source.
        val algorithm=if(c.canonical)4 else if(c.gainMap!=null)3 else 2
        need(receipt.originals==sources.map{it.sha256}&&receipt.width==c.width&&receipt.height==c.height&&
            receipt.totalCells==c.width.toLong()*c.height/4&&receipt.supportedCells in (receipt.totalCells/10)..receipt.totalCells&&
            receipt.shiftCells.size==sources.size&&receipt.shiftCells[receipt.reference]==(0 to 0)&&
            receipt.shiftCells.all{(dy,dx)->dy in -32..32&&dx in -32..32}&&
            receipt.codeSha256.matches(Regex("[0-9a-f]{64}")),"native fusion receipt")
        return persistNativeCodes(h,receipt.originals,receipt.reference,receipt.codeSha256,merged,destination,algorithm,cancel,syncDirectory)
    }

    /** Explicit no-fusion serialization control for public single-file
     * research only. No invented capture or burst receipts are needed.
     * This is never used by the camera runtime and retains algorithm 4.
     * The untouched input SHA is rechecked by read(), then the independently
     * unpacked sensor code stream must match its supplied digest. */
    fun writeCanonicalReferenceControl(source:Sealed,codeSha:String,codes:InputStream,destination:File,
        cancel:()->Boolean={false}):Derived{
        val h=read(source,cancel,allowGainMap=true,allowCanonical=true)
        need(codeSha.matches(Regex("[0-9a-f]{64}")),"reference code digest")
        return persistNativeCodes(h,listOf(source.sha256),0,codeSha,codes,destination,4,cancel){
            FileChannel.open(it.toPath(),StandardOpenOption.READ).use{channel->channel.force(true)}
        }
    }
    private fun persistNativeCodes(h:Header,sourceIds:List<String>,reference:Int,codeSha:String,
        merged:InputStream,destination:File,algorithm:Int,cancel:()->Boolean,
        syncDirectory:(File)->Unit):Derived{
        val c=h.calibration
        val dir=requireNotNull(destination.parentFile)
        need(dir.isDirectory&&!Files.isSymbolicLink(dir.toPath())&&destination.name.endsWith(".dng"),"destination")
        val bytes=c.width.toLong()*c.height*2
        need(!destination.exists()&&dir.usableSpace>=bytes+MAX_METADATA,"destination occupied or low space")
        val header=writeHeader(h,c.sourceSha,sourceIds,algorithm=algorithm)
        val temp=File(dir,".night-derivative-"+UUID.randomUUID()+".part")
        need(temp.createNewFile(),"exclusive derivative")
        var synced=false;var linked=false
        try{
            val outputDigest=MessageDigest.getInstance("SHA-256");val scratchDigest=MessageDigest.getInstance("SHA-256")
            FileOutputStream(temp).use{stream->
                val output=DigestOutputStream(stream,outputDigest);output.write(header)
                val row=ByteArray(c.width*2)
                repeat(c.height){
                    if(cancel())throw InterruptedException("cancelled")
                    var filled=0
                    while(filled<row.size){
                        val n=merged.read(row,filled,row.size-filled);need(n>0,"short native scratch");filled+=n
                    }
                    scratchDigest.update(row)
                    if(h.order==ByteOrder.BIG_ENDIAN){
                        for(x in row.indices step 2){val v=row[x];row[x]=row[x+1];row[x+1]=v}
                    }
                    output.write(row)
                }
                need(merged.read()==-1&&sha(scratchDigest.digest())==codeSha,"native scratch changed")
                if(cancel())throw InterruptedException("cancelled")
                output.flush();stream.fd.sync()
            }
            need(temp.length()==header.size+bytes,"native derivative length")
            if(cancel())throw InterruptedException("cancelled")
            val digest=sha(outputDigest.digest())
            Files.createLink(destination.toPath(),temp.toPath());linked=true
            syncDirectory(dir);synced=true
            return Derived(destination,digest,sourceIds,reference,c.width,c.height,algorithm=algorithm)
        }finally{if(synced||!linked)temp.delete()}
    }

}

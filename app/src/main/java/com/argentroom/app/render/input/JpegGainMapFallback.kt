// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.render

import android.content.Context
import android.net.Uri
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Gainmap
import androidx.annotation.RequiresApi
import java.io.InputStream
import java.io.StringReader
import java.util.concurrent.CancellationException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import kotlin.math.abs
import kotlin.math.pow

/**
 * Narrow JPEG/R repair for platform codecs that decode the primary JPEG
 * but omit its Gainmap. Supports the real legacy Google/Adobe scalar XMP
 * SDR-base + one MPF grayscale gain JPEG only. Unknown ISO or alternative
 * primary spaces, multi-image arrangements and malformed metadata cannot
 * become a claimed HDR reconstruction. No file or camera original changes.
 */
internal object JpegGainMapFallback {
    const val HEADER_LIMIT=256*1024
    private const val MAX_GAIN_BYTES=8*1024*1024
    private const val MAX_SNAPSHOT_BYTES=24*1024*1024
    private const val MAX_GAIN_PIXELS=2*1024*1024
    private const val MAX_OFFSET=128L*1024*1024
    private val XMP="http://ns.adobe.com/xap/1.0/\u0000".encodeToByteArray()
    private const val ITEM_NS="http://ns.google.com/photos/1.0/container/item/"
    private const val CONTAINER_NS="http://ns.google.com/photos/1.0/container/"
    private const val HDR_NS="http://ns.adobe.com/hdr-gain-map/1.0/"
    private val EXTENDED_XMP="http://ns.adobe.com/xmp/extension/\u0000".encodeToByteArray()
    private val ISO="urn:iso:std:iso:ts:21496:-1\u0000".encodeToByteArray()
    private val MPF=byteArrayOf(0x4d,0x50,0x46,0)
    private val ICC="ICC_PROFILE\u0000".encodeToByteArray()
    internal data class Location(val offset:Long,val size:Int)
    internal data class Header(
        val advertised:Boolean=false,val location:Location?=null,
        val scalarXmp:String?=null,val componentCount:Int?=null,
        val containsIcc:Boolean=false,val containsIso:Boolean=false,
        val mpfAux:Location?=null,val isoPayload:ByteArray?=null,
        val containsExtendedXmp:Boolean=false,
    )

    private class Reader(val stream:InputStream){
        var pos=0;private set
        fun u8():Int{
            require(pos<HEADER_LIMIT){"JPEG header limit"}
            val b=stream.read();require(b>=0){"truncated JPEG header"};pos++;return b
        }
        fun data(n:Int):ByteArray{
            require(n>=0&&n<=HEADER_LIMIT-pos){"JPEG segment limit"}
            val out=ByteArray(n);var done=0
            while(done<n){val got=stream.read(out,done,n-done);require(got>0);done+=got;pos+=got}
            return out
        }
        fun discard(n:Int){
            require(n>=0&&n<=HEADER_LIMIT-pos)
            // Read rather than seek so BufferedInputStream.mark/reset remains
            // valid even for a non-seekable SAF provider.
            val temp=ByteArray(minOf(n,4096));var left=n
            while(left>0){val got=stream.read(temp,0,minOf(left,temp.size));require(got>0);left-=got;pos+=got}
        }
    }
    private fun ByteArray.begins(prefix:ByteArray)=size>=prefix.size&&prefix.indices.all{this[it]==prefix[it]}

    /** Read only complete marker segments before the first scan. The caller
     * may reset the marked stream and use it for normal BitmapFactory bounds. */
    fun inspect(input:InputStream):Header {
        var advertised=false
        return runCatching{
        val r=Reader(input);if(r.u8()!=255||r.u8()!=216)return Header()
        var location:Location?=null;var mpfSeen=false
        var xmp:String?=null;var components:Int?=null;var icc=false;var iso:ByteArray?=null;var extendedXmp=false
        while(true){
            require(r.u8()==255);var marker=r.u8();while(marker==255)marker=r.u8()
            if(marker==0xda||marker==0xd9)break
            require(marker!=0&&marker!=0xd8&&marker !in 0xd0..0xd7)
            val n=(r.u8() shl 8 or r.u8())-2;require(n>=0)
            val start=r.pos.toLong()
            val sof=marker in 0xc0..0xcf&&marker !in listOf(0xc4,0xc8,0xcc)
            if(marker==0xe1||marker==0xe2||sof){
                val data=r.data(n)
                if(marker==0xe1&&data.begins(EXTENDED_XMP))extendedXmp=true
                if(marker==0xe1&&data.begins(XMP)){
                    val value=data.copyOfRange(XMP.size,data.size).decodeToString(throwOnInvalidSequence=true)
                    if(value.contains(HDR_NS)){
                        advertised=true
                        require(xmp==null){"duplicate HDR XMP"}
                        xmp=value
                    }
                }
                if(marker==0xe2){
                    if(data.begins(ICC))icc=true
                    if(data.begins(ISO)){
                        advertised=true
                        require(iso==null){"duplicate ISO gain metadata"}
                        iso=data.copyOfRange(ISO.size,data.size)
                    }
                    if(data.begins(MPF)){
                        require(!mpfSeen){"duplicate MPF"}
                        mpfSeen=true;location=parseMpf(data,start)
                    }
                }
                if(sof){
                    require(components==null&&data.size>=6)
                    components=data[5].toInt() and 255
                }
            }else r.discard(n)
        }
        // Only an explicitly declared gain-map auxiliary may be interpreted.
        // A random MPO second image or ISO-only metadata is not this subset.
        val primaryXmp=xmp
        val selected=location.takeIf{iso==null&&advertised&&primaryXmp!=null&&declaredGainSize(primaryXmp)==it?.size}
        Header(advertised,selected,xmp,components,icc,iso!=null,location,iso,extendedXmp)
        }.getOrElse{Header(advertised=advertised)}
    }

    private fun xmlParser(xmp:String):XmlPullParser {
        require(!xmp.contains("<!DOCTYPE",ignoreCase=true)&&!xmp.contains("<!ENTITY",ignoreCase=true))
        val parser=XmlPullParserFactory.newInstance().apply{isNamespaceAware=true}.newPullParser()
        // KXmlParser implementations on older Android may reject setting an
        // already-disabled unsupported feature. Confirm it is disabled; do
        // not accept an implementation which processes document declarations.
        if(parser.getFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL))
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL,false)
        require(!parser.getFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL))
        parser.setInput(StringReader(xmp))
        return parser
    }

    private fun declaredGainSize(xmp:String):Int?=runCatching{
        val parser=xmlParser(xmp)
        val items=ArrayList<Pair<String,Int?>>(2)
        var version:String?=null;var direction:String?=null
        var directoryDepth=0;var directories=0
        while(parser.eventType!=XmlPullParser.END_DOCUMENT){
            require(parser.depth<=32&&parser.eventType!=XmlPullParser.DOCDECL&&parser.eventType!=XmlPullParser.ENTITY_REF)
            if(parser.eventType==XmlPullParser.START_TAG){
                require(parser.namespace!=HDR_NS)
                for(i in 0 until parser.attributeCount)if(parser.getAttributeNamespace(i)==HDR_NS){
                    when(parser.getAttributeName(i)){
                        "Version"->{require(version==null);version=parser.getAttributeValue(i)}
                        "BaseRenditionIsHDR"->{require(direction==null);direction=parser.getAttributeValue(i)}
                        else->error("unexpected primary gain metadata")
                    }
                }
                if(parser.namespace==CONTAINER_NS&&parser.name=="Directory"){
                    require(++directories==1);directoryDepth=parser.depth
                }
                if(parser.namespace==CONTAINER_NS&&parser.name=="Item"){
                    require(directoryDepth>0&&parser.depth>directoryDepth&&items.size<2)
                    require(parser.getAttributeValue(ITEM_NS,"Mime")=="image/jpeg")
                    val semantic=requireNotNull(parser.getAttributeValue(ITEM_NS,"Semantic"))
                    val size=parser.getAttributeValue(ITEM_NS,"Length")?.let{requireNotNull(it.toIntOrNull())}
                    items.add(semantic to size)
                }
            }else if(parser.eventType==XmlPullParser.END_TAG&&parser.depth==directoryDepth){directoryDepth=0}
            parser.nextToken()
        }
        require(version=="1.0"&&direction?.lowercase() in listOf(null,"false")&&items.size==2&&directories==1&&items[0].first=="Primary"&&
            (items[0].second==null||items[0].second==0)&&items[1].first=="GainMap")
        requireNotNull(items[1].second).also{require(it in 4..MAX_GAIN_BYTES)}
    }.getOrNull()

    /** Bounded, single-open compressed snapshot. An unknown-length stream is
     * not safe to duplicate at large sizes, so let its normal decoder decide.
     * Cancellation is not converted to an SDR success. */
    fun snapshot(ctx:Context,uri:Uri,isCancelled:()->Boolean):ByteArray?=try{
        ctx.contentResolver.openAssetFileDescriptor(uri,"r")?.use{afd->
            val length=afd.length
            if(length !in 1L..MAX_SNAPSHOT_BYTES.toLong())return null
            val memory=Runtime.getRuntime()
            val free=memory.maxMemory()-(memory.totalMemory()-memory.freeMemory())
            if(free<length+20L*1024*1024)return null
            val bytes=ByteArray(length.toInt())
            afd.createInputStream().use{input->
                var done=0
                while(done<bytes.size){
                    if(isCancelled())throw CancellationException()
                    val got=input.read(bytes,done,minOf(64*1024,bytes.size-done))
                    require(got>0);done+=got
                }
                require(input.read()==-1)
            }
            bytes
        }
    }catch(cancelled:CancellationException){throw cancelled}
    catch(_:Exception){null}catch(_:OutOfMemoryError){null}

    private fun parseMpf(bytes:ByteArray,absolutePayload:Long):Location?=runCatching{
        require(bytes.size>=12&&bytes.begins(MPF))
        val tiff=ByteBuffer.wrap(bytes,4,bytes.size-4).slice()
        val order=when{
            tiff.get(0)==0x49.toByte()&&tiff.get(1)==0x49.toByte()->ByteOrder.LITTLE_ENDIAN
            tiff.get(0)==0x4d.toByte()&&tiff.get(1)==0x4d.toByte()->ByteOrder.BIG_ENDIAN
            else->return null
        }
        tiff.order(order)
        fun u16(p:Int)=tiff.getShort(p).toInt() and 0xffff
        fun u32(p:Int)=tiff.getInt(p).toLong() and 0xffffffffL
        require(u16(2)==42)
        val ifd=u32(4);require(ifd>=8&&ifd+2<=tiff.limit())
        val count=u16(ifd.toInt());require(count in 1..64&&ifd+2+count*12L+4<=tiff.limit())
        var images:Long?=null;var entries:Long?=null
        for(i in 0 until count){
            val pos=ifd.toInt()+2+i*12
            when(u16(pos)){
                0xb001->{require(images==null&&u16(pos+2)==4&&u32(pos+4)==1L);images=u32(pos+8)}
                0xb002->{require(entries==null&&u16(pos+2)==7&&u32(pos+4)==32L);entries=u32(pos+8)}
            }
        }
        require(images==2L)
        val e=requireNotNull(entries);require(e>=8&&e+32<=tiff.limit())
        val p=e.toInt()
        val primarySize=u32(p+4);require(primarySize>0&&u32(p+8)==0L)
        val gainSize=u32(p+20);val relative=u32(p+24)
        val offset=absolutePayload+4L+relative
        require(relative>0&&gainSize in 4L..MAX_GAIN_BYTES.toLong()&&offset in 1L..MAX_OFFSET)
        require(offset>=primarySize&&offset-primarySize<=1024L*1024)
        require(offset+gainSize<=MAX_OFFSET+MAX_GAIN_BYTES)
        // Dependent-parent/child references are outside our two-image subset.
        require(u16(p+12)==0&&u16(p+14)==0&&u16(p+28)==0&&u16(p+30)==0)
        Location(offset,gainSize.toInt())
    }.getOrNull()

    private data class Scalar(
        val rMin:Float,val rMax:Float,val decodeGamma:Float,
        val epsSdr:Float,val epsHdr:Float,val capMin:Float,val capMax:Float,
    )

    private fun scalar(xmp:String):Scalar?=runCatching{
        // The XML input is one ≤64 KiB APP1 marker. No DTD or entity
        // expansion, and reject nested HDR fields (array / unsupported types).
        val parser=xmlParser(xmp)
        val values=HashMap<String,String>()
        val allowed=setOf("Version","GainMapMin","GainMapMax","Gamma","OffsetSDR","OffsetHDR",
            "HDRCapacityMin","HDRCapacityMax","BaseRenditionIsHDR")
        while(parser.eventType!=XmlPullParser.END_DOCUMENT){
            if(parser.depth>32||parser.eventType==XmlPullParser.DOCDECL||parser.eventType==XmlPullParser.ENTITY_REF)return null
            if(parser.eventType==XmlPullParser.START_TAG){
                require(parser.namespace!=HDR_NS)
                for(i in 0 until parser.attributeCount)if(parser.getAttributeNamespace(i)==HDR_NS){
                    val key=parser.getAttributeName(i)
                    require(key in allowed&&values.put(key,parser.getAttributeValue(i))==null)
                }
            }
            parser.nextToken()
        }
        require(values["Version"]=="1.0"&&values["BaseRenditionIsHDR"]?.lowercase() in listOf(null,"false"))
        fun value(key:String,default:Double?=null):Double{
            val text=values[key]
            val v=if(text==null)requireNotNull(default) else requireNotNull(text.toDoubleOrNull())
            require(v.isFinite());return v
        }
        val lo=value("GainMapMin",0.0);val hi=value("GainMapMax")
        val gm=value("Gamma",1.0)
        val epsSdr=value("OffsetSDR");val epsHdr=value("OffsetHDR")
        val capLo=value("HDRCapacityMin",0.0);val capHi=value("HDRCapacityMax")
        require(lo in -12.0..6.0&&hi in lo..6.0&&gm in .1..10.0)
        require(epsSdr in 0.0..1.0&&epsHdr in 0.0..1.0&&capLo in 0.0..6.0&&capHi in capLo..6.0)
        // XMP Gamma is the encoding power; Android Gainmap.setGamma expects
        // the decoding power (libultrahdr applies pow(encoded, 1/gamma)).
        val result=Scalar(2.0.pow(lo).toFloat(),2.0.pow(hi).toFloat(),(1.0/gm).toFloat(),
            epsSdr.toFloat(),epsHdr.toFloat(),2.0.pow(capLo).toFloat(),2.0.pow(capHi).toFloat())
        if(result.capMax<=1.001f||result.rMax<=1.001f&&result.rMin>=.999f)return null
        result
    }.getOrNull()

    /**
     * On API 34–35 the framework Gainmap exposes neither direction nor the
     * alternative rendition chromaticities. Require a compatible source
     * declaration from the SAME compressed bytes decoded by the codec. This
     * does not establish that a gain plane actually decoded: the caller also
     * has to successfully extract the framework plane, or repair the
     * strictly supported legacy grayscale subset below.
     */
    fun nativeForwardBaseGamut(source:ByteArray,header:Header):Boolean=runCatching{
        val loc=header.mpfAux?:return false
        require(header.advertised)
        val start=loc.offset.toInt()
        require(start>=2&&loc.offset+loc.size==source.size.toLong())
        require(source[start-2]==0xff.toByte()&&source[start-1]==0xd9.toByte())
        require(source[start]==0xff.toByte()&&source[start+1]==0xd8.toByte()&&
            source[source.size-2]==0xff.toByte()&&source.last()==0xd9.toByte())
        val aux=inspect(java.io.ByteArrayInputStream(source,start,loc.size))
        require(aux.componentCount in listOf(1,3)&&!aux.containsExtendedXmp)
        if(header.containsIso||aux.containsIso){
            require(GainmapIsoContract.primary(header.isoPayload))
            val count=GainmapIsoContract.forwardBaseChannels(aux.isoPayload)?:return false
            // Three-channel gain cannot be reconstructed from a mono JPEG.
            require(count==1||aux.componentCount==3)
            // If both formats are present, neither can contradict the other.
            // The official ISO writer can preserve the original auxiliary
            // XMP even when it removes the primary's legacy directory.
            // Validate whichever declarations actually survive, do not
            // invent a missing legacy document or disregard a contradiction.
            if(header.scalarXmp!=null)require(declaredGainSize(header.scalarXmp)==loc.size)
            if(aux.scalarXmp!=null)require(scalar(aux.scalarXmp)!=null&&!aux.containsIcc)
        }else{
            require(header.location==loc&&aux.scalarXmp!=null&&scalar(aux.scalarXmp)!=null)
            require(!aux.containsIcc)
        }
        true
    }.getOrDefault(false)

    /** Read only the authenticated location from the same immutable source bytes;
     * never parse another image as the primary or inflate its bytes. */
    @RequiresApi(34)
    fun attach(source:ByteArray,header:Header,base:Bitmap):Bitmap?=runCatching{
        val loc=header.location?:return null
        if(base.isRecycled||base.hasGainmap()||!header.advertised||
            base.config!=Bitmap.Config.ARGB_8888||base.hasAlpha())return null
        val cs=base.colorSpace?:return null
        // Limit manual ICC handling to the actual recognised Display P3
        // profile. An unrecognised embedded ICC could already have been
        // clipped into sRGB by the platform; don't apply gain in that wrong
        // space. The normal framework gainmap route remains available.
        val standardP3=android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.DISPLAY_P3)
        val standardSrgb=android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB)
        if(header.containsIcc){if(cs!=standardP3||BitmapInputProfile.table(cs)==null)return null}
        else if(cs!=standardSrgb)return null
        val start=loc.offset.toInt();require(start>=2&&loc.offset+loc.size==source.size.toLong())
        require(source[start-2]==0xff.toByte()&&source[start-1]==0xd9.toByte())
        require(source[start]==0xff.toByte()&&source[start+1]==0xd8.toByte()&&
            source[source.size-2]==0xff.toByte()&&source.last()==0xd9.toByte())
        val jpeg=source.copyOfRange(start,source.size)
        val gainHeader=inspect(jpeg.inputStream())
        // Scalar grayscale source only. No gamut-dependent RGB gain maps,
        // alternate HDR-intent color space or hidden colour profile.
        require(gainHeader.componentCount==1&&!gainHeader.containsIcc&&!gainHeader.containsIso)
        val data=scalar(requireNotNull(gainHeader.scalarXmp))?:return null
        val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeByteArray(jpeg,0,jpeg.size,bounds)
        val w=bounds.outWidth;val h=bounds.outHeight
        require(w>0&&h>0&&w.toLong()*h<=MAX_GAIN_PIXELS&&w<=4096&&h<=4096)
        require(abs(w.toDouble()/h/(base.width.toDouble()/base.height)-1.0)<.05)
        val memory=Runtime.getRuntime()
        val free=memory.maxMemory()-(memory.totalMemory()-memory.freeMemory())
        require(free>w.toLong()*h*16+8L*1024*1024)
        val gray=BitmapFactory.decodeByteArray(jpeg,0,jpeg.size,BitmapFactory.Options().apply{inPreferredConfig=Bitmap.Config.ARGB_8888})
            ?:return null
        val gain=try{
            require(gray.width==w&&gray.height==h&&gray.config==Bitmap.Config.ARGB_8888)
            val packed=ByteBuffer.allocate(gray.byteCount);gray.copyPixelsToBuffer(packed)
            // A grayscale JPEG is one scalar gain, not colour. Preserve its
            // actual decoded sample code in ALPHA_8, enabling the existing
            // single-channel gain-plane path without three RGB reconstructions.
            val mono=Bitmap.createBitmap(w,h,Bitmap.Config.ALPHA_8)
            try{
                val bytes=ByteArray(mono.byteCount);val rgba=packed.array()
                for(y in 0 until h)for(x in 0 until w){
                    val p=y*gray.rowBytes+x*4
                    require(rgba[p]==rgba[p+1]&&rgba[p]==rgba[p+2]&&(rgba[p+3].toInt() and 255)==255)
                    bytes[y*mono.rowBytes+x]=rgba[p]
                }
                mono.copyPixelsFromBuffer(ByteBuffer.wrap(bytes));mono
            }catch(failure:Throwable){mono.recycle();throw failure}
        }finally{gray.recycle()}
        try{
            val m=Gainmap(gain)
            m.setRatioMin(data.rMin,data.rMin,data.rMin);m.setRatioMax(data.rMax,data.rMax,data.rMax)
            m.setGamma(data.decodeGamma,data.decodeGamma,data.decodeGamma)
            m.setEpsilonSdr(data.epsSdr,data.epsSdr,data.epsSdr);m.setEpsilonHdr(data.epsHdr,data.epsHdr,data.epsHdr)
            m.minDisplayRatioForHdrTransition=data.capMin;m.displayRatioForFullHdr=data.capMax
            base.gainmap=m
            require(base.hasGainmap())
            gain // ownership transferred to caller until source is recycled
        }catch(failure:Throwable){
            runCatching{base.gainmap=null}
            gain.recycle();throw failure
        }
    }.getOrNull()
}

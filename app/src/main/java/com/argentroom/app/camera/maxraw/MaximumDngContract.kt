// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.maxraw

import java.io.File
import java.io.RandomAccessFile

/** Small, bounded TIFF-directory inspection of our *own* fresh DngCreator
 * file, not an image decoder. A grouped-sensor experiment can only publish a
 * DNG whose actual raw IFD has the expected full-size, uncompressed 16-bit
 * 2×2 Bayer CFA and in-range strip/tile payload. Missing/ambiguous metadata is
 * a capture failure, never repaired by guessing or writing different tags. */
internal fun verifyMaximumBayerDng(file: File, size: RawSize, expectedPattern: List<Int>,
    normal: NativeRawMode.Normal? = null,
    maximum: MaximumDngExpectation? = null): Boolean = runCatching {
    require(normal == null || maximum == null)
    require(maximum == null || (maximum.geometry.admits(size) && maximum.orientation in setOf(1,3,6,8) &&
        maximum.focalMm.isFinite() && maximum.focalMm>0f))
    require(size.valid && expectedPattern.size == 4 && expectedPattern.sorted() == listOf(0,1,1,2))
    RandomAccessFile(file,"r").use { f ->
        val length = f.length()
        require(length >= 8L)
        val order = f.readUnsignedShort()
        require(order == 0x4949 || order == 0x4d4d)
        val little = order == 0x4949
        fun short(): Int = f.readUnsignedShort().let { if (little) java.lang.Short.reverseBytes(it.toShort()).toInt() and 0xffff else it }
        fun long(): Long = f.readInt().let { (if (little) Integer.reverseBytes(it) else it).toLong() and 0xffffffffL }
        fun seek(offset: Long, bytes: Long) {
            check(offset in 0..length && bytes in 0..(length-offset))
            f.seek(offset)
        }
        data class T(val type: Int,val count: Long,val data: Long)
        fun values(t: T?, allowedCount: Int): List<Long> {
            if (t == null) return emptyList()
            val width = when(t.type) { 1 -> 1; 3 -> 2; 4,13 -> 4; else -> error("TIFF tag type") }
            check(t.count in 1L..allowedCount.toLong())
            val bytes = t.count*width
            seek(t.data,4)
            val start = if(bytes <= 4) t.data else long()
            seek(start,bytes)
            return List(t.count.toInt()) { when(width) { 1 -> f.readUnsignedByte().toLong(); 2 -> short().toLong(); else -> long() } }
        }
        require(short() == 42)
        val pending=ArrayDeque<Long>(); pending.add(long())
        val visited=mutableSetOf<Long>()
        var dngVersion=false
        var matches=0
        val keys=setOf(256,257,258,259,262,273,279,324,325,330,33421,33422,50706) +
            (if (normal == null && maximum == null) emptySet() else setOf(274,37386,50719,50720,50829)) +
            (if (maximum == null) emptySet() else setOf(277,278,284))
        while(pending.isNotEmpty()) {
            val offset=pending.removeFirst()
            if(offset==0L || !visited.add(offset)) continue
            require(visited.size<=12)
            seek(offset,2)
            val count=short()
            require(count<=1024)
            seek(offset+2,count*12L+4)
            val tags=mutableMapOf<Int,T>()
            repeat(count) {
                val tag=short();val type=short();val n=long();val pos=f.filePointer
                if (tag in keys) check(tags.put(tag,T(type,n,pos))==null)
                f.seek(pos+4)
            }
            val next=long()
            if(next != 0L) pending.add(next)
            values(tags[330],8).forEach { if(it!=0L) pending.add(it) }
            if(tags.containsKey(50706)) dngVersion=values(tags[50706],4).let { it.size==4 && it[0]==1L }
            fun one(tag:Int):Long?=values(tags[tag],1).singleOrNull()
            if(one(262)!=32803L || one(256)!=size.width.toLong() || one(257)!=size.height.toLong()) continue
            if(one(258)!=16L || (one(259) ?: 1L)!=1L ||
                values(tags[33421],2)!=listOf(2L,2L) || values(tags[33422],4)!=expectedPattern.map(Int::toLong)) continue
            if (normal != null || maximum != null) {
                // Our unthumbnailed DngCreator writes Orientation and the focal
                // RATIONAL in IFD0. Reject ambiguous or already cropped output.
                val orientation = normal?.exif ?: requireNotNull(maximum).orientation
                val focalMm = normal?.lens?.focalMm ?: requireNotNull(maximum).focalMm
                check(visited.size == 1 && one(274) == orientation.toLong())
                val focal = requireNotNull(tags[37386])
                check(focal.type == 5 && focal.count == 1L)
                seek(focal.data,4)
                seek(long(),8)
                val numerator = long()
                val denominator = long()
                check(denominator > 0 && kotlin.math.abs(numerator.toDouble()/denominator-focalMm) < .061)
                val pre = normal?.lens?.pre ?: requireNotNull(maximum).geometry.preSize
                val active = values(tags[50829],4)
                if (maximum != null) {
                    check(active == requireNotNull(maximum.geometry.activeArea(size)))
                } else {
                    check(active.size == 4 && active[2] <= size.height && active[3] <= size.width &&
                        active[2]-active[0] == pre.height.toLong() && active[3]-active[1] == pre.width.toLong())
                }
                val origin = values(tags[50719],2)
                val crop = values(tags[50720],2)
                check(origin.size == 2 && crop.size == 2)
                // Android's standard interpolation border is 8 pixels per edge.
                check(origin.all { it <= 8 } && crop[0]+2*origin[0] == pre.width.toLong() &&
                    crop[1]+2*origin[1] == pre.height.toLong())
            }
            val tile=tags.containsKey(324)
            val starts=values(tags[if(tile)324 else 273],if (normal == null && maximum == null) 4096 else 32768)
            val counts=values(tags[if(tile)325 else 279],if (normal == null && maximum == null) 4096 else 32768)
            if(starts.isEmpty() || starts.size!=counts.size || counts.sum()<size.pixels*2L ||
                starts.zip(counts).any { (start,n) -> start !in 8L..length || n !in 1L..(length-start) }) continue
            if (maximum != null) {
                // Our AOSP uncompressed RAW16 capture writes complete strips,
                // not an ISP-processed tile or packed RAW10/12 payload.
                check(!tile && !tags.containsKey(325) && one(277)==1L && one(284)==1L)
                val rows = requireNotNull(one(278))
                check(rows in 1L..size.height.toLong())
                check(counts.size.toLong() == (size.height.toLong()+rows-1)/rows)
                check(counts.withIndex().all { (index, bytes) ->
                    bytes == minOf(rows,size.height.toLong()-index*rows)*size.width*2L
                })
            }
            // An oversized sum does not prove distinct coverage. Do not
            // count the same physical bytes twice through aliased strips.
            val spans = starts.zip(counts).sortedBy { it.first }
            if (spans.zipWithNext().any { (a,b) -> a.first + a.second > b.first }) continue
            matches++
        }
        dngVersion && matches==1
    }
}.getOrDefault(false)

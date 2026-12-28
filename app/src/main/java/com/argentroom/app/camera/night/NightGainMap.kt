// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.night

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Strict research-only DNG 1.3 four-phase OpcodeList2 interpretation. The
 * full raw sensor is a single plane, and each non-overlapping opcode uses
 * row/column pitch 2. Unknown flags, other opcodes and geometry fail closed.
 * Runtime passes a copy of these exact bytes to a separate native validator.
 */
internal class NightGainMap private constructor(private val opcode:ByteArray,
    val width:Int,val height:Int,private val planes:List<Plane>){
    private data class Plane(val flags:Long,val top:Int,val left:Int,val bottom:Int,val right:Int,
        val rows:Int,val cols:Int,val sy:Double,val sx:Double,val oy:Double,val ox:Double,val gain:FloatArray){
        fun sameGeometry(other:Plane)=flags==other.flags&&top==other.top&&left==other.left&&bottom==other.bottom&&right==other.right&&
            rows==other.rows&&cols==other.cols&&sy==other.sy&&sx==other.sx&&oy==other.oy&&ox==other.ox
        fun at(y:Int,x:Int,width:Int,height:Int):Float{
            val py=2*y+top;val px=2*x+left
            if(py>=bottom||px>=right)return 1f
            val v=(((py+.5)/height-oy)/sy).coerceIn(0.0,rows-1.0)
            val h=(((px+.5)/width-ox)/sx).coerceIn(0.0,cols-1.0)
            val vi=v.toInt();val hi=h.toInt();val vj=minOf(vi+1,rows-1);val hj=minOf(hi+1,cols-1)
            val vt=v-vi;val ht=h-hi
            val l=(1-vt)*gain[vi*cols+hi]+vt*gain[vj*cols+hi]
            val r=(1-vt)*gain[vi*cols+hj]+vt*gain[vj*cols+hj]
            return ((1-ht)*l+ht*r).toFloat()
        }
    }
    fun bytes():ByteArray=opcode.copyOf()
    fun sameGeometry(other:NightGainMap)=width==other.width&&height==other.height&&
        planes.zip(other.planes).all{(a,b)->a.sameGeometry(b)}
    fun at(y:Int,x:Int,phase:Int):Float{
        require(y in 0 until height/2&&x in 0 until width/2&&phase in 0..3)
        return planes[phase].at(y,x,width,height)
    }
    companion object{
        fun parse(payload:ByteArray,width:Int,height:Int):NightGainMap{
            require(width in 256..8192&&height in 256..8192&&width%2==0&&height%2==0&&
                width.toLong()*height<=20_000_000L&&payload.size in 4..131072)
            val immutable=payload.copyOf();val b=ByteBuffer.wrap(immutable).order(ByteOrder.BIG_ENDIAN)
            fun u():Long=b.int.toLong() and 0xffffffffL
            require(u()==4L)
            val maps=arrayOfNulls<Plane>(4)
            repeat(4){
                require(u()==9L&&u()==0x01030000L){"unsupported gain opcode"}
                val flags=u();require(flags in 0L..1L){"unsupported gain flags"}
                val size=u();require(size in 76L..b.remaining().toLong())
                val end=b.position()+size.toInt()
                val top=u();val left=u();val bottom=u();val right=u()
                val plane=u();val count=u();val yp=u();val xp=u()
                require(top in 0L..1L&&left in 0L..1L&&bottom in (height-1).toLong()..height.toLong()&&
                    right in (width-1).toLong()..width.toLong()&&plane==0L&&count==1L&&yp==2L&&xp==2L)
                val rows=u();val cols=u()
                val sy=b.double;val sx=b.double;val oy=b.double;val ox=b.double
                require(u()==1L&&rows in 1L..64L&&cols in 1L..64L&&size==76+4*rows*cols)
                require(listOf(sy,sx).all{it.isFinite()&&it in 1e-6..2.0}&&
                    listOf(oy,ox).all{it.isFinite()&&kotlin.math.abs(it)<=2.0})
                val phase=(top*2+left).toInt();require(maps[phase]==null)
                val values=FloatArray((rows*cols).toInt()){
                    b.float.also{v->require(v.isFinite()&&v in 1f..16f)}
                }
                require(b.position()==end)
                maps[phase]=Plane(flags,top.toInt(),left.toInt(),bottom.toInt(),right.toInt(),rows.toInt(),cols.toInt(),sy,sx,oy,ox,values)
            }
            require(!b.hasRemaining()&&maps.all{it!=null})
            return NightGainMap(immutable,width,height,maps.map{requireNotNull(it)})
        }
    }
}

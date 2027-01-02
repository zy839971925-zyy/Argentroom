package com.argentroom.app.editor
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.awt.image.BufferedImage
import java.awt.RenderingHints
import javax.imageio.ImageIO
import kotlin.math.*
import kotlinx.coroutines.runBlocking

fun main(args:Array<String>)=runBlocking {
    val dir=File(args.single())
    val embedded=ImageIO.read(dir.resolve("embedded.jpg"))
    val jpeg=BufferedImage(512,(512.0*embedded.height/embedded.width).roundToInt(),BufferedImage.TYPE_INT_RGB)
    jpeg.createGraphics().also{g->g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);g.drawImage(embedded,0,0,jpeg.width,jpeg.height,null);g.dispose()}
    val target=checkNotNull(sampleReferenceBrightness(jpeg.width,jpeg.height){i,c->
        ((jpeg.getRGB(i%jpeg.width,i/jpeg.width) shr (16-8*c)) and 255)/255.0
    })
    for(mode in 0..2){
        val results=dir.listFiles()!!.mapNotNull {
            val match=Regex("mode${mode}_(-?[.0-9]+)_([0-9]+)x([0-9]+)\\.f32").matchEntire(it.name)
            match?.let{m-> m.groupValues[1].toFloat() to Triple(it,m.groupValues[2].toInt(),m.groupValues[3].toInt())}
        }.toMap()
        fun sample(delta:Float):ReferenceBrightnessSample{
            val (file,w,h)=results[delta]?:error("Missing real native trial $mode delta $delta")
            val f=ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
            return checkNotNull(sampleReferenceBrightness(w,h){i,c->f.get(i*3+c).toDouble()})
        }
        fun err(stats:ReferenceBrightnessSample):Double {
            val indexes=target.quantiles.indices.filter{target.quantiles[it] in .02.. .65}
            val errors=indexes.map{ln(stats.quantiles[it]/target.quantiles[it])/ln(2.0)}.sorted()
            return errors[errors.size/2]
        }
        var count=0
        val result=fitRawReferenceBrightness(target,-3f,3f){d->
            count++;sample(d)
        }
        val initial=err(sample(0f))
        val residual=if(result is RawReferenceBrightnessResult.Suggestion)err(sample(result.delta)) else initial
        println("mode=$mode baseline=$initial result=$result remaining=$residual trials=$count")
        check(count<=7)
        if(mode==1)check(result==RawReferenceBrightnessResult.NoSafeMatch)
        else check(result is RawReferenceBrightnessResult.Suggestion && abs(residual)<.15)
    }
}

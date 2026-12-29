// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import androidx.annotation.RequiresApi
import com.argentroom.app.look.ColorGrade
import com.argentroom.app.look.ParamsState
import com.argentroom.app.render.CubeLut
import com.argentroom.app.render.EngineHolder
import com.argentroom.app.render.linearProPhotoFromSrgbMatrixCopy
import com.argentroom.app.render.runCancellableNative
import com.argentroom.app.settings.AppSettings
import com.argentroom.engine.AppRenderOutcome
import com.argentroom.engine.ColorSpace
import com.argentroom.engine.SpektraEngine
import com.argentroom.engine.SpektraParams
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt

/** A display-referred composition aid, not a RAW, film-meter or final-print oracle.
 * The camera ISP has already rendered exposure, white balance, gamut and tone.
 * Only selected pointwise film/paper chemistry, creative EV and post-colour
 * remain; grain, halation, diffusion, borders and film auto-metering do not. */
internal data class CameraLiveLookConfig(
    val params: SpektraParams, val saturation: Float, val vibrance: Float,
    val gamut: Float, val filmicLc: Boolean,
) {
    companion object {
        fun from(state: ParamsState): CameraLiveLookConfig {
            val p=state.toParams(skipGrainHalation=true)
            return CameraLiveLookConfig(p.copy(
                camera=p.camera.copy(autoExposure=false, autoExposureLocked=false, autoExposureLockEv=0f,
                    meteringPoint=null,meteringPointRotation=null,lensBlurUm=0f,
                    diffusionFilter=p.camera.diffusionFilter.copy(active=false),
                    filmEdge=p.camera.filmEdge.copy(active=false,dateActive=false),
                    dateStamp=p.camera.dateStamp.copy(active=false)),
                enlarger=p.enlarger.copy(lensBlur=0f,diffusionFilter=p.enlarger.diffusionFilter.copy(active=false)),
                scanner=p.scanner.copy(lensBlur=0f,unsharpMask=0f to 0f),
                filmRender=p.filmRender.copy(grain=p.filmRender.grain.copy(active=false),
                    halation=p.filmRender.halation.copy(active=false,headroomEv=0f),
                    glare=p.filmRender.glare.copy(active=false),
                    dirCouplers=p.filmRender.dirCouplers.copy(diffusionSizeUm=0f)),
                printRender=p.printRender.copy(glare=p.printRender.glare.copy(active=false),
                    contrastMask=p.printRender.contrastMask.copy(active=false)),
                io=p.io.copy(inputColorSpace="ProPhoto RGB",inputCctfDecoding=false,
                    outputColorSpace=ColorSpace.SRGB,outputCctfEncoding=true,crop=false,upscaleFactor=1f),
                settings=p.settings.copy(gpuPreview=false,gpuExport=false,
                    useEnlargerLut=false,useScannerLut=false,fastRender=false,fastExportNoise=false),
            ),state.saturation,state.vibrance,state.gamutCompress,state.filmicLc)
        }
    }
}

/** The engine's blue-fastest cube is repacked as blue slices of R×G.
 * Values are display-encoded sRGB; 8 bit like the ordinary SDR finder.
 * Two bilinear raw atlas samples + interpolation of B give a trilinear
 * lookup without a per-frame CPU copy, per-frame bake, or an extra capture stream. */
internal class CameraLiveLookTable private constructor(
    val size:Int, private val atlas:IntArray,
) {
    init { require(size in 2..65 && atlas.size==size*size*size) }
    fun bitmap():Bitmap = Bitmap.createBitmap(atlas,size*size,size,Bitmap.Config.ARGB_8888)

    /** Independent CPU interpolation of the same quantized table, for proof. */
    fun sampleSrgb(argb:Int):Int {
        return sampleLinearSrgb(decode(((argb ushr 16) and 255)/255f),
            decode(((argb ushr 8) and 255)/255f),decode((argb and 255)/255f))
    }
    /** Linear extended sRGB can have negative/above-one components for SDR
     * Display-P3. Clamp only the ProPhoto LUT domain, never before its matrix. */
    fun sampleLinearSrgb(r:Float,g:Float,b:Float):Int {
        val matrix=linearProPhotoFromSrgbMatrixCopy()
        val x=encode(matrix[0]*r+matrix[1]*g+matrix[2]*b)*(size-1)
        val y=encode(matrix[3]*r+matrix[4]*g+matrix[5]*b)*(size-1)
        val z=encode(matrix[6]*r+matrix[7]*g+matrix[8]*b)*(size-1)
        val i=floor(x).toInt();val j=floor(y).toInt();val k=floor(z).toInt()
        val ni=(i+1).coerceAtMost(size-1);val nj=(j+1).coerceAtMost(size-1);val nk=(k+1).coerceAtMost(size-1)
        fun value(a:Int,c:Int,d:Int,shift:Int)=((atlas[c*size*size+d*size+a] ushr shift) and 255).toFloat()
        fun lerp(a:Float,b:Float,t:Float)=a+(b-a)*t
        fun component(shift:Int):Int {
            fun plane(d:Int)=lerp(
                lerp(value(i,j,d,shift),value(ni,j,d,shift),x-i),
                lerp(value(i,nj,d,shift),value(ni,nj,d,shift),x-i),y-j)
            return lerp(plane(k),plane(nk),z-k).roundToInt().coerceIn(0,255)
        }
        return (255 shl 24) or (component(16) shl 16) or (component(8) shl 8) or component(0)
    }

    companion object {
        const val DIMENSION=33
        fun fromBlueFastCube(n:Int, rgb:FloatArray): CameraLiveLookTable {
            require(n in 2..65 && rgb.size==n*n*n*3 && rgb.all{it.isFinite()})
            val atlas=IntArray(n*n*n)
            fun code(v:Float)=(v.coerceIn(0f,1f)*255f).roundToInt()
            for(r in 0 until n) for(g in 0 until n) for(b in 0 until n){
                val i=((r*n+g)*n+b)*3
                atlas[g*n*n+b*n+r]=(255 shl 24) or (code(rgb[i]) shl 16) or
                    (code(rgb[i+1]) shl 8) or code(rgb[i+2])
            }
            return CameraLiveLookTable(n,atlas)
        }
        private fun decode(x:Float):Float=if(x<=.04045f)x/12.92f else ((x+.055f)/1.055f).pow(2.4f)
        private fun encode(linear:Float):Float {
            val x=linear.coerceIn(0f,1f)
            return if(x<=.0031308f)x*12.92f else (1.055f*x.pow(1f/2.4f)-.055f).coerceIn(0f,1f)
        }
    }
}

/** Native pointwise bake plus the same app-level pointwise creative grade.
 * The caller owns admission/cancellation and never waits for it in shutter. */
internal fun parseCameraLookTable(text:String, config:CameraLiveLookConfig):CameraLiveLookTable {
    val cube=checkNotNull(CubeLut.parse(text)){"Invalid camera preview LUT"}
    require(cube.size==CameraLiveLookTable.DIMENSION)
    val buffer=ByteBuffer.allocateDirect(cube.rgb.size*Float.SIZE_BYTES).order(ByteOrder.nativeOrder())
    buffer.asFloatBuffer().put(cube.rgb)
    ColorGrade.applyInPlace(buffer,cube.size*cube.size,cube.size,ColorSpace.SRGB,true,
        config.saturation,config.vibrance,config.gamut,config.filmicLc)
    buffer.asFloatBuffer().get(cube.rgb)
    return CameraLiveLookTable.fromBlueFastCube(cube.size,cube.rgb)
}

internal suspend fun bakeCameraLiveLook(
    app:Context, recipe:SpCameraRecipe,
):CameraLiveLookTable {
    val settings=AppSettings.from(app)
    settings.awaitLoaded()
    val engine=EngineHolder.get(app)
    val config=CameraLiveLookConfig.from(SpCameraDevelop.cameraEdit(app,recipe,
        engine.listProfiles(),settings,4f/3f).state)
    val result=runCancellableNative(onLateResult={it.reportOutcome(AppRenderOutcome.SUPERSEDED)}){cancel->
        engine.bakeCubeLut(config.params,CameraLiveLookTable.DIMENSION,SpektraEngine.SHAPER_SRGB,cancel)
    }
    return try {
        currentCoroutineContext().ensureActive()
        parseCameraLookTable(result.text,config).also{
            currentCoroutineContext().ensureActive()
            result.reportOutcome(AppRenderOutcome.CONSUMED)
        }
    } catch(cancel:CancellationException){
        result.reportOutcome(AppRenderOutcome.SUPERSEDED);throw cancel
    } catch(failure:Throwable){
        result.reportOutcome(AppRenderOutcome.FAILED);throw failure
    }
}

/** AGSL runs in the RenderNode's working colour space, not raw camera YUV.
 * toLinearSrgb maps the already-rendered display pixel into linear sRGB.
 * setInputBuffer bypasses automatic atlas colour conversion: interpolate the
 * encoded-sRGB table by its numeric codes, then convert the result back to
 * the real working space. Premultiplied alpha is preserved. */
@RequiresApi(33)
internal object CameraLiveLookShader {
    private val source="""
        uniform shader source;
        uniform shader table;
        uniform float dimension;
        uniform float3 ppR;
        uniform float3 ppG;
        uniform float3 ppB;
        float3 encodeSrgb(float3 v) {
            float3 x=clamp(v,0.0,1.0);
            return mix(12.92*x,1.055*pow(x,float3(1.0/2.4))-0.055,step(float3(0.0031308),x));
        }
        float3 decodeSrgb(float3 v) {
            float3 x=clamp(v,0.0,1.0);
            return mix(x/12.92,pow((x+0.055)/1.055,float3(2.4)),step(float3(0.04045),x));
        }
        half4 main(float2 p) {
            half4 s=source.eval(p);
            if (s.a<=0.0001) return s;
            float3 lin=float3(toLinearSrgb(s.rgb/s.a));
            float3 pp=float3(dot(ppR,lin),dot(ppG,lin),dot(ppB,lin));
            float3 q=encodeSrgb(pp)*(dimension-1.0);
            float z0=floor(q.b);
            float z1=min(z0+1.0,dimension-1.0);
            // Sample texel centres; at the last R sample, do not cross
            // the neighbouring B slice. Bilinear filtering within each plane.
            float3 a=float3(table.eval(float2(z0*dimension+q.r+0.5,q.g+0.5)).rgb);
            float3 b=float3(table.eval(float2(z1*dimension+q.r+0.5,q.g+0.5)).rgb);
            half3 shown=fromLinearSrgb(half3(decodeSrgb(mix(a,b,q.b-z0))));
            return half4(shown*s.a,s.a);
        }
    """.trimIndent()
    fun shader(table:CameraLiveLookTable):RuntimeShader = RuntimeShader(source).apply{
        val atlas=BitmapShader(table.bitmap(),Shader.TileMode.CLAMP,Shader.TileMode.CLAMP)
        atlas.setFilterMode(BitmapShader.FILTER_MODE_LINEAR)
        setInputBuffer("table",atlas)
        setFloatUniform("dimension",table.size.toFloat())
        val m=linearProPhotoFromSrgbMatrixCopy()
        setFloatUniform("ppR",m[0],m[1],m[2])
        setFloatUniform("ppG",m[3],m[4],m[5])
        setFloatUniform("ppB",m[6],m[7],m[8])
    }
    fun effect(table:CameraLiveLookTable):RenderEffect =
        RenderEffect.createRuntimeShaderEffect(shader(table),"source")
}

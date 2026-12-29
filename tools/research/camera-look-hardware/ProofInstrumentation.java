// SPDX-License-Identifier: GPL-3.0-or-later
package org.argentroom.camera.lookproof;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorSpace;
import android.graphics.HardwareBufferRenderer;
import android.graphics.Paint;
import android.graphics.RecordingCanvas;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.hardware.HardwareBuffer;
import android.hardware.SyncFence;
import android.os.Bundle;
import android.util.Log;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

/** Standalone API35-only probe. Uses the exact checkout AGSL/matrix and
 * exact host production native-engine atlas/CPU expectations. No camera,
 * capture substitution, network, storage permissions or release signing. */
public final class ProofInstrumentation extends Instrumentation {
    private static final String TAG="ArgentLookProof";
    private Context context;
    private final ExecutorService executor=Executors.newSingleThreadExecutor();
    private static final ColorSpace SRGB=ColorSpace.get(ColorSpace.Named.SRGB);
    private static final ColorSpace P3=ColorSpace.get(ColorSpace.Named.DISPLAY_P3);

    @Override public void onCreate(Bundle arguments){super.onCreate(arguments);start();}
    private byte[] bytes(String asset)throws Exception{
        try(InputStream in=context.getAssets().open(asset)){return in.readAllBytes();}
    }
    private static final class Packed {
        final int w,h;final int[] rgba;
        Packed(int w,int h,int[] rgba){this.w=w;this.h=h;this.rgba=rgba;}
        Bitmap bitmap(){return Bitmap.createBitmap(rgba,w,h,Bitmap.Config.ARGB_8888);}
    }
    private Packed data(String name)throws Exception{
        try(DataInputStream in=new DataInputStream(new BufferedInputStream(context.getAssets().open(name)))){
            int w=in.readInt(),h=in.readInt();int[] a=new int[w*h];
            if(w<=0||h<=0||w*h>2_000_000)throw new AssertionError("fixture geometry");
            for(int i=0;i<a.length;i++)a[i]=in.readInt();
            if(in.read()!=-1)throw new AssertionError("extra bytes");
            return new Packed(w,h,a);
        }
    }
    private RuntimeShader runtime(Bitmap atlas,int n)throws Exception{
        String code=new String(bytes("production.agsl"),StandardCharsets.UTF_8);
        RuntimeShader s=new RuntimeShader(code);
        BitmapShader b=new BitmapShader(atlas,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP);
        b.setFilterMode(BitmapShader.FILTER_MODE_LINEAR);
        s.setInputBuffer("table",b);s.setFloatUniform("dimension",(float)n);
        try(DataInputStream d=new DataInputStream(context.getAssets().open("matrix.f32"))){
            for(String key:new String[]{"ppR","ppG","ppB"})s.setFloatUniform(key,d.readFloat(),d.readFloat(),d.readFloat());
        }
        return s;
    }
    private int[] render(Bitmap source,Bitmap atlas,ColorSpace output)throws Exception{
        int w=source.getWidth(),h=source.getHeight();
        long usage=HardwareBuffer.USAGE_GPU_COLOR_OUTPUT|HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE;
        if(!HardwareBuffer.isSupported(w,h,HardwareBuffer.RGBA_FP16,1,usage))
            throw new AssertionError("AVD cannot allocate FP16 colour buffer; no proof");
        try(HardwareBuffer buffer=HardwareBuffer.create(w,h,HardwareBuffer.RGBA_FP16,1,usage);
            HardwareBufferRenderer renderer=new HardwareBufferRenderer(buffer)){
            RenderNode node=new RenderNode("real-camera-look-probe");node.setPosition(0,0,w,h);
            RecordingCanvas canvas=node.beginRecording(w,h);
            if(!canvas.isHardwareAccelerated())throw new AssertionError("not hardware canvas");
            canvas.drawBitmap(source,0f,0f,new Paint());
            node.endRecording();
            RuntimeShader shader=runtime(atlas,atlas.getHeight());
            node.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader,"source"));
            renderer.setContentRoot(node);
            CountDownLatch latch=new CountDownLatch(1);
            AtomicReference<Throwable> err=new AtomicReference<>();
            renderer.obtainRenderRequest().setColorSpace(output).draw(executor,result->{
                try(SyncFence fence=result.getFence()){
                    if(result.getStatus()!=HardwareBufferRenderer.RenderResult.SUCCESS)
                        throw new AssertionError("render status "+result.getStatus());
                    if(!fence.await(Duration.ofSeconds(20)))
                        throw new AssertionError("GPU completion fence timed out");
                }catch(Throwable e){err.set(e);}finally{latch.countDown();}
            });
            if(!latch.await(30,TimeUnit.SECONDS))throw new AssertionError("GPU callback timed out");
            if(err.get()!=null)throw new RuntimeException(err.get());
            Bitmap hw=Bitmap.wrapHardwareBuffer(buffer,output);
            if(hw==null)throw new AssertionError("GPU buffer is not usable");
            Bitmap read=null;
            try{
                read=hw.copy(Bitmap.Config.RGBA_F16,false);
                if(read==null)throw new AssertionError("GPU readback absent");
                int[] pixels=new int[w*h];
                // Bitmap.getPixels converts the actual rendered P3 values
                // into sRGB codes for comparison with independent CPU output.
                read.getPixels(pixels,0,w,0,0,w,h);
                return pixels;
            }finally{if(read!=null)read.recycle();hw.recycle();}
        }
    }
    private static Bitmap wideSource(){
        Bitmap b=Bitmap.createBitmap(24,4,Bitmap.Config.RGBA_F16,true,P3);
        Canvas c=new Canvas(b);
        float[][] patches={{1,0,0},{0,1,0},{0,0,1},{1,.3f,0},{.1f,.95f,.4f},{.4f,.3f,.6f}};
        for(int i=0;i<patches.length;i++){
            Paint p=new Paint();
            p.setColor(Color.pack(patches[i][0],patches[i][1],patches[i][2],1f,P3));
            c.drawRect(i*4,0,i*4+4,4,p);
        }
        return b;
    }
    private String compare(String name,int[] actual,Packed ref,int p95Limit,double meanLimit){
        if(ref.rgba.length!=actual.length)throw new AssertionError("readback geometry");
        int[] errors=new int[actual.length*3];long sum=0;
        for(int i=0;i<actual.length;i++)for(int c=0;c<3;c++){
            int shift=c*8;int e=Math.abs(((actual[i]>>>shift)&255)-((ref.rgba[i]>>>shift)&255));
            errors[i*3+c]=e;sum+=e;
        }
        Arrays.sort(errors);double mean=(double)sum/errors.length;
        int p95=errors[Math.min(errors.length-1,(int)(errors.length*.95))],max=errors[errors.length-1];
        String msg=name+" mean="+mean+" p95="+p95+" max="+max+" samples="+errors.length;
        Log.i(TAG,msg);
        if(mean>meanLimit||p95>p95Limit)throw new AssertionError(msg);
        return msg;
    }
    @Override public void onStart(){
        Bundle result=new Bundle();
        try{
            context=getTargetContext();StringBuilder report=new StringBuilder();
            int count=0;
            for(String film:new String[]{"fujifilm_velvia_100","kodak_portra_400","cinestill_800t"}){
                Packed raw=data(film+"-input.argb"),expected=data(film+"-expected.argb"),
                    wideExpected=data(film+"-p3-expected.argb"),atlasData=data(film+"-atlas.argb");
                if(atlasData.w!=atlasData.h*atlasData.h)throw new AssertionError("atlas dimension");
                Bitmap source=raw.bitmap(),atlas=atlasData.bitmap(),wide=wideSource();
                try{
                    report.append(compare(film+" source-sRGB / target-sRGB",render(source,atlas,SRGB),expected,3,1.5)).append('\n');count++;
                    report.append(compare(film+" source-sRGB / target-P3",render(source,atlas,P3),expected,4,2)).append('\n');count++;
                    report.append(compare(film+" source-P3 / target-P3",render(wide,atlas,P3),wideExpected,4,2)).append('\n');count++;
                }finally{source.recycle();atlas.recycle();wide.recycle();}
            }
            result.putString("stream","\nARGENTROOM_GPU_LOOK_PASS cases="+count+"\n"+report);
            finish(Activity.RESULT_OK,result);
        }catch(Throwable failure){
            Log.e(TAG,"actual GPU proof failed",failure);
            result.putString("stream","\nARGENTROOM_GPU_LOOK_FAIL "+Log.getStackTraceString(failure));
            finish(Activity.RESULT_CANCELED,result);
        }finally{executor.shutdownNow();}
    }
}

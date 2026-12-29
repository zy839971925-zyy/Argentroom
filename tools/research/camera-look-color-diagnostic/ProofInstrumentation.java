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
    private static final class Rendered {
        final int[] pixels; final float[][] colors;
        Rendered(int[] p,float[][] c){pixels=p;colors=c;}
    }
    private Rendered render(Bitmap source,Bitmap atlas,ColorSpace output,int mode)throws Exception{
        int w=source.getWidth(),h=source.getHeight();
        long usage=HardwareBuffer.USAGE_GPU_COLOR_OUTPUT|HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE;
        if(!HardwareBuffer.isSupported(w,h,HardwareBuffer.RGBA_FP16,1,usage))
            throw new AssertionError("AVD cannot allocate FP16 colour buffer; no proof");
        try(HardwareBuffer buffer=HardwareBuffer.create(w,h,HardwareBuffer.RGBA_FP16,1,usage);
            HardwareBufferRenderer renderer=new HardwareBufferRenderer(buffer)){
            RenderNode node=new RenderNode("real-camera-look-probe");node.setPosition(0,0,w,h);
            RecordingCanvas canvas=node.beginRecording(w,h);
            if(!canvas.isHardwareAccelerated())throw new AssertionError("not hardware canvas");
            canvas.drawBitmap(source,null,new android.graphics.Rect(0,0,w,h),new Paint());
            node.endRecording();
            if(mode!=0){
                RuntimeShader shader=mode==1
                    ?new RuntimeShader("uniform shader source; half4 main(float2 p){return source.eval(p);}")
                    :runtime(atlas,atlas.getHeight());
                node.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader,"source"));
            }
            // Match a filtered sub-tree, not a root effect that a renderer
            // might bypass. This mirrors the actual PreviewView parent.
            RenderNode root=new RenderNode("real-render-root");root.setPosition(0,0,w,h);
            RecordingCanvas outer=root.beginRecording(w,h);
            outer.drawRenderNode(node);root.endRecording();
            renderer.setContentRoot(root);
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
                float[][] colors=new float[w*h][];
                for(int i=0;i<colors.length;i++)colors[i]=read.getColor(i%w,i/w).getComponents();
                return new Rendered(pixels,colors);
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
    private float[] matrix()throws Exception{
        float[] m=new float[9];
        try(DataInputStream d=new DataInputStream(context.getAssets().open("matrix.f32"))){
            for(int i=0;i<m.length;i++)m[i]=d.readFloat();
        }
        return m;
    }
    private static float decode(float x){
        return x<=.04045f?x/12.92f:(float)Math.pow((x+.055f)/1.055f,2.4);
    }
    private static float shape(float x){
        x=Math.max(0f,Math.min(1f,x));
        return x<=.0031308f?12.92f*x:1.055f*(float)Math.pow(x,1/2.4)-.055f;
    }
    private int lookup(Packed atlas,float[] linear,float[] m){
        int n=atlas.h;
        float x=shape(m[0]*linear[0]+m[1]*linear[1]+m[2]*linear[2])*(n-1),
            y=shape(m[3]*linear[0]+m[4]*linear[1]+m[5]*linear[2])*(n-1),
            z=shape(m[6]*linear[0]+m[7]*linear[1]+m[8]*linear[2])*(n-1);
        int a=(int)Math.floor(x),b=(int)Math.floor(y),c=(int)Math.floor(z);
        int result=0xff000000;
        for(int channel=0;channel<3;channel++){
            double total=0;int s=channel*8;
            for(int dx=0;dx<=1;dx++)for(int dy=0;dy<=1;dy++)for(int dz=0;dz<=1;dz++){
                int i=Math.min(n-1,a+dx),j=Math.min(n-1,b+dy),k=Math.min(n-1,c+dz);
                double weight=(dx==0?1-x+a:x-a)*(dy==0?1-y+b:y-b)*(dz==0?1-z+c:z-c);
                total+=((atlas.rgba[j*n*n+k*n+i]>>>s)&255)*weight;
            }
            result|=Math.min(255,Math.max(0,(int)Math.round(total)))<<s;
        }
        return result;
    }
    @Override public void onStart(){
        Bundle result=new Bundle();
        try{
            context=getTargetContext();StringBuilder report=new StringBuilder();
            int count=0,wideResults=0;
            float[] m=matrix();
            ColorSpace.Connector extended=ColorSpace.connect(P3,ColorSpace.get(ColorSpace.Named.LINEAR_EXTENDED_SRGB));
            for(String film:new String[]{"fujifilm_velvia_100","kodak_portra_400","cinestill_800t"}){
                Packed raw=data(film+"-input.argb"),expected=data(film+"-expected.argb"),
                    wideExpected=data(film+"-p3-expected.argb"),atlasData=data(film+"-atlas.argb");
                if(atlasData.w!=atlasData.h*atlasData.h)throw new AssertionError("atlas dimension");
                Bitmap source=raw.bitmap(),atlas=atlasData.bitmap(),wide=wideSource();
                try{
                    report.append(compare(film+" source-sRGB / target-sRGB",render(source,atlas,SRGB,2).pixels,expected,3,1.5)).append('\n');count++;
                    report.append(compare(film+" source-sRGB / target-P3",render(source,atlas,P3,2).pixels,expected,4,2)).append('\n');count++;
                    Rendered direct=render(wide,atlas,P3,0),identity=render(wide,atlas,P3,1),look=render(wide,atlas,P3,2);
                    int[] clipped=new int[look.pixels.length],deviceNative=new int[look.pixels.length];
                    for(int i=0;i<look.pixels.length;i++){
                        int sx=i%wide.getWidth(),sy=i/wide.getWidth();
                        Color p=wide.getColor(sx,sy);
                        deviceNative[i]=lookup(atlasData,extended.transform(new float[]{p.red(),p.green(),p.blue()}),m);
                        int c=wide.getPixel(sx,sy);
                        clipped[i]=lookup(atlasData,new float[]{decode(((c>>>16)&255)/255f),
                            decode(((c>>>8)&255)/255f),decode((c&255)/255f)},m);
                    }
                    // First establish that the source P3 fixture on Android
                    // agrees with the independently prepared native-host
                    // expectation, rather than blaming the wrong renderer.
                    report.append(compare(film+" actual P3 CPU vs native-host",deviceNative,wideExpected,4,2)).append('\n');
                    // No pass claim: record true wide-source discrepancy for
                    // this backend and identify whether pre-effect rendering
                    // or the effect's intermediate clipped the source.
                    report.append(compare(film+" UNSUPPORTED actual P3 vs full-P3 reference",look.pixels,wideExpected,255,255)).append('\n');
                    report.append(compare(film+" diagnostic effect vs sRGB-clipped reference",look.pixels,
                            new Packed(wide.getWidth(),wide.getHeight(),clipped),255,255)).append('\n');
                    for(int k=0;k<6;k++){
                        int i=2*wide.getWidth()+k*4+2;
                        String row=film+" patch="+k+" sourceP3="+Arrays.toString(wide.getColor(i%wide.getWidth(),i/wide.getWidth()).getComponents())
                            +" bareP3="+Arrays.toString(direct.colors[i])+" identityP3="+Arrays.toString(identity.colors[i])
                            +" look="+Integer.toHexString(look.pixels[i])+" expectedWide="+Integer.toHexString(wideExpected.rgba[i])
                            +" expectedClipped="+Integer.toHexString(clipped[i]);
                        Log.i(TAG,row); report.append(row).append('\n');
                    }
                    wideResults++;
                }finally{source.recycle();atlas.recycle();wide.recycle();}
            }
            result.putString("stream","\nARGENTROOM_GPU_LOOK_DIAGNOSTIC_PASS supportedCases="+count+" wideSourceDiagnostics="+wideResults+"\n"+report);
            finish(Activity.RESULT_OK,result);
        }catch(Throwable failure){
            Log.e(TAG,"actual GPU proof failed",failure);
            result.putString("stream","\nARGENTROOM_GPU_LOOK_FAIL "+Log.getStackTraceString(failure));
            finish(Activity.RESULT_CANCELED,result);
        }finally{executor.shutdownNow();}
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.tools.opticprobe;

import android.app.*; import android.content.*; import android.graphics.ImageFormat;
import android.graphics.Bitmap; import android.graphics.BitmapFactory; import org.json.JSONArray;
import android.hardware.camera2.*; import android.hardware.camera2.params.*;
import android.media.*; import android.os.*; import android.util.Size; import android.view.*;
import java.io.*; import java.nio.*; import java.security.*; import java.util.*; import java.util.concurrent.*;
import org.json.JSONObject;

/** Real public Camera2 transport probe. User-triggered instrumentation only: no exported UI,
 * INTERNET, uploads, package data scanning or vendor APIs. Exercises one explicit tuple.
 * A successful logical shot never pretends to prove the identity of a physical module. */
public final class Probe extends Instrumentation {
    private Bundle args;
    @Override public void onCreate(Bundle b){super.onCreate(b);args=b==null?new Bundle():b;start();}
    static long area(Size s){return (long)s.getWidth()*s.getHeight();}
    static String hex(byte[] digest){StringBuilder s=new StringBuilder();for(byte b:digest)s.append(String.format(Locale.ROOT,"%02x",b));return s.toString();}
    static <T> T waitFor(CompletableFuture<T> f) throws Exception{return f.get(12,TimeUnit.SECONDS);}
    static Size[] sizes(StreamConfigurationMap m,int format){Size[] a=m.getOutputSizes(format);return a==null?new Size[0]:a;}
    static Size pick(Size[] list,int max){
        return Arrays.stream(list).filter(s->area(s)>0&&area(s)<=max).max(Comparator.comparingLong(Probe::area))
                .orElseThrow(()->new IllegalStateException("no normal advertised size in probe budget"));
    }
    static void check(boolean b,String msg){if(!b)throw new IllegalStateException(msg);}
    /** Canonical little-endian densely packed RAW_SENSOR16 samples derived from the *actual*
     * returned plane, not the DNG. Last row is allowed to omit its padding. No guesses for
     * RAW10, RAW12 or opaque planes. Avoid an image-sized copy. */
    static String planeDigest(Image i, JSONObject report) throws Exception {
        check(i.getFormat()==ImageFormat.RAW_SENSOR&&i.getPlanes().length==1,"not a RAW_SENSOR plane");
        Image.Plane p=i.getPlanes()[0]; ByteBuffer b=p.getBuffer().duplicate();
        int w=i.getWidth(),h=i.getHeight(),rs=p.getRowStride(),ps=p.getPixelStride(),base=b.position();
        check(w>0&&h>0&&ps>=2&&rs>=(long)(w-1)*ps+2&&
            (long)(h-1)*rs+(long)(w-1)*ps+2<=b.remaining(),"inconsistent pixel/row stride or extent");
        report.put("width",w).put("height",h).put("rowStride",rs).put("pixelStride",ps);
        MessageDigest digest=MessageDigest.getInstance("SHA-256");byte[] row=new byte[w*2];
        check(ByteOrder.nativeOrder()==ByteOrder.LITTLE_ENDIAN,"probe currently requires little-endian Android");
        for(int y=0;y<h;y++){int off=base+y*rs;
            if(ps==2){b.position(off);b.get(row);}else for(int x=0;x<w;x++){row[2*x]=b.get(off+x*ps);row[2*x+1]=b.get(off+x*ps+1);}
            digest.update(row);
        }
        return hex(digest.digest());
    }
    static JSONObject inventory(CameraManager m) throws Exception {
        JSONArray routes=new JSONArray();
        for(String parent:m.getCameraIdList()){
            CameraCharacteristics logical;
            try{logical=m.getCameraCharacteristics(parent);}catch(Exception unread){routes.put(new JSONObject().put("parent",parent).put("readable",false));continue;}
            ArrayList<String> sources=new ArrayList<>();sources.add(null);sources.addAll(logical.getPhysicalCameraIds());
            for(String child:sources){
                JSONObject e=new JSONObject().put("parent",parent).put("child",child==null?JSONObject.NULL:child);routes.put(e);
                try{
                    CameraCharacteristics c=child==null?logical:m.getCameraCharacteristics(child);
                    StreamConfigurationMap map=c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                    e.put("readable",true).put("facing",c.get(CameraCharacteristics.LENS_FACING));
                    JSONArray focal=new JSONArray();float[] f=c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
                    if(f!=null)for(float mm:f)if(Float.isFinite(mm)&&mm>0)focal.put(mm);
                    e.put("actualFocalMm",focal);android.util.SizeF diag=c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
                    if(diag!=null)e.put("sensorDiagonalMm",Math.hypot(diag.getWidth(),diag.getHeight()));
                    if(map!=null)for(int fmt:new int[]{ImageFormat.RAW_SENSOR,ImageFormat.JPEG}){
                        JSONArray dims=new JSONArray();for(Size z:sizes(map,fmt))dims.put(z.toString());
                        e.put(fmt==ImageFormat.RAW_SENSOR?"ordinaryRawCandidateSizes":"jpegCandidateSizes",dims);
                    }
                }catch(Exception ex){e.put("readable",false);}
            }
        }
        return new JSONObject().put("advertisedOnlyNotBound",true).put("routes",routes);
    }
    static void writeJpeg(Image image,File target, JSONObject report)throws Exception{
        check(image.getFormat()==ImageFormat.JPEG && image.getPlanes().length==1,"not JPEG");
        ByteBuffer data=image.getPlanes()[0].getBuffer().duplicate();check(data.remaining()>=4,"empty JPEG");
        int off=data.position();check((data.get(off)&255)==255 && (data.get(off+1)&255)==216,"invalid JPEG header");
        try(FileOutputStream f=new FileOutputStream(target)){
            byte[] block=new byte[32768];while(data.hasRemaining()){int n=Math.min(block.length,data.remaining());data.get(block,0,n);f.write(block,0,n);}f.getFD().sync();}
        BitmapFactory.Options bounds=new BitmapFactory.Options();bounds.inJustDecodeBounds=true;
        BitmapFactory.decodeFile(target.getPath(),bounds);
        check(bounds.outWidth==image.getWidth() && bounds.outHeight==image.getHeight(),"encoded JPEG dimensions mismatch");
        BitmapFactory.Options small=new BitmapFactory.Options();small.inSampleSize=4;
        Bitmap b=BitmapFactory.decodeFile(target.getPath(),small);check(b!=null,"JPEG decode failed");
        try{report.put("jpegDecodeWidth",b.getWidth()).put("jpegDecodeHeight",b.getHeight());}finally{b.recycle();}
    }
    @Override public void onStart(){
        Bundle ret=new Bundle(); Viewfinder screen=null; ImageReader reader=null;Image captured=null;
        CameraDevice camera=null;CameraCaptureSession session=null;
        HandlerThread worker=new HandlerThread("native-optic-io");worker.start(); Handler handler=new Handler(worker.getLooper());
        Executor executor=handler::post; java.util.concurrent.atomic.AtomicBoolean closed=new java.util.concurrent.atomic.AtomicBoolean();
        // Keep callbacks off the synchronously waiting instrument thread.
        File out=null; int code=Activity.RESULT_CANCELED;
        try {
            Context ctx=getTargetContext();CameraManager m=ctx.getSystemService(CameraManager.class);String[] ids=m.getCameraIdList();
            if("true".equals(args.getString("inventory"))){
                ret.putString("stream","CAMERA2_PUBLIC_INVENTORY "+inventory(m));code=Activity.RESULT_OK;return;
            }
            String requestedFormat=args.getString("format","raw");
            check(requestedFormat.equals("raw")||requestedFormat.equals("jpeg"),"unknown requested format");
            boolean jpeg=requestedFormat.equals("jpeg");int format=jpeg?ImageFormat.JPEG:ImageFormat.RAW_SENSOR;
            String id=args.getString("camera"),child=args.getString("physical");
            if(id==null)for(String a:ids){CameraCharacteristics c=m.getCameraCharacteristics(a); StreamConfigurationMap map=c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                if(Objects.equals(c.get(CameraCharacteristics.LENS_FACING),CameraCharacteristics.LENS_FACING_BACK)&&map!=null&&sizes(map,format).length>0){id=a;break;}}
            check(id!=null&&Arrays.asList(ids).contains(id),"no public parent for requested format");
            final String parent=id;CameraCharacteristics logical=m.getCameraCharacteristics(parent);
            if(child!=null)check(logical.getPhysicalCameraIds().contains(child),"requested child is not advertised by parent");
            CameraCharacteristics source=child==null?logical:m.getCameraCharacteristics(child);
            StreamConfigurationMap map=source.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);check(map!=null,"no stream map");
            Size raw=pick(sizes(map,format),20000000); // diagnostic budget, not sensor limit
            Size win=pick(map.getOutputSizes(SurfaceHolder.class),1280*720);
            screen=(Viewfinder)startActivitySync(new Intent(ctx,Viewfinder.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("w",win.getWidth()).putExtra("h",win.getHeight()));Surface surface=waitFor(screen.surfaceReady);
            CompletableFuture<CameraDevice> opened=new CompletableFuture<>();
            m.openCamera(parent,executor,new CameraDevice.StateCallback(){
                public void onOpened(CameraDevice c){if(closed.get()||!opened.complete(c)) c.close();}
                public void onDisconnected(CameraDevice c){c.close();opened.completeExceptionally(new IOException("camera disconnected"));}
                public void onError(CameraDevice c,int e){c.close();opened.completeExceptionally(new IOException("camera error "+e));}
            });
            camera=waitFor(opened);
            reader=ImageReader.newInstance(raw.getWidth(),raw.getHeight(),format,2);
            CompletableFuture<Image> image=new CompletableFuture<>();
            reader.setOnImageAvailableListener(r->{try{Image i=r.acquireNextImage();if(i!=null&&(closed.get()||!image.complete(i)))i.close();}
                catch(RuntimeException ex){image.completeExceptionally(ex);}},handler);
            OutputConfiguration prv=new OutputConfiguration(surface),outRaw=new OutputConfiguration(reader.getSurface());
            if(child!=null){prv.setPhysicalCameraId(child);outRaw.setPhysicalCameraId(child);}
            CompletableFuture<CameraCaptureSession> configured=new CompletableFuture<>();
            camera.createCaptureSession(new SessionConfiguration(SessionConfiguration.SESSION_REGULAR,Arrays.asList(prv,outRaw),executor,
                new CameraCaptureSession.StateCallback(){public void onConfigured(CameraCaptureSession s){if(closed.get()||!configured.complete(s))s.close();}
                  public void onConfigureFailed(CameraCaptureSession s){s.close();configured.completeExceptionally(new IOException("public stream combination refused"));}}));
            session=waitFor(configured);
            CaptureRequest.Builder rep=camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);rep.addTarget(surface);
            CompletableFuture<TotalCaptureResult> preview=new CompletableFuture<>();session.setRepeatingRequest(rep.build(),new CameraCaptureSession.CaptureCallback(){
                @Override public void onCaptureCompleted(CameraCaptureSession s,CaptureRequest q,TotalCaptureResult r){preview.complete(r);}},handler);
            TotalCaptureResult previewResult=waitFor(preview); // do not gate shutter on AF/AE convergence
            CaptureRequest.Builder shot=camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);shot.addTarget(reader.getSurface());
            CompletableFuture<TotalCaptureResult> still=new CompletableFuture<>();session.capture(shot.build(),new CameraCaptureSession.CaptureCallback(){
                @Override public void onCaptureCompleted(CameraCaptureSession s,CaptureRequest q,TotalCaptureResult r){still.complete(r);}
                @Override public void onCaptureFailed(CameraCaptureSession s,CaptureRequest q,CaptureFailure f){still.completeExceptionally(new IOException("still failed "+f.getReason()));}
            },handler);
            captured=waitFor(image);TotalCaptureResult r=waitFor(still);check(r.getCameraId().equals(parent),"wrong logical parent");
            TotalCaptureResult calibration=child==null?r:r.getPhysicalCameraTotalResults().get(child);
            check(calibration!=null&&calibration.getFrameNumber()==r.getFrameNumber()&&(child==null||child.equals(calibration.getCameraId())),"same-frame physical result absent");
            check(Objects.equals(calibration.get(CaptureResult.SENSOR_TIMESTAMP),captured.getTimestamp())&&captured.getTimestamp()>0&&
                raw.getWidth()==captured.getWidth()&&raw.getHeight()==captured.getHeight(),"image/result timestamp or size mismatch");
            JSONObject rec=new JSONObject().put("parent",parent).put("requestedChild",child==null?JSONObject.NULL:child)
                .put("activePreviewOnly",previewResult.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID))
                .put("activeStillLogicalOnly",r.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID))
                .put("calibrationCamera",calibration.getCameraId()).put("sameFrame",true)
                .put("actualFocalMm",calibration.get(CaptureResult.LENS_FOCAL_LENGTH));
            rec.put("requestedFormat",requestedFormat).put("width",captured.getWidth()).put("height",captured.getHeight());
            if(jpeg){
                out=new File(ctx.getCacheDir(),"native-optic-evidence.jpg");writeJpeg(captured,out,rec);
            }else{
            rec.put("sensorPlaneLE",planeDigest(captured,rec));
            out=new File(ctx.getCacheDir(),"native-optic-evidence.dng");
            try(DngCreator creator=new DngCreator(source,calibration);FileOutputStream stream=new FileOutputStream(out)){
                creator.writeImage(stream,captured);stream.getFD().sync();}
            check(out.length()>raw.getWidth()*raw.getHeight(),"incomplete DNG");
            }
            try(FileOutputStream s=new FileOutputStream(new File(ctx.getCacheDir(),"native-optic-evidence.json"))){s.write(rec.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));}
            ret.putString("stream","CAMERA2_NATIVE_SHUTTER_WRITTEN "+rec);code=Activity.RESULT_OK;
        }catch(Throwable ex){if(out!=null)out.delete();ret.putString("stream","NATIVE_OPTIC_REFUSED "+ex);}
        finally {closed.set(true);if(captured!=null)captured.close();if(session!=null)session.close();if(camera!=null)camera.close();
            if(reader!=null)reader.close();if(screen!=null){Viewfinder s=screen;runOnMainSync(s::finish);}worker.quitSafely();finish(code,ret);}
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.tools.opticprobe;
import android.app.Activity;
import android.os.Bundle;
import android.view.*;
import java.util.concurrent.*;
public final class Viewfinder extends Activity {
    SurfaceView preview;
    final CompletableFuture<Surface> surfaceReady = new CompletableFuture<>();
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        preview = new SurfaceView(this);
        preview.getHolder().setFixedSize(getIntent().getIntExtra("w",640),getIntent().getIntExtra("h",480));
        preview.getHolder().addCallback(new SurfaceHolder.Callback() {
            public void surfaceCreated(SurfaceHolder h) {}
            public void surfaceChanged(SurfaceHolder h,int fmt,int w,int height) {surfaceReady.complete(h.getSurface());}
            public void surfaceDestroyed(SurfaceHolder h) {surfaceReady.completeExceptionally(new IllegalStateException("preview destroyed"));}
        });
        setContentView(preview);
    }
}

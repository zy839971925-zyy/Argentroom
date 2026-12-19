/* SPDX-License-Identifier: GPL-3.0-only */
package com.argentroom.app;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.HardwareRenderer;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RenderNode;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.media.Image;
import android.media.ImageReader;
import android.os.SystemClock;

import com.argentroom.app.silverphase.StudioDockBackdropKt;

import java.nio.ByteBuffer;

/** Feed the exact app shader a known color boundary on Android's GPU Canvas, not a host shader mock. */
final class LiquidDockShaderProof {
    private static final int WIDTH = 240, HEIGHT = 64, PAD = 12;
    private static final int W = WIDTH + PAD * 2, H = HEIGHT + PAD * 2;

    static String run() {
        final Bitmap pattern = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        final int[] pixels = new int[W * H];
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) {
            pixels[y * W + x] = (y < 20 || (y > 35 && x < 110)) ? Color.RED : Color.BLUE;
        }
        pattern.setPixels(pixels, 0, W, 0, 0, W, H);
        HardwareRenderer hardware = new HardwareRenderer();
        try (ImageReader output = ImageReader.newInstance(W, H, PixelFormat.RGBA_8888, 2)) {
            hardware.setSurface(output.getSurface());
            hardware.setOpaque(false);
            RenderNode surface = new RenderNode("liquid-glass-android-shader-proof");
            surface.setPosition(0, 0, W, H);
            hardware.setContentRoot(surface);
            int[] atRest = draw(hardware, surface, output, pattern, 0f);
            int[] rightward = draw(hardware, surface, output, pattern, 1f);
            int[] leftward = draw(hardware, surface, output, pattern, -1f);
            // At (121, 15) the straight source is red. The convex shoulder
            // must bend that lookup down through y=20 into the blue region.
            require(pixels[15 * W + 121] == Color.RED && atRest[0] == Color.BLUE,
                    "Static shoulder did not bend past the painted source boundary");
            require(atRest[1] == Color.TRANSPARENT && rightward[1] == Color.TRANSPARENT
                    && leftward[1] == Color.TRANSPARENT, "Pixels escaped the rounded optical aperture");
            // At (111, 42) there is a vertical red→blue change in the known
            // source. Moving the shader contact must bend onto opposite sides.
            require(rightward[2] == Color.RED && leftward[2] == Color.BLUE,
                    "Touch-driven source coordinates did not cross the painted boundary");
            return "shoulderDisplacement=true, touchDisplacement=true, noOutsidePixels=true";
        } finally {
            hardware.destroy();
            pattern.recycle();
        }
    }

    private static int[] draw(HardwareRenderer renderer, RenderNode surface, ImageReader output,
                             Bitmap pixels, float pull) {
        RuntimeShader shader = new RuntimeShader(StudioDockBackdropKt.STUDIO_DOCK_OPTICS);
        shader.setInputShader("scene", new BitmapShader(pixels, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        shader.setFloatUniform("extent", (float) WIDTH, (float) HEIGHT);
        shader.setFloatUniform("margin", (float) PAD);
        shader.setFloatUniform("density", 2f);
        shader.setFloatUniform("contact", (111f - PAD) / WIDTH, pull, 0f);
        Paint p = new Paint();
        p.setShader(shader);
        Canvas canvas = surface.beginRecording();
        canvas.drawRect(0, 0, W, H, p);
        surface.endRecording();
        int result = renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw();
        // A dropped interval is rescheduled by RenderThread. The acquired image,
        // not a transient vsync status bit, is the proof that a frame rendered.
        final int stopped = HardwareRenderer.SYNC_CONTEXT_IS_STOPPED
                | HardwareRenderer.SYNC_LOST_SURFACE_REWARD_IF_FOUND;
        require((result & stopped) == 0, "HardwareRenderer lost its optical surface (" + result + ")");
        long deadline = SystemClock.uptimeMillis() + 5000L;
        do {
            Image frame = output.acquireLatestImage();
            if (frame != null) {
                try (Image resultImage = frame) {
                    Image.Plane plane = resultImage.getPlanes()[0];
                    return new int[] { classify(plane, 121, 15), classify(plane, 4, 4), classify(plane, 111, 42) };
                }
            }
            SystemClock.sleep(20);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError("Timed out reading hardware-rendered optical frame");
    }

    private static int classify(Image.Plane plane, int x, int y) {
        ByteBuffer data = plane.getBuffer();
        int offset = y * plane.getRowStride() + x * plane.getPixelStride();
        int r = data.get(offset) & 255, b = data.get(offset + 2) & 255, a = data.get(offset + 3) & 255;
        if (a == 0) return Color.TRANSPARENT;
        if (r - b > 32) return Color.RED;
        if (b - r > 32) return Color.BLUE;
        return Color.GRAY;
    }

    private static void require(boolean pass, String message) {
        if (!pass) throw new AssertionError(message);
    }
}

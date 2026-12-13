/*
 * Argentroom for Android · opt-in Ultra HDR round trip on the installed app. GPLv3.
 */
package com.argentroom.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Gainmap;
import android.media.ExifInterface;
import android.os.Build;

import com.argentroom.app.export.ExportExifKt;
import com.argentroom.app.export.ExportFormat;
import com.argentroom.app.export.GalleryExportKt;
import com.argentroom.app.export.HdrGainMap;
import com.argentroom.app.export.OutputBitDepth;
import com.argentroom.app.export.OutputDescriptor;
import com.argentroom.app.render.DisplayBitmapsKt;
import com.argentroom.app.render.SceneLuma;
import com.argentroom.engine.ColorSpace;
import com.argentroom.engine.SimResult;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/**
 * Isolate the Android JPEG codec from the EXIF rewrite. A descriptor check or an in-memory
 * attachment alone cannot tell us whether the final file still carries a usable gain map.
 * Use only a synthetic fixture and a temporary file, never a photograph or a MediaStore row.
 */
@android.annotation.TargetApi(34)
final class HdrCodecInstrumentationChecks {
    private static final int W = 256;
    private static final int H = 192;

    private HdrCodecInstrumentationChecks() {}

    static String run(Context context, String pinnedSha) throws Exception {
        final OutputDescriptor descriptor = OutputDescriptor.Companion.rendered(
                ExportFormat.ULTRA_HDR, ColorSpace.SRGB, true, OutputBitDepth.UINT8);
        final ByteBuffer bytes = ByteBuffer.allocateDirect(W * H * 12).order(ByteOrder.nativeOrder());
        final FloatBuffer rgb = bytes.asFloatBuffer();
        final float[] scene = new float[(W / 4) * (H / 4)];
        for (int y = 0; y < H; y++) {
            for (int x = 0; x < W; x++) {
                final boolean hot = x >= W * 3 / 4;
                rgb.put(hot ? 2.3f : 0.5f).put(hot ? 1.8f : 0.5f).put(hot ? 1.5f : 0.5f);
                scene[(y / 4) * (W / 4) + x / 4] = hot ? 4f : 0.2f;
            }
        }
        final Bitmap base = DisplayBitmapsKt.simResultToBitmap(bytes, W, H, ColorSpace.SRGB);
        try {
            final int beforeDark = base.getPixel(W / 4, H / 2);
            final int beforeLight = base.getPixel(7 * W / 8, H / 2);
            final HdrGainMap.Result map;
            try (SimResult render = SimResult.Companion.fromExternalBuffer(
                    bytes, W, H, ColorSpace.SRGB, ignored -> kotlin.Unit.INSTANCE)) {
                map = GalleryExportKt.attachRenderedGainmap(
                        render, base, descriptor, null, new SceneLuma(W / 4, H / 4, scene));
            }
            check(map != null && map.getExposureMatch() > 0f && map.getRatioMax() > 2f,
                    "attach: missing scene match or highlight headroom");
            // The bitmap and its gain map must no longer borrow any source samples.
            // Poison the independently owned direct buffer before touching the codec.
            for (int i = 0; i < rgb.capacity(); ++i) rgb.put(i, Float.NaN);
            check(base.getPixel(W / 4, H / 2) == beforeDark
                            && base.getPixel(7 * W / 8, H / 2) == beforeLight && beforeDark != beforeLight,
                    "attach: released source changed the base");
            final float expected = map.getRatioMax();
            inspect(base, expected, "attach");
            final File file = File.createTempFile("hdr-codec-", ".jpg", context.getCacheDir());
            final String receipt;
            final boolean removed;
            try {
                try (FileOutputStream out = new FileOutputStream(file)) {
                    check(base.compress(Bitmap.CompressFormat.JPEG, 95, out),
                            "encode: Bitmap.compress returned false");
                    out.getFD().sync();
                }
                inspectFile(file, expected, "before EXIF");
                ExportExifKt.writeExifToPath(file.getAbsolutePath(),
                        ExportExifKt.readSourceExif(context, null, false), W, H,
                        descriptor.getMetadata().getExifColorSpace());
                inspectFile(file, expected, "after EXIF");
                final ExifInterface exif = new ExifInterface(file.getAbsolutePath());
                check("Argentroom".equals(exif.getAttribute(ExifInterface.TAG_SOFTWARE)),
                        "after EXIF: software tag missing");
                receipt = "HDR_CODEC: PASS api=" + Build.VERSION.SDK_INT + " app_sha256=" + pinnedSha
                        + " source=synthetic before_exif=spatial after_exif=spatial"
                        + " ratio=" + expected + " bytes=" + file.length() + "\n";
            } finally {
                removed = !file.exists() || file.delete();
            }
            check(removed, "cleanup: could not remove synthetic JPEG");
            return receipt;
        } finally {
            base.recycle();
        }
    }

    private static void inspectFile(File file, float expected, String stage) {
        final Bitmap decoded = BitmapFactory.decodeFile(file.getAbsolutePath());
        check(decoded != null, stage + ": JPEG did not decode");
        try {
            inspect(decoded, expected, stage);
        } finally {
            decoded.recycle();
        }
    }

    private static void inspect(Bitmap base, float expected, String stage) {
        check(base.getWidth() == W && base.getHeight() == H, stage + ": base dimensions");
        check(base.hasGainmap(), stage + ": decoded SDR only");
        final Gainmap map = base.getGainmap();
        check(map != null, stage + ": missing gain map");
        for (float ratio : map.getRatioMax()) {
            check(ratio > expected * 0.8f && ratio < expected * 1.2f, stage + ": gain scale");
        }
        for (float gamma : map.getGamma()) {
            check(gamma > 0.9f && gamma < 1.1f, stage + ": gamma");
        }
        check(map.getDisplayRatioForFullHdr() > 1f, stage + ": missing display headroom");
        final Bitmap samples = map.getGainmapContents();
        final int w = samples.getWidth();
        final int h = samples.getHeight();
        check(w >= 8 && h >= 4 && w * H == h * W, stage + ": map geometry");
        final Bitmap pixels = samples.getConfig() == Bitmap.Config.HARDWARE
                ? samples.copy(Bitmap.Config.ARGB_8888, false) : samples;
        check(pixels != null, stage + ": unreadable gain map");
        try {
            final int dark = gain(pixels, w / 4, h / 2);
            final int light = gain(pixels, 7 * w / 8, h / 2);
            check(light - dark > 64, stage + ": lost spatial contrast");
        } finally {
            if (pixels != samples) pixels.recycle();
        }
    }

    private static int gain(Bitmap map, int x, int y) {
        final int pixel = map.getPixel(x, y);
        if (map.getConfig() == Bitmap.Config.ALPHA_8) return Color.alpha(pixel);
        return Math.max(Color.red(pixel), Math.max(Color.green(pixel), Color.blue(pixel)));
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}

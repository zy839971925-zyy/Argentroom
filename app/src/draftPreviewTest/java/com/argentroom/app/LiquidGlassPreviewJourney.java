/* Argentroom — signed-independent Liquid Glass emulator preview. SPDX-License-Identifier: GPL-3.0-only */
package com.argentroom.app;

import android.Manifest;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityNodeInfo;

import com.argentroom.app.settings.AppSettings;
import com.argentroom.app.settings.StudioStyle;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;

/** Runs only when selected explicitly on a disposable debug emulator. All images are synthetic. */
final class LiquidGlassPreviewJourney {
    private static final String FIXTURE = "AR-Dock-Preview-";
    private final Instrumentation inst;
    private final Context context;
    private final UiAutomation ui;
    private final float density;

    private LiquidGlassPreviewJourney(Instrumentation inst) {
        this.inst = inst;
        context = inst.getTargetContext();
        ui = inst.getUiAutomation();
        density = context.getResources().getDisplayMetrics().density;
    }

    static String run(Instrumentation inst) throws Exception {
        return new LiquidGlassPreviewJourney(inst).exercise();
    }

    private String exercise() throws Exception {
        check(Build.VERSION.SDK_INT == 35
                && ("ranchu".equals(Build.HARDWARE) || "goldfish".equals(Build.HARDWARE)),
                "Use a disposable Android 35 emulator");
        check(context.checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED,
                "Grant access to the synthetic gallery on the disposable emulator");
        AccessibilityServiceInfo config = ui.getServiceInfo();
        config.flags |= AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
        ui.setServiceInfo(config);
        final AppSettings prefs = AppSettings.Companion.from(context);
        prefs.setSeenOnboarding(true);
        prefs.setStudioStyle(StudioStyle.GLASS);
        prefs.setReduceMotion(false);
        prefs.setReduceTransparency(false);
        final String opticalProof = LiquidDockShaderProof.run();
        final List<Uri> items = new ArrayList<>();
        Activity scene = null;
        try {
            seed(items);
            Intent i = Objects.requireNonNull(context.getPackageManager().getLaunchIntentForPackage(context.getPackageName()))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            scene = inst.startActivitySync(i);
            check(scene.getWindow().getDecorView().isHardwareAccelerated(), "Preview requires a hardware Canvas");
            final String albumsEmpty = label("album_none_title");
            final Predicate<AccessibilityNodeInfo> photo = n -> label(n).startsWith(FIXTURE);
            final Predicate<AccessibilityNodeInfo> galleryTab = n -> n.isClickable() && id(n, "ar_library_tab_gallery");
            final Predicate<AccessibilityNodeInfo> albumsTab = n -> n.isClickable() && id(n, "ar_library_tab_albums");
            final Predicate<AccessibilityNodeInfo> folderTab = n -> n.isClickable() && id(n, "ar_library_tab_folder");
            await(photo, "real gallery grid");
            try (Shot entry = snapshot()) {
                save(entry.image, "liquid-glass-gallery-entry.png");
            }
            final Rect a = bounds(await(galleryTab, "Gallery hit target"));
            final Rect b = bounds(await(albumsTab, "Albums hit target"));
            final Rect c = bounds(await(folderTab, "Folder hit target"));
            final Rect rail = new Rect(a);
            rail.union(b);
            rail.union(c);
            final Rect add = bounds(await(n -> id(n, "ar_library_add"), "Add photos"));
            final int target = Math.round(48f * density);
            check(a.height() >= target - 1 && b.height() >= target - 1 && c.height() >= target - 1,
                    "Dock tabs must keep their independent 48dp target heights");
            check(!Rect.intersects(a, b) && !Rect.intersects(b, c) && !Rect.intersects(a, c),
                    "Dock target bounds overlap");
            check(!Rect.intersects(add, rail), "Add photos overlaps floating navigation");
            final Rect strip = new Rect(c.left + c.width() / 5, c.top + c.height() / 8,
                    c.right - c.width() / 5, c.top + c.height() * 3 / 8);
            try (Shot before = seeScene(strip)) {
                check(rail.bottom > before.image.getHeight() * .80, "Navigation not floating at the bottom");
                save(before.image, "liquid-glass-gallery-before.png");
                // Move real thumbnails behind the stationary dock, not the dock's tabs.
                swipe(a.centerX(), rail.top - Math.round(85 * density),
                        a.centerX(), rail.top - Math.round(270 * density), 430);
                SystemClock.sleep(700);
                try (Shot after = seeScene(strip)) {
                    int changed = changed(before.image, after.image, strip, 22);
                    check(changed > (strip.width() * strip.height()) / 30,
                            "The colored sample did not track the live grid: " + changed);
                    check(a.equals(bounds(await(galleryTab, "Gallery after scroll"))),
                            "The dock moved with its photo backdrop");
                    save(after.image, "liquid-glass-gallery-scroll.png");
                    // Different in-rail pixels during an actual held, dragged pointer. Releasing
                    // changes the selected tab once, not on hover. Keep starts clear of the system edge.
                    final long down = SystemClock.uptimeMillis();
                    event(down, MotionEvent.ACTION_DOWN, a.centerX(), a.centerY());
                    boolean released = false;
                    try {
                        SystemClock.sleep(ViewConfiguration.getLongPressTimeout() + 190L);
                        for (int x = 1; x <= 8; x++) {
                            event(down, MotionEvent.ACTION_MOVE,
                                    a.centerX() + (b.centerX() - a.centerX()) * x / 8, a.centerY());
                            SystemClock.sleep(20);
                        }
                        check(find(photo) != null, "A held drag left Gallery before releasing");
                        check(find(n -> textOrDescription(n, albumsEmpty)) == null,
                                "Albums content opened before releasing");
                        try (Shot held = snapshot()) {
                            check(changed(after.image, held.image, rail, 20) > 20,
                                    "Physical drag did not change the dock rendering");
                            save(held.image, "liquid-glass-gallery-drag.png");
                        }
                        event(down, MotionEvent.ACTION_UP, b.centerX(), a.centerY());
                        released = true;
                    } finally {
                        if (!released) event(down, MotionEvent.ACTION_CANCEL, b.centerX(), a.centerY());
                    }
                    await(n -> textOrDescription(n, albumsEmpty), "Albums content visible only after release");
                    check(await(galleryTab, "Gallery accessibility target")
                                    .performAction(AccessibilityNodeInfo.ACTION_CLICK),
                            "The real accessibility action could not return to Gallery");
                    await(photo, "Gallery content restored through accessibility");
                    AccessibilityNodeInfo frame = await(n -> label(n).startsWith(FIXTURE) && n.isLongClickable()
                            && bounds(n).centerY() < rail.top - Math.round(12 * density), "real Gallery thumbnail");
                    check(frame.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK), "Photo selection did not start");
                    await(galleryTab, "normal gallery tab to leave selection", false);
                    return "LIQUID_GLASS_PREVIEW: PASS liveColoredPixels=" + after.colored + ", scrollingChanged=" + changed
                            + ", separate48dp=true, navigateOnRelease=true, accessibility=true, selectionClearsDock=true, " + opticalProof + "\n";
                }
            }
        } finally {
            if (scene != null) {
                Activity closing = scene;
                inst.runOnMainSync(closing::finish);
            }
            for (Uri item : items) context.getContentResolver().delete(item, null, null);
        }
    }

    private void seed(List<Uri> out) throws Exception {
        ContentResolver resolver = context.getContentResolver();
        Uri collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
        long time = System.currentTimeMillis();
        final int[] shades = { 0xfff53222, 0xff24f444, 0xff2449fe, 0xfff9e73c, 0xffef20ca, 0xff0bdfed };
        final int extent = 192;
        Bitmap photo = Bitmap.createBitmap(extent, extent, Bitmap.Config.ARGB_8888);
        int[] pixels = new int[extent * extent];
        try {
            for (int k = 0; k < 40; k++) {
                for (int y = 0; y < extent; y++) for (int x = 0; x < extent; x++) {
                    pixels[y * extent + x] = shades[(y / 31 + x / 53 + k / 2) % shades.length];
                }
                photo.setPixels(pixels, 0, extent, 0, 0, extent, extent);
                ContentValues meta = new ContentValues();
                meta.put(MediaStore.Images.Media.DISPLAY_NAME, FIXTURE + String.format(java.util.Locale.ROOT, "%02d.jpg", k));
                meta.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                meta.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/ArgentroomPreview/");
                meta.put(MediaStore.Images.Media.DATE_TAKEN, time - k * 3000L);
                meta.put(MediaStore.Images.Media.IS_PENDING, 1);
                Uri uri = Objects.requireNonNull(resolver.insert(collection, meta));
                out.add(uri);
                try (OutputStream file = Objects.requireNonNull(resolver.openOutputStream(uri))) {
                    check(photo.compress(Bitmap.CompressFormat.JPEG, 90, file), "Synthetic JPEG encode failed");
                }
                ContentValues done = new ContentValues();
                done.put(MediaStore.Images.Media.IS_PENDING, 0);
                check(resolver.update(uri, done, null, null) == 1, "Synthetic JPEG not published");
            }
        } finally {
            photo.recycle();
        }
    }

    private AccessibilityNodeInfo await(Predicate<AccessibilityNodeInfo> match, String what) {
        return await(match, what, true);
    }

    private AccessibilityNodeInfo await(Predicate<AccessibilityNodeInfo> match, String what, boolean present) {
        final long end = SystemClock.uptimeMillis() + 20_000;
        do {
            AccessibilityNodeInfo n = find(match);
            if ((n != null) == present) return n;
            SystemClock.sleep(110);
        } while (SystemClock.uptimeMillis() < end);
        throw new AssertionError("Timed out waiting for " + what);
    }

    private AccessibilityNodeInfo find(Predicate<AccessibilityNodeInfo> match) {
        AccessibilityNodeInfo root = ui.getRootInActiveWindow();
        if (root == null) return null;
        ArrayDeque<AccessibilityNodeInfo> depth = new ArrayDeque<>();
        depth.add(root);
        while (!depth.isEmpty()) {
            AccessibilityNodeInfo n = depth.removeFirst();
            if (n.isVisibleToUser() && context.getPackageName().equals(String.valueOf(n.getPackageName())) && match.test(n)) return n;
            for (int c = 0; c < n.getChildCount(); c++) {
                AccessibilityNodeInfo child = n.getChild(c);
                if (child != null) depth.addLast(child);
            }
        }
        return null;
    }

    private Shot seeScene(Rect strip) {
        final long end = SystemClock.uptimeMillis() + 15_000L;
        do {
            Shot s = snapshot();
            int saturated = 0;
            for (int y = strip.top; y < strip.bottom; y += 2) for (int x = strip.left; x < strip.right; x += 2) {
                int p = s.image.getPixel(x, y), r = Color.red(p), g = Color.green(p), b = Color.blue(p);
                if (Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b)) > 50) saturated++;
            }
            // In this unselected strip there are no FG images or accent fills. The fallback is
            // too opaque to transmit >50 RGB chroma from even the saturated synthetic inputs.
            if (saturated > 24) { s.colored = saturated; return s; }
            s.close();
            SystemClock.sleep(200);
        } while (SystemClock.uptimeMillis() < end);
        throw new AssertionError("No colorful live background sampled inside the unselected glass strip");
    }

    private Shot snapshot() {
        Bitmap b = Objects.requireNonNull(ui.takeScreenshot(), "No Android screen capture");
        if (b.getConfig() != Bitmap.Config.HARDWARE) return new Shot(b);
        Bitmap software = b.copy(Bitmap.Config.ARGB_8888, false);
        b.recycle();
        return new Shot(Objects.requireNonNull(software));
    }

    private void save(Bitmap image, String name) throws Exception {
        File dir = new File(context.getFilesDir(), "liquid-glass-preview");
        if (!dir.isDirectory()) check(dir.mkdirs(), "No evidence folder");
        try (FileOutputStream file = new FileOutputStream(new File(dir, name))) {
            check(image.compress(Bitmap.CompressFormat.PNG, 100, file), "Screenshot encode failed");
        }
    }

    private void swipe(int sx, int sy, int ex, int ey, long duration) {
        final long start = SystemClock.uptimeMillis();
        event(start, MotionEvent.ACTION_DOWN, sx, sy);
        for (int p = 1; p <= 18; p++) {
            SystemClock.sleep(duration / 18);
            event(start, MotionEvent.ACTION_MOVE, sx + (ex - sx) * p / 18, sy + (ey - sy) * p / 18);
        }
        event(start, MotionEvent.ACTION_UP, ex, ey);
    }

    private void event(long down, int action, int x, int y) {
        MotionEvent e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0);
        e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try {
            check(ui.injectInputEvent(e, true), "Android did not inject touch action: " + action);
        } finally {
            e.recycle();
        }
    }

    private static int changed(Bitmap before, Bitmap after, Rect window, int min) {
        int result = 0;
        for (int y = window.top; y < window.bottom; y += 2) for (int x = window.left; x < window.right; x += 2) {
            int a = before.getPixel(x, y), b = after.getPixel(x, y);
            if (Math.abs(Color.red(a) - Color.red(b)) + Math.abs(Color.green(a) - Color.green(b))
                    + Math.abs(Color.blue(a) - Color.blue(b)) > min) result++;
        }
        return result;
    }

    private String label(String resource) {
        return context.getString(context.getResources().getIdentifier(resource, "string", context.getPackageName()));
    }

    private static Rect bounds(AccessibilityNodeInfo n) { Rect r = new Rect(); n.getBoundsInScreen(r); return r; }
    private static String label(AccessibilityNodeInfo n) {
        return n.getContentDescription() != null ? n.getContentDescription().toString()
                : n.getText() != null ? n.getText().toString() : "";
    }
    private static boolean textOrDescription(AccessibilityNodeInfo n, String expected) {
        return expected.equals(String.valueOf(n.getText())) || expected.equals(String.valueOf(n.getContentDescription()));
    }
    private static boolean id(AccessibilityNodeInfo n, String id) {
        final String found = n.getViewIdResourceName();
        return id.equals(found) || (found != null && found.endsWith(":id/" + id));
    }
    private static void check(boolean pass, String msg) { if (!pass) throw new AssertionError(msg); }

    private static final class Shot implements AutoCloseable {
        final Bitmap image;
        int colored;
        Shot(Bitmap image) { this.image = image; }
        @Override public void close() { image.recycle(); }
    }
}

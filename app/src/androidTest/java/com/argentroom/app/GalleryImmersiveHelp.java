/* SPDX-License-Identifier: GPL-3.0-only */
package com.argentroom.app;

/** Pinned Android first-use hint identity, intentionally independent of localized text. */
final class GalleryImmersiveHelp {
    static final String TITLE = "ImmersiveModeConfirmation";
    private GalleryImmersiveHelp() {}
    static boolean trustedOwner(String pkg) {
        return "android".equals(pkg) || "com.android.systemui".equals(pkg);
    }
    static boolean matchesWindow(String title, String pkg, boolean system,
                                 boolean focused, boolean active) {
        // Android 15 WMS does not always expose LayoutParams' title to
        // accessibility. The three same-window resources are still required.
        return system && focused && active && (title.isEmpty() || TITLE.equals(title))
                && trustedOwner(pkg);
    }
    static String controlTag(String pkg, String id) {
        if (!trustedOwner(pkg) || !id.startsWith(pkg + ":id/")) return "";
        switch (id.substring(pkg.length() + 4)) {
            case "immersive_cling_title": return "lesson-title";
            case "immersive_cling_description": return "lesson-description";
            case "ok": return "lesson-ok";
            default: return "";
        }
    }
    static boolean matchesControls(int lessonTitle, int lessonDescription, int clickableOk) {
        return lessonTitle == 1 && lessonDescription == 1 && clickableOk == 1;
    }
    /** Input preparation only. A system focus change restarts the interval, never bypasses it. */
    static final class Settle {
        static final long HOLD_MS = 1_250L;
        private int editorWindow = -1;
        private long since;
        boolean observe(long monotonicMs, int activeFocusedApp, boolean lessonStillPresent) {
            if (activeFocusedApp < 0 || lessonStillPresent) {
                editorWindow = -1;
                return false;
            }
            if (editorWindow != activeFocusedApp) {
                editorWindow = activeFocusedApp;
                since = monotonicMs;
                return false;
            }
            return monotonicMs - since >= HOLD_MS;
        }
    }

    static String titleTag(String title) {
        if (TITLE.equals(title)) return TITLE;
        if (title.startsWith("Application Not Responding: ")) return "ApplicationNotResponding";
        if (title.startsWith("Application Error: ")) return "ApplicationError";
        return title.isEmpty() ? "no-title" : "other-title";
    }
}

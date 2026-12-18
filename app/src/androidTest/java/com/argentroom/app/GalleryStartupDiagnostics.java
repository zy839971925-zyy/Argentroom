/* SPDX-License-Identifier: GPL-3.0-only */
package com.argentroom.app;

/** Reduces boot UI signals to fixed tags. These are observations, never permission to dismiss a window. */
final class GalleryStartupDiagnostics {
    private static final String APP = "com.argentroom.app";
    private GalleryStartupDiagnostics() {}

    static String title(String title) {
        switch (title) {
            case "": return "no-title";
            case "Application Not Responding: " + APP: return "target-anr-window";
            case "Application Error: " + APP: return "target-error-window";
            case "Application Not Responding: com.android.systemui": return "system-ui-anr-window";
            case "Application Error: com.android.systemui": return "system-ui-error-window";
            case "ImmersiveModeConfirmation": return "immersive-lesson-window";
            case "DeprecatedAbiDialog": return "abi-warning-window";
            case "UnsupportedDisplaySizeDialog": return "display-warning-window";
            case "UnsupportedCompileSdkDialog": return "compile-sdk-warning-window";
            case "DeprecatedTargetSdkVersionDialog": return "target-sdk-warning-window";
            case "Factory Error": return "factory-error-window";
            default: return "other-title";
        }
    }

    static String resource(String id) {
        switch (id) {
            case "android:id/alertTitle": return "alert-title";
            case "android:id/message": return "alert-body";
            case "android:id/button1": return "action1";
            case "android:id/button2": return "action2";
            case "android:id/button3": return "action3";
            case "android:id/aerr_close": return "close-action";
            case "android:id/aerr_wait": return "wait-action";
            case "android:id/aerr_report": return "report-action";
            case "android:id/aerr_restart": return "restart-action";
            case "android:id/immersive_cling_title": return "lesson-title";
            case "android:id/immersive_cling_description": return "lesson-body";
            default: return "";
        }
    }

    static String viewClass(String name) {
        switch (name) {
            case "android.app.AlertDialog": return "AlertDialog";
            case "android.app.Dialog": return "Dialog";
            case "android.widget.TextView": return "TextView";
            case "android.widget.Button": return "Button";
            case "android.widget.FrameLayout": return "FrameLayout";
            case "android.widget.LinearLayout": return "LinearLayout";
            case "android.widget.ScrollView": return "ScrollView";
            case "android.view.View": return "View";
            default: return "other-class";
        }
    }

    static String textSignal(String text) {
        switch (text.replace('’', (char)39)) {
            case "Argentroom isn't responding": return "target-anr-text";
            case "Argentroom keeps stopping":
            case "Argentroom has stopped": return "target-crash-text";
            case "System UI isn't responding": return "system-ui-anr-text";
            case "System UI keeps stopping":
            case "System UI has stopped": return "system-ui-crash-text";
            case "System isn't responding":
            case "Process system isn't responding": return "platform-anr-text";
            case "Close app": return "close-label";
            case "Wait": return "wait-label";
            case "App info": return "app-info-label";
            case "Open app again": return "reopen-label";
            case "Send feedback": return "feedback-label";
            default: return "";
        }
    }
}

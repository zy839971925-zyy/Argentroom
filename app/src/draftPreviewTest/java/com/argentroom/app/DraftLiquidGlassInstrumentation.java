/* SPDX-License-Identifier: GPL-3.0-only */
package com.argentroom.app;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.Bundle;
import android.util.Log;

/** Used only by build_liquid_glass_preview_apk.sh; not in the ordinary release test APK. */
public final class DraftLiquidGlassInstrumentation extends Instrumentation {
    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            result.putString("stream", LiquidGlassPreviewJourney.run(this));
            finish(Activity.RESULT_OK, result);
        } catch (Throwable failure) {
            Log.e("LiquidGlassPreview", "Android preview failed", failure);
            result.putString("stream", "LIQUID_GLASS_PREVIEW: FAIL\n" + Log.getStackTraceString(failure));
            finish(Activity.RESULT_CANCELED, result);
        }
    }
}

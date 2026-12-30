// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.lab

import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel

/** No retained engine and no camera, networking, file or recipe APIs on the bridge. */
class FieldGuideActivity : FlutterActivity() {
    private var startNanos = 0L
    private var recorded = false
    override fun onCreate(state: Bundle?) {
        startNanos = SystemClock.elapsedRealtimeNanos()
        super.onCreate(state)
    }
    override fun configureFlutterEngine(engine: FlutterEngine) {
        super.configureFlutterEngine(engine)
        MethodChannel(engine.dartExecutor.binaryMessenger,"app.argentroom/field-guide")
            .setMethodCallHandler { call, result ->
                val probe = applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0
                if(call.method == "environment") result.success(mapOf(
                    "measure" to probe,
                    "reduce" to intent.getBooleanExtra("reduce",false),
                    "lang" to resources.configuration.locales[0].language,
                )) else if (call.method == "timing" && probe) {
                    val n=call.argument<Int>("frames")
                    val m=call.argument<Int>("raster_p50_us");val p=call.argument<Int>("raster_p95_us")
                    if(n!=null && m!=null && p!=null) Log.i("FieldGuideTiming","engine_raster=$n,$m,$p")
                    result.success(null)
                } else result.notImplemented()
            }
    }
    override fun onFlutterUiDisplayed() {
        super.onFlutterUiDisplayed()
        if(!recorded) {
            recorded = true
            Log.i("FieldGuideTiming","activity_to_flutter_draw_ms=" + (SystemClock.elapsedRealtimeNanos()-startNanos)/1_000_000)
        }
    }
}

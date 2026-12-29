// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import android.util.Log

/** Standalone developer storage proof. The official release instrumentation
 * and its source set never acquire this runner, fixture or dispatch path. */
class NightPortablePrivateStorageInstrumentation : Instrumentation() {
    private var arguments = Bundle.EMPTY
    override fun onCreate(arguments: Bundle?) {
        this.arguments = arguments ?: Bundle.EMPTY
        super.onCreate(arguments)
        start()
    }
    override fun onStart() {
        val result = Bundle()
        try {
            check(arguments.size() == 1)
            val phase = checkNotNull(arguments.getString("night_private_restore_phase"))
            result.putString("stream", NightPortablePrivateStorageChecks.run(targetContext, phase))
            finish(Activity.RESULT_OK, result)
        } catch (failure: Throwable) {
            result.putString("stream", Log.getStackTraceString(failure))
            finish(Activity.RESULT_CANCELED, result)
        }
    }
}

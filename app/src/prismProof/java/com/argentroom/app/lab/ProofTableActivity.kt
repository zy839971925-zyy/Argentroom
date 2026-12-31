// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.lab

import android.app.Activity
import android.content.Intent
import com.argentroom.app.silverphase.*
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel

/** Only an explicitly mounted, same-process set of <=4 rendered miniatures is readable. */
class ProofTableActivity : FlutterActivity() {
    override fun configureFlutterEngine(engine: FlutterEngine) {
        super.configureFlutterEngine(engine)
        MethodChannel(engine.dartExecutor.binaryMessenger, "app.argentroom/proof-table")
            .setMethodCallHandler { call, reply ->
                val token = intent.getStringExtra(PROOF_TOKEN)
                val mount = ProofGuestSession.get(token)
                when (call.method) {
                    "read" -> reply.success(mount?.let { m -> mapOf(
                        "current" to m.current, "dark" to m.dark, "reduced" to m.reduced,
                        "lang" to resources.configuration.locales[0].toLanguageTag(),
                        "words" to mapOf(
                            "title" to getString(com.argentroom.app.R.string.proof_table),
                            "note" to getString(com.argentroom.app.R.string.proof_table_screen_proofs),
                            "use" to getString(com.argentroom.app.R.string.proof_table_use),
                        ),
                        "plates" to m.plates.map { mapOf("id" to it.id, "name" to it.label, "png" to it.png) },
                    ) })
                    "apply" -> {
                        val picked = call.arguments as? String
                        if (mount == null || picked == null || mount.plates.none { it.id == picked }) {
                            reply.error("expired", "Proof session expired", null)
                        } else {
                            setResult(Activity.RESULT_OK, Intent().putExtra(PROOF_TOKEN, token).putExtra(PROOF_PICK, picked))
                            reply.success(null); finish()
                        }
                    }
                    "close" -> { setResult(Activity.RESULT_CANCELED); reply.success(null); finish() }
                    else -> reply.notImplemented()
                }
            }
    }
}

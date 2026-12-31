// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.lifecycle.LifecycleOwner
import com.argentroom.app.diagnostics.Diag

/** One binding owns its optional analyzer and latest-frame mailbox. A third stream may
 * be rejected on a phone that can capture perfectly well. Retain the *same* still
 * use case and physical selector; retry configuration without the monitor, never a shutter. */
internal class FinderMeterBinding(
    private val provider: ProcessCameraProvider, private val lifecycle: LifecycleOwner,
    private val selector: CameraSelector, private val preview: Preview,
    private val monitor: Boolean, private val createMailbox: () -> MeterSampleHandoff<MeterSample>,
    private val createAnalyzer: (MeterSampleHandoff<MeterSample>) -> ImageAnalysis,
    private val onRelease: (MeterSampleHandoff<MeterSample>) -> Unit,
    private val onRefused: () -> Unit,
) {
    private var refused = false
    private var analyzer: ImageAnalysis? = null
    private var mailbox: MeterSampleHandoff<MeterSample>? = null

    fun bind(still: ImageCapture): Result<Camera> {
        if (monitor && !refused) {
            val withMonitor = runCatching {
                val delivery = createMailbox()
                mailbox = delivery
                val meter = createAnalyzer(delivery)
                analyzer = meter
                provider.bindToLifecycle(lifecycle, selector, preview, still, meter)
            }
            if (withMonitor.isSuccess) return withMonitor
            close()
            refused = true
            onRefused()
            runCatching { provider.unbind(preview, still) }
            Diag.w("camera meter stream refused; preserving capture format")
        }
        return runCatching { provider.bindToLifecycle(lifecycle, selector, preview, still) }
    }
    fun close() {
        mailbox?.let { it.close(); onRelease(it) }
        mailbox = null
        analyzer?.let { it.clearAnalyzer(); runCatching { provider.unbind(it) } }
        analyzer = null
    }
}

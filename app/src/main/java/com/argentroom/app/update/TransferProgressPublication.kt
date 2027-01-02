// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.update

/** Atomically reduce immutable measurement samples. Bytes alone cannot order
 * samples after a full HTTP restart: the old idle ticker may carry more
 * bytes than the new response. StateFlow's update can retry its lambda,
 * so membership and ordering are pure checks on the current stage. */
internal fun UpdateStage.Downloading.withTransferSample(sample:TransferMeter.Sample):UpdateStage.Downloading =
    if(sample.ordinal<=sampleOrdinal||sample.total!=total)this
    else UpdateStage.Downloading(sample.fraction,sample.received,sample.total,sample.bytesPerSecond,sample.ordinal)

/**
 * Keep only this active transfer's latest immutable sample. While the
 * update dialog is hidden, network writes do not update the app-wide
 * UI StateFlow. Opening it and publishing samples share this small lock,
 * so a stall immediately before opening cannot lose the latest bytes.
 * The consumer is a non-suspending, short StateFlow update only.
 */
internal class ActiveTransferProgress(initial:UpdateStage.Downloading) {
    private var latest=initial

    @Synchronized
    fun record(sample:TransferMeter.Sample, publish:(UpdateStage.Downloading)->Unit) {
        val next=latest.withTransferSample(sample)
        if(next===latest)return
        latest=next
        publish(next)
    }

    @Synchronized
    fun reveal(publish:(UpdateStage.Downloading)->Unit) = publish(latest)
}


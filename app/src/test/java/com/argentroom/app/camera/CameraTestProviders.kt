// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.FileProvider
import com.argentroom.app.source.SharedSourceCopies
import org.robolectric.shadows.ShadowContentResolver

/** FileProvider caches path strategies by authority. Each host test has a different
 * filesDir, even across classes. Reattach the real providers to its manifest roots. */
internal fun bindCameraTestProviders(app: Context, shares: FileProvider = FileProvider()) {
    fun attach(id: String, provider: FileProvider) {
        val info = checkNotNull(app.packageManager.resolveContentProvider(id, PackageManager.GET_META_DATA))
        provider.attachInfo(app, info)
        ShadowContentResolver.registerProviderInternal(id, provider)
    }
    attach(SpCameraStorage.authority(app), SpCameraFileProvider())
    attach(SharedSourceCopies.authority(app), shares)
}

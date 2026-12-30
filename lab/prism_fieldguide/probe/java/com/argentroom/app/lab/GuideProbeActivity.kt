// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.lab

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.argentroom.app.settings.AboutScreen
import com.argentroom.app.ui.SpektraTheme

/** Disposable x86 probe: mount the actual production About screen and its actual guide button.
 * The release-size comparison and normal builds do not include this Activity. */
class GuideProbeActivity : ComponentActivity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setContent { SpektraTheme(dark=true,dynamicColor=false){ AboutScreen() } }
    }
}

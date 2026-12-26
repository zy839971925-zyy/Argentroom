// Argentroom for Android — explicit user-owned support mail composer. GPLv3.
package com.argentroom.app

import android.content.Intent
import com.argentroom.app.settings.Links
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AboutContactTest {
    @Test fun supportOpensOnlyAnEmptyMailComposerAtTheExplicitAddress() {
        val app = RuntimeEnvironment.getApplication()
        assertTrue(Links.openSupportEmail(app))
        val intent = shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_SENDTO, intent.action)
        assertEquals("mailto", intent.data?.scheme)
        assertEquals(Links.SUPPORT_EMAIL, intent.data?.schemeSpecificPart)
        assertNull(intent.clipData)
        assertNull(intent.getStringExtra(Intent.EXTRA_TEXT))
        assertFalse(intent.hasExtra(Intent.EXTRA_STREAM))
    }
}

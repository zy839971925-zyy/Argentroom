/* Argentroom for Android — large Fast exports do not write speculative payloads. GPLv3. */
package com.argentroom.app

import com.argentroom.app.render.ExportReusePolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportReusePolicyTest {
    @Test
    fun thresholdIsInclusiveAndExactIsNeverSkipped() {
        val policy = ExportReusePolicy()
        assertFalse(policy.skipFreshStore(true, 3999, 2000))
        assertTrue(policy.skipFreshStore(true, 4000, 2000))
        assertTrue(policy.skipFreshStore(true, 3840, 2160))
        assertTrue(policy.skipFreshStore(true, 4000, 6000))
        assertFalse(policy.skipFreshStore(false, 8192, 6144))
    }

    @Test
    fun idleSuppressionRequiresCommitAndRearmsOnAnotherPayloadIdentity() {
        val policy = ExportReusePolicy()
        assertTrue(policy.skipFreshStore(true, 6000, 4000))
        assertFalse(policy.suppressIdle("image-A")) // failure/cancel before publication
        policy.publishedWithoutStore("image-A")
        assertTrue(policy.suppressIdle("image-A"))
        assertTrue(policy.suppressIdle("image-A")) // repeated recomposition; still same edit
        assertFalse(policy.suppressIdle("image-B"))
        assertFalse(policy.suppressIdle("image-A"))
    }

    @Test
    fun aNewCommitReplacesThePreviousSuppression() {
        val policy = ExportReusePolicy()
        policy.publishedWithoutStore("A")
        policy.publishedWithoutStore("B")
        assertTrue(policy.suppressIdle("B"))
        assertFalse(policy.suppressIdle("A"))
    }
}

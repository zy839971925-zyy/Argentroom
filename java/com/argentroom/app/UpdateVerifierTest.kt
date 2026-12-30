/*
 * Argentroom for Android — in-app update APK acceptance rule. GPLv3.
 */
package com.argentroom.app

import com.argentroom.app.editor.*
import com.argentroom.app.update.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdateVerifierTest {

    private val release = "a".repeat(64)
    private val debugKey = "d".repeat(64)
    private val rotated = "b".repeat(64)

    private fun check(
        archive: ArchiveFacts?,
        installedSigners: Set<String> = setOf(release),
        installedVersionCode: Long = 13,
    ) = UpdateVerifier.check(
        expectedPackage = "com.argentroom.app",
        installedVersionCode = installedVersionCode,
        installedSigners = installedSigners,
        tag = "v0.12.0",
        archive = archive,
    )

    private val good = ArchiveFacts("com.argentroom.app", 14, "0.12.0", setOf(release))

    @Test
    fun actualVersionCodeSequenceRequiresOriginalReleaseSignerAndExactNewVersion() {
        val signer="9e872928865be610c16c5eae357ef37d167074bb368882df122ebb6c487592e4"
        val candidate=ArchiveFacts("com.argentroom.app",50,"2.0.1",setOf(signer))
        fun checked(oldCode:Long,facts:ArchiveFacts)=UpdateVerifier.check("com.argentroom.app",
            oldCode,setOf(signer),"v2.0.1",facts)
        assertNull(checked(48,candidate))
        assertNull(checked(49,candidate))
        assertEquals(VerifyFailure.NOT_NEWER,checked(50,candidate))
        assertEquals(VerifyFailure.WRONG_VERSION,checked(49,candidate.copy(versionName="2.0")))
        assertEquals(VerifyFailure.WRONG_SIGNER,checked(49,candidate.copy(signers=setOf(debugKey))))
    }

    @Test
    fun theNextReleaseSignedWithTheSameKeyIsAccepted() {
        assertNull(check(good))
        // A key rotation whose proven lineage includes the installed key is also accepted.
        assertNull(check(good.copy(signers = setOf(rotated, release))))
    }

    @Test
    fun anythingElseIsRejectedBeforeTheInstaller() {
        assertEquals(VerifyFailure.UNREADABLE, check(null))
        assertEquals(VerifyFailure.WRONG_PACKAGE, check(good.copy(packageName = "com.evil")))
        assertEquals(VerifyFailure.WRONG_PACKAGE, check(good.copy(packageName = null)))
        assertEquals(VerifyFailure.NOT_NEWER, check(good.copy(versionCode = 13)))
        assertEquals(VerifyFailure.NOT_NEWER, check(good.copy(versionCode = 12)))
        assertEquals(VerifyFailure.WRONG_VERSION, check(good.copy(versionName = "0.11.0")))
        assertEquals(VerifyFailure.WRONG_SIGNER, check(good.copy(signers = setOf(rotated))))
        assertEquals(VerifyFailure.WRONG_SIGNER, check(good.copy(signers = emptySet())))
        // A debug / self-built install can never be updated in place by the release.
        assertEquals(VerifyFailure.WRONG_SIGNER, check(good, installedSigners = setOf(debugKey)))
        // No installed signer read: fail closed rather than vacuously pass containsAll().
        assertEquals(VerifyFailure.WRONG_SIGNER, check(good, installedSigners = emptySet()))
    }
}

package com.craxiom.networksurvey.util

import com.craxiom.networksurvey.constants.NsAnalyticsConstants
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Which 401/403 answers end a registration. A revoked phone used to keep polling the device
 * status endpoint with a dead token because the status check treated 401 INVALID_TOKEN as a
 * temporary failure, while the upload worker already cleaned up on it.
 */
class NsAnalyticsUtilsTest {

    @Test
    fun invalidTokenEndsTheRegistration() {
        assertTrue(
            NsAnalyticsUtils.isRegistrationGone(401, NsAnalyticsConstants.ERROR_CODE_INVALID_TOKEN)
        )
    }

    @Test
    fun deregisteredEndsTheRegistration() {
        assertTrue(
            NsAnalyticsUtils.isRegistrationGone(
                403,
                NsAnalyticsConstants.ERROR_CODE_DEVICE_DEREGISTERED
            )
        )
    }

    @Test
    fun otherAuthErrorsAreTemporary() {
        assertFalse(NsAnalyticsUtils.isRegistrationGone(401, null))
        assertFalse(NsAnalyticsUtils.isRegistrationGone(401, "AUTH_ERROR"))
        assertFalse(
            NsAnalyticsUtils.isRegistrationGone(403, NsAnalyticsConstants.ERROR_CODE_VIEWER_CANNOT_UPLOAD)
        )
    }

    @Test
    fun onlyAnAuthStatusCounts() {
        // A 500 that happens to carry the code is a server failure, not a dead token.
        assertFalse(
            NsAnalyticsUtils.isRegistrationGone(500, NsAnalyticsConstants.ERROR_CODE_INVALID_TOKEN)
        )
    }
}

package com.craxiom.networksurvey.scout.firmware

import android.content.Context
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.Base64

/**
 * The background check waits a day only after a successful fetch: a failed one is tried again, and
 * a cache from before ML-DSA-87 signing, or one that no longer verifies, is replaced at once. A
 * cached manifest is only used when both of its signatures still verify.
 */
@RunWith(RobolectricTestRunner::class)
class FirmwareReleaseCacheTest {
    private val preferences = RuntimeEnvironment.getApplication().getSharedPreferences("firmware-cache-test", Context.MODE_PRIVATE)
    private val manifest = FirmwareTestData.manifestJson(FirmwareTestData.image()).toByteArray()
    private val signed = FirmwareTestData.signedManifest(manifest)
    private var nowMs = 2 * FirmwareConstants.CHECK_INTERVAL_MS
    private var online = false
    private var fetches = 0

    private val fetcher = FirmwareFetching { url, _ ->
        fetches++
        if (!online) throw FirmwareFetchException(FirmwareFetchException.Kind.NETWORK, "offline")
        val path = url.toString()
        when {
            path.endsWith(FirmwareConstants.ML_DSA_SIGNATURE_SUFFIX) -> signed.mlDsaSignature
            path.endsWith(FirmwareConstants.SIGNATURE_SUFFIX) -> signed.signature
            else -> manifest
        }
    }
    private val cache = FirmwareReleaseCache(
        preferences,
        FirmwareCatalog(FirmwareTestData.trust, fetcher, InMemoryFirmwareReleaseHistory(), MANIFEST),
        { nowMs },
    )

    @Test
    fun aFailedCheck_doesNotStartTheWait() = runTest {
        cache.refreshIfStale()
        cache.refreshIfStale()

        assertEquals("each offline try reaches for the manifest", 2, fetches)
    }

    @Test
    fun aSuccessfulCheck_waitsADay() = runTest {
        online = true
        cache.refreshIfStale()
        assertEquals("the manifest and its two signatures", 3, fetches)
        assertNotNull(cache.cached())

        nowMs += FirmwareConstants.CHECK_INTERVAL_MS - 1
        cache.refreshIfStale()
        assertEquals(3, fetches)

        nowMs += 1
        cache.refreshIfStale()
        assertEquals(6, fetches)
    }

    @Test
    fun aCacheFromBeforeMlDsaSigning_isNotUsed_andIsRefetchedAtOnce() = runTest {
        // What an app version that checked only Ed25519 kept, checked just now
        preferences.edit()
            .putString(FirmwareConstants.PREFERENCE_CACHED_MANIFEST, Base64.getEncoder().encodeToString(manifest))
            .putString(FirmwareConstants.PREFERENCE_CACHED_SIGNATURE, Base64.getEncoder().encodeToString(signed.signature))
            .putLong(FirmwareConstants.PREFERENCE_CHECKED_AT, nowMs)
            .commit()
        assertNull(cache.cached())

        online = true
        cache.refreshIfStale()

        assertEquals("the day's wait is skipped", 3, fetches)
        assertTrue(preferences.contains(FirmwareConstants.PREFERENCE_CACHED_ML_DSA_SIGNATURE))
        assertNotNull(cache.cached())
    }

    @Test
    fun aCachedManifestWhoseMlDsaSignatureNoLongerVerifies_isNotUsed() = runTest {
        online = true
        cache.refreshIfStale()
        assertNotNull(cache.cached())

        val other = FirmwareTestData.signedManifest("something else".toByteArray())
        preferences.edit()
            .putString(FirmwareConstants.PREFERENCE_CACHED_ML_DSA_SIGNATURE, Base64.getEncoder().encodeToString(other.mlDsaSignature))
            .commit()

        assertNull(cache.cached())
    }

    @Test
    fun aCachedManifestThatNoLongerVerifies_isRefetchedAtOnce() = runTest {
        online = true
        cache.refreshIfStale()
        assertEquals(3, fetches)

        preferences.edit()
            .putString(FirmwareConstants.PREFERENCE_CACHED_SIGNATURE, Base64.getEncoder().encodeToString(ByteArray(64)))
            .commit()
        assertNull(cache.cached())

        cache.refreshIfStale()

        assertEquals("the day's wait is skipped", 6, fetches)
        assertNotNull(cache.cached())
    }

    private companion object {
        const val MANIFEST = "https://example.com/fw/firmware-manifest.json"
    }
}

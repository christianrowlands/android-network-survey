package com.craxiom.networksurvey.scout.firmware

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64

/**
 * The built-in key pairs are the firmware repository's release and backup pairs, key and signature
 * lengths are enforced, and [FirmwareTrust.trustedSigner] accepts data only when both signatures
 * come from one trusted pair.
 */
class FirmwareTrustTest {
    private val data = "a release manifest".toByteArray(StandardCharsets.UTF_8)
    private val release = TestFirmwareSigner(FirmwareTrust.RELEASE_PAIR_NAME)
    private val backup = TestFirmwareSigner(FirmwareTrust.BACKUP_PAIR_NAME)
    private val trust = FirmwareTrust(listOf(release.keyPair, backup.keyPair))

    @Test
    fun `the built-in keys are the firmware repository's release and backup public keys`() {
        // SHA-256 of the raw keys in network-survey-esp32 scripts/keys/*.pub
        assertEquals("61864349dc034f0adcf606675cae20f193cc81c89a0a865387c92cf4dcc8870e", fingerprint(FirmwareTrust.RELEASE_KEY_BASE64, 32))
        assertEquals("fa63da8c7b7136ad5b3905a9b3c78de085d7f8e9a1892cba7b7fa2e3e90260c0", fingerprint(FirmwareTrust.RELEASE_ML_DSA_KEY_BASE64, 2592))
        assertEquals("2c999042ba2079b6b925b49f7fd408b1763d2e11daf62fe65fbba57893dcfbbb", fingerprint(FirmwareTrust.BACKUP_KEY_BASE64, 32))
        assertEquals("edb684b52a91c14d224498c1e7f5157f96f9e5c4a84db386c9cf269fe3b8bf22", fingerprint(FirmwareTrust.BACKUP_ML_DSA_KEY_BASE64, 2592))
        // Building the trust list parses every key
        FirmwareTrust.RELEASE
    }

    @Test
    fun `keys of the wrong length are refused`() {
        for (size in listOf(0, 31, 33)) {
            assertTrue(throwsIllegalArgument { FirmwareSigningKey(ByteArray(size)) })
        }
        for (size in listOf(0, FirmwareMlDsaKey.PUBLIC_KEY_BYTES - 1, FirmwareMlDsaKey.PUBLIC_KEY_BYTES + 1, 1952)) {
            assertTrue("$size bytes", throwsIllegalArgument { FirmwareMlDsaKey(ByteArray(size)) })
        }
    }

    @Test
    fun `an ML-DSA-87 key may be wrapped over lines like the pub files`() {
        val wrapped = FirmwareTrust.RELEASE_ML_DSA_KEY_BASE64.chunked(64).joinToString("\n", postfix = "\n")

        FirmwareMlDsaKey.fromBase64(wrapped)
    }

    @Test
    fun `ML-DSA-87 signatures decode from base64 text or raw bytes of exactly 4627 bytes`() {
        val signature = release.signMlDsa(data)
        val text = (Base64.getEncoder().encodeToString(signature) + "\n").toByteArray(StandardCharsets.UTF_8)

        assertEquals(FirmwareMlDsaKey.SIGNATURE_BYTES, signature.size)
        assertArrayEquals(signature, FirmwareTrust.decodeMlDsaSignature(text))
        assertArrayEquals(signature, FirmwareTrust.decodeMlDsaSignature(signature))
        assertNull(FirmwareTrust.decodeMlDsaSignature(Base64.getEncoder().encode(signature.copyOf(FirmwareMlDsaKey.SIGNATURE_BYTES - 1))))
        assertNull(FirmwareTrust.decodeMlDsaSignature(Base64.getEncoder().encode(signature.copyOf(FirmwareMlDsaKey.SIGNATURE_BYTES + 1))))
        assertNull(FirmwareTrust.decodeMlDsaSignature(signature.copyOf(FirmwareMlDsaKey.SIGNATURE_BYTES - 1)))
        assertNull(FirmwareTrust.decodeMlDsaSignature("not base64!".toByteArray()))
        // An Ed25519 signature is not an ML-DSA-87 one, nor the other way round
        assertNull(FirmwareTrust.decodeMlDsaSignature(Base64.getEncoder().encode(release.sign(data))))
        assertNull(FirmwareTrust.decodeSignature(text))
    }

    @Test
    fun `data signed by one pair with both algorithms is trusted, and the pair is reported`() {
        assertSame(release.keyPair, trust.trustedSigner(data, release.sign(data), release.signMlDsa(data), CONTEXT))
        assertSame(backup.keyPair, trust.trustedSigner(data, backup.sign(data), backup.signMlDsa(data), CONTEXT))
    }

    @Test
    fun `signatures from two different pairs are refused`() {
        assertNull(trust.trustedSigner(data, release.sign(data), backup.signMlDsa(data), CONTEXT))
        assertNull(trust.trustedSigner(data, backup.sign(data), release.signMlDsa(data), CONTEXT))
    }

    @Test
    fun `one good signature is not enough`() {
        val other = "other data".toByteArray()

        assertNull(trust.trustedSigner(data, release.sign(other), release.signMlDsa(data), CONTEXT))
        assertNull(trust.trustedSigner(data, release.sign(data), release.signMlDsa(other), CONTEXT))
        assertNull(trust.trustedSigner(data, ByteArray(64), release.signMlDsa(data), CONTEXT))
        assertNull(trust.trustedSigner(data, release.sign(data), ByteArray(FirmwareMlDsaKey.SIGNATURE_BYTES), CONTEXT))
        assertNull(trust.trustedSigner(data, release.sign(data).copyOf(63), release.signMlDsa(data), CONTEXT))
        assertNull(trust.trustedSigner(data, release.sign(data), release.signMlDsa(data).copyOf(4626), CONTEXT))
    }

    @Test
    fun `an ML-DSA-87 signature only verifies with the context it was made with`() {
        val signature = release.signMlDsa(data, CONTEXT)

        assertTrue(release.keyPair.mlDsa87.verifies(signature, data, CONTEXT))
        assertFalse(release.keyPair.mlDsa87.verifies(signature, data, FirmwareConstants.ML_DSA_IMAGE_CONTEXT))
        assertFalse(release.keyPair.mlDsa87.verifies(signature, data, ""))
        assertFalse(release.keyPair.mlDsa87.verifies(release.signMlDsa(data, ""), data, CONTEXT))
        // Longer than ML-DSA allows: refused, not thrown
        assertFalse(release.keyPair.mlDsa87.verifies(signature, data, "x".repeat(256)))
    }

    @Test
    fun `the app's trust refuses data signed by any other pair`() {
        assertNull(FirmwareTrust.RELEASE.trustedSigner(data, release.sign(data), release.signMlDsa(data), CONTEXT))
        assertFalse(FirmwareTrust.RELEASE.isEd25519Trusted(data, release.sign(data)))
    }

    private fun fingerprint(base64: String, size: Int): String {
        val raw = Base64.getDecoder().decode(base64)
        assertEquals(size, raw.size)
        return FirmwareHex.encode(MessageDigest.getInstance("SHA-256").digest(raw))
    }

    private fun throwsIllegalArgument(block: () -> Unit): Boolean = try {
        block()
        false
    } catch (e: IllegalArgumentException) {
        true
    }

    private companion object {
        const val CONTEXT = FirmwareConstants.ML_DSA_MANIFEST_CONTEXT
    }
}

package com.craxiom.networksurvey.scout.firmware

import com.craxiom.networksurvey.board.v1.BoardModel
import com.craxiom.networksurvey.board.v1.Chip
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

/**
 * The firmware repository's signing fixture (real sign_release.py output, made with its dev pair;
 * see src/test/resources/scout-firmware/signing/README.md) verifies here: the manifest under both
 * algorithms with the manifest context, each image's Ed25519 signature, and each image's ML-DSA-87
 * signature with the image context. This proves the app reads exactly what the release tooling
 * (Python) writes. The dev pair is defined here only; the app never trusts it.
 */
class FirmwareSigningFixtureTest {
    private val devPair = FirmwareKeyPair.fromBase64("dev", DEV_ED25519_KEY_BASE64, DEV_ML_DSA_KEY_BASE64)
    private val devTrust = FirmwareTrust(listOf(devPair))
    private val manifest = resource(MANIFEST)
    private val manifestSignature = resource(MANIFEST + FirmwareConstants.SIGNATURE_SUFFIX)
    private val manifestMlDsaSignature = resource(MANIFEST + FirmwareConstants.ML_DSA_SIGNATURE_SUFFIX)

    @Test
    fun theFixtureFiles_areTheOnesFromTheFirmwareRepository() {
        for ((name, sha256) in FILES) {
            assertEquals(name, sha256, FirmwareHex.encode(MessageDigest.getInstance("SHA-256").digest(resource(name))))
        }
    }

    @Test
    fun theManifest_isTrustedUnderTheDevPair_withBothSignatures() {
        val ed25519 = FirmwareTrust.decodeSignature(manifestSignature)!!
        val mlDsa = FirmwareTrust.decodeMlDsaSignature(manifestMlDsaSignature)!!

        assertSame(devPair, devTrust.trustedSigner(manifest, ed25519, mlDsa, FirmwareConstants.ML_DSA_MANIFEST_CONTEXT))
        val release = FirmwareCatalog(devTrust, { _, _ -> error("no fetch") }, null)
            .verify(SignedManifest(manifest, manifestSignature, manifestMlDsaSignature), recordHistory = false)
        assertEquals("0.1.0", release.manifest.version)
        assertEquals(2, release.manifest.images.size)
    }

    @Test
    fun theManifestsMlDsaSignature_failsWithAnyOtherContext() {
        val mlDsa = FirmwareTrust.decodeMlDsaSignature(manifestMlDsaSignature)!!

        assertTrue(devPair.mlDsa87.verifies(mlDsa, manifest, FirmwareConstants.ML_DSA_MANIFEST_CONTEXT))
        assertFalse(devPair.mlDsa87.verifies(mlDsa, manifest, FirmwareConstants.ML_DSA_IMAGE_CONTEXT))
        assertFalse(devPair.mlDsa87.verifies(mlDsa, manifest, ""))
    }

    @Test
    fun eachImage_matchesTheManifest_andBothOfItsSignaturesVerify() {
        val release = FirmwareManifest.decode(manifest)

        for (image in release.images) {
            // The fixture's image URLs are relative: the file names next to the manifest
            val data = resource(image.url)
            val ed25519 = FirmwareTrust.decodeSignature(resource(image.url + FirmwareConstants.SIGNATURE_SUFFIX))!!
            val mlDsa = FirmwareTrust.decodeMlDsaSignature(resource(image.url + FirmwareConstants.ML_DSA_SIGNATURE_SUFFIX))!!

            assertEquals(image.size, data.size)
            assertEquals(image.sha256, FirmwareHex.encode(FirmwarePackage.sha256(data)))
            assertArrayEquals("the .sig file is the manifest's signature field", FirmwareTrust.decodeSignature(image.signature), ed25519)
            assertTrue(devTrust.isEd25519Trusted(data, ed25519))
            assertSame(devPair, devTrust.trustedSigner(data, ed25519, mlDsa, FirmwareConstants.ML_DSA_IMAGE_CONTEXT))
            assertFalse(devPair.mlDsa87.verifies(mlDsa, data, FirmwareConstants.ML_DSA_MANIFEST_CONTEXT))
        }
    }

    @Test
    fun theC5Image_passesEveryCatalogCheck() {
        val catalog = FirmwareCatalog(devTrust, { _, _ -> error("no fetch") }, null, manifestUrl = FIXTURE_URL)
        val release = catalog.verify(SignedManifest(manifest, manifestSignature, manifestMlDsaSignature), recordHistory = false)
        val info = FirmwareTestData.info(version = "0.0.9", model = BoardModel.BOARD_MODEL_ESP32_C5_DEVKITC_1, chip = Chip.CHIP_ESP32_C5)
        val offer = catalog.offer(release, info, "ESP32-C5-DevKitC-1")

        val pkg = catalog.verifyImage(resource(offer.image.url), offer, info)

        assertEquals("0.1.0", pkg.version)
        assertNotNull(pkg.header.chip)
    }

    @Test
    fun theAppsTrust_refusesTheDevPair() {
        val ed25519 = FirmwareTrust.decodeSignature(manifestSignature)!!
        val mlDsa = FirmwareTrust.decodeMlDsaSignature(manifestMlDsaSignature)!!

        assertNull(FirmwareTrust.RELEASE.trustedSigner(manifest, ed25519, mlDsa, FirmwareConstants.ML_DSA_MANIFEST_CONTEXT))
    }

    private fun resource(name: String): ByteArray =
        javaClass.classLoader!!.getResourceAsStream("scout-firmware/signing/$name")!!.use { it.readBytes() }

    private companion object {
        const val MANIFEST = "firmware-manifest.json"
        const val FIXTURE_URL = "https://example.com/fw/firmware-manifest.json"

        /** network-survey-esp32 scripts/keys/dev-signing-key.pub (DEV / TEST ONLY). */
        const val DEV_ED25519_KEY_BASE64 = "evuUpyRhysZOTcGgbfLKP2o0q9SLScRUYCY8IDxAi+Y="

        /** network-survey-esp32 scripts/keys/dev-mldsa87-signing-key.pub (DEV / TEST ONLY). */
        const val DEV_ML_DSA_KEY_BASE64 =
                "ACDYI3tc142MfpBq0W1fWyk6LF6u3hQHtg77mD13RFLNXuQ9WIBYhmWz2ldsYqq0" +
                "Rj8r1kMBXTqflNGtWQWHWWp4KtVYEeJPsssNt5BsN0sooRUk5t1jyGSqtkxdocAv" +
                "m/TSU0BCdWfz7vV6yi+AJUb6z/XjWa9elj+0fKfOpmWnCeQrHIHPXyMFFggiUBI7" +
                "SBT4WtMEt3qhM1lESPjb9PfUcWGMNjAJ4gmTOCVqMqjmeO0b6+nxiIEKbIRFTZxX" +
                "VnpEIqDMNaSrH4OimdaCXFThQGEy/FkBOpEhfN5gSDVJsd3NNXJxh/89NG4z0AH/" +
                "a9eD/Rhr0b8GVv+rQtkofOnK3iLa5T/NorNxLeDS81py2bDsTmse4i/HjCHnx9Ap" +
                "kZI+4Almsmu8je8Cb27Ko8nQoeKZBojhITXnZi8b65cYl34dqhzeFWJc33r2VQ2F" +
                "PW2exf1DqjvD9JELWC/+1ESQdX0aQaRccoC937xS7rW5bvsWOtkIXNg4C9hh0wkv" +
                "OHjQuelKjRW9OUWPcNLIg1e+vYDQi78x2QMLgcnIzM+xFnpa5BcLymivD1eBthi0" +
                "31aghzfABLEP2I00+0lMTxuwLFTEcyQwrH/RwVbt1A7TnhXy4EbTvqgPlZbBxnSr" +
                "x+DLavsWrWk7rTn1UAgrZEOUzTqaKmhhCwGBP8J1Ao67xibd0YW1hSto++zG6L1B" +
                "jDCTPptxYtj08ZTZgo4n0mvwSvwc1+OdcsL+TktvnnOkQEUhqwYBnZ+tlyFytCdA" +
                "HU/i7Xnvd4iZ7MlSw/+ZnDnfzvrY3b2y/agdWWtHEfhAZi2Rxh34pg0pwTM0yHHC" +
                "1Bn3T/eEiFz4XndmgbN+N0/GB9r014jWcc9/F4BrYcrSuciJhskZ0SDJ0MJOgiKL" +
                "3xRwQT7U/KlU5iLFHMMtCqCA0qZIpK0ypfGdNHW7k5nlikd2BiKMH3zLeu/HdBT4" +
                "aJLVlzGufexSawftauO3u57BeQ0wC2wh6Gqnqptlh6CC6PpRjNHpHowLfbYghAbh" +
                "Rp/Ohy3QDOyokZojopPWEBgIqaGE2LyNb65n1soDYY3FcmgUKkpPf3uImn5klR6V" +
                "gSKWW/XzB5bHruJCRI2juptzCaNASZYE0qIbx/1FUbEAUuM6Z3MFIYSS/QGC+Jcp" +
                "sGBmWCeZxtINhxcf92MVcPJAd5lZ6g0SRx3qns2onhXJlCMxF+tNm9j6M1NXsmVy" +
                "hq2lki/DW1blKsqKlAYTMYwPqIUWW2SpdqMA/SP4Oqlsj1C93MTSEpDndOFXvX+b" +
                "Luonh/fzeNBqWX5YqU8+RKrWTufTmIbyr2YnfhaiOSjO9Z/s4fP5vebkprqK4DLz" +
                "i3o+3dvALwhJLBP9um54ejUcvzlvFznccrPjPvH4sRJK3pbvSXNNEJvIX4owViMe" +
                "ClYrH0FajFdWnwRioyZVJchG6yyvGUdSa8ArvPbEsEsSiHpEgLdD6nIybhAA9I47" +
                "iIC6gCJPCbbjzB9JND/vRuL/hCUtKbVmEVppzxYtoK+XG02YlwN0LzI8shq2MM0U" +
                "pQ/23zD/oZam8wcV3vyEE5Vca/3xA8X2MmFYfKmfpg/Af3+MFu8BWN0Ut5slGvAD" +
                "Xwxe4nBb6zR+BcyVY3xpMMMe87E3M79sNFFpMgst7s+yraKIsvMkMe9nhd5sgR1c" +
                "HIzeoVrmm+DUIlK1kp/FUrk3g7InW8uRgCT6fknR+nSES/LOFGyDuM1xwZD8JDRG" +
                "LWhK/H+hXa8EZKwvLGutKorhbWcMqjaONzfj6z5fp0avIuiTg+zY42h3+Wu4W+yv" +
                "MLasZS5t80vOV8dVybecJt4qVtXlQxoDSwZEttCQfI6rdTuWKKacuKshXmr3W8f2" +
                "0vvL6/B/YS0aIWmz0K9XZ+iY4FyEhDPZ3T6juKKJ/hNvgTq4W03sYt6rQXsuTpiY" +
                "N2ga62SWhIIOR+djGgoo4MH5SCSTQKt6AkUkSAfjUGT3Btc5/+cfquVkK5f7tPTR" +
                "1aboAZiNxTfYHForqqCW62HDlyniGc7aFhYMBk8PdkqqY8RS5OtTu3KICQVwUZmo" +
                "VZ+W/G93spQTuau5IqLw25t+VmkGm9jxD8bD7IVQhDoTvVVXpQTLMieFNdOpN6um" +
                "3MXkhxHLe1Fthq4KWTsEmSpkt75qtYfPE5oWP//aDloBFgpJlmDSpe8UzqonAdn7" +
                "zzHgoqLyBzCIweufOpfl9YLXEtbx8izWEDrJN2dVK/SvEzQ61OZ3mnp6P70AUHXH" +
                "kKzGnl3CQxWgZDuFlNUiY8/htCwZQmlS5PzkZcgsllxPiM/VqIWEcusqa4w7ObRY" +
                "x4hGDxqiBls+dCKIwFxRMS5SKSFWWNQtR0nTJ83mSfRZQpAW2ieYDouOCI3GFJNI" +
                "+LgpnEKJ1DOJGkDAcw0RmLn5qYQ6HQpbmibN26efQkOxovC2Y8VxcM4xNB52BEJI" +
                "iNvuDq40ZFbNyCeY3dWj36QPtSQbha4OSlriKE6/lJXeZ9Vwp2TFe7TrbAQpKgVT" +
                "NW5YW23xxL4/Gj6VPd67Uq9A32x3l93sirVDfPix5aAkUHmRXCkXW3Ka/mE6DREL" +
                "O9b7782pZ1qw7NuBcG0Oggc1h6Sc5CExw3T8Sm+s9W04wnUemTYh2o7WbTx/KB5j" +
                "nHUAwHfbRB962c0R1CeEpraS8Aqsx9nhX4+BckgjHlKdXtNUDxTem2+oiFz5IziW" +
                "lp1t3Ng/a29PLYH87Ce3b0QzIHa73WvYQ7BJ9scqw4Of8GmGQRsNZksY08wKIYAg" +
                "eXBIacLWz54TPElbsnVU4kYmbo2zzckwOyT3akfz8LCdDigZh75doBlbPN+Nud/a" +
                "sc4mfWpNJuzSPeOivBpXaI1mmFbP7Kz4mrfZaKfR+xIFCqCvaKEMhUIZD7QKQ+rN" +
                "V2zHCvagxCDbd3ANx2j1ld3ZODfR7/zwbFOrm4iV3v3AhLJ7fEI8xQ7wjQdWf5G+" +
                "BbpZwOZF8FjE3QjBbuXPdgOwnK7770MwS+iD7brNeyiIt/oXj59KcjYeab+bJ54w" +
                "giAT5DYWaHQfH7lj/ylMkzfV8+DKRCBuzPo6UIc1DPIICD71BXpS9td6FGzUTrqX" +
                "6JPzsV5Em3NLleqjesJffTdkNEdKo4GIUgJHMIVVb/m3TzInkolsT+XjQP2HWGUe" +
                "+U8wU3lQQTyh30EljfaEK+JoK2AO4QeaP4VAFp+S01N9/AvhQdaCxowznH4d3CxR" +
                "LaijshZQciqmEx2JEx0yuHKgL/pZwXuW494O4kiVHAp22GcKeSAaaEr6qAzdl1O9" +
                "N22RjNfkijEQwaSQN+jelBvPzJTbXSOvFGpKhanQR2hO+LN1xU5B2lWupdijKVzd" +
                "/t1FECAdYUbiFv0umj90A/C0YRD5WG+l7SUM7XOQ2OxlFIfI7zFIXisF5rbZGGoy" +
                "lRlniolwkBZ8j9RxHXGxVvXdtGqv4BYS+1vGU6SfCLR0fMbAlDl0jYx1avrJKKZE"

        /** The fixture's files and their SHA-256s, as in its README at network-survey-esp32 d601523. */
        val FILES = mapOf(
            "firmware-manifest.json" to "ee3455ff677f3a34f656bfd93d709d3c22c10867ac05fea294d437e547ef5cd0",
            "firmware-manifest.json.mldsa87.sig" to "d39e1445b006933aef67c7f6a78db449f2b60814c53a3bb6aa3bcee114e2300c",
            "firmware-manifest.json.sig" to "9303dbf07c0382fe8f9907300e8c30f063336e096cd59faa5947b6c1db317ea6",
            "network-survey-board-esp32c3-devkitm1-0.1.0.bin" to "7c54bfc54a13947cf12795c9321d60872e8ff209f7cf6cdb68c3ce57046e560c",
            "network-survey-board-esp32c3-devkitm1-0.1.0.bin.mldsa87.sig" to "31c97fbaaa63d371bd4f8a54482858529cf28f8f410341e5539bf3eee9e2b97f",
            "network-survey-board-esp32c3-devkitm1-0.1.0.bin.sig" to "bf0c6e2d21500841f2f65bf39eec42f9e540a831821b591a28f6620d30490ed9",
            "network-survey-board-esp32c5-devkitc1-0.1.0.bin" to "74cc0b741c921c651c145809f40366c04f41c257711890b4d3ca3d073803b733",
            "network-survey-board-esp32c5-devkitc1-0.1.0.bin.mldsa87.sig" to "61721766046ebac3e48464231071a0bb280cdd4b5e86aa856aec51abce4d7858",
            "network-survey-board-esp32c5-devkitc1-0.1.0.bin.sig" to "d021fa44dc80c4b947599eb158505a885cafb425c6dda27ae9d8cfe985138500",
        )
    }
}

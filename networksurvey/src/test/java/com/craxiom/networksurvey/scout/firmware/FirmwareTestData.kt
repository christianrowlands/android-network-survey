package com.craxiom.networksurvey.scout.firmware

import com.craxiom.networksurvey.board.v1.BoardInfo
import com.craxiom.networksurvey.board.v1.BoardModel
import com.craxiom.networksurvey.board.v1.Chip
import com.google.crypto.tink.subtle.Ed25519Sign
import org.bouncycastle.crypto.generators.MLDSAKeyPairGenerator
import org.bouncycastle.crypto.params.MLDSAKeyGenerationParameters
import org.bouncycastle.crypto.params.MLDSAParameters
import org.bouncycastle.crypto.params.MLDSAPrivateKeyParameters
import org.bouncycastle.crypto.params.MLDSAPublicKeyParameters
import org.bouncycastle.crypto.params.ParametersWithContext
import org.bouncycastle.crypto.signers.MLDSASigner
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.Base64
import kotlin.random.Random

/**
 * A throwaway firmware signing key pair for tests: an Ed25519 key and an ML-DSA-87 key, made fresh
 * for each test run, that can sign what the app checks.
 */
class TestFirmwareSigner(name: String) {
    private val ed25519 = Ed25519Sign.KeyPair.newKeyPair()
    private val mlDsa = MLDSAKeyPairGenerator().run {
        init(MLDSAKeyGenerationParameters(SecureRandom(), MLDSAParameters.ml_dsa_87))
        generateKeyPair()
    }

    /** The public half, as the app trusts it. */
    val keyPair = FirmwareKeyPair(
        name,
        FirmwareSigningKey(ed25519.publicKey),
        FirmwareMlDsaKey((mlDsa.public as MLDSAPublicKeyParameters).encoded),
    )

    /** @return The Ed25519 signature over [data]. */
    fun sign(data: ByteArray): ByteArray = Ed25519Sign(ed25519.privateKey).sign(data)

    /** @return The pure ML-DSA-87 signature over [data] with [context], as sign_release.py makes it. */
    fun signMlDsa(data: ByteArray, context: String = FirmwareConstants.ML_DSA_MANIFEST_CONTEXT): ByteArray {
        val signer = MLDSASigner()
        signer.init(true, ParametersWithContext(mlDsa.private as MLDSAPrivateKeyParameters, context.toByteArray(StandardCharsets.UTF_8)))
        signer.update(data, 0, data.size)
        return signer.generateSignature()
    }

    /** @return [body] with both signature files, base64 text as a release has them. */
    fun signedManifest(body: ByteArray): SignedManifest = SignedManifest(
        body,
        Base64.getEncoder().encode(sign(body)),
        Base64.getEncoder().encode(signMlDsa(body)),
    )
}

/** Builders shared by the firmware tests: app images, board Info, keys and signed manifests. */
object FirmwareTestData {
    const val CHIP_ID_C5 = 0x0017
    const val CHIP_ID_C6 = 0x000D

    /** The test key pair, so tests can sign manifests and images. */
    val signer = TestFirmwareSigner("test")
    val trust = FirmwareTrust(listOf(signer.keyPair))

    /** @return An ESP app image of [size] bytes: the header with [chipId], the app description with [version]. */
    fun image(size: Int = 4_000, version: String? = "0.2.0", chipId: Int = CHIP_ID_C5, seed: Int = 1): ByteArray {
        val bytes = Random(seed).nextBytes(size)
        bytes[0] = 0xE9.toByte()
        bytes[12] = (chipId and 0xFF).toByte()
        bytes[13] = (chipId shr 8).toByte()
        if (version != null) {
            val magic = 0xABCD5432L
            for (i in 0 until 4) bytes[32 + i] = ((magic shr (8 * i)) and 0xFF).toByte()
            for (i in 48 until 112) bytes[i] = 0
            version.toByteArray(StandardCharsets.UTF_8).copyInto(bytes, 48)
            "network-survey-board".toByteArray(StandardCharsets.UTF_8).copyInto(bytes, 80)
        }
        return bytes
    }

    fun sign(data: ByteArray): ByteArray = signer.sign(data)

    fun signBase64(data: ByteArray): String = Base64.getEncoder().encodeToString(sign(data))

    fun signMlDsa(data: ByteArray, context: String = FirmwareConstants.ML_DSA_MANIFEST_CONTEXT): ByteArray = signer.signMlDsa(data, context)

    /** @return [body] signed with the test pair, both signature files as a release has them. */
    fun signedManifest(body: ByteArray): SignedManifest = signer.signedManifest(body)

    fun info(
        version: String = "0.1.0",
        model: BoardModel = BoardModel.BOARD_MODEL_ESP32_C5_DEVKITC_1,
        chip: Chip = Chip.CHIP_ESP32_C5,
        major: Int = 1,
    ): BoardInfo = BoardInfo.newBuilder()
        .setProtocolMajor(major)
        .setFirmwareVersion(version)
        .setBoardModel(model)
        .setChip(chip)
        .setShortId("A1B2")
        .setModelName("ESP32-C5-DevKitC-1")
        .build()

    /** @return A release package for [image], as the catalog makes one after its checks. */
    fun releasePackage(image: ByteArray, version: String = "0.2.0", boardModel: String = "ESP32_C5_DEVKITC_1"): FirmwarePackage = FirmwarePackage(
        image, FirmwarePackage.sha256(image), version, boardModel, EspAppImage.parse(image)!!,
    )

    /** @return A format 1 manifest with one C5 DevKit image entry for [image]. */
    fun manifestJson(
        image: ByteArray,
        version: String = "0.2.0",
        minVersion: String = "0.0.0",
        url: String = "https://example.com/fw/network-survey-board-esp32c5-devkitc1-$version.bin",
        size: Int = image.size,
        format: Int = 1,
        boardModel: String = "ESP32_C5_DEVKITC_1",
        chip: String = "ESP32_C5",
    ): String = """
        {
          "format": $format,
          "name": "NS Scout firmware",
          "version": "$version",
          "min_version": "$minVersion",
          "protocol_major": 1,
          "protocol_minor": 0,
          "released": "2026-10-24T11:19:30Z",
          "future_field": {"ignored": true},
          "images": [
            {
              "board": "esp32c5-devkitc1",
              "board_model": "$boardModel",
              "chip": "$chip",
              "file": "network-survey-board-esp32c5-devkitc1-$version.bin",
              "url": "$url",
              "size": $size,
              "sha256": "${FirmwareHex.encode(FirmwarePackage.sha256(image))}",
              "signature": "${signBase64(image)}"
            }
          ]
        }
    """.trimIndent()
}

/** [FirmwareReleaseHistory] in memory. */
class InMemoryFirmwareReleaseHistory(private var record: FirmwareReleaseRecord = FirmwareReleaseRecord()) : FirmwareReleaseHistory {
    override fun load(): FirmwareReleaseRecord = record
    override fun save(record: FirmwareReleaseRecord) {
        this.record = record
    }
}

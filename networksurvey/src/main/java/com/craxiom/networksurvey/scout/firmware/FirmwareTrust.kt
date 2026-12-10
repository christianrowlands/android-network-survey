package com.craxiom.networksurvey.scout.firmware

import com.google.crypto.tink.subtle.Ed25519Verify
import org.bouncycastle.crypto.params.MLDSAParameters
import org.bouncycastle.crypto.params.MLDSAPublicKeyParameters
import org.bouncycastle.crypto.params.ParametersWithContext
import org.bouncycastle.crypto.signers.MLDSASigner
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.util.Base64

/** An Ed25519 public key that may sign NS Scout firmware. */
class FirmwareSigningKey(private val raw: ByteArray) {
    init {
        require(raw.size == Ed25519Verify.PUBLIC_KEY_LEN) { "An Ed25519 public key is 32 bytes" }
    }

    /** @return True when [signature] is this key's Ed25519 signature over [data]. */
    fun verifies(signature: ByteArray, data: ByteArray): Boolean = try {
        Ed25519Verify(raw).verify(signature, data)
        true
    } catch (e: GeneralSecurityException) {
        false
    }

    companion object {
        /** @return The key in [base64] (the raw 32 bytes, as in the firmware repository's .pub files). */
        @JvmStatic
        fun fromBase64(base64: String): FirmwareSigningKey = FirmwareSigningKey(Base64.getDecoder().decode(base64))
    }
}

/**
 * An ML-DSA-87 (FIPS 204) public key that may sign NS Scout firmware. Signatures are checked as
 * pure ML-DSA-87 with a context string, never as the pre-hash HashML-DSA variant.
 */
class FirmwareMlDsaKey(raw: ByteArray) {
    private val key: MLDSAPublicKeyParameters

    init {
        require(raw.size == PUBLIC_KEY_BYTES) { "An ML-DSA-87 public key is $PUBLIC_KEY_BYTES bytes" }
        key = MLDSAPublicKeyParameters(MLDSAParameters.ml_dsa_87, raw)
    }

    /** @return True when [signature] is this key's ML-DSA-87 signature over [data] with [context] (UTF-8). */
    fun verifies(signature: ByteArray, data: ByteArray, context: String): Boolean {
        if (signature.size != SIGNATURE_BYTES) return false
        return try {
            val signer = MLDSASigner()
            signer.init(false, ParametersWithContext(key, context.toByteArray(StandardCharsets.UTF_8)))
            signer.update(data, 0, data.size)
            signer.verifySignature(signature)
        } catch (e: RuntimeException) {
            // Bouncy Castle reports unusable input (a context over 255 bytes, say) with runtime
            // exceptions; none of them is a valid signature
            false
        }
    }

    companion object {
        /** The size of a raw ML-DSA-87 public key. */
        const val PUBLIC_KEY_BYTES = 2592

        /** The size of a raw ML-DSA-87 signature. */
        const val SIGNATURE_BYTES = 4627

        /**
         * @return The key in [base64], the raw 2592 bytes. Whitespace is ignored, so the wrapped
         * lines of the firmware repository's .pub files may be joined as they are.
         */
        @JvmStatic
        fun fromBase64(base64: String): FirmwareMlDsaKey =
            FirmwareMlDsaKey(Base64.getDecoder().decode(base64.filterNot(Char::isWhitespace)))
    }
}

/**
 * A named pair of firmware signing keys, as in the firmware repository's scripts/keys: an Ed25519
 * key and an ML-DSA-87 key. A release is trusted only when both of its signatures verify under the
 * same pair.
 */
class FirmwareKeyPair(val name: String, val ed25519: FirmwareSigningKey, val mlDsa87: FirmwareMlDsaKey) {
    override fun toString(): String = name

    companion object {
        /** @return The pair named [name] from the base64 of its two raw public keys. */
        @JvmStatic
        fun fromBase64(name: String, ed25519Base64: String, mlDsa87Base64: String): FirmwareKeyPair =
            FirmwareKeyPair(name, FirmwareSigningKey.fromBase64(ed25519Base64), FirmwareMlDsaKey.fromBase64(mlDsa87Base64))
    }
}

/**
 * The key pairs the app accepts for firmware releases (network-survey-esp32
 * docs/release-manifest.md, "Signatures"). A release manifest is trusted only through
 * [trustedSigner]: its Ed25519 signature and its ML-DSA-87 signature must both verify under one
 * named pair, so forging a release takes breaking both algorithms.
 */
class FirmwareTrust(private val pairs: List<FirmwareKeyPair>) {

    /**
     * The one check for dual-signed data: [ed25519Signature] and [mlDsaSignature] (with
     * [context]) over [data] must both verify under the same trusted pair. An Ed25519 signature
     * from one pair with an ML-DSA-87 signature from another is refused.
     *
     * @return The pair that signed [data], or null when no single trusted pair made both signatures.
     */
    fun trustedSigner(data: ByteArray, ed25519Signature: ByteArray, mlDsaSignature: ByteArray, context: String): FirmwareKeyPair? {
        if (ed25519Signature.size != Ed25519Verify.SIGNATURE_LEN || mlDsaSignature.size != FirmwareMlDsaKey.SIGNATURE_BYTES) return null
        return pairs.firstOrNull { it.ed25519.verifies(ed25519Signature, data) && it.mlDsa87.verifies(mlDsaSignature, data, context) }
    }

    /**
     * @return True when the Ed25519 key of one of the trusted pairs made [signature] over [data].
     * Only for release images: each one is also bound by its SHA-256 in the manifest, which
     * [trustedSigner] checked under both algorithms.
     */
    fun isEd25519Trusted(data: ByteArray, signature: ByteArray): Boolean {
        if (signature.size != Ed25519Verify.SIGNATURE_LEN) return false
        return pairs.any { it.ed25519.verifies(signature, data) }
    }

    companion object {
        /** The name of the pair that signs every release. */
        const val RELEASE_PAIR_NAME = "release"

        /** The name of the pair kept offline in case the release pair is lost or replaced. */
        const val BACKUP_PAIR_NAME = "backup"

        /**
         * The release Ed25519 key (base64 of the raw 32 bytes). The firmware repository has the same
         * public key in scripts/keys/release-signing-key.pub and the iOS app in `FirmwareTrust.releaseKeys`;
         * its private half is the release workflow's signing secret.
         */
        const val RELEASE_KEY_BASE64 = "Ek1bybFsmuhEjknuauGaTa7N2zut111qFfKpziDEBwY="

        /**
         * The release ML-DSA-87 key (base64 of the raw 2592 bytes), the other half of the release
         * pair. The firmware repository has the same public key, wrapped the same way, in
         * scripts/keys/release-mldsa87-signing-key.pub; its private half is the release workflow's
         * ML-DSA-87 signing secret.
         */
        const val RELEASE_ML_DSA_KEY_BASE64 =
            "Ri067jHVONI2Q0BBxkQKCjQVbOFQ1izsrU5Udf5GbXbjfMY818wc0LXgeJs3RXOk" +
            "6aMCfum1Tj0cploXbhkCH2Fj3s7KoxlU2x6zuTkOlc3J/i/sQeudSEausOUUeu0W" +
            "C532L0PoL/Vt9dybtftOZ/LA33e0QvcnzK39csYq1pPsLE/Tu5WZnQVqtujiHBbt" +
            "eKF7oOPv/X079P3aK00AEWuQjmEcRqhfTy7GPqUe1ZXdLA5Pg4FzS0sqDVbEREDi" +
            "Z8gfR6QmrGVU0kvsn/Yng7knhrU06k/Am6ou5T/jaW2s6mdEebGUr2bBuDgXgRns" +
            "+NwXDsdbLz95CfrdSrJ4D+JPC6JElQ5ybCgnmpIs7lIn5xZFcNFxm3LZ4SX+eZ9B" +
            "1qhT7XK5npqKEckB4+cXIV2M+tPNDjHeYh7bc89kISGdKdc3mO6zCahnJRs0gvd9" +
            "ptGBO1m/Cu+Y6gsfZR1BWUNaz+4NXC4hDPGQiGT1U6s9puWN6vxue2XqRb4+RmFM" +
            "Syr+HhkWQI8ue/mdC8a+AhiOF9/KaoPg57j6n476wlYwE60EV327+HaaI36RKbZT" +
            "A76EYPaQpIDu9+iZpSorpfPlQ/0YS1KV57WGzMsHeaZLd+WDA7XtTLz27ludsGrH" +
            "pwFpwyaI2qG1C2EhGZn0vSYqADJ5s0z0rvJt8dN5XU4D1zRitwQyvj1XdnkdPwoM" +
            "NOb0NAc1oGQeCveFAFZRug1se4mA7SxNOSfthngnumOMEQ+eDGCeVuyhvsb236AT" +
            "7Nw1SGploaHiTZr/RumTkR/WVk0fnuh2T9tapEjDSwJCY3eLIK8jXlcPJgYTN5og" +
            "eb0YNDOFm6KLTuZCqn/IGSdKb1MOI26gVemy/BoEH/bRy1/8iwVZfVDbH9dheU3S" +
            "6dE0KEIFQ/74DCIKoEfGlIdJhr1JleeOFZ4/DvO5e6lTZhj4XbHVE+F0sqeFxW2h" +
            "4ekIZWbkiJ0woyHWP4tH4Yd2GXkCCozOttIYzj93mJ29+M+pHs7ul2S/pCU++bF5" +
            "gEidUTCgfVBifeXAIaARp3oNGKCIlX3CNbgKqHqzg8dX8Njduw97HQJO4nW2lGAQ" +
            "SUgykA6x5xxsOGM1K/BRXihcFgAFg2vpqKfJE2YMAgPobz8E5n96FAGiZFosc38d" +
            "T5+idyqERbN5zm7fBQSQyLP7DwZmwI42kyfp66a8KduHKI69SOM+HqiwtE9PfQmi" +
            "UzySATb6TXTVVoO5C5uMHcwD3aix8TAJ7u9FY16f7SWTOsxxdQEeOFroBZ10Bl/E" +
            "4DMbMVTjXcs0PIZgrAt+3nItOq4qJelBX54EylR7B637kS61gl3D1DgxKE6nPW/O" +
            "JjXRCxuS0uz7oZtAcCFIjRpbXRua7Br0wq7c00CP8D59MGxeEiVisJ3T8OONCLea" +
            "4HRGQq+FmmCrCjeBIrQkdCnGo/XgvLCWywRM3duUSTF/aoM98FJJN04fX6UTsgDC" +
            "MlQyV5wgKamE3LGAl5kEFMSaejrXMktEBC5lpyMMfacTIfPDW2b9S+t2JhHRbzu3" +
            "Qxg7fhcnSGidisVU3IJAPTnIzZPT7ao3JwzRFAScLGymYb7odImwZIgWeSQiUGfi" +
            "AtR7mOx6y7oQgAM84JU7X/KAGwDWcpXlOdNVqpi2lYnVldHwCaJxTa9PWdB1oLUE" +
            "fKtT56Mj7jLy13TMRGBuLzjHcJZvEUEsx4ItRJO7g9LaCgIjlaFpqbptJcaoDPUE" +
            "fKs0nzQXXlvIekDG4xvIMXDemXHb7+KkHIvTfTHJg3bsC75dP5KKRPR5BE7QHZQZ" +
            "3SjcB09kjUYBKtO28M7ENT0erBfT6sb4nvx8e5/td9tdrsFeX6vTOgwCbWmP1pOR" +
            "I5pIU0bEFO94pdIiGqLr0vxYu3vkfi+O8MCnJQJPgljDlKsTAZQ0sRURq3TlFHxE" +
            "J2UsctBDjFZ4uWWHeRdmR/CMwpnj/DyTK9mp1G01jm17Cm7GEhDOaNRn8xLTKUJW" +
            "0pWj7JXDGqVD0dU/I/hpKp2DzBXzUbAYZbCaFBzfcB3YeqVxV6yrq7w00ZIZOKL2" +
            "L09eli3xPOX6aJETi9qxT2ibEGEUcrK6nsN0Vv2eZopW3tOeYv76I5r8e0nkwtBB" +
            "T5q+9ZLSBULwwvzcKdGoJnk9dzyo7BcZbnrWJ7Av9Naxl/lyKCFtZaeVq5a6SOfs" +
            "SshpRp2Rd3FvX9KJSq496kCygGBVnLHBgqdAw+6gv6Kc3EcgXChWnasnj/haQZD8" +
            "nKuobBWdZEyBQpLohLqvQaa0ilnrJuSQM7//fFWhtXgMFi02XvNrByshWE53ZA4C" +
            "UqBIthCCUrURd2Qysja8/ZIyAWzvvkXMb37QFy6lpt7OQSOH4sR/Ph1nStywUuVz" +
            "npOrZlNNbxXiBUsrGhPDZyScQLGLN9cPAfzdXR56qOXBMbwA9L6NB8oyV5q3B8vi" +
            "tMr01NYxEqgStzAsfp4rGT8Q0NHpA0mz+sYHm6j80adxXzhhsEaj9AN/9QVRhje+" +
            "C7BJY+oyheSPNjaZ37SMZyJX+0F30uf2nN4tIRb5/UyLQawzLYpX5EeC3vjptJcf" +
            "V19XLkXGQu3pFxHTCy2x3t/1vFYqLRjQrTs/BfcjhFTHT9JTlIsuHbqCh+5f2xuo" +
            "wUbT8F5ud0QasVtQdPVbjpE7Lt+SX1dX6PHI+WpRFpY3hHSqMJZ6/qlBz4nMkDp0" +
            "GdvJF79z6nt0QjTP9nn2q73OA9+ZObvswbLKv87oAP7aJQeCUPod4XuUMV2HiTu2" +
            "VpLZgf92PfKS5gZ7oQSY1nlXjcMAkWoKsrBILYxrY1sGpLT0nVPXiHhFg3yyhDGi" +
            "C82l3+Qtlw/8Jl0+p+99uvQnaRlLS/dhHBK4HX+DKpaT3eh0I+9brFOuWAb8+t6i" +
            "ANzt9+ot7rUK1TPTBq579mmKEcNsC/0pOhut4uZZb1d1W61CtSVD4e4nYYtDePkV" +
            "tiUAUDQxbgHkCzbjC9SJNfFoCjVdss0hWSp9qW60NdSwGm8/aUxIiakUAIVA6Y/e" +
            "JKYfG2AYBVNcarLDOvoPS4RpMdw3Irvvf9EiTJ7+Vi1Vfq9NW9xO0bYjizc5GtL3" +
            "CVSZrPaTjLym3GVFjU8PZcyUBShu6tuxO1v6qkV99/X4D5Aw0NOoywg1wWuup14o" +
            "KUzfto+4fXarSfh6teEjfyof7nT7hy8qdCDF/IP1tP9hn2Ju7MJIgVIAd+GTtFJK" +
            "W/QS+PeXo0Had2WlDVSF32MBQHdcJBHCnlovOd5d4za/eS3HRKt++mXC67LQcgc6" +
            "830X8kXLrXDa/XCr2+gaH4/L9aBXv/QXp+HoO4Q6BD/Z9LAJRbbKGgLj9Oo/+fCC" +
            "4hsjQWEx2Uq9VWJgdmRO2F8bcMyY97+jg+5pX7kKcT32O8LiX6lvkU/VeUSj9ya6" +
            "lgtLnHgPvjR4Updq2bryWriudUhqu3/DeHRZYDWhj5GNsyvTAmHualsL9OddjUR9"

        /**
         * The backup Ed25519 key, unused until the release pair is lost or replaced, so installed
         * apps keep accepting new firmware after that. The firmware repository has the same public
         * key in scripts/keys/release-backup-signing-key.pub and the iOS app in
         * `FirmwareTrust.releaseKeys`; its private half is kept offline.
         */
        const val BACKUP_KEY_BASE64 = "9Nf7h0z9KjJzQaIZ1GnO9n2ohErJqFwRYDTSzWu7r/c="

        /**
         * The backup ML-DSA-87 key, the other half of the backup pair. The firmware repository has
         * the same public key in scripts/keys/release-backup-mldsa87-signing-key.pub; its private
         * half is kept offline.
         */
        const val BACKUP_ML_DSA_KEY_BASE64 =
            "ZSE+MD9H3GN6t5+O8RUaRnblSNxS4naoSyCv8q+GVqTpAQZHgUEYR6QwBRalyMh8" +
            "ArdwbO+XVnkVdxPhfkCkuWI571690RdVnaqEBufcWjOSMI+DnkCDEuCnzjdVqtmr" +
            "CR77XnqTMn9p8aHaVVwUQRTqd0KEpNzCSuz8qg7pgGJmyFGb9iYxumpALDgUnJCF" +
            "lEaxKG3+Nly9puXA7+F9JRJOjHDt8VEdNG6nTdZpUoLW3gxfMSFvEltDMQnK4+Sx" +
            "q5SoI2K9ztcke+ejUCNk6qDXyHxI4o9M43C6EHVNTquoh2+T9bvqb2hRshgeM2BW" +
            "vS9Iyxc2ekOMq5qoYdFqhxRPXh3T1ZC18pBtdY89rq5vFrwmCiza+teOBM/M/NLB" +
            "uvRXu+UDx2tRui6Re+3QB0YUzo28WOsEfaNSxwCYFM0feDKkL9E8cqIHQ08hcKJG" +
            "HUodQ4xaefqpz146uyDKTdURAjsPSMVF+eTFGVXhOXjnciAoDh6D7t3vBjMUPp20" +
            "8GsXwgKim0byN/dbQsn221ao6m6bxy4IeLZic/+qB953sQVjM+1vJbnQwpopaxMY" +
            "HqcwX3S5pWsOP3lfSVj8YhLZqfM1cVbewVuq5RPCiRxZ0bUt7p0mueOPWRRpPae3" +
            "IQtO9TAIfc2r1f4DbKuRBjXZmkPCmGpTBTPdjOs+5h2PnBRfRMhvhnS/tLgcXvNB" +
            "Wemt+RMDIT3juqJxDtbT+5wIHugCq/HI1FM7KkPERjhEvcvq6cTNX0f8ZKw3LWqU" +
            "KOAs0XoUi8K6Z30XwtZBio1IM1UssZu7KvC8n/ToD+dowKSn/yZjuX9D9FZG9v4Y" +
            "uk4cDw9QurZv5TE36ks0oCPkp2KHZkJheR8cLcmWyyhcbu1ntODrnQOOamtNzysH" +
            "KChfVDTU1po8FMHs86WD00I9o+LI0f+uxbuZaThKFrJBvZLDK2AAeZ9fm/0s5TQl" +
            "Tt7gJgMiBwE2ZlqLwPFrW9Brnq2t3mZS/NrFMf1kQx2AisKX1ycZ8GnYife6++vU" +
            "2W/t0m8KxB8Trm3gpDqvCRP82OAOk4ZEN9Oxvh6JlmJ4+r67v3WwSoA/szJTYtL/" +
            "MhOGeZxylCQUmOKZkinv9CtBkzos1jrWL3PL6yWsF5w5F2l2Gdr/xC6s4IRSnLkm" +
            "oMuwQWLzkIc0YiSZI3fRPpEh88orxrmN8OIHqI2u1x8WKTO6Pnl22eAY4TFvQmKp" +
            "ZKPBsTKlW/ahm9Gg1mxA4eBrWcIn6gR5SpF4xRMeMPLw44yeydKMulnNME/1H43r" +
            "Wsx8izfvwPrNESBwB5Hp6pzEo79XF3Yqf1wL6OaeNOXl2EoNiGagdHdhNzqLeQew" +
            "sqoiT1LEyJKXwfKcspulYqHLrqRhh1RbS8gPQ22fN7npACyjfoTSbjO5y89H+48e" +
            "JkGmovDjMBj6VCIUBp0ISz2GRrqssDrfjXCkpc00g28/sjsmZgSNwmMpZjg0O+G9" +
            "VDhd+weAoE1mE1RG4LxNnCqqPKBQCMVMeD9P4IOFHpEAg9Qg39arnK592qTCPoEO" +
            "RtlZZi/TxEzPItEc+3Eqv2yV7BOSKBrR1t/YT6cgePVOUz++EVXfPCIBI2IxOpL7" +
            "ZHerdNOax1j6zyM2EdwLX0Ev084wfukz8/WFVYpF4ECI/ZXlJB6n5EvzK8bkMF9U" +
            "nPd5RkfcJpwDpvxFouvGWVVqk9FJ97OXlzvLc/QduecRIJMOmYeGmqNmuyz6CVi0" +
            "EuSjK63U9lV40wR0Z4I8kIIBdVHSCaP9VzYF29zmubBlbcy5itJ6j4MlYdcI0yW9" +
            "EG8jt5WmTSBM69EEXflI5nrG6YdVryl/n4BaDbxag80hG6B26fV8498+q97vN86u" +
            "JE9dbQ6gbfGtTu9PSgLs03LaVLtfTs7roMmZH7ceO3OKZMK9/shkJ4L3gKV2WFYM" +
            "4woeSLow97vt5QGap8ZT1lmq+A/5MCBnxbzsLGYPtspCARWsJTTtNR4n6pmpJZuL" +
            "zoSApFD1+DVjgvBNXydTDLkTkJ0WRu7AsUqCrq3oa07wme0gdQX6nyqyqGvNrbBa" +
            "k7tnpTTurQAhdzOd9sHWrdTatfrL/k9V1QPx25QvvwGyZsyKCEjuIld32fDqSQMV" +
            "rbWdJZs1b+Sa+d0BVccSR77fRFjSJBk4XC/tIS7s9IHgWG3nlWKv+64zciJiob9x" +
            "W69r0ZjxChYnLE0urgnt6zw4700X4TlGzeXMisGVCW8P9WGj1PvOaYHa9Om8zIiI" +
            "d1tK7T0kn+YwCpd5SDXciqzXH0ua2hW0rd4GVGkQXK8d/JEx4xTOkJ1rxqWEfgYt" +
            "KMiLPHtMGChMe/4/fzU+OUWBBkdswalQk2DyKu9sDafdW3wjQT0lCUc5fq/OfB+8" +
            "DV3nkNHebJGdL0RbhHkxrGV7jHXmitERoxesknS8t/12muDQAuWV0fkXV8M05A/y" +
            "aMingbidG+y0ILSEnhkNEHRH07a9uNuOqRCiwfJ62FImVVDgACVxUw4Kb+zwOWL4" +
            "2X3pu31drax3hWpiqg/wGyoY2OGFcRRy0gXwMu24EwNlA70pmUfzL75arlwDfdDP" +
            "W61+xC+eCo0P16ftxw10rpudF7m0Fc9XC1e/bnwo69hVHMflYUKKimZt8x+Jf0YF" +
            "kFv54/rz1L61OVvW/iOWLW98M3ph1e/FTqINDhZt09VERFRz2lXcNDuVjdJ5Zq+f" +
            "l+cfJ3QuLEELa1Mc/xtoDhernlGbfchoKDRANLxIU6ZF/KG0h7eJXkDMOn8l8Yeq" +
            "4rPc9003g3RhQyGL0phXyiI4+uJYlhUwKKE7zUl+g7RS1CGyfLs+P+un/MXNMQWp" +
            "H4tZMgFy9VWLagog8fLpJ2BBpi8zKkp7YZfu7ODsaXe1QR5GsJrqz9Jauf7Ljja3" +
            "+GpRnNTLe+HXOB2MOvC1FHjWRfoATmJcRdMW967p5v6tPi4T4V/OVvMEVwbgOYLS" +
            "oik1od4iNA2zUWgc8T4CpOMpGGE9xJEGSo+cQMt0UXhl60YSIrFInSzJPH9m/Ne8" +
            "xZ2I+pEbF6nhiyKJK0IP6pi66UrbCNbYY+bmNsby2wYJTWhqrxIJx/+IwO0EMFUG" +
            "hpWvYEN7Fh/AWOSPTbFz46fmI5N0pYhBWLs8/I6iQrDeKSOrPDQsOtoBLrcB9d3k" +
            "5jrvQKkySVxIIKD6OdcOUnpIePBG381TSDY4vNlrHuYp0Jr4pSfvoBM1kb4k8BNc" +
            "8i0m8/sINqHDmk62gnRfpGhS5IFUiOhHw7uz0sangG4M4BKFK7w+cDRCkWnyCbiA" +
            "vUd0rwdB5JHcmMoo2nerigqGv6RWisY0lmRjsXPb5494v4qcAk0ZW3U6vBP05SOP" +
            "7VJWFSZQgXQz2m3fjjsTD9u6SEVeUjMVFr1abC3+AUGxenTdzzbsw9w23fQS2/Fn" +
            "XP0VzzDdiz8Q6HCEZw0C9Q7mOb4NKAvNUeIopU0u8sVwF8/Yb9avu1U5+vdDXSrV"

        /** What the app trusts: the release pair and the backup pair. */
        @JvmField
        val RELEASE = FirmwareTrust(
            listOf(
                FirmwareKeyPair.fromBase64(RELEASE_PAIR_NAME, RELEASE_KEY_BASE64, RELEASE_ML_DSA_KEY_BASE64),
                FirmwareKeyPair.fromBase64(BACKUP_PAIR_NAME, BACKUP_KEY_BASE64, BACKUP_ML_DSA_KEY_BASE64),
            ),
        )

        /**
         * @return An Ed25519 signature from a signature file or manifest field: base64 text (as
         * sign_release.py writes it) or the raw 64 bytes, or null when it is neither.
         */
        @JvmStatic
        fun decodeSignature(data: ByteArray): ByteArray? = decode(data, Ed25519Verify.SIGNATURE_LEN)

        /** @return [decodeSignature] of a manifest's base64 text field. */
        @JvmStatic
        fun decodeSignature(text: String): ByteArray? = decodeSignature(text.toByteArray(StandardCharsets.UTF_8))

        /**
         * @return An ML-DSA-87 signature from a `.mldsa87.sig` file: base64 text, one line (as
         * sign_release.py writes it), or the raw 4627 bytes, or null when it is neither.
         */
        @JvmStatic
        fun decodeMlDsaSignature(data: ByteArray): ByteArray? = decode(data, FirmwareMlDsaKey.SIGNATURE_BYTES)

        /**
         * @return [data] when it is [size] raw bytes, else [data] as trimmed base64 text that decodes
         * to [size] bytes, or null. The base64 of [size] bytes is longer than [size], so the two
         * readings can't be confused.
         */
        private fun decode(data: ByteArray, size: Int): ByteArray? {
            if (data.size == size) return data
            val text = String(data, StandardCharsets.UTF_8).trim()
            val raw = try {
                Base64.getDecoder().decode(text)
            } catch (e: IllegalArgumentException) {
                return null
            }
            return raw.takeIf { it.size == size }
        }
    }
}

package com.example.features.autofill

import android.util.Base64
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import kotlin.math.min

/**
 * Pure offline FIDO2 / WebAuthn EC P-256 (ES256 / COSE -7) keypair, CBOR attestation,
 * authenticatorData, and ECDSA assertion generator for Android 14+ Credential Manager Passkeys.
 */
object PasskeyCryptoHelper {

    data class GeneratedPasskeyMaterial(
        val credentialIdBase64Url: String,
        val privateKeyPkcs8Base64: String,
        val publicKeySpkiBase64: String
    )

    private val VAULTMINT_AAGUID = byteArrayOf(
        0x56, 0x4D, 0x49, 0x4E, 0x54, 0x2D, 0x46, 0x49,
        0x44, 0x4F, 0x32, 0x2D, 0x50, 0x32, 0x35, 0x36
    )

    fun b64UrlEncode(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    fun b64UrlDecode(text: String): ByteArray {
        val normalized = text.trim()
        return Base64.decode(normalized, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    fun generateEcP256KeyPair(): GeneratedPasskeyMaterial {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec("secp256r1"))
        val pair = generator.generateKeyPair()
        val credentialId = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        return GeneratedPasskeyMaterial(
            credentialIdBase64Url = b64UrlEncode(credentialId),
            privateKeyPkcs8Base64 = b64UrlEncode(pair.private.encoded),
            publicKeySpkiBase64 = b64UrlEncode(pair.public.encoded)
        )
    }

    fun createRegistrationResponseJson(
        requestJson: String,
        origin: String,
        packageName: String?,
        clientDataHash: ByteArray?,
        material: GeneratedPasskeyMaterial
    ): String {
        val req = JSONObject(requestJson)
        val challenge = req.optString("challenge")
        val effectiveOrigin = origin.ifBlank {
            packageName?.let { "https://$it" } ?: "https://vaultmint.local"
        }
        val rpId = req.optJSONObject("rp")?.optString("id")?.takeIf { it.isNotBlank() }
            ?: effectiveOrigin.substringAfter("://").substringBefore('/').substringBefore(':')

        val clientDataBytes = if (clientDataHash == null) {
            buildClientDataJson(
                type = "webauthn.create",
                challenge = challenge,
                origin = effectiveOrigin
            ).toByteArray(StandardCharsets.UTF_8)
        } else {
            buildClientDataJson(
                type = "webauthn.create",
                challenge = challenge,
                origin = effectiveOrigin
            ).toByteArray(StandardCharsets.UTF_8)
        }

        val credentialId = b64UrlDecode(material.credentialIdBase64Url)
        val pubKeySpec = X509EncodedKeySpec(b64UrlDecode(material.publicKeySpkiBase64))
        val ecPub = KeyFactory.getInstance("EC").generatePublic(pubKeySpec) as ECPublicKey
        val cosePublicKey = encodeCoseEc2P256Key(ecPub)
        val authData = buildRegistrationAuthData(
            rpId = rpId,
            signCount = 0L,
            credentialId = credentialId,
            cosePublicKey = cosePublicKey
        )
        val attestationObj = encodeCborAttestationNone(authData)

        val response = JSONObject().apply {
            put("clientDataJSON", b64UrlEncode(clientDataBytes))
            put("attestationObject", b64UrlEncode(attestationObj))
            put("transports", org.json.JSONArray(listOf("internal", "hybrid")))
            put("authenticatorData", b64UrlEncode(authData))
            put("publicKey", b64UrlEncode(b64UrlDecode(material.publicKeySpkiBase64)))
            put("publicKeyAlgorithm", -7)
        }

        return JSONObject().apply {
            put("id", material.credentialIdBase64Url)
            put("rawId", material.credentialIdBase64Url)
            put("type", "public-key")
            put("authenticatorAttachment", "platform")
            put("response", response)
            put("clientExtensionResults", JSONObject())
        }.toString()
    }

    fun createAssertionResponseJson(
        requestJson: String,
        origin: String,
        packageName: String?,
        clientDataHash: ByteArray?,
        credentialIdBase64Url: String,
        privateKeyPkcs8Base64: String,
        userHandleBase64Url: String,
        nextSignCount: Long
    ): String {
        val req = JSONObject(requestJson)
        val challenge = req.optString("challenge")
        val effectiveOrigin = origin.ifBlank {
            packageName?.let { "https://$it" } ?: "https://vaultmint.local"
        }
        val rpId = req.optString("rpId").takeIf { it.isNotBlank() }
            ?: effectiveOrigin.substringAfter("://").substringBefore('/').substringBefore(':')

        val clientDataBytes = buildClientDataJson(
            type = "webauthn.get",
            challenge = challenge,
            origin = effectiveOrigin
        ).toByteArray(StandardCharsets.UTF_8)

        val effectiveClientDataHash = clientDataHash
            ?: MessageDigest.getInstance("SHA-256").digest(clientDataBytes)

        val authData = buildAssertionAuthData(rpId = rpId, signCount = nextSignCount)
        val toSign = ByteArray(authData.size + effectiveClientDataHash.size).apply {
            System.arraycopy(authData, 0, this, 0, authData.size)
            System.arraycopy(effectiveClientDataHash, 0, this, authData.size, effectiveClientDataHash.size)
        }

        val privKey = KeyFactory.getInstance("EC")
            .generatePrivate(PKCS8EncodedKeySpec(b64UrlDecode(privateKeyPkcs8Base64)))
        val sig = Signature.getInstance("SHA256withECDSA").apply {
            initSign(privKey)
            update(toSign)
        }.sign()

        val response = JSONObject().apply {
            put("clientDataJSON", b64UrlEncode(clientDataBytes))
            put("authenticatorData", b64UrlEncode(authData))
            put("signature", b64UrlEncode(sig))
            if (userHandleBase64Url.isNotBlank()) {
                put("userHandle", userHandleBase64Url)
            }
        }

        return JSONObject().apply {
            put("id", credentialIdBase64Url)
            put("rawId", credentialIdBase64Url)
            put("type", "public-key")
            put("authenticatorAttachment", "platform")
            put("response", response)
            put("clientExtensionResults", JSONObject())
        }.toString()
    }

    private fun buildClientDataJson(type: String, challenge: String, origin: String): String {
        return JSONObject().apply {
            put("type", type)
            put("challenge", challenge)
            put("origin", origin)
            put("crossOrigin", false)
        }.toString()
    }

    private fun buildAssertionAuthData(rpId: String, signCount: Long): ByteArray {
        val rpIdHash = MessageDigest.getInstance("SHA-256")
            .digest(rpId.trim().lowercase().toByteArray(StandardCharsets.UTF_8))
        val flags: Byte = 0x1D // UP (0x01) | UV (0x04) | BE (0x08) | BS (0x10)
        return ByteBuffer.allocate(37).apply {
            put(rpIdHash)
            put(flags)
            putInt(signCount.toInt())
        }.array()
    }

    private fun buildRegistrationAuthData(
        rpId: String,
        signCount: Long,
        credentialId: ByteArray,
        cosePublicKey: ByteArray
    ): ByteArray {
        val rpIdHash = MessageDigest.getInstance("SHA-256")
            .digest(rpId.trim().lowercase().toByteArray(StandardCharsets.UTF_8))
        val flags: Byte = 0x5D // UP(0x01) | UV(0x04) | BE(0x08) | BS(0x10) | AT(0x40)
        val len = 37 + 16 + 2 + credentialId.size + cosePublicKey.size
        return ByteBuffer.allocate(len).apply {
            put(rpIdHash)
            put(flags)
            putInt(signCount.toInt())
            put(VAULTMINT_AAGUID)
            putShort(credentialId.size.toShort())
            put(credentialId)
            put(cosePublicKey)
        }.array()
    }

    private fun encodeCoseEc2P256Key(publicKey: ECPublicKey): ByteArray {
        val x = toFixed32Bytes(publicKey.w.affineX.toByteArray())
        val y = toFixed32Bytes(publicKey.w.affineY.toByteArray())
        val out = ByteArrayOutputStream()
        // CBOR map with 5 items:
        // 1 (kty): 2 (EC2), 3 (alg): -7 (ES256), -1 (crv): 1 (P-256), -2 (x): x, -3 (y): y
        out.write(0xA5)
        writeCborInt(out, 1); writeCborInt(out, 2)
        writeCborInt(out, 3); writeCborInt(out, -7)
        writeCborInt(out, -1); writeCborInt(out, 1)
        writeCborInt(out, -2); writeCborBytes(out, x)
        writeCborInt(out, -3); writeCborBytes(out, y)
        return out.toByteArray()
    }

    private fun encodeCborAttestationNone(authData: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        // CBOR map(3): {"fmt": "none", "attStmt": {}, "authData": authData}
        out.write(0xA3)
        writeCborText(out, "fmt"); writeCborText(out, "none")
        writeCborText(out, "attStmt"); out.write(0xA0)
        writeCborText(out, "authData"); writeCborBytes(out, authData)
        return out.toByteArray()
    }

    private fun toFixed32Bytes(unsignedOrSigned: ByteArray): ByteArray {
        val out = ByteArray(32)
        if (unsignedOrSigned.size >= 32) {
            val offset = unsignedOrSigned.size - 32
            System.arraycopy(unsignedOrSigned, offset, out, 0, 32)
        } else {
            val offset = 32 - unsignedOrSigned.size
            System.arraycopy(unsignedOrSigned, 0, out, offset, min(32, unsignedOrSigned.size))
        }
        return out
    }

    private fun writeCborInt(out: ByteArrayOutputStream, value: Int) {
        if (value >= 0) {
            writeCborHeader(out, 0, value)
        } else {
            writeCborHeader(out, 1, -1 - value)
        }
    }

    private fun writeCborBytes(out: ByteArrayOutputStream, bytes: ByteArray) {
        writeCborHeader(out, 2, bytes.size)
        out.write(bytes)
    }

    private fun writeCborText(out: ByteArrayOutputStream, text: String) {
        val bytes = text.toByteArray(StandardCharsets.UTF_8)
        writeCborHeader(out, 3, bytes.size)
        out.write(bytes)
    }

    private fun writeCborHeader(out: ByteArrayOutputStream, majorType: Int, length: Int) {
        val prefix = majorType shl 5
        when {
            length < 24 -> out.write(prefix or length)
            length < 256 -> {
                out.write(prefix or 24)
                out.write(length)
            }
            else -> {
                out.write(prefix or 25)
                out.write((length ushr 8) and 0xFF)
                out.write(length and 0xFF)
            }
        }
    }
}

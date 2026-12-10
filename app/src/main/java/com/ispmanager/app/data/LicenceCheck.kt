package com.ispmanager.app.data

import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.bouncycastle.util.io.pem.PemReader
import org.json.JSONArray
import org.json.JSONObject
import java.io.StringReader
import java.time.Instant
import java.util.Base64

/**
 * Verifies licence tokens from the server with its Ed25519 public key.
 * Token format: base64url(JSON payload) "." base64url(signature). The signature covers the base64url text.
 * A licence counts only while now is before both its expiry and its offline_until (the grace limit).
 */
object LicenceCheck {
    /** The last 32 bytes of an SPKI-encoded Ed25519 key are the raw public key. */
    private fun rawKey(pem: String): ByteArray {
        val der = PemReader(StringReader(pem)).use { it.readPemObject().content }
        return der.copyOfRange(der.size - 32, der.size)
    }

    /** Returns the payload if the signature is valid, otherwise null. */
    fun verify(token: String, pem: String): JSONObject? {
        val dot = token.indexOf('.')
        if (dot <= 0) return null
        return try {
            val body = token.substring(0, dot)
            val sig = Base64.getUrlDecoder().decode(token.substring(dot + 1))
            val signer = Ed25519Signer()
            signer.init(false, Ed25519PublicKeyParameters(rawKey(pem), 0))
            val bodyBytes = body.toByteArray(Charsets.UTF_8)
            signer.update(bodyBytes, 0, bodyBytes.size)
            if (!signer.verifySignature(sig)) null
            else JSONObject(String(Base64.getUrlDecoder().decode(body), Charsets.UTF_8))
        } catch (_: Exception) {
            null
        }
    }

    /** Number of licences in [list] (items with a "token" field) that are valid right now. */
    fun validCount(list: JSONArray, pem: String, now: Long = System.currentTimeMillis()): Int {
        var n = 0
        for (i in 0 until list.length()) {
            val token = list.optJSONObject(i)?.optString("token").orEmpty()
            val payload = verify(token, pem) ?: continue
            val expires = runCatching { Instant.parse(payload.getString("licence_expires_at")).toEpochMilli() }.getOrNull() ?: continue
            val offline = runCatching { Instant.parse(payload.getString("offline_until")).toEpochMilli() }.getOrNull() ?: continue
            if (now < expires && now < offline) n++
        }
        return n
    }
}

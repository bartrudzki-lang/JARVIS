package org.stypox.dicio.ai

import android.os.Build
import android.util.Base64
import androidx.annotation.RequiresApi
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.math.BigInteger
import java.net.URL
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.RSAPublicKeySpec
import javax.net.ssl.HttpsURLConnection

/** Verifies initial and refreshed ID tokens. Call on an IO thread. */
internal object ChatGptIdentityVerifier {
    private const val ISSUER = "https://auth.openai.com"
    private const val JWKS_URL = "$ISSUER/.well-known/jwks.json"
    private const val MAX_BYTES = 262144
    private const val SKEW_SECONDS = 5L
    private val base64url = Regex("[A-Za-z0-9_-]+")

    class Identity internal constructor(
        val subject: String,
        val verifiedEmail: String?,
        val hasPlanPermission: Boolean,
    )

    fun verify(
        tokens: ChatGptTokenExchange.Tokens,
        attempt: ChatGptOAuthRequest.Attempt,
    ): Identity {
        require(tokens.hostId == attempt.hostId)
        require(attempt.nonce.isNotBlank())
        val keys = loadKeys()
        return try {
            verifyWithKeys(
                tokens.idToken, tokens.clientId, tokens.accessToken,
                tokens.hasPlanPermission, attempt.nonce,
                System.currentTimeMillis() / 1000L, keys
            )
        } catch (_: Exception) {
            // Never forward parser errors that could include token contents.
            throw IOException("Nie udało się potwierdzić tożsamości ChatGPT.")
        }
    }

    /** Verifies a rotation against the already authenticated local account.
     * A missing ID token is permitted on refresh; the existing identity is retained.
     * Do not activate the rotation until it has been safely persisted and verified.
     */
    @RequiresApi(Build.VERSION_CODES.M)
    fun verifyRotation(
        previous: ChatGptSessionStore.Session,
        rotation: ChatGptTokenRefresh.Rotation,
    ): Identity {
        val permission = "chatgpt.tokens.use.direct" in rotation.scopes &&
            "resource.invoke" in rotation.scopes
        val id = rotation.idToken ?: return Identity(
            previous.subject, previous.verifiedEmail, permission
        )
        val keys = loadKeys()
        return try {
            require(rotation.receivedAtMillis > 0)
            require(rotation.receivedAtMillis <= System.currentTimeMillis() + 5000L)
            val identity = verifyWithKeys(
                id, previous.clientId, rotation.accessToken, permission,
                null, rotation.receivedAtMillis / 1000L, keys
            )
            require(identity.subject == previous.subject)
            identity
        } catch (_: Exception) {
            throw IOException("Nie udało się potwierdzić tożsamości odnowionej sesji ChatGPT.")
        }
    }

    private fun loadKeys(): JSONArray {
        val connection = URL(JWKS_URL).openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15000
            connection.readTimeout = 15000
            connection.useCaches = false
            connection.requestMethod = "GET"
            connection.setRequestProperty("Accept", "application/json")
            if (connection.responseCode != 200) {
                connection.errorStream?.close()
                throw IOException("Serwer kluczy OpenAI jest niedostępny.")
            }
            val bytes = connection.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(4096)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (out.size() + count > MAX_BYTES) throw IOException("JWKS too large")
                    out.write(buffer, 0, count)
                }
                out.toByteArray()
            }
            return JSONObject(bytes.toString(Charsets.UTF_8)).getJSONArray("keys")
        } catch (_: Exception) {
            throw IOException("Nie można pobrać kluczy weryfikacyjnych OpenAI.")
        } finally {
            connection.disconnect()
        }
    }

    private fun decode(value: String): ByteArray {
        require(value.isNotEmpty() && base64url.matches(value))
        val bytes = Base64.decode(value, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        require(encode(bytes) == value)
        return bytes
    }

    private fun encode(bytes: ByteArray): String = Base64.encodeToString(
        bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP
    )

    private fun requiredString(json: JSONObject, field: String): String =
        (json.get(field) as? String)?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("Missing claim")

    private fun integerClaim(json: JSONObject, field: String): Long = when (val v = json.get(field)) {
        is Int -> v.toLong()
        is Long -> v
        else -> throw IllegalArgumentException("Invalid numeric claim")
    }

    private fun verifyWithKeys(
        idToken: String,
        clientId: String,
        accessToken: String,
        hasPlanPermission: Boolean,
        nonce: String?,
        now: Long,
        keys: JSONArray,
    ): Identity {
        require(idToken.length <= MAX_BYTES)
        val parts = idToken.split('.')
        require(parts.size == 3)
        val header = JSONObject(decode(parts[0]).toString(Charsets.UTF_8))
        require(requiredString(header, "alg") == "RS256")
        require(!header.has("crit") && !header.has("b64"))
        val kid = requiredString(header, "kid")
        val candidates = (0 until keys.length()).mapNotNull { keys.optJSONObject(it) }
            .filter { it.opt("kid") == kid }
        require(candidates.size == 1)
        val jwk = candidates.single()
        require(requiredString(jwk, "kty") == "RSA")
        require(!jwk.has("alg") || jwk.opt("alg") == "RS256")
        require(!jwk.has("use") || jwk.opt("use") == "sig")
        if (jwk.has("key_ops")) {
            val ops = jwk.getJSONArray("key_ops")
            require((0 until ops.length()).any { ops.opt(it) == "verify" })
        }
        val modulus = BigInteger(1, decode(requiredString(jwk, "n")))
        val exponent = BigInteger(1, decode(requiredString(jwk, "e")))
        require(modulus.bitLength() in 2048..8192)
        require(exponent >= BigInteger.valueOf(3) && exponent.testBit(0))
        val publicKey = KeyFactory.getInstance("RSA").generatePublic(
            RSAPublicKeySpec(modulus, exponent)
        )
        val verifier = Signature.getInstance("SHA256withRSA")
        verifier.initVerify(publicKey)
        verifier.update((parts[0] + "." + parts[1]).toByteArray(Charsets.US_ASCII))
        require(verifier.verify(decode(parts[2])))

        // Only inspect identity claims after successful signature verification.
        val claims = JSONObject(decode(parts[1]).toString(Charsets.UTF_8))
        require(requiredString(claims, "iss") == ISSUER)
        val audiences = when (val aud = claims.get("aud")) {
            is String -> listOf(aud)
            is JSONArray -> (0 until aud.length()).map {
                aud.get(it) as? String ?: throw IllegalArgumentException("Invalid audience")
            }
            else -> throw IllegalArgumentException("Invalid audience")
        }
        require(clientId in audiences)
        if (audiences.size > 1 || claims.has("azp")) {
            require(requiredString(claims, "azp") == clientId)
        }
        val issued = integerClaim(claims, "iat")
        val expires = integerClaim(claims, "exp")
        require(issued in 1..(now + SKEW_SECONDS))
        require(expires > issued && expires > now - SKEW_SECONDS)
        if (claims.has("nbf")) require(integerClaim(claims, "nbf") <= now + SKEW_SECONDS)
        if (nonce != null) {
            require(MessageDigest.isEqual(
                requiredString(claims, "nonce").toByteArray(Charsets.UTF_8),
                nonce.toByteArray(Charsets.UTF_8)
            ))
        }
        if (claims.has("at_hash")) {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(accessToken.toByteArray(Charsets.US_ASCII))
            require(MessageDigest.isEqual(
                requiredString(claims, "at_hash").toByteArray(Charsets.US_ASCII),
                encode(digest.copyOfRange(0, 16)).toByteArray(Charsets.US_ASCII)
            ))
        }
        val subject = requiredString(claims, "sub")
        val email = if (claims.opt("email_verified") == true) {
            (claims.opt("email") as? String)?.takeIf { it.isNotBlank() }
        } else null
        return Identity(subject, email, hasPlanPermission)
    }
}


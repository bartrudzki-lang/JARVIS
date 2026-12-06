package org.stypox.dicio.ai

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.net.URLEncoder
import javax.net.ssl.HttpsURLConnection

/** Receives credentials in memory only. Verify the ID token before saving or using them. */
internal object ChatGptTokenExchange {
    private const val TOKEN_URL = "https://auth.openai.com/api/accounts/oauth/token"
    private const val MAX_RESPONSE = 262144
    private const val PLAN_SCOPE = "chatgpt.tokens.use.direct"

    // Deliberately not a data class: credentials must never be logged.
    class Tokens internal constructor(
        val clientId: String,
        val hostId: String,
        val accessToken: String,
        val refreshToken: String?,
        val idToken: String,
        val scopes: Set<String>,
        val expiresAtMillis: Long,
        val earliestRefreshAt: String? = null,
    ) {
        val hasPlanPermission: Boolean
            get() = PLAN_SCOPE in scopes && "resource.invoke" in scopes
    }

    class ExchangeFailure internal constructor(val status: Int) :
        IOException("Wymiana kodu OAuth nie powiodla sie (HTTP $status).")

    /** Blocking HTTPS call. Invoke only from Dispatchers.IO after explicit sign-in. */
    fun exchange(
        attempt: ChatGptOAuthRequest.Attempt,
        callback: ChatGptOAuthCallback.Result,
    ): Tokens {
        require(callback.clientId.isNotBlank())
        require(callback.clientId != "dynamic_agent_client")
        require(callback.code.isNotBlank())

        val fields = linkedMapOf(
            "grant_type" to "authorization_code",
            "client_id" to callback.clientId,
            "code" to callback.code,
            "code_verifier" to attempt.codeVerifier,
            "redirect_uri" to attempt.redirectUri,
            "resource" to ChatGptOAuthRequest.RESOURCE,
        )
        val body = fields.entries.joinToString("&") {
            encode(it.key) + "=" + encode(it.value)
        }.toByteArray(Charsets.UTF_8)

        val connection = URL(TOKEN_URL).openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.requestMethod = "POST"
            connection.connectTimeout = 15000
            connection.readTimeout = 20000
            connection.useCaches = false
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Cache-Control", "no-store")
            connection.setFixedLengthStreamingMode(body.size)
            connection.outputStream.use { it.write(body) }
            val status = connection.responseCode
            if (status !in 200..299) {
                connection.errorStream?.close()
                throw ExchangeFailure(status)
            }
            val response = connection.inputStream.use { readBounded(it) }
            return parse(response, attempt, callback.clientId)
        } finally {
            body.fill(0)
            connection.disconnect()
        }
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun readBounded(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            if (out.size() + n > MAX_RESPONSE) {
                throw IOException("Odpowiedz OAuth przekracza dozwolony rozmiar.")
            }
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    private fun parse(
        raw: ByteArray,
        attempt: ChatGptOAuthRequest.Attempt,
        clientId: String,
    ): Tokens {
        try {
            val json = JSONObject(raw.toString(Charsets.UTF_8))
            fun required(name: String): String = (json.get(name) as? String)
                ?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException()
            require(required("token_type").equals("Bearer", ignoreCase = true))
            val seconds = json.getLong("expires_in")
            require(seconds in 1L..31_536_000L)
            val access = required("access_token")
            val identity = required("id_token")
            val refresh = (json.opt("refresh_token") as? String)?.takeIf { it.isNotBlank() }
            val scopes = (json.get("scope") as? String ?: throw IllegalArgumentException())
                .split(Regex("\\s+")).filter { it.isNotBlank() }.toSet()
            require("offline_access" !in scopes || refresh != null)
            val earliest = when (val value = json.opt("earliest_refresh_at")) {
                is String -> value.takeIf { it.isNotBlank() }
                is Number -> value.toString()
                else -> null
            }
            return Tokens(
                clientId = clientId,
                hostId = attempt.hostId,
                accessToken = access,
                refreshToken = refresh,
                idToken = identity,
                scopes = scopes,
                expiresAtMillis = System.currentTimeMillis() + seconds * 1000L,
                earliestRefreshAt = earliest,
            )
        } catch (_: Exception) {
            // JSON parser exceptions may contain credentials. Do not retain or log them.
            throw IOException("Nieprawidlowa odpowiedz serwera OAuth.")
        } finally {
            raw.fill(0)
        }
    }
}


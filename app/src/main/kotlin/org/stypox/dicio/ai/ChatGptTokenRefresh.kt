package org.stypox.dicio.ai

import android.os.Build
import androidx.annotation.RequiresApi
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.net.URLEncoder
import javax.net.ssl.HttpsURLConnection

/** Transport only. Do not activate returned credentials until safely persisted and verified. */
@RequiresApi(Build.VERSION_CODES.M)
internal object ChatGptTokenRefresh {
    private const val TOKEN_URL = "https://auth.openai.com/api/accounts/oauth/token"
    private const val MAX_BYTES = 262144
    private val terminalErrors = setOf(
        "invalid_grant", "invalid_refresh_token", "token_expired",
        "refresh_token_expired", "refresh_token_invalidated", "refresh_token_reused"
    )

    // Not a data class: never expose token values in diagnostic output.
    class Rotation internal constructor(
        val accessToken: String,
        val refreshToken: String,
        val idToken: String?,
        val scopes: Set<String>,
        val expiresAtMillis: Long,
        val receivedAtMillis: Long,
        val earliestRefreshAt: String?,
    )

    class RefreshFailure internal constructor(
        val status: Int,
        val errorCode: String,
        val requiresSignIn: Boolean,
    ) : IOException("Odnawianie sesji nie powiodlo sie (HTTP $status, $errorCode).")

    /** Call on an IO thread under the session manager's exclusive lock.
     * Never automatically replay this rotating grant after an ambiguous failure.
     */
    fun exchange(previous: ChatGptSessionStore.Session): Rotation {
        val refresh = previous.refreshToken
        if (refresh.isNullOrBlank()) throw RefreshFailure(0, "invalid_grant", true)
        require(previous.clientId.isNotBlank() && previous.clientId != "dynamic_agent_client")
        val body = linkedMapOf(
            "grant_type" to "refresh_token",
            "client_id" to previous.clientId,
            "refresh_token" to refresh,
            "resource" to ChatGptOAuthRequest.RESOURCE,
        ).entries.joinToString("&") {
            encode(it.key) + "=" + encode(it.value)
        }.toByteArray(Charsets.UTF_8)
        try {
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
                if (status != 200) {
                    val raw = connection.errorStream?.use { readBounded(it) }
                    val code = try {
                        val json = raw?.let { JSONObject(it.toString(Charsets.UTF_8)) }
                        val error = json?.opt("error")
                        val value = when (error) {
                            is String -> error
                            is JSONObject -> error.optString("code")
                            else -> ""
                        }
                        // Allowlisted codes only, not arbitrary server content.
                        if (value in terminalErrors || value in setOf(
                                "invalid_client", "temporarily_unavailable", "server_error",
                                "invalid_request", "refresh_not_ready", "refresh_token_not_ready"
                            )) value else "unknown_error"
                    } catch (_: Exception) {
                        "unknown_error"
                    } finally {
                        raw?.fill(0)
                    }
                    throw RefreshFailure(status, code, code in terminalErrors)
                }
                val received = System.currentTimeMillis()
                return parse(connection.inputStream.use { readBounded(it) }, previous, received)
            } finally {
                connection.disconnect()
            }
        } finally {
            body.fill(0)
        }
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun readBounded(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            if (out.size() + n > MAX_BYTES) throw IOException("Odpowiedz OAuth jest za duza.")
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    private fun parse(
        raw: ByteArray,
        previous: ChatGptSessionStore.Session,
        received: Long,
    ): Rotation {
        try {
            val json = JSONObject(raw.toString(Charsets.UTF_8))
            fun required(name: String): String = (json.get(name) as? String)
                ?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException()
            require(required("token_type").equals("Bearer", ignoreCase = true))
            val seconds = when (val value = json.get("expires_in")) {
                is Int -> value.toLong()
                is Long -> value
                else -> throw IllegalArgumentException()
            }
            require(seconds in 1L..31_536_000L)
            val scopes = if (json.has("scope")) {
                val value = json.get("scope") as? String ?: throw IllegalArgumentException()
                value.split(Regex("\\s+")).filter { it.isNotBlank() }.toSet()
            } else previous.scopes
            val identity = if (json.has("id_token")) required("id_token") else null
            val earliest = when (val value = json.opt("earliest_refresh_at")) {
                is String -> value.takeIf { it.isNotBlank() }
                is Number -> value.toString()
                else -> null
            }
            return Rotation(required("access_token"), required("refresh_token"), identity,
                scopes, received + seconds * 1000L, received, earliest)
        } catch (_: Exception) {
            throw RefreshFailure(200, "invalid_token_response", true)
        } finally {
            raw.fill(0)
        }
    }
}


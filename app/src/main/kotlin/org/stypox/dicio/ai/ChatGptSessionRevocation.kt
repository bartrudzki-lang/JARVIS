package org.stypox.dicio.ai

import android.os.Build
import androidx.annotation.RequiresApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import javax.net.ssl.HttpsURLConnection

/** Revokes a renewable OAuth session. Does not delete local records. */
@RequiresApi(Build.VERSION_CODES.M)
internal object ChatGptSessionRevocation {
    private const val ISSUER = "https://auth.openai.com"
    private const val DISCOVERY = "$ISSUER/.well-known/openid-configuration"
    private const val MAX_BYTES = 262144

    enum class Result { CONFIRMED, UNCONFIRMED }
    private enum class Attempt { SUCCESS, RETRY, FAILED }

    /** Call after stopping new AI requests and serializing session operations. */
    suspend fun revoke(session: ChatGptSessionStore.Session): Result = withContext(Dispatchers.IO) {
        val refresh = session.refreshToken
        if (refresh.isNullOrBlank() || session.clientId.isBlank() ||
            session.clientId == "dynamic_agent_client") {
            return@withContext Result.UNCONFIRMED
        }
        repeat(3) { index ->
            val result = try {
                val endpoint = discoverEndpoint()
                if (endpoint == null) Attempt.FAILED
                else revokeOnce(endpoint, session.clientId, refresh)
            } catch (_: IOException) {
                Attempt.RETRY
            } catch (_: Exception) {
                // Do not log exceptions or server response bodies.
                Attempt.FAILED
            }
            when (result) {
                Attempt.SUCCESS -> return@withContext Result.CONFIRMED
                Attempt.FAILED -> return@withContext Result.UNCONFIRMED
                Attempt.RETRY -> if (index < 2) delay(1000L shl index)
            }
        }
        Result.UNCONFIRMED
    }

    private fun connection(url: URL): HttpsURLConnection =
        (url.openConnection() as HttpsURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 10000
            readTimeout = 10000
            useCaches = false
            setRequestProperty("Cache-Control", "no-store")
        }

    private fun discoverEndpoint(): URL? {
        val connection = connection(URL(DISCOVERY))
        try {
            connection.requestMethod = "GET"
            connection.setRequestProperty("Accept", "application/json")
            val status = connection.responseCode
            if (status != 200) {
                connection.errorStream?.close()
                if (status in 500..599 || status == 429) throw IOException("Discovery unavailable")
                return null
            }
            val raw = connection.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(4096)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (out.size() + count > MAX_BYTES) return null
                    out.write(buffer, 0, count)
                }
                out.toString("UTF-8")
            }
            val json = JSONObject(raw)
            if (json.optString("issuer") != ISSUER) return null
            val endpoint = URI(json.getString("revocation_endpoint"))
            // Fail closed rather than transmitting a credential to an unexpected host.
            if (endpoint.scheme != "https" || endpoint.host != "auth.openai.com" ||
                endpoint.userInfo != null || endpoint.fragment != null ||
                endpoint.query != null || endpoint.port !in listOf(-1, 443) ||
                endpoint.path.isNullOrBlank()) return null
            return endpoint.toURL()
        } finally {
            connection.disconnect()
        }
    }

    private fun revokeOnce(endpoint: URL, clientId: String, refresh: String): Attempt {
        fun encode(value: String) = URLEncoder.encode(value, "UTF-8")
        val body = ("token=" + encode(refresh) + "&token_type_hint=refresh_token" +
            "&client_id=" + encode(clientId)).toByteArray(Charsets.UTF_8)
        try {
            val connection = connection(endpoint)
            try {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                connection.setFixedLengthStreamingMode(body.size)
                connection.outputStream.use { it.write(body) }
                val status = connection.responseCode
                if (status == 200) {
                    return if (connection.inputStream.use { it.read() } == -1) {
                        Attempt.SUCCESS
                    } else Attempt.FAILED
                }
                connection.errorStream?.close()
                return if (status in 500..599 || status == 429) Attempt.RETRY else Attempt.FAILED
            } finally {
                connection.disconnect()
            }
        } finally {
            body.fill(0)
        }
    }
}


package org.stypox.dicio.ai

import android.content.Context
import android.os.Build
import android.util.AtomicFile
import androidx.annotation.RequiresApi
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/** Private encrypted storage for a single initial account registration. */
@RequiresApi(Build.VERSION_CODES.M)
internal class ChatGptSessionStore(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "chatgpt-session-v1.enc"))

    // Deliberately not a data class; never log this object or its fields.
    internal class Session internal constructor(
        val clientId: String,
        val hostId: String,
        val subject: String,
        val verifiedEmail: String?,
        val accessToken: String,
        val refreshToken: String?,
        val idToken: String,
        val scopes: Set<String>,
        val expiresAtMillis: Long,
        val savedAtMillis: Long,
    ) {
        val hasPlanPermission: Boolean
            get() = "chatgpt.tokens.use.direct" in scopes && "resource.invoke" in scopes
        val needsRenewal: Boolean
            get() = expiresAtMillis <= System.currentTimeMillis() + 60_000L
    }

    /** Run on an IO thread. A failed verification never replaces existing credentials. */
    fun saveInitial(
        tokens: ChatGptTokenExchange.Tokens,
        attempt: ChatGptOAuthRequest.Attempt,
    ): Session {
        val identity = ChatGptIdentityVerifier.verify(tokens, attempt)
        val session = Session(
            tokens.clientId, tokens.hostId, identity.subject, identity.verifiedEmail,
            tokens.accessToken, tokens.refreshToken, tokens.idToken, tokens.scopes,
            tokens.expiresAtMillis, System.currentTimeMillis()
        )
        synchronized(lock) {
            check(readLocked() == null) { "Istnieje juz zapisane konto ChatGPT." }
            writeLocked(session)
        }
        return session
    }

    /** Returns the locally verified record, not a new verification by OpenAI. */
    fun read(): Session? = synchronized(lock) { readLocked() }

    /** Local deletion only; remote grant revocation is a separate operation. */
    fun clearLocal() = synchronized(lock) { file.delete() }

    private fun readLocked(): Session? {
        val encrypted = try {
            file.openRead().use { input ->
                val result = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(4096)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (result.size() + count > MAX_BYTES) throw IOException("Session too large")
                    result.write(buffer, 0, count)
                }
                result.toByteArray()
            }
        } catch (_: FileNotFoundException) {
            return null
        }
        var plaintext: ByteArray? = null
        try {
            val decoded = ChatGptCredentialCrypto.decrypt(encrypted)
            plaintext = decoded
            val json = JSONObject(decoded.toString(Charsets.UTF_8))
            require(json.getInt("version") == 1)
            require(json.getString("issuer") == "https://auth.openai.com")
            fun required(name: String): String = (json.get(name) as? String)
                ?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException()
            fun optional(name: String): String? = (json.opt(name) as? String)
                ?.takeIf { it.isNotBlank() }
            val scopeArray = json.getJSONArray("scopes")
            val scopes = (0 until scopeArray.length()).map { scopeArray.getString(it) }.toSet()
            val client = required("client_id")
            require(client != "dynamic_agent_client")
            val expiry = json.getLong("expires_at_ms")
            val saved = json.getLong("saved_at_ms")
            require(expiry > 0 && saved > 0)
            return Session(client, required("host_id"), required("subject"), optional("email"),
                required("access_token"), optional("refresh_token"), required("id_token"),
                scopes, expiry, saved)
        } catch (_: Exception) {
            // Do not delete unreadable credentials or expose parser errors.
            throw IOException("Nie mozna odczytac zapisanej sesji ChatGPT.")
        } finally {
            plaintext?.fill(0)
            encrypted.fill(0)
        }
    }

    private fun writeLocked(session: Session) {
        val plain = JSONObject().apply {
            put("version", 1)
            put("issuer", "https://auth.openai.com")
            put("client_id", session.clientId)
            put("host_id", session.hostId)
            put("subject", session.subject)
            put("email", session.verifiedEmail ?: JSONObject.NULL)
            put("access_token", session.accessToken)
            put("refresh_token", session.refreshToken ?: JSONObject.NULL)
            put("id_token", session.idToken)
            put("scopes", JSONArray(session.scopes.toList()))
            put("expires_at_ms", session.expiresAtMillis)
            put("saved_at_ms", session.savedAtMillis)
        }.toString().toByteArray(Charsets.UTF_8)
        try {
            val encrypted = ChatGptCredentialCrypto.encrypt(plain)
            try {
                require(encrypted.size <= MAX_BYTES)
                val stream = file.startWrite()
                try {
                    stream.write(encrypted)
                    file.finishWrite(stream)
                } catch (_: Exception) {
                    file.failWrite(stream)
                    throw IOException("Nie mozna zapisac sesji ChatGPT.")
                }
            } finally {
                encrypted.fill(0)
            }
        } finally {
            plain.fill(0)
        }
    }

    companion object {
        private val lock = Any()
        private const val MAX_BYTES = 524288
    }
}


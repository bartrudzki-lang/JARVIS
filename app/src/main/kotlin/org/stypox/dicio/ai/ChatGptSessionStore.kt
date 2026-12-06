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

/** Private encrypted storage for a single account and its refresh transaction. */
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
        val earliestRefreshAt: String? = null,
    ) {
        val hasPlanPermission: Boolean
            get() = "chatgpt.tokens.use.direct" in scopes && "resource.invoke" in scopes
        val needsRenewal: Boolean
            get() = expiresAtMillis <= System.currentTimeMillis() + 60_000L
    }

    private class Record(
        val session: Session,
        val refreshing: Boolean = false,
        val rotation: ChatGptTokenRefresh.Rotation? = null,
    )

    /** Run on an IO thread. A failed verification never replaces existing credentials. */
    fun saveInitial(
        tokens: ChatGptTokenExchange.Tokens,
        attempt: ChatGptOAuthRequest.Attempt,
    ): Session {
        val identity = ChatGptIdentityVerifier.verify(tokens, attempt)
        val session = Session(
            tokens.clientId, tokens.hostId, identity.subject, identity.verifiedEmail,
            tokens.accessToken, tokens.refreshToken, tokens.idToken, tokens.scopes,
            tokens.expiresAtMillis, System.currentTimeMillis(), tokens.earliestRefreshAt
        )
        synchronized(lock) {
            check(readLocked() == null) { "Istnieje juz zapisane konto ChatGPT." }
            writeLocked(Record(session))
        }
        return session
    }

    /** Returns the locally verified record, not a new verification by OpenAI. */
    fun read(): Session? = synchronized(lock) {
        val record = readLocked() ?: return@synchronized null
        if (record.refreshing) throw IOException("Odnawianie sesji nie zostalo zakonczone.")
        record.session
    }

    /** Persist the intent before sending a rotating grant. Do not retry an uncertain grant. */
    fun beginRefresh(): Session = synchronized(lock) {
        val record = checkNotNull(readLocked())
        check(!record.refreshing) { "Sesja wymaga odzyskania lub ponownego logowania." }
        check(!record.session.refreshToken.isNullOrBlank())
        writeLocked(Record(record.session, refreshing = true))
        record.session
    }

    /** Checkpoint the replacement tokens BEFORE verification, including after app restart. */
    fun saveRotation(previous: Session, rotation: ChatGptTokenRefresh.Rotation) = synchronized(lock) {
        val record = checkNotNull(readLocked())
        check(record.refreshing && record.rotation == null)
        check(record.session.clientId == previous.clientId &&
            record.session.refreshToken == previous.refreshToken &&
            record.session.accessToken == previous.accessToken)
        writeLocked(Record(record.session, refreshing = true, rotation = rotation))
    }

    /** Verify and commit an existing checkpoint. Never send another refresh request here. */
    fun finishRefresh(): Session = synchronized(lock) {
        val record = checkNotNull(readLocked())
        val rotation = checkNotNull(record.rotation) { "Brak zapisanej odpowiedzi odnowienia." }
        check(record.refreshing)
        val old = record.session
        val identity = ChatGptIdentityVerifier.verifyRotation(old, rotation)
        val session = Session(old.clientId, old.hostId, identity.subject, identity.verifiedEmail,
            rotation.accessToken, rotation.refreshToken, rotation.idToken ?: old.idToken,
            rotation.scopes, rotation.expiresAtMillis, System.currentTimeMillis(),
            rotation.earliestRefreshAt)
        writeLocked(Record(session))
        session
    }

    enum class RefreshStatus { NONE, ACTIVE, UNCERTAIN, CHECKPOINT }

    fun refreshStatus(): RefreshStatus = synchronized(lock) {
        val record = readLocked() ?: return@synchronized RefreshStatus.NONE
        when {
            !record.refreshing -> RefreshStatus.ACTIVE
            record.rotation != null -> RefreshStatus.CHECKPOINT
            else -> RefreshStatus.UNCERTAIN
        }
    }

    /** For revocation ONLY: use the newest refresh token, never for model requests. */
    fun sessionForRevocation(): Session? = synchronized(lock) {
        val record = readLocked() ?: return@synchronized null
        val old = record.session
        val rotation = record.rotation ?: return@synchronized old
        Session(old.clientId, old.hostId, old.subject, old.verifiedEmail, old.accessToken,
            rotation.refreshToken, old.idToken, old.scopes, old.expiresAtMillis,
            old.savedAtMillis, old.earliestRefreshAt)
    }

    /** Local deletion only; remote grant revocation is a separate operation. */
    fun clearLocal() = synchronized(lock) { file.delete() }

    private fun readLocked(): Record? {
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
            val session = Session(client, required("host_id"), required("subject"), optional("email"),
                required("access_token"), optional("refresh_token"), required("id_token"),
                scopes, expiry, saved, optional("earliest_refresh_at"))
            val refreshing = if (json.has("refreshing")) json.getBoolean("refreshing") else false
            val rotation = if (json.isNull("rotation")) null else {
                val r = json.getJSONObject("rotation")
                fun field(name: String): String = (r.get(name) as? String)
                    ?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException()
                fun optField(name: String): String? = (r.opt(name) as? String)
                    ?.takeIf { it.isNotBlank() }
                val a = r.getJSONArray("scopes")
                val received = r.getLong("received_at_ms")
                val expires = r.getLong("expires_at_ms")
                require(received > 0 && expires > received)
                ChatGptTokenRefresh.Rotation(field("access_token"), field("refresh_token"),
                    optField("id_token"), (0 until a.length()).map { a.getString(it) }.toSet(),
                    expires, received, optField("earliest_refresh_at"))
            }
            require(rotation == null || refreshing)
            return Record(session, refreshing, rotation)
        } catch (_: Exception) {
            // Do not delete unreadable credentials or expose parser errors.
            throw IOException("Nie mozna odczytac zapisanej sesji ChatGPT.")
        } finally {
            plaintext?.fill(0)
            encrypted.fill(0)
        }
    }

    private fun writeLocked(record: Record) {
        val session = record.session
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
            put("earliest_refresh_at", session.earliestRefreshAt ?: JSONObject.NULL)
            put("refreshing", record.refreshing)
            put("rotation", record.rotation?.let { r -> JSONObject().apply {
                put("access_token", r.accessToken)
                put("refresh_token", r.refreshToken)
                put("id_token", r.idToken ?: JSONObject.NULL)
                put("scopes", JSONArray(r.scopes.toList()))
                put("expires_at_ms", r.expiresAtMillis)
                put("received_at_ms", r.receivedAtMillis)
                put("earliest_refresh_at", r.earliestRefreshAt ?: JSONObject.NULL)
            } } ?: JSONObject.NULL)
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
        private const val MAX_BYTES = 1048576
    }
}


package org.stypox.dicio.ai

import android.content.Context
import android.os.Build
import android.util.AtomicFile
import androidx.annotation.RequiresApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.time.Instant

/** Single-account coordinator. All credential operations must pass through this lock. */
@RequiresApi(Build.VERSION_CODES.M)
internal class ChatGptSessionManager(context: Context) {
    private val store = ChatGptSessionStore(context.applicationContext)
    private val registrationFile = AtomicFile(
        File(context.applicationContext.noBackupFilesDir, "chatgpt-registration-v1.enc")
    )

    // Metadata only; no access, refresh or ID tokens in this record.
    class Registration internal constructor(
        val clientId: String,
        val hostId: String,
        val subject: String?,
        val email: String?,
    )

    enum class Status { SIGNED_OUT, CONNECTED, PERMISSION_REQUIRED, RENEWAL_REQUIRED, RECOVERY_REQUIRED }
    class SessionUnavailable(message: String) : IOException(message)

    suspend fun registration(): Registration? = mutex.withLock {
        withContext(Dispatchers.IO) { readRegistration() }
    }

    suspend fun status(): Status = mutex.withLock {
        withContext(Dispatchers.IO) {
            when (store.refreshStatus()) {
                ChatGptSessionStore.RefreshStatus.NONE -> Status.SIGNED_OUT
                ChatGptSessionStore.RefreshStatus.UNCERTAIN,
                ChatGptSessionStore.RefreshStatus.CHECKPOINT -> Status.RECOVERY_REQUIRED
                ChatGptSessionStore.RefreshStatus.ACTIVE -> {
                    val session = checkNotNull(store.read())
                    when {
                        !session.hasPlanPermission -> Status.PERMISSION_REQUIRED
                        session.needsRenewal -> Status.RENEWAL_REQUIRED
                        else -> Status.CONNECTED
                    }
                }
            }
        }
    }

    /** Call only from an explicit sign-in flow, after state validation by the callback. */
    suspend fun completeSignIn(
        attempt: ChatGptOAuthRequest.Attempt,
        callback: ChatGptOAuthCallback.Result,
    ): Status = mutex.withLock {
        currentCoroutineContext().ensureActive()
        withContext(Dispatchers.IO + NonCancellable) {
            check(store.refreshStatus() == ChatGptSessionStore.RefreshStatus.NONE)
            val previous = readRegistration()
            if (previous != null) {
                require(previous.clientId == callback.clientId && previous.hostId == attempt.hostId)
            } else {
                // Preserve the issued client ID even if the one-time exchange fails.
                writeRegistration(Registration(callback.clientId, attempt.hostId, null, null))
            }
            val tokens = ChatGptTokenExchange.exchange(attempt, callback)
            if (previous?.subject != null) {
                val identity = ChatGptIdentityVerifier.verify(tokens, attempt)
                if (identity.subject != previous.subject) {
                    throw SessionUnavailable("Wybrano inne konto ChatGPT.")
                }
            }
            val session = store.saveInitial(tokens, attempt)
            writeRegistration(Registration(session.clientId, session.hostId,
                session.subject, session.verifiedEmail))
            if (session.hasPlanPermission) Status.CONNECTED else Status.PERMISSION_REQUIRED
        }
    }

    /** Serialize inference with renewal and sign-out. Do not retain or log the supplied session. */
    suspend fun <T> withAuthorizedSession(
        operation: suspend (ChatGptSessionStore.Session) -> T,
    ): T = mutex.withLock {
        currentCoroutineContext().ensureActive()
        val session = withContext(Dispatchers.IO) {
            when (store.refreshStatus()) {
                ChatGptSessionStore.RefreshStatus.NONE ->
                    throw SessionUnavailable("Zaloguj się do ChatGPT.")
                ChatGptSessionStore.RefreshStatus.UNCERTAIN ->
                    throw SessionUnavailable("Sesja wymaga ponownego logowania.")
                ChatGptSessionStore.RefreshStatus.CHECKPOINT ->
                    withContext(NonCancellable) { store.finishRefresh() }
                ChatGptSessionStore.RefreshStatus.ACTIVE -> {
                    val saved = checkNotNull(store.read())
                    if (!saved.hasPlanPermission) {
                        throw SessionUnavailable("Nie przyznano dostępu do planu ChatGPT.")
                    }
                    if (!saved.needsRenewal) saved
                    else renewIfAllowed(saved)
                }
            }
        }
        currentCoroutineContext().ensureActive()
        if (!session.hasPlanPermission) {
            throw SessionUnavailable("Nie przyznano dostępu do planu ChatGPT.")
        }
        if (session.expiresAtMillis <= System.currentTimeMillis()) {
            throw SessionUnavailable("Sesja wygasła. Ponów próbę lub zaloguj się ponownie.")
        }
        operation(session)
    }

    private suspend fun renewIfAllowed(saved: ChatGptSessionStore.Session): ChatGptSessionStore.Session {
        val now = System.currentTimeMillis()
        val earliest = earliestMillis(saved.earliestRefreshAt)
        if (earliest > now) {
            if (saved.expiresAtMillis > now) return saved
            throw SessionUnavailable("Odnowienie sesji nie jest jeszcze dostępne.")
        }
        if (saved.refreshToken.isNullOrBlank()) {
            throw SessionUnavailable("Sesja wymaga ponownego logowania.")
        }
        currentCoroutineContext().ensureActive()
        // Finish the rotating transaction even if its caller cancels an AI request.
        return withContext(NonCancellable) {
            val previous = store.beginRefresh()
            val replacement = ChatGptTokenRefresh.exchange(previous)
            store.saveRotation(previous, replacement)
            store.finishRefresh()
        }
    }

    /** Call only after explicit user confirmation. Preserve the account registration. */
    suspend fun signOut(): ChatGptSessionRevocation.Result = mutex.withLock {
        currentCoroutineContext().ensureActive()
        withContext(Dispatchers.IO + NonCancellable) {
            val session = store.sessionForRevocation()
            if (session == null) return@withContext ChatGptSessionRevocation.Result.UNCONFIRMED
            writeRegistration(Registration(session.clientId, session.hostId,
                session.subject, session.verifiedEmail))
            val result = try {
                ChatGptSessionRevocation.revoke(session)
            } catch (_: Exception) {
                ChatGptSessionRevocation.Result.UNCONFIRMED
            } finally {
                store.clearLocal()
            }
            check(store.refreshStatus() == ChatGptSessionStore.RefreshStatus.NONE)
            result
        }
    }

    private fun readRegistration(): Registration? {
        val encrypted = try {
            registrationFile.openRead().use { input ->
                val buffer = ByteArray(4096)
                val out = java.io.ByteArrayOutputStream()
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    require(out.size() + n <= 65536)
                    out.write(buffer, 0, n)
                }
                out.toByteArray()
            }
        } catch (_: FileNotFoundException) {
            return null
        }
        try {
            val plain = ChatGptCredentialCrypto.decrypt(encrypted)
            try {
                val json = JSONObject(plain.toString(Charsets.UTF_8))
                require(json.getInt("version") == 1)
                val clientId = json.getString("client_id")
                val hostId = json.getString("host_id")
                require(clientId.isNotBlank() && clientId != "dynamic_agent_client")
                require(hostId.isNotBlank())
                return Registration(clientId, hostId,
                    json.opt("subject") as? String, json.opt("email") as? String)
            } finally {
                plain.fill(0)
            }
        } catch (_: Exception) {
            throw IOException("Nie można odczytać rejestracji ChatGPT.")
        } finally {
            encrypted.fill(0)
        }
    }

    private fun writeRegistration(value: Registration) {
        require(value.clientId.isNotBlank() && value.clientId != "dynamic_agent_client")
        require(value.hostId.isNotBlank())
        val plain = JSONObject().apply {
            put("version", 1)
            put("client_id", value.clientId)
            put("host_id", value.hostId)
            put("subject", value.subject ?: JSONObject.NULL)
            put("email", value.email ?: JSONObject.NULL)
        }.toString().toByteArray(Charsets.UTF_8)
        try {
            val encrypted = ChatGptCredentialCrypto.encrypt(plain)
            try {
                require(encrypted.size <= 65536)
                val stream = registrationFile.startWrite()
                try {
                    stream.write(encrypted)
                    registrationFile.finishWrite(stream)
                } catch (_: Exception) {
                    registrationFile.failWrite(stream)
                    throw IOException("Nie można zapisać rejestracji ChatGPT.")
                }
            } finally {
                encrypted.fill(0)
            }
        } finally {
            plain.fill(0)
        }
    }

    companion object {
        private val mutex = Mutex()

        // The SDK treats numeric earliest_refresh_at as Unix seconds and strings as dates.
        // Our transport stores both as strings. Unknown formats fail closed.
        internal fun earliestMillis(value: String?): Long {
            if (value == null) return 0L
            val numeric = value.toDoubleOrNull()
            if (numeric != null && numeric.isFinite() && numeric >= 0.0 && numeric <= 253402300799.0) {
                return (numeric * 1000.0).toLong()
            }
            return try { Instant.parse(value).toEpochMilli() }
            catch (_: Exception) { Long.MAX_VALUE }
        }
    }
}


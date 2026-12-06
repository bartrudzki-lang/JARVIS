package org.stypox.dicio.ai

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import android.util.Base64
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID

/** Prepares a first-time or returning OAuth request. Does not launch a browser or exchange tokens. */
object ChatGptOAuthRequest {
    private const val AUTHORIZE = "https://auth.openai.com/api/accounts/authorize"
    const val RESOURCE = "https://api.openai.com/v1"
    const val CALLBACK_PATH = "/auth/callback"
    private const val SCOPES =
        "openid profile email offline_access resource.invoke chatgpt.tokens.use.direct"

    private val random = SecureRandom()

    // Not a data class: do not expose the verifier, state or nonce through toString().
    class Attempt internal constructor(
        val authorizationUri: Uri,
        val redirectUri: String,
        val state: String,
        val nonce: String,
        val codeVerifier: String,
        val hostId: String,
        val expectedClientId: String? = null,
    )

    private fun encode(bytes: ByteArray): String = Base64.encodeToString(
        bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP
    )

    private fun randomValue(): String = encode(ByteArray(32).also { random.nextBytes(it) })

    @Synchronized
    private fun hostId(context: Context): String {
        val file = AtomicFile(File(context.noBackupFilesDir, "chatgpt-host-id"))
        try {
            val saved = file.readFully().toString(Charsets.UTF_8)
            require(saved.startsWith("urn:uuid:")) { "Invalid local host identifier" }
            UUID.fromString(saved.removePrefix("urn:uuid:"))
            return saved
        } catch (_: FileNotFoundException) {
            // First installation: create a stable identifier before authorization.
        }
        val created = "urn:uuid:${UUID.randomUUID()}"
        val stream = file.startWrite()
        try {
            stream.write(created.toByteArray(Charsets.UTF_8))
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
        return created
    }

    /** Call only after a listener has bound to the selected IPv4 loopback port. */
    fun prepare(
        context: Context,
        callbackPort: Int,
        registeredClientId: String? = null,
        registeredHostId: String? = null,
    ): Attempt {
        require(callbackPort in 1..65535)
        require((registeredClientId == null) == (registeredHostId == null))
        val host = hostId(context)
        if (registeredClientId != null) {
            require(registeredClientId.isNotBlank() && registeredClientId != "dynamic_agent_client")
            require(registeredHostId == host) { "Registration belongs to a different host" }
        }
        val state = randomValue()
        val nonce = randomValue()
        val verifier = randomValue()
        val challenge = encode(MessageDigest.getInstance("SHA-256")
            .digest(verifier.toByteArray(Charsets.US_ASCII)))
        val redirect = "http://127.0.0.1:$callbackPort$CALLBACK_PATH"
        val uri = Uri.parse(AUTHORIZE).buildUpon()
            .appendQueryParameter("client_id", registeredClientId ?: "dynamic_agent_client")
            .apply {
                if (registeredClientId == null) appendQueryParameter("agent_name_hint", "JARVIS")
            }
            .appendQueryParameter("ext_agent_host_id", host)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("redirect_uri", redirect)
            .appendQueryParameter("scope", SCOPES)
            .appendQueryParameter("resource", RESOURCE)
            .appendQueryParameter("state", state)
            .appendQueryParameter("nonce", nonce)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("code_challenge", challenge)
            .build()
        return Attempt(uri, redirect, state, nonce, verifier, host, registeredClientId)
    }
}


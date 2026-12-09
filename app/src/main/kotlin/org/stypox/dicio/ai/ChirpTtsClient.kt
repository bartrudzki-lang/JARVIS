package org.stypox.dicio.ai

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import androidx.annotation.RequiresApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.net.URL
import java.security.KeyStore
import java.text.BreakIterator
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.HttpsURLConnection

@RequiresApi(Build.VERSION_CODES.M)
internal object ChirpTtsClient {

    private const val ENDPOINT =
        "https://texttospeech.googleapis.com/v1/text:synthesize"

    const val MODEL = "Chirp 3 HD"

    const val LANGUAGE = "pl-PL"

    const val DEFAULT_VOICE = "Charon"

    val VOICES = listOf(
        "Charon",
        "Iapetus",
        "Sadaltager"
    )

    const val DEFAULT_MONTHLY_LIMIT =
        1000000L

    const val SAFETY_PERCENT = 99L

    private const val KEY_ALIAS =
        "jarvis.chirp.credentials.v1"

    private const val FILE_NAME =
        "chirp-credentials-v1.enc"

    private const val PREFS_NAME =
        "jarvis_chirp_settings"

    private const val MAX_INPUT_BYTES = 4500

    private const val MAX_RESPONSE_BYTES =
        32 * 1024 * 1024

    private const val IV_BYTES = 12

    private const val VERSION: Byte = 1

    private val aad =
        KEY_ALIAS.toByteArray(Charsets.UTF_8)

    private fun prefs(context: Context) =
        context.applicationContext
            .getSharedPreferences(
                PREFS_NAME,
                Context.MODE_PRIVATE
            )

    private fun storage(context: Context) =
        AtomicFile(
            File(
                context.applicationContext
                    .noBackupFilesDir,
                FILE_NAME
            )
        )

    private fun encryptionKey(
        create: Boolean
    ): SecretKey {

        val store = KeyStore.getInstance(
            "AndroidKeyStore"
        ).apply {
            load(null)
        }

        val existing =
            store.getKey(KEY_ALIAS, null)

        if (existing != null) {
            return existing as SecretKey
        }

        check(create) {
            "Brak klucza szyfrowania Chirp."
        }

        return KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            "AndroidKeyStore"
        ).apply {

            init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or
                        KeyProperties.PURPOSE_DECRYPT
                )
                    .setKeySize(256)
                    .setBlockModes(
                        KeyProperties.BLOCK_MODE_GCM
                    )
                    .setEncryptionPaddings(
                        KeyProperties.ENCRYPTION_PADDING_NONE
                    )
                    .setRandomizedEncryptionRequired(true)
                    .build()
            )

        }.generateKey()
    }

    private data class Credentials(
        val key: String,
        val project: String,
        val bearer: Boolean
    )

    @Synchronized
    fun saveKey(
        context: Context,
        apiKey: String
    ) {

        saveCredentials(
            context,
            apiKey,
            "",
            false
        )
    }

    @Synchronized
    fun saveAccessToken(
        context: Context,
        accessToken: String,
        projectId: String
    ) {

        require(projectId.isNotBlank())

        saveCredentials(
            context,
            accessToken,
            projectId.trim(),
            true
        )
    }

    private fun saveCredentials(
        context: Context,
        key: String,
        project: String,
        bearer: Boolean
    ) {

        val normalized = key.trim()

        require(
            normalized.length in 16..8192
        )

        require(
            normalized.none {
                it.isWhitespace() ||
                    it.isISOControl()
            }
        )

        val plaintext = JSONObject()
            .put("key", normalized)
            .put("project", project)
            .put("bearer", bearer)
            .toString()
            .toByteArray(Charsets.UTF_8)

        try {

            val cipher = Cipher.getInstance(
                "AES/GCM/NoPadding"
            )

            cipher.init(
                Cipher.ENCRYPT_MODE,
                encryptionKey(true)
            )

            cipher.updateAAD(aad)

            val iv = cipher.iv

            check(iv.size == IV_BYTES)

            val encrypted =
                byteArrayOf(VERSION) +
                    iv +
                    cipher.doFinal(plaintext)

            try {

                val file = storage(context)

                val stream = file.startWrite()

                try {

                    stream.write(encrypted)

                    file.finishWrite(stream)

                } catch (e: Exception) {

                    file.failWrite(stream)

                    throw e
                }

            } finally {

                encrypted.fill(0)
            }

        } finally {

            plaintext.fill(0)
        }
    }

    @Synchronized
    private fun readCredentials(
        context: Context
    ): Credentials? {

        val encrypted = try {

            storage(context)
                .openRead()
                .use { it.readBytes() }

        } catch (_: FileNotFoundException) {

            return null
        }

        try {

            require(
                encrypted.size in 30..32768
            )

            require(
                encrypted[0] == VERSION
            )

            val cipher = Cipher.getInstance(
                "AES/GCM/NoPadding"
            )

            cipher.init(
                Cipher.DECRYPT_MODE,
                encryptionKey(false),
                GCMParameterSpec(
                    128,
                    encrypted.copyOfRange(
                        1,
                        1 + IV_BYTES
                    )
                )
            )

            cipher.updateAAD(aad)

            val plaintext = cipher.doFinal(
                encrypted,
                1 + IV_BYTES,
                encrypted.size - 1 - IV_BYTES
            )

            try {

                val json = JSONObject(
                    plaintext.toString(
                        Charsets.UTF_8
                    )
                )

                return Credentials(
                    key = json.getString("key"),
                    project = json.optString("project"),
                    bearer = json.optBoolean("bearer")
                )

            } finally {

                plaintext.fill(0)
            }

        } finally {

            encrypted.fill(0)
        }
    }

    @Synchronized
    fun clearKey(context: Context) {

        storage(context).delete()
    }

    @Synchronized
    fun isConfigured(
        context: Context
    ): Boolean {

        return storage(context)
            .baseFile.exists()
    }

    fun getVoice(context: Context): String {

        return prefs(context)
            .getString(
                "selected_voice",
                DEFAULT_VOICE
            )
            ?.takeIf { it in VOICES }
            ?: DEFAULT_VOICE
    }

    fun setVoice(
        context: Context,
        voice: String
    ) {

        require(voice in VOICES)

        check(
            prefs(context).edit()
                .putString(
                    "selected_voice",
                    voice
                )
                .commit()
        )
    }

    data class Usage(
        val month: String,
        val characters: Long,
        val limit: Long
    ) {

        val percent: Double
            get() = characters.toDouble() /
                limit.toDouble() * 100.0

        val safetyLimit: Long
            get() = limit * SAFETY_PERCENT / 100L

        val remainingCharacters: Long
            get() = (
                safetyLimit - characters
            ).coerceAtLeast(0L)

        val safetyReserve: Long
            get() = limit - safetyLimit

        val isBlocked: Boolean
            get() = remainingCharacters == 0L

        val warningLevel: Int
            get() = when {

                isBlocked -> 99

                percent >= 95.0 -> 95

                percent >= 80.0 -> 80

                else -> 0
            }
    }

    private fun currentMonth(): String {

        val formatter = SimpleDateFormat(
            "yyyy-MM",
            Locale.ROOT
        )

        formatter.timeZone =
            TimeZone.getTimeZone(
                "America/Los_Angeles"
            )

        return formatter.format(Date())
    }

    @Synchronized
    fun getUsage(context: Context): Usage {

        val preferences = prefs(context)

        val month = currentMonth()

        val savedMonth =
            preferences.getString(
                "usage_month",
                ""
            )

        val count =
            if (savedMonth == month) {

                preferences.getLong(
                    "used_characters",
                    0L
                )

            } else {

                0L
            }

        val configuredLimit =
            preferences.getLong(
                "monthly_limit",
                DEFAULT_MONTHLY_LIMIT
            ).coerceIn(
                1L,
                DEFAULT_MONTHLY_LIMIT
            )

        return Usage(
            month,
            count.coerceAtLeast(0L),
            configuredLimit
        )
    }

    @Synchronized
    fun setMonthlyLimit(
        context: Context,
        limit: Long
    ) {

        require(
            limit in 1L..DEFAULT_MONTHLY_LIMIT
        ) {
            "Limit nie może przekraczać " +
                "1 000 000 znaków."
        }

        check(
            prefs(context).edit()
                .putLong(
                    "monthly_limit",
                    limit
                )
                .commit()
        )
    }

    @Synchronized
    fun isBlocked(context: Context): Boolean {

        return getUsage(context).isBlocked
    }

    @Synchronized
    fun canSynthesize(
        context: Context,
        text: String
    ): Boolean {

        val transcript = prepareText(text)

        if (transcript.isBlank()) {

            return false
        }

        val characters =
            transcript.codePointCount(
                0,
                transcript.length
            ).toLong()

        val usage = getUsage(context)

        return !usage.isBlocked &&
            characters <=
                usage.remainingCharacters
    }

    @Synchronized
    private fun reserveUsage(
        context: Context,
        characters: Long
    ) {

        require(characters > 0L)

        val usage = getUsage(context)

        if (
            usage.isBlocked ||
            characters >
                usage.remainingCharacters
        ) {

            throw IOException(
                "Chirp 3 HD: blokada bezpieczeństwa 99%. " +
                    "Wykorzystano ${usage.characters} " +
                    "z ${usage.limit} znaków. " +
                    "Pozostało ${usage.remainingCharacters} " +
                    "znaków do blokady. " +
                    "Synteza nie została uruchomiona."
            )
        }

        val nextCount =
            usage.characters + characters

        val saved = prefs(context)
            .edit()
            .putString(
                "usage_month",
                usage.month
            )
            .putLong(
                "used_characters",
                nextCount
            )
            .commit()

        if (!saved) {

            throw IOException(
                "Nie można zapisać licznika TTS."
            )
        }
    }

    fun prepareText(input: String): String {

        return input

            .replace(
                Regex(
                    "\\bjarvis(a|owi|em|ie)?\\b",
                    RegexOption.IGNORE_CASE
                )
            ) { match ->

                "Dżarwis" +
                    match.groupValues[1]
                        .lowercase(Locale.ROOT)
            }

            .replace("\r\n", "\n")

            .replace('\u00A0', ' ')

            .replace(
                Regex(
                    "(?m)^\\s{0,3}#{1,6}\\s+"
                ),
                ""
            )

            .replace("**", "")

            .replace("__", "")

            .replace("`", "")

            .replace(
                Regex(
                    "(?m)^\\s*[-*•]\\s+"
                ),
                ""
            )

            .replace(
                Regex(
                    "\\[([^\\]]+)]\\(https?://[^)]+\\)"
                ),
                "$1"
            )

            .replace(
                Regex("[ \\t]+"),
                " "
            )

            .trim()
    }

    private fun byteCount(
        text: String
    ): Int {

        return text.toByteArray(
            Charsets.UTF_8
        ).size
    }

    fun splitText(
        input: String
    ): List<String> {

        val text = prepareText(input)

        if (text.isBlank()) {

            return emptyList()
        }

        val iterator =
            BreakIterator.getSentenceInstance(
                Locale.forLanguageTag(LANGUAGE)
            )

        iterator.setText(text)

        val result =
            mutableListOf<String>()

        var group = ""

        fun flush() {

            if (group.isNotBlank()) {

                result.add(group.trim())

                group = ""
            }
        }

        var start = iterator.first()

        var end = iterator.next()

        while (end != BreakIterator.DONE) {

            val sentence =
                text.substring(start, end)
                    .trim()

            if (
                byteCount(sentence) >
                    MAX_INPUT_BYTES
            ) {

                flush()

                val words =
                    sentence.split(
                        Regex("\\s+")
                    )

                for (word in words) {

                    if (
                        byteCount(word) >
                            MAX_INPUT_BYTES
                    ) {

                        throw IOException(
                            "Fragment tekstu jest zbyt długi."
                        )
                    }

                    val candidate =
                        if (group.isBlank()) {
                            word
                        } else {
                            "$group $word"
                        }

                    if (
                        byteCount(candidate) >
                            MAX_INPUT_BYTES
                    ) {

                        flush()

                        group = word

                    } else {

                        group = candidate
                    }
                }

            } else {

                val candidate =
                    if (group.isBlank()) {

                        sentence

                    } else {

                        "$group $sentence"
                    }

                if (
                    byteCount(candidate) >
                        MAX_INPUT_BYTES
                ) {

                    flush()

                    group = sentence

                } else {

                    group = candidate
                }
            }

            start = end

            end = iterator.next()
        }

        flush()

        return result
    }

    suspend fun synthesize(
        context: Context,
        text: String,
        voice: String = getVoice(context)
    ): ByteArray = withContext(
        Dispatchers.IO
    ) {

        require(voice in VOICES)

        val transcript = prepareText(text)

        require(transcript.isNotBlank())

        require(
            byteCount(transcript) <=
                MAX_INPUT_BYTES
        ) {
            "Tekst przekracza limit zapytania."
        }

        val credentials =
            readCredentials(context)
                ?: throw IOException(
                    "Brak danych dostępowych Chirp."
                )

        currentCoroutineContext()
            .ensureActive()

        val request = JSONObject()

            .put(
                "input",
                JSONObject().put(
                    "text",
                    transcript
                )
            )

            .put(
                "voice",
                JSONObject()
                    .put(
                        "languageCode",
                        LANGUAGE
                    )
                    .put(
                        "name",
                        "$LANGUAGE-Chirp3-HD-$voice"
                    )
            )

            .put(
                "audioConfig",
                JSONObject().put(
                    "audioEncoding",
                    "LINEAR16"
                )
            )

            .toString()
            .toByteArray(Charsets.UTF_8)

        val connection =
            URL(ENDPOINT)
                .openConnection()
                as HttpsURLConnection

        try {

            connection.requestMethod = "POST"

            connection.instanceFollowRedirects =
                false

            connection.connectTimeout = 15000

            connection.readTimeout = 60000

            connection.useCaches = false

            connection.doOutput = true

            if (credentials.bearer) {

                connection.setRequestProperty(
                    "Authorization",
                    "Bearer ${credentials.key}"
                )

                connection.setRequestProperty(
                    "x-goog-user-project",
                    credentials.project
                )

            } else {

                connection.setRequestProperty(
                    "x-goog-api-key",
                    credentials.key
                )
            }

            connection.setRequestProperty(
                "Content-Type",
                "application/json; charset=utf-8"
            )

            connection.setRequestProperty(
                "Accept",
                "application/json"
            )

            connection.setFixedLengthStreamingMode(
                request.size
            )

            currentCoroutineContext()
                .ensureActive()

            reserveUsage(
                context,
                transcript.codePointCount(
                    0,
                    transcript.length
                ).toLong()
            )

            connection.outputStream.use {

                it.write(request)
            }

            val status =
                connection.responseCode

            if (status !in 200..299) {

                connection.errorStream?.close()

                throw IOException(

                    when (status) {

                        400 ->
                            "Nieprawidłowe zapytanie Chirp. HTTP 400"

                        401 ->
                            "Nieprawidłowe lub wygasłe dane dostępowe. HTTP 401"

                        403 ->
                            "Brak dostępu do Cloud TTS. Sprawdź API, uwierzytelnienie i rozliczenia. HTTP 403"

                        404 ->
                            "Głos Chirp jest niedostępny. HTTP 404"

                        429 ->
                            "Osiągnięto limit zapytań Google Cloud. HTTP 429"

                        in 500..599 ->
                            "Usługa Google Cloud jest chwilowo niedostępna. HTTP $status"

                        else ->
                            "Błąd Chirp 3 HD. HTTP $status"
                    }
                )
            }

            val output =
                ByteArrayOutputStream()

            connection.inputStream.use {
                input ->

                val buffer =
                    ByteArray(8192)

                while (true) {

                    currentCoroutineContext()
                        .ensureActive()

                    val count =
                        input.read(buffer)

                    if (count < 0) break

                    if (
                        output.size() + count >
                            MAX_RESPONSE_BYTES
                    ) {

                        throw IOException(
                            "Odpowiedź audio jest zbyt duża."
                        )
                    }

                    output.write(
                        buffer,
                        0,
                        count
                    )
                }
            }

            val json = JSONObject(
                output.toString("UTF-8")
            )

            val encoded =
                json.optString("audioContent")

            if (encoded.isBlank()) {

                throw IOException(
                    "Google nie zwróciło dźwięku."
                )
            }

            val audio = Base64.decode(
                encoded,
                Base64.DEFAULT
            )

            validateWav(audio)

            currentCoroutineContext()
                .ensureActive()

            audio

        } finally {

            request.fill(0)

            connection.disconnect()
        }
    }

    private fun validateWav(
        audio: ByteArray
    ) {

        if (audio.size <= 44) {

            throw IOException(
                "Nieprawidłowy plik audio."
            )
        }

        val riff = String(
            audio,
            0,
            4,
            Charsets.US_ASCII
        )

        val wave = String(
            audio,
            8,
            4,
            Charsets.US_ASCII
        )

        if (riff != "RIFF" || wave != "WAVE") {

            throw IOException(
                "Oczekiwano dźwięku WAV."
            )
        }
    }
}

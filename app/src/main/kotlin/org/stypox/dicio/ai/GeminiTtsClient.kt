package org.stypox.dicio.ai

import android.content.Context
import android.os.Build
import android.util.Base64
import androidx.annotation.RequiresApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection

@RequiresApi(Build.VERSION_CODES.M)
internal object GeminiTtsClient {

    private const val ENDPOINT =
        "https://generativelanguage.googleapis.com/v1beta/interactions"

    const val MODEL =
        "gemini-3.8-flash-lite-tts"

    const val VOICE = "Charon"

    private const val MAX_TEXT_LENGTH = 4000

    private const val MAX_RESPONSE_SIZE =
        32 * 1024 * 1024

    private const val STYLE =
        "Speak in natural native Polish. " +
        "Use a calm, confident and professional tone. " +
        "Sound like an intelligent personal assistant. " +
        "Use natural conversational pacing, " +
        "clear articulation and accurate Polish pronunciation. " +
        "Respect sentence punctuation and natural pauses. " +
        "Avoid robotic, mechanical or exaggerated delivery."

    private val pronunciationDictionary = linkedMapOf(
        "JARVIS" to "Dżarwis",
        "JARVISa" to "Dżarwisa",
        "JARVISowi" to "Dżarwisowi",
        "JARVISem" to "Dżarwisem",
        "JARVISie" to "Dżarwisie"
    )

    private fun prepareTranscript(
        text: String
    ): String {

        var result = text.trim()

        pronunciationDictionary.forEach {
            (original, pronunciation) ->

            result = result.replace(
                Regex(
                    "\\b${Regex.escape(original)}\\b",
                    RegexOption.IGNORE_CASE
                ),
                pronunciation
            )
        }

        return result
    }

    suspend fun synthesize(
        context: Context,
        text: String
    ): ByteArray = withContext(Dispatchers.IO) {

        val transcript = prepareTranscript(text)

        require(transcript.isNotBlank())

        require(transcript.length <= MAX_TEXT_LENGTH)

        val apiKey =
            GeminiCredentialStore.read(
                context.applicationContext
            ) ?: throw IOException(
                "Brak klucza Gemini API."
            )

        currentCoroutineContext().ensureActive()

        val annotation = JSONObject().apply {

            put("type", "speech_metadata")
            put("style", STYLE)
        }

        val textContent = JSONObject().apply {

            put("type", "text")
            put("text", transcript)

            put(
                "annotations",
                JSONArray().put(annotation)
            )
        }

        val userInput = JSONObject().apply {

            put("type", "user_input")

            put(
                "content",
                JSONArray().put(textContent)
            )
        }

        val voiceConfig = JSONObject().apply {

            put("voice", VOICE)
        }

        val generationConfig = JSONObject().apply {

            put(
                "speech_config",
                JSONArray().put(voiceConfig)
            )
        }

        val responseFormat = JSONObject().apply {

            put("type", "audio")
        }

        val body = JSONObject().apply {

            put("model", MODEL)

            put(
                "input",
                JSONArray().put(userInput)
            )

            put(
                "response_format",
                responseFormat
            )

            put(
                "generation_config",
                generationConfig
            )

            put("store", false)
            put("stream", false)

        }.toString().toByteArray(Charsets.UTF_8)

        val connection =
            URL(ENDPOINT).openConnection()
                as HttpsURLConnection

        try {

            connection.requestMethod = "POST"

            connection.instanceFollowRedirects =
                false

            connection.connectTimeout = 15000

            connection.readTimeout = 90000

            connection.useCaches = false

            connection.doOutput = true

            connection.setRequestProperty(
                "x-goog-api-key",
                apiKey
            )

            connection.setRequestProperty(
                "Content-Type",
                "application/json"
            )

            connection.setRequestProperty(
                "Accept",
                "application/json"
            )

            connection.setFixedLengthStreamingMode(
                body.size
            )

            connection.outputStream.use {

                it.write(body)
            }

            val status =
                connection.responseCode

            if (status !in 200..299) {

                connection.errorStream?.close()

                throw IOException(

                    when (status) {

                        400 ->
                            "Nieprawidłowe zapytanie Gemini. HTTP 400"

                        401, 403 ->
                            "Brak dostępu do Gemini API. HTTP $status"

                        404 ->
                            "Model głosowy jest niedostępny. HTTP 404"

                        429 ->
                            "Osiągnięto limit Gemini API. HTTP 429"

                        else ->
                            "Błąd syntezy Gemini. HTTP $status"
                    }
                )
            }

            val output =
                ByteArrayOutputStream()

            connection.inputStream.use { input ->

                val buffer =
                    ByteArray(8192)

                while (true) {

                    currentCoroutineContext()
                        .ensureActive()

                    val count = input.read(buffer)

                    if (count < 0) {
                        break
                    }

                    if (
                        output.size() + count >
                        MAX_RESPONSE_SIZE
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

            val audio =
                extractAudio(json)

            currentCoroutineContext().ensureActive()

            audio

        } finally {

            body.fill(0)

            connection.disconnect()
        }
    }

    private fun extractAudio(
        response: JSONObject
    ): ByteArray {

        val steps =
            response.optJSONArray("steps")
                ?: throw IOException(
                    "Brak odpowiedzi modelu głosowego."
                )

        for (i in steps.length() - 1 downTo 0) {

            val step =
                steps.optJSONObject(i)
                    ?: continue

            if (
                step.optString("type") !=
                "model_output"
            ) {

                continue
            }

            val content =
                step.optJSONArray("content")
                    ?: continue

            for (j in content.length() - 1 downTo 0) {

                val part =
                    content.optJSONObject(j)
                        ?: continue

                if (
                    part.optString("type") !=
                    "audio"
                ) {

                    continue
                }

                val encoded =
                    part.optString("data")

                if (encoded.isBlank()) {

                    continue
                }

                val audio = Base64.decode(
                    encoded,
                    Base64.DEFAULT
                )

                validateWav(audio)

                return audio
            }
        }

        throw IOException(
            "Gemini nie wygenerowało dźwięku."
        )
    }

    private fun validateWav(
        audio: ByteArray
    ) {

        if (audio.size <= 44) {

            throw IOException(
                "Nieprawidłowe dane audio."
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
                "Nieobsługiwany format dźwięku Gemini."
            )
        }
    }
}

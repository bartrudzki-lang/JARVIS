package org.stypox.dicio.io.speech

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import android.widget.Toast
import kotlinx.coroutines.CompletableDeferred
import org.dicio.skill.context.SpeechOutputDevice
import java.text.BreakIterator
import java.util.Locale

class AndroidTtsSpeechDevice(
    private var context: Context,
    private val locale: Locale
) : SpeechOutputDevice {

    private var textToSpeech: TextToSpeech? = null

    @Volatile
    private var initializedCorrectly = false

    @Volatile
    private var speaking = false

    private var disposed = false

    private val initialization =
        CompletableDeferred<Boolean>()

    private val mainHandler =
        Handler(Looper.getMainLooper())

    private val runnablesWhenFinished =
        mutableListOf<Runnable>()

    private var lastUtteranceId = 0

    private var finalUtteranceId: String? = null

    private val pendingUtterances =
        mutableSetOf<String>()

    private val speechLocale =
        Locale.forLanguageTag("pl-PL")

    suspend fun awaitInitialization(): Boolean {

        return initialization.await() &&
            initializedCorrectly
    }

    init {

        initializeGoogleSpeech()
    }

    private fun initializeGoogleSpeech() {

        try {

            textToSpeech = TextToSpeech(

                context,

                { status ->

                    mainHandler.post {

                        finishInitialization(status)
                    }
                },

                GOOGLE_ENGINE
            )

        } catch (e: Exception) {

            Log.e(
                TAG,
                "Google speech initialization failed",
                e
            )

            reportError(
                "Nie można uruchomić syntezatora Google."
            )
        }
    }

    private fun choosePolishVoice(
        tts: TextToSpeech
    ): Voice? {

        val voices = try {

            tts.voices.orEmpty()

        } catch (_: Exception) {

            emptySet()
        }

        val polishVoices = voices.filter {

            it.locale.language == "pl" &&
                it.isNetworkConnectionRequired &&
                !it.features.orEmpty().contains(
                    "notInstalled"
                )
        }

        if (polishVoices.isEmpty()) {

            return null
        }

        val currentVoice = tts.voice

        if (
            currentVoice != null &&
            polishVoices.any {
                it.name == currentVoice.name
            }
        ) {

            return currentVoice
        }

        return polishVoices.sortedWith(

            compareByDescending<Voice> {

                it.locale.country == "PL"

            }.thenByDescending {

                it.quality

            }.thenBy {

                it.latency

            }.thenBy {

                it.name
            }

        ).firstOrNull()
    }

    private fun finishInitialization(
        status: Int
    ) {

        if (disposed) return

        if (status != TextToSpeech.SUCCESS) {

            reportError(
                "Błąd inicjalizacji Google TTS: $status"
            )

            return
        }

        val tts = textToSpeech

        if (tts == null) {

            reportError(
                "Syntezator mowy jest niedostępny."
            )

            return
        }

        val languageStatus =
            tts.setLanguage(speechLocale)

        if (languageStatus < 0) {

            reportError(
                "Brak obsługi języka polskiego."
            )

            return
        }

        val selectedVoice =
            choosePolishVoice(tts)

        if (selectedVoice == null) {

            reportError(
                "Nie znaleziono polskiego głosu online. " +
                    "Sprawdź ustawienia syntezy mowy Google."
            )

            return
        }

        val voiceStatus =
            tts.setVoice(selectedVoice)

        if (
            voiceStatus != TextToSpeech.SUCCESS
        ) {

            reportError(
                "Nie można aktywować polskiego głosu."
            )

            return
        }

        tts.setSpeechRate(SPEECH_RATE)

        tts.setPitch(SPEECH_PITCH)

        tts.setOnUtteranceProgressListener(

            object : UtteranceProgressListener() {

                override fun onStart(
                    utteranceId: String
                ) {

                    Log.d(
                        TAG,
                        "Speech started: $utteranceId"
                    )
                }

                override fun onDone(
                    utteranceId: String
                ) {

                    mainHandler.post {

                        if (
                            pendingUtterances.remove(
                                utteranceId
                            )
                        ) {

                            if (
                                utteranceId ==
                                    finalUtteranceId ||
                                pendingUtterances.isEmpty()
                            ) {

                                finishSpeaking()
                            }
                        }
                    }
                }

                @Suppress("OVERRIDE_DEPRECATION")
                @Deprecated("")
                override fun onError(
                    utteranceId: String
                ) {

                    mainHandler.post {

                        handleSpeechError(
                            utteranceId,
                            TextToSpeech.ERROR
                        )
                    }
                }

                override fun onError(
                    utteranceId: String,
                    errorCode: Int
                ) {

                    mainHandler.post {

                        handleSpeechError(
                            utteranceId,
                            errorCode
                        )
                    }
                }
            }
        )

        initializedCorrectly = true

        initialization.complete(true)

        Log.i(

            TAG,

            "JARVIS Polish Natural Speech 2.0; " +
                "engine=$GOOGLE_ENGINE; " +
                "voice=${selectedVoice.name}; " +
                "locale=${selectedVoice.locale}; " +
                "quality=${selectedVoice.quality}; " +
                "network=${selectedVoice.isNetworkConnectionRequired}"
        )

        Toast.makeText(

            context,

            "JARVIS Natural Speech 2.0\n" +
                "Głos: ${selectedVoice.name}\n" +
                "Język: polski\n" +
                "Tryb: online",

            Toast.LENGTH_LONG

        ).show()
    }

    private fun reportError(
        message: String
    ) {

        initializedCorrectly = false

        initialization.complete(false)

        Log.e(TAG, message)

        Toast.makeText(

            context,

            message,

            Toast.LENGTH_LONG

        ).show()

        textToSpeech?.shutdown()

        textToSpeech = null
    }

    private fun correctPronunciation(
        input: String
    ): String {

        return input.replace(

            Regex(
                "\\bjarvis(a|owi|em|ie)?\\b",
                RegexOption.IGNORE_CASE
            )

        ) { match ->

            "Dżarwis" +
                match.groupValues[1]
                    .lowercase(Locale.ROOT)
        }
    }

    private fun normalizeSpeech(
        input: String
    ): String {

        return correctPronunciation(input)

            .replace("\r\n", "\n")

            .replace('\r', '\n')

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

            .replace(
                Regex("[ \\t]+([,.!?;:])"),
                "$1"
            )

            .replace(
                Regex("\\n[ \\t]*\\n+"),
                "\n\n"
            )

            .trim()
    }

    private fun splitLongText(
        input: String,
        limit: Int
    ): List<String> {

        val result =
            mutableListOf<String>()

        var remaining = input.trim()

        while (remaining.length > limit) {

            val space =
                remaining.lastIndexOf(
                    ' ',
                    limit
                )

            val cut =
                if (space > 0) {

                    space

                } else {

                    limit
                }

            result.add(
                remaining.substring(0, cut)
                    .trim()
            )

            remaining =
                remaining.substring(cut)
                    .trim()
        }

        if (remaining.isNotBlank()) {

            result.add(remaining)
        }

        return result
    }

    private fun splitSpeech(
        input: String
    ): List<String> {

        val normalized =
            normalizeSpeech(input)

        if (normalized.isBlank()) {

            return emptyList()
        }

        val limit = minOf(

            TextToSpeech.getMaxSpeechInputLength(),

            MAX_GROUP_LENGTH
        )

        val paragraphs = normalized

            .split(Regex("\\n{2,}"))

            .map {

                it.replace(
                    Regex("\\s+"),
                    " "
                ).trim()
            }

            .filter {
                it.isNotBlank()
            }

        val result =
            mutableListOf<String>()

        for (paragraph in paragraphs) {

            val iterator =
                BreakIterator.getSentenceInstance(
                    speechLocale
                )

            iterator.setText(paragraph)

            var group = ""

            var start =
                iterator.first()

            var end =
                iterator.next()

            while (
                end != BreakIterator.DONE
            ) {

                val sentence =
                    paragraph.substring(
                        start,
                        end
                    ).trim()

                val chunks =
                    splitLongText(
                        sentence,
                        limit
                    )

                for (chunk in chunks) {

                    val candidate =
                        if (group.isBlank()) {

                            chunk

                        } else {

                            "$group $chunk"
                        }

                    if (
                        group.isNotBlank() &&
                        candidate.length > limit
                    ) {

                        result.add(group)

                        group = chunk

                    } else {

                        group = candidate
                    }
                }

                start = end

                end = iterator.next()
            }

            if (group.isNotBlank()) {

                result.add(group)
            }
        }

        return result
    }

    override fun speak(
        speechOutput: String
    ) {

        if (
            Looper.myLooper() !=
                Looper.getMainLooper()
        ) {

            mainHandler.post {

                speak(speechOutput)
            }

            return
        }

        if (
            disposed ||
            speechOutput.isBlank()
        ) {

            return
        }

        val tts = textToSpeech

        if (
            !initializedCorrectly ||
            tts == null
        ) {

            Toast.makeText(

                context,

                speechOutput,

                Toast.LENGTH_LONG

            ).show()

            return
        }

        val parts =
            splitSpeech(speechOutput)

        if (parts.isEmpty()) return

        lastUtteranceId++

        val batchId =
            "jarvis_$lastUtteranceId"

        finalUtteranceId =
            "${batchId}_${parts.lastIndex}"

        speaking = true

        parts.forEachIndexed {
            index, part ->

            val utteranceId =
                "${batchId}_$index"

            pendingUtterances.add(
                utteranceId
            )

            val status = tts.speak(

                part,

                TextToSpeech.QUEUE_ADD,

                null,

                utteranceId
            )

            if (
                status == TextToSpeech.ERROR
            ) {

                handleSpeechError(
                    utteranceId,
                    status
                )

                return
            }
        }
    }

    private fun handleSpeechError(
        utteranceId: String,
        errorCode: Int
    ) {

        if (
            utteranceId !in pendingUtterances
        ) {

            return
        }

        Log.e(

            TAG,

            "Online speech error: $errorCode"
        )

        textToSpeech?.stop()

        finishSpeaking()

        Toast.makeText(

            context,

            "Błąd syntezy online. " +
                "Sprawdź połączenie z internetem.",

            Toast.LENGTH_SHORT

        ).show()
    }

    private fun finishSpeaking() {

        speaking = false

        finalUtteranceId = null

        pendingUtterances.clear()

        val callbacks =
            runnablesWhenFinished.toList()

        runnablesWhenFinished.clear()

        callbacks.forEach {

            it.run()
        }
    }

    override fun stopSpeaking() {

        if (
            Looper.myLooper() !=
                Looper.getMainLooper()
        ) {

            mainHandler.post {

                stopSpeaking()
            }

            return
        }

        speaking = false

        finalUtteranceId = null

        pendingUtterances.clear()

        runnablesWhenFinished.clear()

        textToSpeech?.stop()
    }

    override val isSpeaking: Boolean
        get() = speaking ||
            textToSpeech?.isSpeaking == true

    override fun runWhenFinishedSpeaking(
        runnable: Runnable
    ) {

        if (
            Looper.myLooper() !=
                Looper.getMainLooper()
        ) {

            mainHandler.post {

                runWhenFinishedSpeaking(
                    runnable
                )
            }

            return
        }

        if (isSpeaking) {

            runnablesWhenFinished.add(
                runnable
            )

        } else {

            runnable.run()
        }
    }

    override fun cleanup() {

        if (
            Looper.myLooper() !=
                Looper.getMainLooper()
        ) {

            mainHandler.post {

                cleanup()
            }

            return
        }

        disposed = true

        initializedCorrectly = false

        stopSpeaking()

        initialization.complete(false)

        textToSpeech?.shutdown()

        textToSpeech = null
    }

    companion object {

        val TAG: String =
            AndroidTtsSpeechDevice::class.simpleName!!

        private const val GOOGLE_ENGINE =
            "com.google.android.tts"

        private const val SPEECH_RATE =
            1.0f

        private const val SPEECH_PITCH =
            1.0f

        private const val MAX_GROUP_LENGTH =
            1800
    }
}


package org.stypox.dicio.io.speech

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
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

    private val speechLocale =
        Locale.forLanguageTag("pl-PL")

    suspend fun awaitInitialization(): Boolean {

        return initialization.await() &&
            initializedCorrectly
    }

    init {

        initializePiper()
    }

    private fun initializePiper() {

        val engineIntent = Intent(
            TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE
        ).setPackage(PIPER_ENGINE)

        val installed = try {

            context.packageManager
                .queryIntentServices(
                    engineIntent,
                    0
                )
                .isNotEmpty()

        } catch (_: Exception) {

            false
        }

        if (!installed) {

            reportError(
                "Nie znaleziono silnika Next Gen Kaldi."
            )

            return
        }

        try {

            textToSpeech = TextToSpeech(

                context,

                { status ->

                    mainHandler.post {
                        finishInitialization(status)
                    }
                },

                PIPER_ENGINE
            )

        } catch (e: Exception) {

            Log.e(
                TAG,
                "Piper initialization failed",
                e
            )

            reportError(
                "Nie można uruchomić silnika Piper."
            )
        }
    }

    private fun finishInitialization(
        status: Int
    ) {

        if (disposed) return

        if (status != TextToSpeech.SUCCESS) {

            reportError(
                "Błąd inicjalizacji Next Gen Kaldi: $status"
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
                "Silnik nie obsługuje języka polskiego."
            )

            return
        }

        val voice = tts.voice

        if (
            voice?.isNetworkConnectionRequired == true
        ) {

            reportError(
                "Wybrany głos wymaga internetu. " +
                    "Oczekiwano głosu lokalnego."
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
                            utteranceId ==
                            finalUtteranceId
                        ) {

                            finishSpeaking()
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
                            utteranceId
                        )
                    }
                }

                override fun onError(
                    utteranceId: String,
                    errorCode: Int
                ) {

                    Log.e(
                        TAG,
                        "Piper speech error: $errorCode"
                    )

                    mainHandler.post {

                        handleSpeechError(
                            utteranceId
                        )
                    }
                }
            }
        )

        initializedCorrectly = true

        initialization.complete(true)

        val voiceName =
            voice?.name ?: "Nieznany"

        Log.i(
            TAG,
            "Requested engine: $PIPER_ENGINE, " +
                "voice: $voiceName"
        )

        Toast.makeText(

            context,

            "JARVIS Natural Speech 1.0\n" +
                "Głos: $voiceName",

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

        cleanup()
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

    private data class SpeechPart(

        val text: String,

        val pauseAfter: Long
    )

    private fun normalizeSpeech(
        input: String
    ): String {

        return correctPronunciation(input)

            .replace("\r\n", "\n")

            .replace('\r', '\n')

            .replace('\u00A0', ' ')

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
    ): List<SpeechPart> {

        val normalized =
            normalizeSpeech(input)

        if (normalized.isBlank()) {

            return emptyList()
        }

        val maxInputLength =
            TextToSpeech.getMaxSpeechInputLength()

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
            mutableListOf<SpeechPart>()

        for (paragraph in paragraphs) {

            val iterator =
                BreakIterator.getSentenceInstance(
                    speechLocale
                )

            iterator.setText(paragraph)

            val sentences =
                mutableListOf<String>()

            var start =
                iterator.first()

            var end =
                iterator.next()

            while (end != BreakIterator.DONE) {

                val sentence =
                    paragraph.substring(
                        start,
                        end
                    ).trim()

                if (sentence.isNotBlank()) {

                    sentences.addAll(
                        splitLongText(
                            sentence,
                            maxInputLength
                        )
                    )
                }

                start = end

                end = iterator.next()
            }

            val groups =
                mutableListOf<String>()

            var group = ""

            var sentenceCount = 0

            for (sentence in sentences) {

                val candidate =
                    if (group.isBlank()) {

                        sentence

                    } else {

                        "$group $sentence"
                    }

                if (
                    group.isNotBlank() &&
                    (
                        candidate.length >
                            TARGET_GROUP_LENGTH ||

                        sentenceCount >=
                            MAX_SENTENCES_PER_GROUP ||

                        candidate.length >
                            maxInputLength
                    )
                ) {

                    groups.add(group)

                    group = sentence

                    sentenceCount = 1

                } else {

                    group = candidate

                    sentenceCount++
                }
            }

            if (group.isNotBlank()) {

                groups.add(group)
            }

            groups.forEachIndexed {
                index, text ->

                val pause =
                    if (
                        index == groups.lastIndex
                    ) {

                        PARAGRAPH_PAUSE

                    } else {

                        GROUP_PAUSE
                    }

                result.add(

                    SpeechPart(
                        text = text,
                        pauseAfter = pause
                    )
                )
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

            val status = tts.speak(

                part.text,

                TextToSpeech.QUEUE_ADD,

                null,

                utteranceId
            )

            if (status == TextToSpeech.ERROR) {

                stopSpeaking()

                Toast.makeText(
                    context,
                    "Błąd syntezy mowy Piper.",
                    Toast.LENGTH_SHORT
                ).show()

                return
            }

            if (
                index < parts.lastIndex &&
                part.pauseAfter > 0L
            ) {

                val pauseStatus =
                    tts.playSilentUtterance(

                        part.pauseAfter,

                        TextToSpeech.QUEUE_ADD,

                        "${batchId}_pause_$index"
                    )

                if (
                    pauseStatus ==
                    TextToSpeech.ERROR
                ) {

                    stopSpeaking()

                    return
                }
            }
        }
    }

    private fun handleSpeechError(
        utteranceId: String
    ) {

        val finalId =
            finalUtteranceId ?: return

        val batchPrefix =
            finalId.substringBeforeLast('_') + "_"

        if (
            utteranceId.startsWith(batchPrefix)
        ) {

            stopSpeaking()

            Toast.makeText(
                context,
                "Błąd odtwarzania głosu Piper.",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun finishSpeaking() {

        speaking = false

        finalUtteranceId = null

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

        private const val PIPER_ENGINE =
            "com.k2fsa.sherpa.onnx.tts.engine"

        private const val SPEECH_RATE =
            1.0f

        private const val SPEECH_PITCH =
            1.0f

        private const val TARGET_GROUP_LENGTH =
            350

        private const val MAX_SENTENCES_PER_GROUP =
            3

        private const val GROUP_PAUSE =
            80L

        private const val PARAGRAPH_PAUSE =
            180L
    }
}

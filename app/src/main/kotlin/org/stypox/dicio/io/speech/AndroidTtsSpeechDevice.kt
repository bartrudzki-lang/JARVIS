package org.stypox.dicio.io.speech

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import android.widget.Toast
import androidx.annotation.StringRes
import kotlinx.coroutines.CompletableDeferred
import org.dicio.skill.context.SpeechOutputDevice
import org.stypox.dicio.R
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

    private val initialization =
        CompletableDeferred<Boolean>()

    private val mainHandler =
        Handler(Looper.getMainLooper())

    private val runnablesWhenFinished =
        mutableListOf<Runnable>()

    private var lastUtteranceId = 0

    private var finalUtteranceId: String? = null

    suspend fun awaitInitialization(): Boolean {

        return initialization.await() &&
            initializedCorrectly
    }

    init {

        textToSpeech = TextToSpeech(context) { status ->

            if (status == TextToSpeech.SUCCESS) {

                textToSpeech?.run {

                    val errorCode = setLanguage(locale)

                    if (errorCode >= 0) {

                        setSpeechRate(SPEECH_RATE)
                        setPitch(SPEECH_PITCH)

                        setOnUtteranceProgressListener(
                            object : UtteranceProgressListener() {

                                override fun onStart(
                                    utteranceId: String
                                ) {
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

                                        if (
                                            utteranceId ==
                                            finalUtteranceId
                                        ) {

                                            speaking = false
                                            finalUtteranceId = null

                                            runnablesWhenFinished
                                                .clear()
                                        }
                                    }
                                }
                            }
                        )

                        initializedCorrectly = true
                        initialization.complete(true)

                    } else {

                        Log.e(
                            TAG,
                            "Unsupported language: $errorCode"
                        )

                        handleInitializationError(
                            R.string.android_tts_unsupported_language
                        )
                    }

                } ?: initialization.complete(false)

            } else {

                Log.e(TAG, "TTS error: $status")

                handleInitializationError(
                    R.string.android_tts_error
                )
            }
        }
    }

    private data class SpeechPart(
        val text: String,
        val pauseAfter: Long
    )

    private fun splitSpeech(
        input: String
    ): List<SpeechPart> {

        val paragraphs = input
            .replace("\r\n", "\n")
            .split(Regex("\\n+"))
            .map { it.trim() }
            .filter { it.isNotBlank() }

        val result = mutableListOf<SpeechPart>()

        for (paragraph in paragraphs) {

            val iterator =
                BreakIterator.getSentenceInstance(locale)

            iterator.setText(paragraph)

            val sentences = mutableListOf<String>()

            var start = iterator.first()
            var end = iterator.next()

            while (end != BreakIterator.DONE) {

                val sentence = paragraph
                    .substring(start, end)
                    .trim()

                if (sentence.isNotBlank()) {
                    sentences.add(sentence)
                }

                start = end
                end = iterator.next()
            }

            sentences.forEachIndexed { index, sentence ->

                val pause =
                    if (index == sentences.lastIndex) {
                        PARAGRAPH_PAUSE
                    } else {
                        SENTENCE_PAUSE
                    }

                result.add(
                    SpeechPart(
                        text = sentence,
                        pauseAfter = pause
                    )
                )
            }
        }

        return result
    }

    override fun speak(speechOutput: String) {

        if (Looper.myLooper() != Looper.getMainLooper()) {

            mainHandler.post {
                speak(speechOutput)
            }

            return
        }

        if (speechOutput.isBlank()) {
            return
        }

        val tts = textToSpeech

        if (!initializedCorrectly || tts == null) {

            Toast.makeText(
                context,
                speechOutput,
                Toast.LENGTH_LONG
            ).show()

            return
        }

        val parts = splitSpeech(speechOutput)

        if (parts.isEmpty()) {
            return
        }

        lastUtteranceId++

        val batchId = "jarvis_$lastUtteranceId"

        finalUtteranceId =
            "${batchId}_${parts.lastIndex}"

        speaking = true

        parts.forEachIndexed { index, part ->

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
                return
            }

            if (index < parts.lastIndex) {

                val pauseStatus = tts.playSilentUtterance(
                    part.pauseAfter,
                    TextToSpeech.QUEUE_ADD,
                    "${batchId}_pause_$index"
                )

                if (pauseStatus == TextToSpeech.ERROR) {

                    stopSpeaking()
                    return
                }
            }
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

        if (Looper.myLooper() != Looper.getMainLooper()) {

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

        if (Looper.myLooper() != Looper.getMainLooper()) {

            mainHandler.post {
                runWhenFinishedSpeaking(runnable)
            }

            return
        }

        if (isSpeaking) {

            runnablesWhenFinished.add(runnable)

        } else {

            runnable.run()
        }
    }

    override fun cleanup() {

        if (Looper.myLooper() != Looper.getMainLooper()) {

            mainHandler.post {
                cleanup()
            }

            return
        }

        initializedCorrectly = false

        stopSpeaking()

        initialization.complete(false)

        textToSpeech?.shutdown()
        textToSpeech = null
    }

    private fun handleInitializationError(
        @StringRes errorString: Int
    ) {

        Toast.makeText(
            context,
            errorString,
            Toast.LENGTH_SHORT
        ).show()

        cleanup()
    }

    companion object {

        val TAG: String =
            AndroidTtsSpeechDevice::class.simpleName!!

        private const val SPEECH_RATE = 0.90f

        private const val SPEECH_PITCH = 0.95f

        private const val SENTENCE_PAUSE = 300L

        private const val PARAGRAPH_PAUSE = 500L
    }
}

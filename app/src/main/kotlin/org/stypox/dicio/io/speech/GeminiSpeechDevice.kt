package org.stypox.dicio.io.speech

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.dicio.skill.context.SpeechOutputDevice
import org.stypox.dicio.ai.GeminiCredentialStore
import org.stypox.dicio.ai.GeminiTtsClient
import java.io.File
import java.io.IOException
import java.util.ArrayDeque
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@RequiresApi(Build.VERSION_CODES.M)
internal class GeminiSpeechDevice(
    context: Context,
    locale: Locale
) : SpeechOutputDevice {

    private val appContext =
        context.applicationContext

    private val fallback =
        AndroidTtsSpeechDevice(
            appContext,
            locale
        )

    private val scope =
        CoroutineScope(
            SupervisorJob() +
                Dispatchers.Main
        )

    private val handler =
        Handler(Looper.getMainLooper())

    private val queue =
        ArrayDeque<String>()

    private val callbacks =
        mutableListOf<Runnable>()

    private var speechJob: Job? = null

    private var generation = 0L

    private var disposed = false

    @Volatile
    private var speaking = false

    suspend fun awaitInitialization(): Boolean {

        val configured =
            withContext(Dispatchers.IO) {

                GeminiCredentialStore
                    .isConfigured(appContext)
            }

        if (configured) {
            return true
        }

        return withTimeoutOrNull(10000L) {

            fallback.awaitInitialization()

        } ?: false
    }

    override fun speak(
        speechOutput: String
    ) {

        if (
            Looper.myLooper() !=
            Looper.getMainLooper()
        ) {

            handler.post {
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

        queue.addLast(
            speechOutput.trim()
        )

        if (speechJob?.isActive == true) {
            return
        }

        speaking = true

        val currentGeneration =
            ++generation

        val job = scope.launch(
            start = CoroutineStart.LAZY
        ) {

            try {

                while (queue.isNotEmpty()) {

                    val text =
                        queue.removeFirst()

                    speakOne(text)
                }

            } finally {

                if (
                    currentGeneration ==
                    generation
                ) {

                    speechJob = null
                    speaking = false

                    val pending =
                        callbacks.toList()

                    callbacks.clear()

                    pending.forEach {
                        it.run()
                    }
                }
            }
        }

        speechJob = job

        job.start()
    }

    private suspend fun speakOne(
        text: String
    ) {

        val configured = try {

            withContext(Dispatchers.IO) {

                GeminiCredentialStore
                    .isConfigured(appContext)
            }

        } catch (e: CancellationException) {

            throw e

        } catch (_: Exception) {

            false
        }

        if (
            configured &&
            text.length <= 3800
        ) {

            try {

                val audio =
                    GeminiTtsClient.synthesize(
                        appContext,
                        text
                    )

                try {

                    playAudio(audio)

                } finally {

                    audio.fill(0)
                }

                return

            } catch (e: CancellationException) {

                throw e

            } catch (_: Exception) {

                // Use the local speech engine.
            }
        }

        speakWithFallback(text)
    }

    private suspend fun speakWithFallback(
        text: String
    ) {

        withTimeoutOrNull(10000L) {

            fallback.awaitInitialization()
        }

        val corrected = text.replace(

            Regex(
                "\\bjarvis(a|owi|em|ie)?\\b",
                RegexOption.IGNORE_CASE
            )

        ) { match ->

            "Dżarwis" +
                match.groupValues[1]
                    .lowercase(Locale.ROOT)
        }

        fallback.speak(corrected)

        val finished =
            withTimeoutOrNull(180000L) {

                while (fallback.isSpeaking) {

                    delay(50L)
                }

                true
            }

        if (finished != true) {

            fallback.stopSpeaking()
        }
    }

    private suspend fun playAudio(
        audio: ByteArray
    ) = withContext(Dispatchers.Main) {

        val file = File.createTempFile(
            "jarvis_speech_",
            ".wav",
            appContext.cacheDir
        )

        try {

            withContext(Dispatchers.IO) {

                file.writeBytes(audio)
            }

            val player = MediaPlayer()

            try {

                suspendCancellableCoroutine<Unit> {
                    continuation ->

                    try {

                        player.setAudioAttributes(

                            AudioAttributes.Builder()

                                .setUsage(
                                    AudioAttributes.USAGE_MEDIA
                                )

                                .setContentType(
                                    AudioAttributes.CONTENT_TYPE_SPEECH
                                )

                                .build()
                        )

                        player.setDataSource(
                            file.absolutePath
                        )

                        player.setOnPreparedListener {

                            if (continuation.isActive) {

                                try {

                                    it.start()

                                } catch (e: Exception) {

                                    if (
                                        continuation.isActive
                                    ) {

                                        continuation
                                            .resumeWithException(e)
                                    }
                                }
                            }
                        }

                        player.setOnCompletionListener {

                            if (continuation.isActive) {

                                continuation.resume(Unit)
                            }
                        }

                        player.setOnErrorListener {
                            _, _, _ ->

                            if (continuation.isActive) {

                                continuation
                                    .resumeWithException(
                                        IOException(
                                            "Błąd odtwarzania Gemini."
                                        )
                                    )
                            }

                            true
                        }

                        player.prepareAsync()

                    } catch (e: Exception) {

                        if (continuation.isActive) {

                            continuation
                                .resumeWithException(e)
                        }
                    }
                }

            } finally {

                player.release()
            }

        } finally {

            withContext(
                NonCancellable +
                    Dispatchers.IO
            ) {

                file.delete()
            }
        }
    }

    override val isSpeaking: Boolean
        get() = speaking ||
            fallback.isSpeaking

    override fun runWhenFinishedSpeaking(
        runnable: Runnable
    ) {

        if (
            Looper.myLooper() !=
            Looper.getMainLooper()
        ) {

            handler.post {

                runWhenFinishedSpeaking(
                    runnable
                )
            }

            return
        }

        if (isSpeaking) {

            callbacks.add(runnable)

        } else {

            runnable.run()
        }
    }

    override fun stopSpeaking() {

        if (
            Looper.myLooper() !=
            Looper.getMainLooper()
        ) {

            handler.post {
                stopSpeaking()
            }

            return
        }

        generation++

        queue.clear()

        callbacks.clear()

        speechJob?.cancel()

        speechJob = null

        fallback.stopSpeaking()

        speaking = false
    }

    override fun cleanup() {

        if (
            Looper.myLooper() !=
            Looper.getMainLooper()
        ) {

            handler.post {
                cleanup()
            }

            return
        }

        disposed = true

        stopSpeaking()

        scope.cancel()

        fallback.cleanup()
    }
}

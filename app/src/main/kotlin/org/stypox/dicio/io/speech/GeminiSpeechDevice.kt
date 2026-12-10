package org.stypox.dicio.io.speech

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.annotation.RequiresApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.dicio.skill.context.SpeechOutputDevice
import org.stypox.dicio.ai.GeminiCredentialStore
import org.stypox.dicio.ai.GeminiTtsClient
import java.io.IOException
import java.util.ArrayDeque
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@RequiresApi(Build.VERSION_CODES.M)
internal class GeminiSpeechDevice(
    context: Context,
    @Suppress("UNUSED_PARAMETER") locale: Locale
) : SpeechOutputDevice {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val handler = Handler(Looper.getMainLooper())
    private val queue = ArrayDeque<String>()
    private val callbacks = mutableListOf<Runnable>()
    private var speechJob: Job? = null
    private var generation = 0L
    private var disposed = false

    // Busy includes synthesis and playback. Keep this contract for wake/STT.
    @Volatile private var speaking = false

    // UI indicator: true only after MediaPlayer.start() succeeds.
    @Volatile var isAudioPlaying: Boolean = false
        private set

    private fun now(): Long = SystemClock.elapsedRealtime()

    suspend fun awaitInitialization(): Boolean = withContext(Dispatchers.Main) {
        if (disposed) return@withContext false
        val configured = try {
            withContext(Dispatchers.IO) {
                GeminiCredentialStore.isConfigured(appContext)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        if (!configured) reportError("Brak danych dostępowych Gemini.")
        configured
    }

    private fun reportError(message: String) {
        Log.w(TAG, message)
        Toast.makeText(appContext, "$message\nSyntezator awaryjny wyłączony.",
            Toast.LENGTH_LONG).show()
    }

    private fun describeError(error: Exception): String {
        val detail = error.message.orEmpty()
        val http = Regex("HTTP (\\d{3})").find(detail)?.groupValues?.getOrNull(1)
        return when {
            http == "400" -> "Gemini TTS: nieprawidłowe zapytanie."
            http == "401" || http == "403" -> "Gemini TTS: brak dostępu. Sprawdź klucz API."
            http == "404" -> "Gemini TTS: model głosowy niedostępny."
            http == "429" -> "Gemini TTS: przekroczono limit zapytań."
            http != null -> "Gemini TTS: błąd HTTP $http."
            detail.contains("Brak klucza", ignoreCase = true) -> "Brak klucza Gemini API."
            detail.contains("timeout", ignoreCase = true) -> "Przekroczono czas oczekiwania na głos."
            else -> "Nie udało się wygenerować lub odtworzyć głosu Charon."
        }
    }

    private fun normalizeSpeech(input: String): String = input
        .replace(Regex("(?m)^\\s{0,3}#{1,6}\\s+"), "")
        .replace("**", "").replace("__", "").replace("`", "")
        .replace(Regex("\\[([^\\]]+)]\\(https?://[^)]+\\)"), "$1")
        .replace(Regex("(?m)^\\s*[-*•]\\s+"), "")
        .replace(Regex("[ \\t]+"), " ").trim()

    private fun splitSpeech(input: String): List<String> {
        val parts = mutableListOf<String>()
        var remaining = normalizeSpeech(input)
        while (remaining.length > MAX_CHUNK_LENGTH) {
            val sentenceEnd = remaining.lastIndexOf(". ", MAX_CHUNK_LENGTH - 2)
            val spaceEnd = remaining.lastIndexOf(' ', MAX_CHUNK_LENGTH - 1)
            var cut = when {
                sentenceEnd > MAX_CHUNK_LENGTH / 2 -> sentenceEnd + 1
                spaceEnd > 0 -> spaceEnd
                else -> MAX_CHUNK_LENGTH
            }
            if (cut < remaining.length && Character.isLowSurrogate(remaining[cut])) cut--
            val part = remaining.substring(0, cut).trim()
            if (part.isNotEmpty()) parts.add(part)
            remaining = remaining.substring(cut).trim()
        }
        if (remaining.isNotBlank()) parts.add(remaining)
        return parts
    }

    override fun speak(speechOutput: String) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { speak(speechOutput) }
            return
        }
        if (disposed || speechOutput.isBlank()) return
        val startedAt = now()
        val parts = splitSpeech(speechOutput)
        if (parts.isEmpty()) return
        parts.forEach { queue.addLast(it) }
        if (speechJob?.isActive == true) return

        speaking = true
        isAudioPlaying = false
        val currentGeneration = ++generation
        val job = scope.launch(start = CoroutineStart.LAZY) {
            var firstChunk = true
            try {
                while (queue.isNotEmpty()) {
                    val text = queue.removeFirst()
                    val synthesisStartedAt = now()
                    val audio = GeminiTtsClient.synthesize(appContext, text)
                    val synthesisMs = now() - synthesisStartedAt
                    val playbackStartedAt = now()
                    val showTiming = firstChunk
                    firstChunk = false
                    Log.i(PERFORMANCE_TAG, "Charon synthesis: $synthesisMs ms; " +
                        "characters=${text.length}; audioBytes=${audio.size}")
                    try {
                        playAudio(audio, currentGeneration) {
                            reportTiming(synthesisMs, now() - playbackStartedAt,
                                now() - startedAt, showTiming)
                        }
                    } finally {
                        audio.fill(0)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (currentGeneration == generation) {
                    queue.clear()
                    reportError(describeError(e))
                }
            } finally {
                if (currentGeneration == generation) {
                    isAudioPlaying = false
                    speechJob = null
                    speaking = false
                    val pending = callbacks.toList()
                    callbacks.clear()
                    pending.forEach {
                        try { it.run() } catch (_: Exception) {
                            Log.w(TAG, "Speech callback failed")
                        }
                    }
                }
            }
        }
        speechJob = job
        job.start()
    }

    private fun reportTiming(synthesisMs: Long, preparationMs: Long,
                             totalMs: Long, showToast: Boolean) {
        Log.i(PERFORMANCE_TAG, "Gemini TTS; voice=${GeminiTtsClient.VOICE}; " +
            "model=${GeminiTtsClient.MODEL}; synthesis=$synthesisMs ms; " +
            "player=$preparationMs ms; speechStart=$totalMs ms; source=memory")
        if (!showToast) return
        Toast.makeText(appContext,
            "JARVIS Charon\nSynteza: $synthesisMs ms\n" +
                "Odtwarzacz: $preparationMs ms\nStart głosu: $totalMs ms",
            Toast.LENGTH_LONG).show()
    }

    private class MemoryAudioSource(private val data: ByteArray) : MediaDataSource() {
        override fun getSize(): Long = data.size.toLong()
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position < 0L) return -1
            if (size == 0) return 0
            if (position >= data.size.toLong()) return -1
            val start = position.toInt()
            val count = minOf(size, data.size - start)
            System.arraycopy(data, start, buffer, offset, count)
            return count
        }
        override fun close() { }
    }

    private suspend fun playAudio(audio: ByteArray, playbackGeneration: Long,
                                  onStarted: () -> Unit) = withContext(Dispatchers.Main) {
        val source = MemoryAudioSource(audio)
        val player = MediaPlayer()
        try {
            val completed = withTimeoutOrNull(360000L) {
                suspendCancellableCoroutine<Unit> { continuation ->
                    try {
                        player.setAudioAttributes(AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                        player.setDataSource(source)
                        player.setOnPreparedListener {
                            if (continuation.isActive && playbackGeneration == generation) {
                                try {
                                    it.start()
                                    isAudioPlaying = true
                                    onStarted()
                                } catch (e: Exception) {
                                    if (continuation.isActive) continuation.resumeWithException(e)
                                }
                            }
                        }
                        player.setOnCompletionListener {
                            if (playbackGeneration == generation) isAudioPlaying = false
                            if (continuation.isActive) continuation.resume(Unit)
                        }
                        player.setOnErrorListener { _, _, _ ->
                            if (playbackGeneration == generation) isAudioPlaying = false
                            if (continuation.isActive) continuation.resumeWithException(
                                IOException("Błąd odtwarzania Gemini."))
                            true
                        }
                        player.prepareAsync()
                    } catch (e: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(e)
                    }
                }
                true
            }
            if (completed != true) throw IOException("Playback timeout")
        } finally {
            if (playbackGeneration == generation) isAudioPlaying = false
            try { player.release() } finally { source.close() }
        }
    }

    override val isSpeaking: Boolean get() = speaking

    override fun runWhenFinishedSpeaking(runnable: Runnable) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { runWhenFinishedSpeaking(runnable) }
            return
        }
        if (isSpeaking) callbacks.add(runnable) else runnable.run()
    }

    override fun stopSpeaking() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { stopSpeaking() }
            return
        }
        generation++
        queue.clear()
        callbacks.clear()
        speechJob?.cancel()
        speechJob = null
        isAudioPlaying = false
        speaking = false
    }

    override fun cleanup() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { cleanup() }
            return
        }
        disposed = true
        stopSpeaking()
        scope.cancel()
    }

    companion object {
        private const val TAG = "JarvisGeminiSpeech"
        private const val PERFORMANCE_TAG = "JarvisPerformance"
        private const val MAX_CHUNK_LENGTH = 3500
    }
}

/*
 * Taken from /e/OS Assistant
 * Copyright (C) 2024 MURENA SAS
 *
 * Licensed under the GNU General Public License,
 * version 3 or any later version.
 * https://www.gnu.org/licenses/
 */

package org.stypox.dicio.io.input.vosk

import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONObject
import org.stypox.dicio.io.input.InputEvent
import org.stypox.dicio.io.input.SttState
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import java.lang.ref.WeakReference
import java.text.Normalizer
import java.util.Locale
import java.util.WeakHashMap

internal class VoskListener(
    private val voskInputDevice: VoskInputDevice,
    private val eventListener: (InputEvent) -> Unit,
    private var silencesBeforeStop: Int,
    private val speechService: SpeechService
) : RecognitionListener {

    private val handler =
        Handler(Looper.getMainLooper())

    private var completed = false

    private var finishRequested = false

    private var finishScheduled = false

    private var partialText = ""

    private var accumulated =
        emptyList<Pair<String, Float>>()

    private val finishRunnable = Runnable {

        finishScheduled = false

        requestFinish()
    }

    init {

        synchronized(activeListeners) {

            activeListeners[speechService] =
                WeakReference(this)
        }
    }

    private fun isCurrent(): Boolean {

        return !completed &&
            synchronized(activeListeners) {

                activeListeners[speechService]
                    ?.get() === this
            }
    }

    private fun cancelFinishTimer() {

        handler.removeCallbacks(
            finishRunnable
        )

        finishScheduled = false
    }

    private fun releaseListener() {

        completed = true

        cancelFinishTimer()

        synchronized(activeListeners) {

            if (
                activeListeners[speechService]
                    ?.get() === this
            ) {

                activeListeners.remove(
                    speechService
                )
            }
        }
    }

    override fun onPartialResult(
        s: String
    ) {

        if (
            !isCurrent() ||
            finishRequested
        ) {

            return
        }

        val partial = try {

            JSONObject(s)
                .optString("partial")
                .trim()

        } catch (_: Exception) {

            ""
        }

        if (partial.isBlank()) {

            partialText = ""

            return
        }

        partialText = partial

        cancelFinishTimer()

        publishPartial()
    }

    override fun onResult(
        s: String
    ) {

        if (!isCurrent()) {
            return
        }

        val inputs = try {

            utterancesFromJson(
                JSONObject(s)
            )

        } catch (e: Exception) {

            onError(e)

            return
        }

        partialText = ""

        if (inputs.isNotEmpty()) {

            appendSegment(inputs)

            if (!finishRequested) {

                publishPartial()

                scheduleFinish()
            }

        } else if (!finishRequested) {

            if (accumulated.isEmpty()) {

                silencesBeforeStop--

                if (
                    silencesBeforeStop <= 0
                ) {

                    requestFinish()
                }

            } else if (!finishScheduled) {

                scheduleFinish()
            }
        }
    }

    private fun normalize(
        input: String
    ): String {

        return Normalizer.normalize(

            input.lowercase(Locale.ROOT),

            Normalizer.Form.NFD

        )

            .replace(
                Regex("\\p{M}+"),
                ""
            )

            .replace('ł', 'l')

            .replace(
                Regex("[^\\p{L}\\p{N}\\s]"),
                " "
            )

            .replace(
                Regex("\\s+"),
                " "
            )

            .trim()

            .replaceFirst(

                Regex(
                    "^(?:hej\\s+)?(?:jarvis|dzarwis|dzarvis)\\s+"
                ),

                ""
            )

            .trim()
    }

    private fun canonicalCommand(
        input: String
    ): String? {

        val command = normalize(input)

            .replaceFirst(
                Regex("^prosze\\s+"),
                ""
            )

            .replace(
                Regex("\\s+prosze$"),
                ""
            )

            .replace(" ", "")

        return when (command) {

            "ktoragodzina",
            "ktorajestgodzina",
            "jakajestgodzina",
            "podajgodzine",
            "powiedzgodzine",
            "jakimamyczas" -> {

                "która godzina"
            }

            "wlaczlatarke",
            "zapallatarke",
            "uruchomlatarke" -> {

                "włącz latarkę"
            }

            "wylaczlatarke",
            "zgaslatarke" -> {

                "wyłącz latarkę"
            }

            "konczerozmowe",
            "konczymyrozmowe",
            "zakonczrozmowe",
            "zakonczyczrozmowe",
            "zakonczymyrozmowe",
            "koniecrozmowy",
            "przestansluchac",
            "wylaczmikrofon",
            "zakoncznasluchiwanie",
            "konczekonwersacje",
            "zakonczkonwersacje",
            "dziekujekonczerozmowe",
            "dziekujezakonczrozmowe" -> {

                "kończę rozmowę"
            }

            else -> null
        }
    }

    private fun appendSegment(
        inputs: List<Pair<String, Float>>
    ) {

        if (inputs.isEmpty()) {
            return
        }

        if (accumulated.isEmpty()) {

            accumulated =
                inputs.take(MAX_ALTERNATIVES)

            return
        }

        accumulated = accumulated

            .flatMap { previous ->

                inputs.map { next ->

                    Pair(

                        (
                            previous.first +
                                " " +
                                next.first
                        ).trim(),

                        previous.second *
                            next.second
                    )
                }
            }

            .sortedByDescending {
                it.second
            }

            .distinctBy {

                it.first.lowercase(
                    Locale.ROOT
                )
            }

            .take(MAX_ALTERNATIVES)
    }

    private fun publishPartial() {

        val completeText =
            accumulated
                .firstOrNull()
                ?.first
                .orEmpty()

        val displayText = listOf(

            completeText,

            partialText

        ).filter {

            it.isNotBlank()

        }.joinToString(" ")

        if (displayText.isNotBlank()) {

            eventListener(

                InputEvent.Partial(
                    displayText
                )
            )
        }
    }

    private fun scheduleFinish() {

        cancelFinishTimer()

        val text =
            accumulated
                .firstOrNull()
                ?.first
                .orEmpty()

        if (text.isBlank()) {
            return
        }

        val delay =
            calculateDelay(text)

        finishScheduled = true

        Log.d(

            TAG,

            "Waiting for continuation: $delay ms"
        )

        handler.postDelayed(

            finishRunnable,

            delay
        )
    }

    private fun calculateDelay(
        input: String
    ): Long {

        if (
            canonicalCommand(input) != null
        ) {

            return QUICK_DELAY
        }

        val words = normalize(input)

            .split(Regex("\\s+"))

            .filter {

                it.isNotBlank()
            }

        val lastWord =
            words.lastOrNull()
                .orEmpty()

        if (
            words.size >= 12 ||
            lastWord in CONTINUATION_WORDS
        ) {

            return LONG_DELAY
        }

        return NORMAL_DELAY
    }

    private fun requestFinish() {

        if (
            !isCurrent() ||
            finishRequested
        ) {

            return
        }

        cancelFinishTimer()

        finishRequested = true

        val stopped = try {

            speechService.stop()

        } catch (e: Exception) {

            onError(e)

            return
        }

        if (!stopped) {

            releaseListener()
        }
    }

    override fun onFinalResult(
        s: String
    ) {

        if (!isCurrent()) {
            return
        }

        if (
            !finishRequested ||
            voskInputDevice.uiState.value !=
                SttState.Listening
        ) {

            releaseListener()

            return
        }

        try {

            val remaining =
                utterancesFromJson(
                    JSONObject(s)
                )

            if (remaining.isNotEmpty()) {

                appendSegment(remaining)
            }

        } catch (e: Exception) {

            Log.w(

                TAG,

                "Unable to parse final segment",

                e
            )
        }

        completeTurn()
    }

    private fun completeTurn() {

        if (!isCurrent()) {
            return
        }

        val original =
            accumulated.toList()

        val primary =
            original.firstOrNull()?.first

        val command =
            primary?.let {
                canonicalCommand(it)
            }

        val result =
            if (command != null) {

                listOf(
                    Pair(command, 1.0f)
                )

            } else {

                original
            }

        releaseListener()

        voskInputDevice.stopListening(

            speechService,

            eventListener,

            false
        )

        if (result.isEmpty()) {

            eventListener(
                InputEvent.None
            )

        } else {

            eventListener(

                InputEvent.Final(
                    result
                )
            )
        }
    }

    private fun utterancesFromJson(
        json: JSONObject
    ): List<Pair<String, Float>> {

        val alternatives =
            json.optJSONArray(
                "alternatives"
            )

        if (
            alternatives != null &&
            alternatives.length() > 0
        ) {

            val texts =

                (0 until alternatives.length())

                    .mapNotNull { index ->

                        alternatives

                            .optJSONObject(index)

                            ?.optString("text")

                            ?.trim()

                            ?.takeIf {

                                it.isNotBlank()
                            }
                    }

                    .distinct()

                    .take(MAX_ALTERNATIVES)

            if (texts.isNotEmpty()) {

                return texts.mapIndexed {

                    index, text ->

                    Pair(

                        text,

                        1.0f / (index + 1)
                    )
                }
            }
        }

        val text =
            json.optString("text")
                .trim()

        return if (text.isNotBlank()) {

            listOf(
                Pair(text, 1.0f)
            )

        } else {

            emptyList()
        }
    }

    override fun onError(
        e: Exception
    ) {

        if (!isCurrent()) {
            return
        }

        Log.e(

            TAG,

            "Speech recognition error",

            e
        )

        releaseListener()

        voskInputDevice.stopListening(

            speechService,

            eventListener,

            false
        )

        eventListener(
            InputEvent.Error(e)
        )
    }

    override fun onTimeout() {

        completeTurn()
    }

    companion object {

        private const val TAG =
            "JarvisCoreSpeech"

        private const val MAX_ALTERNATIVES =
            5

        private const val QUICK_DELAY =
            150L

        private const val NORMAL_DELAY =
            1800L

        private const val LONG_DELAY =
            3000L

        private val activeListeners =

            WeakHashMap<
                SpeechService,
                WeakReference<VoskListener>
            >()

        private val CONTINUATION_WORDS =
            setOf(

                "i",
                "ale",
                "ze",
                "bo",
                "czy",
                "oraz",
                "wiec",
                "poniewaz",
                "zeby",
                "ktory",
                "ktora",
                "ktore",
                "jezeli",
                "gdyby",
                "na",
                "do",
                "przez",
                "to",
                "znaczy",
                "jakby"
            )
    }
}

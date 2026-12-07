
package org.stypox.dicio.io.input.vosk

import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import org.stypox.dicio.io.input.InputEvent
import org.vosk.android.RecognitionListener
import java.text.Normalizer
import java.util.Locale

internal class JarvisVoskListener(
    private val audioCore: JarvisAudioCore,
    private val eventListener: (InputEvent) -> Unit,
    private val isSessionActive: () -> Boolean,
    private val finishSession: (InputEvent) -> Unit,
    private var silencesBeforeStop: Int
) : RecognitionListener {

    private val handler =
        Handler(Looper.getMainLooper())

    @Volatile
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

    private fun isCurrent(): Boolean {

        return !completed &&
            isSessionActive()
    }

    fun cancelPending() {

        completed = true

        handler.removeCallbacks(
            finishRunnable
        )
    }

    private fun cancelFinishTimer() {

        handler.removeCallbacks(
            finishRunnable
        )

        finishScheduled = false
    }

    override fun onPartialResult(
        s: String
    ) {

        if (
            !isCurrent() ||
            finishRequested
        ) return

        val partial = try {

            JSONObject(s)
                .optString("partial")
                .trim()

        } catch (_: Exception) {

            ""
        }

        partialText = partial

        if (partial.isBlank()) return

        cancelFinishTimer()

        publishPartial()
    }

    override fun onResult(
        s: String
    ) {

        if (!isCurrent()) return

        val inputs = try {

            parseResult(JSONObject(s))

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

                if (silencesBeforeStop <= 0) {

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

        if (inputs.isEmpty()) return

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

        if (!isCurrent()) return

        val text = listOf(
            accumulated.firstOrNull()
                ?.first.orEmpty(),

            partialText
        )

            .filter {
                it.isNotBlank()
            }

            .joinToString(" ")

        if (text.isNotBlank()) {

            eventListener(
                InputEvent.Partial(text)
            )
        }
    }

    private fun scheduleFinish() {

        cancelFinishTimer()

        val text =
            accumulated.firstOrNull()
                ?.first.orEmpty()

        if (text.isBlank()) return

        finishScheduled = true

        handler.postDelayed(
            finishRunnable,
            calculateDelay(text)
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

        if (
            words.size >= 12 ||
            words.lastOrNull() in
                CONTINUATION_WORDS
        ) {

            return LONG_DELAY
        }

        return NORMAL_DELAY
    }

    private fun requestFinish() {

        if (
            !isCurrent() ||
            finishRequested
        ) return

        cancelFinishTimer()

        finishRequested = true

        try {

            if (!audioCore.stop()) {

                complete(
                    InputEvent.None
                )
            }

        } catch (e: Exception) {

            onError(e)
        }
    }

    override fun onFinalResult(
        s: String
    ) {

        if (!isCurrent()) return

        if (!finishRequested) {

            complete(
                InputEvent.None
            )

            return
        }

        try {

            appendSegment(
                parseResult(
                    JSONObject(s)
                )
            )

        } catch (_: Exception) {
        }

        val primary =
            accumulated.firstOrNull()?.first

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

                accumulated.toList()
            }

        if (result.isEmpty()) {

            complete(
                InputEvent.None
            )

        } else {

            complete(
                InputEvent.Final(result)
            )
        }
    }

    private fun complete(
        event: InputEvent
    ) {

        if (!isCurrent()) return

        completed = true

        cancelFinishTimer()

        partialText = ""

        accumulated = emptyList()

        finishSession(event)
    }

    private fun parseResult(
        json: JSONObject
    ): List<Pair<String, Float>> {

        val alternatives =
            json.optJSONArray("alternatives")

        if (alternatives != null) {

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
            json.optString("text").trim()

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

        if (!isCurrent()) return

        complete(
            InputEvent.Error(e)
        )
    }

    override fun onTimeout() {

        requestFinish()
    }

    companion object {

        private const val MAX_ALTERNATIVES = 5

        private const val QUICK_DELAY = 150L

        private const val NORMAL_DELAY = 1800L

        private const val LONG_DELAY = 3000L

        private val CONTINUATION_WORDS = setOf(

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

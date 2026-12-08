
package org.stypox.dicio.ai

import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import kotlinx.coroutines.CancellationException
import org.dicio.skill.context.SkillContext
import org.dicio.skill.skill.InteractionPlan
import org.dicio.skill.skill.SkillOutput
import org.stypox.dicio.io.graphical.Headline
import java.util.Locale

internal data class JarvisAiTiming(
    val catalogMs: Long,
    val firstTextMs: Long,
    val remainingMs: Long,
    val responseMs: Long,
    val totalMs: Long
) {
    fun summary(): String {

        return "Modele: $catalogMs ms\n" +
            "Pierwszy tekst: $firstTextMs ms\n" +
            "Dalsze generowanie: $remainingMs ms\n" +
            "AI: $responseMs ms\n" +
            "Łącznie: $totalMs ms"
    }
}

internal object ChatGptVoiceBridge {

    private const val TAG =
        "JarvisPerformance"

    private val command = Regex(
        """^(?:jarvis\s*[,:\s]\s*)?zapytaj\s+(?:sztuczną\s+inteligencję|chat\s*gpt|a\s*i|ej\s*aj)(?=$|[\s,.:;?!])[\s,.:;?!]*(.*)$""",
        RegexOption.IGNORE_CASE
    )

    fun extractPrompt(
        input: String
    ): String? {

        return command.matchEntire(input.trim())
            ?.groupValues
            ?.getOrNull(1)
            ?.trim()
    }

    private fun normalize(
        input: String
    ): String {

        return input
            .lowercase(Locale.ROOT)
            .trim()
            .trimEnd {
                it.isWhitespace() ||
                    it in "?!.,;:"
            }
            .replace(
                Regex("\\s+"),
                " "
            )
            .replaceFirst(
                Regex("^jarvis[,.:;]?\\s+"),
                ""
            )
    }

    suspend fun answer(
        ctx: SkillContext,
        prompt: String,
        alternatives: List<String> = emptyList()
    ): SkillOutput {

        val totalStartedAt =
            SystemClock.elapsedRealtime()

        if (prompt.isBlank()) {

            return ChatGptVoiceOutput(
                "O co mam zapytać, proszę pana?"
            )
        }

        if (
            Build.VERSION.SDK_INT <
            Build.VERSION_CODES.M
        ) {

            return ChatGptVoiceOutput(
                "Ten system nie obsługuje integracji AI."
            )
        }

        val normalized = normalize(prompt)

        if (
            normalized in setOf(

                "rozpocznij nową rozmowę",
                "zacznij nową rozmowę",
                "nowa rozmowa",
                "wyczyść kontekst rozmowy",
                "wyczysc kontekst rozmowy",
                "nowa konwersacja"
            )
        ) {

            ChatGptResponsesClient.clearConversation()

            return ChatGptVoiceOutput(
                "Oczywiście. Rozpoczynamy nową rozmowę."
            )
        }

        return try {

            val context =
                ctx.android.applicationContext

            val catalogStartedAt =
                SystemClock.elapsedRealtime()

            val models =
                ChatGptModelCatalog.load(context)

            val catalogElapsed =
                SystemClock.elapsedRealtime() -
                    catalogStartedAt

            val model = models.firstOrNull()
                ?: return ChatGptVoiceOutput(
                    "Nie znaleziono dostępnego modelu AI."
                )

            val interpretedPrompt =
                ChatGptUtteranceContext.prepare(

                    primary = prompt,

                    alternatives = alternatives
                )

            val response =
                ChatGptResponsesClient.askTimed(

                    context = context,

                    model = model.slug,

                    prompt = interpretedPrompt,

                    rememberConversation = true
                )

            val totalElapsed =
                SystemClock.elapsedRealtime() -
                    totalStartedAt

            val timing = JarvisAiTiming(

                catalogMs = catalogElapsed,

                firstTextMs = response.firstTextMs,

                remainingMs = response.remainingMs,

                responseMs = response.totalMs,

                totalMs = totalElapsed
            )

            Log.d(
                TAG,
                timing.summary()
            )

            ChatGptVoiceOutput(

                answer = response.text,

                timing = timing
            )

        } catch (e: CancellationException) {

            throw e

        } catch (
            _: ChatGptSessionManager.SessionUnavailable
        ) {

            ChatGptVoiceOutput(
                "Proszę sprawdzić połączenie z kontem ChatGPT."
            )

        } catch (_: Exception) {

            ChatGptVoiceOutput(
                "Nie udało się uzyskać odpowiedzi. " +
                    "Proszę spróbować ponownie."
            )
        }
    }
}

internal object JarvisSpeechFormatter {

    fun clean(input: String): String {

        var text = input

            .replace("\r\n", "\n")

            .replace('\r', '\n')

        // Usuwanie bloków kodu.

        text = text.replace(
            Regex("(?s)```.*?```"),
            " Fragment kodu znajduje się na ekranie. "
        )

        // Zachowanie opisów odnośników.

        text = text.replace(
            Regex("""!\[([^\]]*)\]\([^)]+\)"""),
            "${'$'}1"
        )

        text = text.replace(
            Regex("""\[([^\]]+)\]\([^)]+\)"""),
            "${'$'}1"
        )

        text = text.replace(
            Regex("""https?://\S+"""),
            "adres internetowy dostępny na ekranie"
        )

        // Usuwanie separatorów i nagłówków.

        text = text.replace(
            Regex("(?m)^[ \\t]*[-*_]{3,}[ \\t]*$"),
            ""
        )

        text = text.replace(
            Regex("(?m)^[ \\t]*#{1,6}[ \\t]+"),
            ""
        )

        text = text.replace(
            Regex("(?m)^[ \\t]*[-*+•▪◦][ \\t]+"),
            ""
        )

        text = text.replace(
            Regex("(?m)^[ \\t]*>+[ \\t]*"),
            ""
        )

        // Usuwanie formatowania tekstu.

        text = text.replace(
            Regex("""\*\*([^*\n]+)\*\*"""),
            "${'$'}1"
        )

        text = text.replace(
            Regex("""__([^_\n]+)__"""),
            "${'$'}1"
        )

        text = text.replace(
            Regex("""\*([^*\n]+)\*"""),
            "${'$'}1"
        )

        text = text.replace(
            Regex("""~~([^~\n]+)~~"""),
            "${'$'}1"
        )

        // Interpretacja podstawowych symboli.

        text = text.replace(
            Regex("""(?<=\d)\s*[×*]\s*(?=\d)"""),
            " razy "
        )

        text = text.replace(
            Regex("""(?<=\d)\s*\+\s*(?=\d)"""),
            " plus "
        )

        text = text.replace(
            Regex("""(?<=\d)\s*=\s*(?=\d)"""),
            " równa się "
        )

        text = text.replace(
            Regex("""(?<=\d)\s*%"""),
            " procent"
        )

        text = text.replace(
            Regex("""(?<=\d)\s*/\s*(?=\d)"""),
            " przez "
        )

        text = text.replace(
            "°C",
            " stopni Celsjusza"
        )

        text = text.replace(
            "°",
            " stopni"
        )

        text = text.replace(
            "²",
            " do kwadratu"
        )

        text = text.replace(
            "³",
            " do sześcianu"
        )

        // Usuwanie pozostałych znaczników.

        text = text.replace(
            Regex("""[*_`#~|•▪◦]+"""),
            " "
        )

        text = text.replace(
            Regex("""[\p{So}\p{Cf}]"""),
            " "
        )

        text = text.replace(
            Regex("[\\uFE0E\\uFE0F]"),
            ""
        )

        // Zachowanie naturalnej interpunkcji.

        text = text.replace(
            Regex("[ \\t]+"),
            " "
        )

        val lines = text.lines()

            .map {
                it.trim()
            }

            .filter {
                it.isNotBlank()
            }

        text = lines.joinToString("\n") {
            line ->

            if (
                line.last() in ".!?,;:"
            ) {

                line

            } else {

                "$line."
            }
        }

        text = text.replace(
            Regex("[ \\t]+([,.!?;:])"),
            "${'$'}1"
        )

        return text.trim()
    }
}

internal class ChatGptVoiceOutput(
    private val answer: String,
    private val timing: JarvisAiTiming? = null
) : SkillOutput {

    override fun getSpeechOutput(
        ctx: SkillContext
    ): String {

        val cleanAnswer =
            JarvisSpeechFormatter.clean(answer)

        if (cleanAnswer.isBlank()) {

            return "Odpowiedź znajduje się na ekranie."
        }

        return if (
            cleanAnswer.length <= 3500
        ) {

            cleanAnswer

        } else {

            val shortened =
                cleanAnswer.take(3400)
                    .substringBeforeLast(
                        ' ',
                        cleanAnswer.take(3400)
                    )

            shortened.trimEnd(
                '.', ',', ';', ':', '!', '?'
            ) +
                ". Pełna odpowiedź znajduje się na ekranie."
        }
    }

    @Composable
    override fun GraphicalOutput(
        ctx: SkillContext
    ) {

        Column {

            Headline(text = answer)

            timing?.let { result ->

                Text(

                    text = result.summary(),

                    style = MaterialTheme
                        .typography
                        .bodySmall,

                    color = MaterialTheme
                        .colorScheme
                        .onSurfaceVariant
                )
            }
        }
    }

    override fun getInteractionPlan(
        ctx: SkillContext
    ): InteractionPlan {

        return InteractionPlan.FinishInteraction
    }
}

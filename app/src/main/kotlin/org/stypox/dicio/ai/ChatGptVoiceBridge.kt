package org.stypox.dicio.ai

import android.os.Build
import androidx.compose.runtime.Composable
import kotlinx.coroutines.CancellationException
import org.dicio.skill.context.SkillContext
import org.dicio.skill.skill.InteractionPlan
import org.dicio.skill.skill.SkillOutput
import org.stypox.dicio.io.graphical.Headline

internal object ChatGptVoiceBridge {

    private val command = Regex(
        """^(?:jarvis\s*[,:\s]\s*)?zapytaj\s+(?:sztuczną\s+inteligencję|chat\s*gpt|a\s*i|ej\s*aj)(?=$|[\s,.:;?!])[\s,.:;?!]*(.*)$""",
        RegexOption.IGNORE_CASE
    )

    fun extractPrompt(input: String): String? {

        return command.matchEntire(input.trim())
            ?.groupValues
            ?.getOrNull(1)
            ?.trim()
    }

    suspend fun answer(
        ctx: SkillContext,
        prompt: String
    ): SkillOutput {

        if (prompt.isBlank()) {

            return ChatGptVoiceOutput(
                "O co mam zapytać, Panie Rudzki?"
            )
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {

            return ChatGptVoiceOutput(
                "Ten system nie obsługuje integracji AI."
            )
        }

        return try {

            val context = ctx.android.applicationContext

            val models = ChatGptModelCatalog.load(context)

            val model = models.firstOrNull()
                ?: return ChatGptVoiceOutput(
                    "Nie znaleziono dostępnego modelu AI."
                )

            val response = ChatGptResponsesClient.ask(
                context = context,
                model = model.slug,
                prompt = prompt
            )

            ChatGptVoiceOutput(response)

        } catch (e: CancellationException) {

            throw e

        } catch (_: ChatGptSessionManager.SessionUnavailable) {

            ChatGptVoiceOutput(
                "Panie Rudzki, proszę sprawdzić " +
                "połączenie z kontem ChatGPT."
            )

        } catch (_: Exception) {

            ChatGptVoiceOutput(
                "Panie Rudzki, nie udało się " +
                "uzyskać odpowiedzi od modelu AI."
            )
        }
    }
}

internal class ChatGptVoiceOutput(
    private val answer: String
) : SkillOutput {

    override fun getSpeechOutput(
        ctx: SkillContext
    ): String {

        return if (answer.length <= 3500) {
            answer
        } else {
            answer.take(3400) +
                ". Pełna odpowiedź znajduje się na ekranie."
        }
    }

    @Composable
    override fun GraphicalOutput(
        ctx: SkillContext
    ) {
        Headline(text = answer)
    }

    override fun getInteractionPlan(
        ctx: SkillContext
    ): InteractionPlan {

        return InteractionPlan.FinishInteraction
    }
}

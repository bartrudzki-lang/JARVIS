
package org.stypox.dicio.eval

import android.os.Build
import android.util.Log
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.dicio.skill.skill.AlwaysBestScore
import org.dicio.skill.skill.InteractionPlan
import org.dicio.skill.skill.Permission
import org.dicio.skill.skill.SkillOutput
import org.dicio.skill.standard.util.MatchHelper
import org.stypox.dicio.MainActivity
import org.stypox.dicio.ai.ChatGptVoiceBridge
import org.stypox.dicio.di.SkillContextInternal
import org.stypox.dicio.di.SttInputDeviceWrapper
import org.stypox.dicio.io.graphical.ErrorSkillOutput
import org.stypox.dicio.io.graphical.MissingPermissionsSkillOutput
import org.stypox.dicio.io.input.InputEvent
import org.stypox.dicio.io.input.SttState
import org.stypox.dicio.sentences.Sentences
import org.stypox.dicio.skills.current_time.CurrentTimeSkill
import org.stypox.dicio.skills.flashlight.FlashlightSkill
import org.stypox.dicio.skills.fallback.text.TextFallbackSkill
import org.stypox.dicio.ui.home.Interaction
import org.stypox.dicio.ui.home.InteractionLog
import org.stypox.dicio.ui.home.PendingQuestion
import org.stypox.dicio.ui.home.QuestionAnswer
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Singleton

interface SkillEvaluator {

    val state: StateFlow<InteractionLog>

    var permissionRequester:
        suspend (List<Permission>) -> Boolean

    fun processInputEvent(event: InputEvent)

    fun endVoiceConversation() {}
}

class SkillEvaluatorImpl(
    private val skillContext: SkillContextInternal,
    private val skillHandler: SkillHandler,
    private val sttInputDevice: SttInputDeviceWrapper
) : SkillEvaluator {

    private val scope =
        CoroutineScope(Dispatchers.Default)

    private val evaluating =
        AtomicBoolean(false)

    private val conversationGeneration =
        AtomicLong(0L)

    private val feedbackIndex =
        AtomicLong(0L)

    private val farewellIndex =
        AtomicLong(0L)

    private val skillRanker: SkillRanker
        get() = skillHandler.skillRanker.value

    private val _state = MutableStateFlow(
        InteractionLog(
            interactions = listOf(),
            pendingQuestion = null
        )
    )

    override val state:
        StateFlow<InteractionLog> = _state

    override var permissionRequester:
        suspend (List<Permission>) -> Boolean = { false }

    override fun endVoiceConversation() {

        finishVoiceConversation(false)
    }

    private fun finishVoiceConversation(
        announce: Boolean
    ) {

        val generation =
            conversationGeneration.incrementAndGet()

        scope.launch(Dispatchers.Main) {

            if (
                conversationGeneration.get() != generation
            ) {
                return@launch
            }

            sttInputDevice.stopListening()

            skillContext.speechOutputDevice
                .stopSpeaking()

            _state.value = _state.value.copy(
                pendingQuestion = null
            )

            if (!evaluating.get()) {
                skillRanker.removeAllBatches()
            }

            if (
                announce &&
                MainActivity.isInForeground > 0 &&
                conversationGeneration.get() == generation
            ) {

                val index = (
                    farewellIndex.getAndIncrement() %
                        FAREWELL_MESSAGES.size
                ).toInt()

                skillContext.speechOutputDevice
                    .speak(FAREWELL_MESSAGES[index])
            }
        }
    }

    override fun processInputEvent(
        event: InputEvent
    ) {

        if (event is InputEvent.Final) {

            if (isEndConversationEvent(event)) {

                finishVoiceConversation(
                    announce = event.isVoice
                )

                return
            }

            if (
                !evaluating.compareAndSet(false, true)
            ) {
                return
            }

            val generation =
                conversationGeneration.incrementAndGet()

            scope.launch {

                var answered = false

                try {

                    answered =
                        suspendProcessInputEvent(
                            event,
                            generation
                        )

                } finally {

                    evaluating.set(false)
                }

                if (answered && event.isVoice) {

                    scheduleMicrophoneRestart(
                        generation
                    )
                }
            }

        } else {

            if (
                event is InputEvent.None ||
                event is InputEvent.Error
            ) {

                conversationGeneration
                    .incrementAndGet()
            }

            scope.launch {

                if (!evaluating.get()) {

                    suspendProcessInputEvent(
                        event,
                        conversationGeneration.get()
                    )
                }
            }
        }
    }

    private fun scheduleMicrophoneRestart(
        generation: Long
    ) {

        scope.launch(Dispatchers.Main) {

            if (
                conversationGeneration.get() !=
                    generation ||
                MainActivity.isInForeground <= 0
            ) {
                return@launch
            }

            skillContext.speechOutputDevice
                .runWhenFinishedSpeaking {

                    scope.launch(Dispatchers.Main) {

                        delay(350L)

                        if (
                            conversationGeneration.get() !=
                                generation ||
                            MainActivity.isInForeground <= 0 ||
                            evaluating.get() ||
                            skillContext.speechOutputDevice
                                .isSpeaking ||
                            sttInputDevice.uiState.value !=
                                SttState.Loaded
                        ) {
                            return@launch
                        }

                        sttInputDevice.tryLoad(
                            this@SkillEvaluatorImpl::
                                processInputEvent
                        )
                    }
                }
        }
    }

    private suspend fun suspendProcessInputEvent(
        event: InputEvent,
        generation: Long
    ): Boolean {

        when (event) {

            is InputEvent.Error -> {

                addErrorInteractionFromPending(
                    event.throwable
                )
            }

            is InputEvent.Final -> {

                val utterances =
                    event.utterances
                        .map { it.first.trim() }
                        .filter { it.isNotBlank() }
                        .distinct()
                        .take(5)

                val input =
                    utterances.firstOrNull()

                if (input.isNullOrBlank()) {

                    _state.value =
                        _state.value.copy(
                            pendingQuestion = null
                        )

                    return false
                }

                _state.value =
                    _state.value.copy(

                        pendingQuestion =
                            PendingQuestion(

                                userInput = input,

                                continuesLastInteraction =
                                    skillRanker.hasAnyBatches(),

                                skillBeingEvaluated = null
                            )
                    )

                return evaluateMatchingSkill(
                    utterances = utterances,
                    generation = generation,
                    isVoice = event.isVoice
                )
            }

            InputEvent.None -> {

                _state.value =
                    _state.value.copy(
                        pendingQuestion = null
                    )
            }

            is InputEvent.Partial -> {

                _state.value =
                    _state.value.copy(

                        pendingQuestion =
                            PendingQuestion(

                                userInput = event.utterance,

                                continuesLastInteraction =
                                    skillRanker.hasAnyBatches(),

                                skillBeingEvaluated = null
                            )
                    )
            }
        }

        return false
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
                Regex(
                    "^(?:jarvis|dżarwis|dżarvis)[,.:;]?\\s+"
                ),
                ""
            )
    }

    private fun normalizeEndCommand(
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

            .replaceFirst(
                Regex("^prosze\\s+"),
                ""
            )

            .replace(
                Regex("\\s+prosze$"),
                ""
            )

            .trim()
    }

    private fun isEndConversationCommand(
        input: String
    ): Boolean {

        return normalizeEndCommand(input)
            .replace(" ", "") in END_COMMANDS
    }

    private fun isEndConversationEvent(
        event: InputEvent.Final
    ): Boolean {

        val primary =
            event.utterances.firstOrNull()?.first
                ?: return false

        if (isEndConversationCommand(primary)) {
            return true
        }

        if (!event.isVoice) {
            return false
        }

        val normalized =
            normalizeEndCommand(primary)

        val words =
            normalized.split(" ")
                .filter { it.isNotBlank() }

        if (
            words.size > 5 ||
            words.any {
                it in setOf(
                    "nie",
                    "jesli",
                    "gdy",
                    "dlaczego",
                    "czy",
                    "kiedy",
                    "jak"
                )
            }
        ) {
            return false
        }

        val looksLikeEndCommand =
            words.any {

                it.startsWith("koncz") ||
                    it.startsWith("zakoncz") ||
                    it.startsWith("koniec") ||
                    it.startsWith("rozmow") ||
                    it.startsWith("zegnaj")
            }

        if (!looksLikeEndCommand) {
            return false
        }

        return event.utterances
            .drop(1)
            .take(2)
            .any {
                isEndConversationCommand(it.first)
            }
    }

    private fun directLocalSkill(
        input: String
    ): SkillWithResult<*>? {

        val command =
            normalize(input)

        val enabled =
            skillHandler.enabledSkillsInfo
                .value.orEmpty()

        return when (command) {

            "która godzina",
            "która jest godzina",
            "jaka jest godzina",
            "podaj godzinę",
            "jaki mamy czas",
            "ktora godzina",
            "podaj godzine" -> {

                val skill = enabled

                    .firstOrNull {
                        it.id == "current_time"
                    }

                    ?.build(skillContext)
                    as? CurrentTimeSkill

                skill?.let {

                    SkillWithResult<Sentences.CurrentTime>(
                        it,
                        AlwaysBestScore,
                        Sentences.CurrentTime.Query
                    )
                }
            }

            "włącz latarkę",
            "zapal latarkę",
            "uruchom latarkę",
            "wyłącz latarkę",
            "zgaś latarkę",
            "wlacz latarke",
            "wylacz latarke" -> {

                if (
                    Build.VERSION.SDK_INT <
                    Build.VERSION_CODES.M
                ) {
                    return null
                }

                val skill = enabled

                    .firstOrNull {
                        it.id == "flashlight"
                    }

                    ?.build(skillContext)
                    as? FlashlightSkill

                val turnOff = command in setOf(

                    "wyłącz latarkę",
                    "zgaś latarkę",
                    "wylacz latarke"
                )

                val action: Sentences.Flashlight =
                    if (turnOff) {

                        Sentences.Flashlight.TurnOff

                    } else {

                        Sentences.Flashlight.TurnOn
                    }

                skill?.let {

                    SkillWithResult<Sentences.Flashlight>(
                        it,
                        AlwaysBestScore,
                        action
                    )
                }
            }

            else -> null
        }
    }

    private suspend fun answerWithFeedback(
        prompt: String,
        alternatives: List<String>,
        generation: Long,
        isVoice: Boolean
    ): SkillOutput = coroutineScope {

        val feedbackJob =
            if (isVoice && prompt.isNotBlank()) {

                launch(Dispatchers.Main) {

                    delay(ANALYSIS_FEEDBACK_DELAY)

                    if (
                        conversationGeneration.get() !=
                            generation ||
                        !evaluating.get() ||
                        MainActivity.isInForeground <= 0 ||
                        sttInputDevice.uiState.value !=
                            SttState.Loaded ||
                        skillContext.speechOutputDevice
                            .isSpeaking
                    ) {
                        return@launch
                    }

                    val index = (
                        feedbackIndex.getAndIncrement() %
                            ANALYSIS_MESSAGES.size
                    ).toInt()

                    try {

                        skillContext.speechOutputDevice
                            .speak(ANALYSIS_MESSAGES[index])

                        Log.d(
                            TAG,
                            "Analysis feedback played"
                        )

                    } catch (e: Exception) {

                        Log.w(
                            TAG,
                            "Analysis feedback unavailable",
                            e
                        )
                    }
                }

            } else {

                null
            }

        try {

            ChatGptVoiceBridge.answer(
                ctx = skillContext,
                prompt = prompt,
                alternatives = alternatives.take(4)
            )

        } finally {

            feedbackJob?.cancelAndJoin()
        }
    }

    private suspend fun evaluateMatchingSkill(
        utterances: List<String>,
        generation: Long,
        isVoice: Boolean
    ): Boolean {

        val input =
            utterances.firstOrNull()
                ?: return false

        val aiPrompt =
            ChatGptVoiceBridge.extractPrompt(input)

        if (aiPrompt != null) {

            val alternatives =
                utterances.drop(1).map {

                    ChatGptVoiceBridge.extractPrompt(it)
                        ?: it
                }

            return evaluateAiCommand(
                originalInput = input,
                prompt = aiPrompt,
                alternatives = alternatives,
                generation = generation,
                isVoice = isVoice
            )
        }

        val (chosenInput, chosenSkill) = try {

            val direct =
                directLocalSkill(input)

            if (direct != null) {

                skillRanker.removeAllBatches()

                Pair(input, direct)

            } else {

                utterances.firstNotNullOfOrNull { text ->

                    skillContext.standardMatchHelper =
                        MatchHelper(
                            skillContext.parserFormatter,
                            text
                        )

                    skillRanker.getBest(
                        skillContext,
                        text
                    )?.let { result ->

                        Pair(text, result)
                    }

                } ?: Pair(

                    input,

                    skillRanker.getFallbackSkill(
                        skillContext,
                        input
                    )
                )
            }

        } catch (e: CancellationException) {

            throw e

        } catch (throwable: Throwable) {

            addErrorInteractionFromPending(
                throwable
            )

            return false

        } finally {

            skillContext.standardMatchHelper = null
        }

        val skillInfo =
            chosenSkill.skill.correspondingSkillInfo

        _state.value = _state.value.copy(

            pendingQuestion =
                PendingQuestion(

                    userInput = chosenInput,

                    continuesLastInteraction =
                        skillRanker.hasAnyBatches(),

                    skillBeingEvaluated =
                        skillInfo
                )
        )

        try {

            val permissions =
                skillInfo.neededPermissions

            if (
                permissions.isNotEmpty() &&
                !permissionRequester(permissions)
            ) {

                addInteractionFromPending(
                    MissingPermissionsSkillOutput(
                        skillInfo
                    )
                )

                return false
            }

            skillContext.previousOutput =
                _state.value.interactions
                    .lastOrNull()
                    ?.questionsAnswers
                    ?.lastOrNull()
                    ?.answer

            val output =
                if (
                    chosenSkill.skill
                        is TextFallbackSkill
                ) {

                    answerWithFeedback(
                        prompt = chosenInput,

                        alternatives =
                            utterances
                                .filter {
                                    it != chosenInput
                                }
                                .take(4),

                        generation = generation,

                        isVoice = isVoice
                    )

                } else {

                    chosenSkill.generateOutput(
                        skillContext
                    )
                }

            if (
                conversationGeneration.get() !=
                    generation
            ) {

                skillRanker.removeAllBatches()

                return false
            }

            val interactionPlan =
                output.getInteractionPlan(
                    skillContext
                )

            addInteractionFromPending(output)

            when (interactionPlan) {

                InteractionPlan.FinishInteraction -> {

                    skillRanker.removeAllBatches()
                }

                is InteractionPlan.FinishSubInteraction -> {

                    skillRanker.removeTopBatch()
                }

                is InteractionPlan.Continue -> {
                }

                is InteractionPlan.StartSubInteraction -> {

                    skillRanker.addBatchToTop(
                        interactionPlan.nextSkills
                    )
                }

                is InteractionPlan.ReplaceSubInteraction -> {

                    skillRanker.removeTopBatch()

                    skillRanker.addBatchToTop(
                        interactionPlan.nextSkills
                    )
                }
            }

            return speakOutput(
                output,
                generation
            )

        } catch (e: CancellationException) {

            throw e

        } catch (throwable: Throwable) {

            addErrorInteractionFromPending(
                throwable
            )

            return false
        }
    }

    private suspend fun evaluateAiCommand(
        originalInput: String,
        prompt: String,
        alternatives: List<String> = emptyList(),
        generation: Long,
        isVoice: Boolean
    ): Boolean {

        skillRanker.removeAllBatches()

        _state.value =
            _state.value.copy(

                pendingQuestion =
                    PendingQuestion(

                        userInput = originalInput,

                        continuesLastInteraction = false,

                        skillBeingEvaluated = null
                    )
            )

        try {

            val output =
                answerWithFeedback(
                    prompt = prompt,
                    alternatives = alternatives,
                    generation = generation,
                    isVoice = isVoice
                )

            if (
                conversationGeneration.get() !=
                    generation
            ) {

                return false
            }

            addInteractionFromPending(output)

            return speakOutput(
                output,
                generation
            )

        } catch (e: CancellationException) {

            throw e

        } catch (throwable: Throwable) {

            addErrorInteractionFromPending(
                throwable
            )

            return false
        }
    }

    private suspend fun speakOutput(
        output: SkillOutput,
        generation: Long
    ): Boolean {

        val speech =
            output.getSpeechOutput(
                skillContext
            )

        if (speech.isBlank()) {

            return false
        }

        return withContext(Dispatchers.Main) {

            if (
                conversationGeneration.get() !=
                    generation
            ) {
                return@withContext false
            }

            skillContext.speechOutputDevice
                .speak(speech)

            true
        }
    }

    private fun addErrorInteractionFromPending(
        throwable: Throwable
    ) {

        Log.e(
            TAG,
            "Error while evaluating skills",
            throwable
        )

        addInteractionFromPending(
            ErrorSkillOutput(
                throwable,
                true
            )
        )
    }

    private fun addInteractionFromPending(
        skillOutput: SkillOutput
    ) {

        val log = _state.value

        val pendingUserInput =
            log.pendingQuestion?.userInput

        val pendingContinuesLastInteraction =
            log.pendingQuestion
                ?.continuesLastInteraction
                ?: skillRanker.hasAnyBatches()

        val pendingSkill =
            log.pendingQuestion?.skillBeingEvaluated

        val questionAnswer =
            QuestionAnswer(
                pendingUserInput,
                skillOutput
            )

        _state.value = log.copy(

            interactions =
                log.interactions
                    .toMutableList()
                    .also { inters ->

                        if (
                            pendingContinuesLastInteraction &&
                            inters.isNotEmpty()
                        ) {

                            val last =
                                inters.size - 1

                            inters[last] =
                                inters[last].let { interaction ->

                                    interaction.copy(

                                        questionsAnswers =
                                            interaction
                                                .questionsAnswers
                                                .toMutableList()
                                                .apply {
                                                    add(questionAnswer)
                                                }
                                    )
                                }

                        } else {

                            inters.add(

                                Interaction(

                                    skill = pendingSkill,

                                    questionsAnswers =
                                        listOf(questionAnswer)
                                )
                            )
                        }
                    },

            pendingQuestion = null
        )
    }

    companion object {

        val TAG =
            SkillEvaluator::class.simpleName

        private const val ANALYSIS_FEEDBACK_DELAY =
            2000L

        private val ANALYSIS_MESSAGES = listOf(

            "Przyjąłem pytanie, proszę pana.",

            "Analizuję pytanie.",

            "Przygotowuję odpowiedź."
        )

        private val FAREWELL_MESSAGES = listOf(

            "Rozumiem. Pozostaję w gotowości.",

            "Dziękuję za rozmowę.",

            "Oczywiście, proszę pana.",

            "Do usłyszenia.",

            "Jestem do dyspozycji."
        )

        private val END_COMMANDS = setOf(

            "koncze rozmowe",
            "konczymy rozmowe",
            "zakoncz rozmowe",
            "zakonczyc rozmowe",
            "zakonczymy rozmowe",
            "koniec rozmowy",
            "to koniec rozmowy",
            "przestan sluchac",
            "zakoncz nasluchiwanie",
            "wylacz mikrofon",
            "koncze konwersacje",
            "zakoncz konwersacje",
            "koniec konwersacji",
            "dziekuje koncze rozmowe",
            "dziekuje zakoncz rozmowe",
            "dziekuje za rozmowe",
            "dobra konczymy",
            "dobra koniec rozmowy",
            "okej koniec rozmowy",
            "ok koniec rozmowy",
            "do widzenia",
            "do uslyszenia",
            "dziekuje do widzenia",
            "dziekuje do uslyszenia",
            "na razie",
            "zegnaj",
            "dobranoc"

        ).map {
            it.replace(" ", "")
        }.toSet()
    }
}

@Module
@InstallIn(SingletonComponent::class)
class SkillEvaluatorModule {

    @Provides
    @Singleton
    fun provideSkillEvaluator(
        skillContext: SkillContextInternal,
        skillHandler: SkillHandler,
        sttInputDevice: SttInputDeviceWrapper
    ): SkillEvaluator {

        return SkillEvaluatorImpl(
            skillContext,
            skillHandler,
            sttInputDevice
        )
    }
}

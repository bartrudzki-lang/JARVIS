package org.stypox.dicio.eval

import android.util.Log
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.dicio.skill.skill.InteractionPlan
import org.dicio.skill.skill.Permission
import org.dicio.skill.skill.SkillOutput
import org.dicio.skill.standard.util.MatchHelper
import org.stypox.dicio.ai.ChatGptVoiceBridge
import org.stypox.dicio.di.SkillContextInternal
import org.stypox.dicio.di.SttInputDeviceWrapper
import org.stypox.dicio.io.graphical.ErrorSkillOutput
import org.stypox.dicio.io.graphical.MissingPermissionsSkillOutput
import org.stypox.dicio.io.input.InputEvent
import org.stypox.dicio.ui.home.Interaction
import org.stypox.dicio.ui.home.InteractionLog
import org.stypox.dicio.ui.home.PendingQuestion
import org.stypox.dicio.ui.home.QuestionAnswer
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Singleton

interface SkillEvaluator {

    val state: StateFlow<InteractionLog>

    var permissionRequester:
        suspend (List<Permission>) -> Boolean

    fun processInputEvent(event: InputEvent)
}

class SkillEvaluatorImpl(
    private val skillContext: SkillContextInternal,
    private val skillHandler: SkillHandler,
    private val sttInputDevice: SttInputDeviceWrapper,
) : SkillEvaluator {

    private val scope = CoroutineScope(Dispatchers.Default)

    private val evaluating = AtomicBoolean(false)

    private val skillRanker: SkillRanker
        get() = skillHandler.skillRanker.value

    private val _state = MutableStateFlow(
        InteractionLog(
            interactions = listOf(),
            pendingQuestion = null,
        )
    )

    override val state: StateFlow<InteractionLog> = _state

    override var permissionRequester:
        suspend (List<Permission>) -> Boolean = { false }

    override fun processInputEvent(event: InputEvent) {

        if (event is InputEvent.Final) {

            if (!evaluating.compareAndSet(false, true)) {
                return
            }

            scope.launch {
                try {
                    suspendProcessInputEvent(event)
                } finally {
                    evaluating.set(false)
                }
            }

        } else {

            scope.launch {
                if (!evaluating.get()) {
                    suspendProcessInputEvent(event)
                }
            }
        }
    }

    private suspend fun suspendProcessInputEvent(
        event: InputEvent
    ) {

        when (event) {

            is InputEvent.Error -> {
                addErrorInteractionFromPending(
                    event.throwable
                )
            }

            is InputEvent.Final -> {

                val input = event.utterances
                    .firstOrNull()?.first

                if (input.isNullOrBlank()) {
                    _state.value = _state.value.copy(
                        pendingQuestion = null
                    )
                    return
                }

                _state.value = _state.value.copy(
                    pendingQuestion = PendingQuestion(
                        userInput = input,
                        continuesLastInteraction =
                            skillRanker.hasAnyBatches(),
                        skillBeingEvaluated = null,
                    )
                )

                evaluateMatchingSkill(
                    event.utterances.map { it.first }
                )
            }

            InputEvent.None -> {

                _state.value = _state.value.copy(
                    pendingQuestion = null
                )
            }

            is InputEvent.Partial -> {

                _state.value = _state.value.copy(
                    pendingQuestion = PendingQuestion(
                        userInput = event.utterance,
                        continuesLastInteraction =
                            skillRanker.hasAnyBatches(),
                        skillBeingEvaluated = null,
                    )
                )
            }
        }
    }

    private suspend fun evaluateMatchingSkill(
        utterances: List<String>
    ) {

        val input = utterances.firstOrNull() ?: return

        val aiPrompt =
            ChatGptVoiceBridge.extractPrompt(input)

        if (aiPrompt != null) {

            evaluateAiCommand(input, aiPrompt)
            return
        }

        package org.stypox.dicio.skills.fallback.text

import org.dicio.skill.context.SkillContext
import org.dicio.skill.skill.SkillInfo
import org.dicio.skill.skill.SkillOutput
import org.stypox.dicio.ai.ChatGptVoiceBridge
import org.stypox.dicio.util.RecognizeEverythingSkill

class TextFallbackSkill(
    correspondingSkillInfo: SkillInfo
) : RecognizeEverythingSkill(correspondingSkillInfo) {

    override suspend fun generateOutput(
        ctx: SkillContext,
        inputData: String
    ): SkillOutput {

        val input = inputData.trim()

        if (input.isBlank()) {
            return TextFallbackOutput(
                askToRepeat = true
            )
        }

        val prompt =
            ChatGptVoiceBridge.extractPrompt(input)
                ?: input

        return ChatGptVoiceBridge.answer(
            ctx = ctx,
            prompt = prompt
        )
    }
}

                skillContext.standardMatchHelper =
                    MatchHelper(
                        skillContext.parserFormatter,
                        text
                    )

                skillRanker.getBest(
                    skillContext,
                    text
                )?.let { skillWithResult ->

                    Pair(text, skillWithResult)
                }

            } ?: Pair(
                input,
                skillRanker.getFallbackSkill(
                    skillContext,
                    input
                )
            )

        } catch (e: CancellationException) {

            throw e

        } catch (throwable: Throwable) {

            addErrorInteractionFromPending(throwable)
            return

        } finally {

            skillContext.standardMatchHelper = null
        }

        val skillInfo =
            chosenSkill.skill.correspondingSkillInfo

        _state.value = _state.value.copy(
            pendingQuestion = PendingQuestion(
                userInput = chosenInput,
                continuesLastInteraction =
                    skillRanker.hasAnyBatches(),
                skillBeingEvaluated = skillInfo,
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

                return
            }

            skillContext.previousOutput =
                _state.value.interactions
                    .lastOrNull()
                    ?.questionsAnswers
                    ?.lastOrNull()
                    ?.answer

            val output =
                chosenSkill.generateOutput(skillContext)

            val interactionPlan =
                output.getInteractionPlan(skillContext)

            addInteractionFromPending(output)

            speakOutput(output)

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

            if (interactionPlan.reopenMicrophone) {

                skillContext.speechOutputDevice
                    .runWhenFinishedSpeaking {

                        sttInputDevice.tryLoad(
                            this::processInputEvent
                        )
                    }
            }

        } catch (e: CancellationException) {

            throw e

        } catch (throwable: Throwable) {

            addErrorInteractionFromPending(throwable)
        }
    }

    private suspend fun evaluateAiCommand(
        originalInput: String,
        prompt: String
    ) {

        skillRanker.removeAllBatches()

        _state.value = _state.value.copy(
            pendingQuestion = PendingQuestion(
                userInput = originalInput,
                continuesLastInteraction = false,
                skillBeingEvaluated = null,
            )
        )

        try {

            val output =
                ChatGptVoiceBridge.answer(
                    skillContext,
                    prompt
                )

            addInteractionFromPending(output)

            speakOutput(output)

        } catch (e: CancellationException) {

            throw e

        } catch (throwable: Throwable) {

            addErrorInteractionFromPending(throwable)
        }
    }

    private suspend fun speakOutput(
        output: SkillOutput
    ) {

        val speech =
            output.getSpeechOutput(skillContext)

        if (speech.isNotBlank()) {

            withContext(Dispatchers.Main) {

                skillContext.speechOutputDevice
                    .speak(speech)
            }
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
            ErrorSkillOutput(throwable, true)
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
                log.interactions.toMutableList()
                    .also { inters ->

                        if (
                            pendingContinuesLastInteraction &&
                            inters.isNotEmpty()
                        ) {

                            val last = inters.size - 1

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

            pendingQuestion = null,
        )
    }

    companion object {

        val TAG =
            SkillEvaluator::class.simpleName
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
        sttInputDevice: SttInputDeviceWrapper,
    ): SkillEvaluator {

        return SkillEvaluatorImpl(
            skillContext,
            skillHandler,
            sttInputDevice
        )
    }
}

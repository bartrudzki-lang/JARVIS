package org.stypox.dicio

import android.Manifest
import android.content.Intent
import android.content.Intent.ACTION_ASSIST
import android.content.Intent.ACTION_VOICE_COMMAND
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import dev.shreyaspatil.permissionFlow.PermissionFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.stypox.dicio.di.SpeechOutputDeviceWrapper
import org.stypox.dicio.di.SttInputDeviceWrapper
import org.stypox.dicio.di.WakeDeviceWrapper
import org.stypox.dicio.eval.SkillEvaluator
import org.stypox.dicio.io.wake.WakeService
import org.stypox.dicio.io.wake.WakeState.Loaded
import org.stypox.dicio.io.wake.WakeState.Loading
import org.stypox.dicio.io.wake.WakeState.NotLoaded
import org.stypox.dicio.ui.home.wakeWordPermissions
import org.stypox.dicio.ui.nav.Navigation
import org.stypox.dicio.util.BaseActivity
import java.time.Instant
import java.util.Calendar
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : BaseActivity() {

    @Inject
    lateinit var skillEvaluator: SkillEvaluator

    @Inject
    lateinit var sttInputDevice: SttInputDeviceWrapper

    @Inject
    lateinit var wakeDevice: WakeDeviceWrapper

    @Inject
    lateinit var speechOutputDevice: SpeechOutputDeviceWrapper

    private var sttPermissionJob: Job? = null
    private var wakeServiceJob: Job? = null
    private var greetingJob: Job? = null

    private var nextAssistAllowed = Instant.MIN

    private fun createGreeting(): String {

        val hour = Calendar.getInstance()
            .get(Calendar.HOUR_OF_DAY)

        val greeting = when (hour) {

            in 5..17 -> "Dzień dobry"

            else -> "Dobry wieczór"
        }

        val greetings = listOf(

            "$greeting, panie Rudzki. " +
                "Jestem do dyspozycji.",

            "$greeting, proszę pana. " +
                "W czym mogę pomóc?",

            "Miło znów pana słyszeć. " +
                "Od czego zaczynamy?",

            "Jestem gotowy do pracy.",

            "Do usług, proszę pana.",

            "Słucham. Czym się dzisiaj zajmiemy?",

            "$greeting. " +
                "W czym mogę dzisiaj pomóc?",

            "Jestem do dyspozycji. " +
                "Jakie mamy dzisiaj zadania?",

            "$greeting, proszę pana. " +
                "Czekam na polecenia.",

            "Do dyspozycji, panie Rudzki."
        )

        val preferences = getSharedPreferences(
            "jarvis_greetings",
            MODE_PRIVATE
        )

        val previousIndex = preferences.getInt(
            "last_greeting",
            -1
        )

        val available = greetings.indices
            .filter { it != previousIndex }

        val selectedIndex = available.random()

        preferences.edit()
            .putInt(
                "last_greeting",
                selectedIndex
            )
            .apply()

        return greetings[selectedIndex]
    }

    private fun greetOnLaunch() {

        greetingJob?.cancel()

        greetingJob = lifecycleScope.launch {

            withTimeoutOrNull(10_000L) {

                speechOutputDevice.speakWhenReady(
                    createGreeting()
                )
            }
        }
    }

    private fun onAssistIntentReceived() {

        val now = Instant.now()

        if (nextAssistAllowed < now) {

            nextAssistAllowed =
                now.plusMillis(
                    INTENT_BACKOFF_MILLIS
                )

            Log.d(
                TAG,
                "Received assist intent"
            )

            sttInputDevice.tryLoad(
                skillEvaluator::processInputEvent
            )

        } else {

            Log.w(
                TAG,
                "Ignoring duplicate assist intent"
            )
        }
    }

    private fun handleWakeWordTurnOnScreen(
        intent: Intent?
    ) {

        if (
            Build.VERSION.SDK_INT >=
                Build.VERSION_CODES.O_MR1 &&
                intent?.action == ACTION_WAKE_WORD
        ) {

            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }

        WakeService.cancelTriggeredNotification(
            this
        )
    }

    override fun onNewIntent(intent: Intent) {

        super.onNewIntent(intent)

        handleWakeWordTurnOnScreen(intent)

        if (isAssistIntent(intent)) {

            greetingJob?.cancel()

            onAssistIntentReceived()

        } else if (
            intent.action == ACTION_WAKE_WORD
        ) {

            greetingJob?.cancel()

        } else if (
            intent.action == Intent.ACTION_MAIN
        ) {

            greetOnLaunch()
        }
    }

    override fun onStart() {

        isInForeground += 1

        super.onStart()
    }

    override fun onStop() {

        greetingJob?.cancel()

        isInForeground =
            (isInForeground - 1)
                .coerceAtLeast(0)

        if (isInForeground == 0) {

            skillEvaluator.endVoiceConversation()
        }

        super.onStop()

        if (
            Build.VERSION.SDK_INT >=
                Build.VERSION_CODES.O_MR1
        ) {

            setShowWhenLocked(false)
            setTurnScreenOn(false)
        }
    }

    override fun onCreate(
        savedInstanceState: Bundle?
    ) {

        super.onCreate(savedInstanceState)

        isCreated += 1

        handleWakeWordTurnOnScreen(intent)

        if (isAssistIntent(intent)) {

            onAssistIntentReceived()

        } else if (
            intent.action != ACTION_WAKE_WORD
        ) {

            sttInputDevice.tryLoad(null)
        }

        WakeService.start(this)

        wakeServiceJob?.cancel()

        wakeServiceJob = lifecycleScope.launch {

            wakeDevice.state

                .map {

                    it == NotLoaded ||
                        it == Loading ||
                        it == Loaded
                }

                .combine(

                    PermissionFlow.getInstance()
                        .getMultiplePermissionState(
                            *wakeWordPermissions
                        )

                ) { wakeState, permGranted ->

                    wakeState &&
                        permGranted.allGranted
                }

                .distinctUntilChanged()

                .filter { it }

                .collect {

                    WakeService.start(
                        this@MainActivity
                    )
                }
        }

        sttPermissionJob?.cancel()

        sttPermissionJob = lifecycleScope.launch {

            PermissionFlow.getInstance()

                .getPermissionState(
                    Manifest.permission.RECORD_AUDIO
                )

                .drop(1)

                .filter { it.isGranted }

                .collect {

                    sttInputDevice.tryLoad(null)
                }
        }

        composeSetContent {

            Surface(

                modifier =
                    Modifier.fillMaxSize(),

                color =
                    MaterialTheme.colorScheme.background

            ) {

                Box(

                    modifier =
                        Modifier.safeDrawingPadding()

                ) {

                    Navigation()
                }
            }
        }

        if (
            savedInstanceState == null &&
            intent.action == Intent.ACTION_MAIN
        ) {

            greetOnLaunch()
        }
    }

    override fun onDestroy() {

        greetingJob?.cancel()

        if (isInForeground == 0) {

            skillEvaluator.endVoiceConversation()
        }

        sttInputDevice
            .reinitializeToReleaseResources()

        isCreated =
            (isCreated - 1)
                .coerceAtLeast(0)

        super.onDestroy()
    }

    companion object {

        private const val INTENT_BACKOFF_MILLIS = 100L

        private val TAG =
            MainActivity::class.simpleName

        const val ACTION_WAKE_WORD =
            "org.stypox.dicio.MainActivity.ACTION_WAKE_WORD"

        @Volatile
        var isInForeground: Int = 0
            private set

        @Volatile
        var isCreated: Int = 0
            private set

        private fun isAssistIntent(
            intent: Intent?
        ): Boolean {

            return when (intent?.action) {

                ACTION_ASSIST,
                ACTION_VOICE_COMMAND -> true

                else -> false
            }
        }
    }
}

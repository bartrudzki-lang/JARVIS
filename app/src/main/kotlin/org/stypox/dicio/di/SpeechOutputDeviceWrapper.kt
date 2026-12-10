package org.stypox.dicio.di

import android.content.Context
import android.os.Build
import android.util.Log
import android.widget.Toast
import androidx.datastore.core.DataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.dicio.skill.context.SpeechOutputDevice
import org.stypox.dicio.io.speech.GeminiSpeechDevice
import org.stypox.dicio.io.speech.NothingSpeechDevice
import org.stypox.dicio.io.speech.SnackbarSpeechDevice
import org.stypox.dicio.io.speech.ToastSpeechDevice
import org.stypox.dicio.settings.datastore.SpeechOutputDevice.SPEECH_OUTPUT_DEVICE_ANDROID_TTS
import org.stypox.dicio.settings.datastore.SpeechOutputDevice.SPEECH_OUTPUT_DEVICE_NOTHING
import org.stypox.dicio.settings.datastore.SpeechOutputDevice.SPEECH_OUTPUT_DEVICE_SNACKBAR
import org.stypox.dicio.settings.datastore.SpeechOutputDevice.SPEECH_OUTPUT_DEVICE_TOAST
import org.stypox.dicio.settings.datastore.SpeechOutputDevice.SPEECH_OUTPUT_DEVICE_UNSET
import org.stypox.dicio.settings.datastore.SpeechOutputDevice.UNRECOGNIZED
import org.stypox.dicio.settings.datastore.UserSettings
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SpeechOutputDeviceWrapper @Inject constructor(

    @param:ApplicationContext
    private val context: Context,

    private val dataStore: DataStore<UserSettings>,

    private val localeManager: LocaleManager,

    private val snackbarSpeechDevice: SnackbarSpeechDevice

) : SpeechOutputDevice {

    private val scope =
        CoroutineScope(
            SupervisorJob() +
                Dispatchers.Main
        )

    @Volatile
    private var wrappedSpeechDevice:
        SpeechOutputDevice =
            NothingSpeechDevice()

    private val firstDeviceReady =
        CompletableDeferred<Unit>()

    init {

        scope.launch {

            dataStore.data

                .combine(
                    localeManager.locale
                ) { userSettings, locale ->

                    Pair(
                        userSettings.speechOutputDevice,
                        locale
                    )
                }

                .distinctUntilChanged()

                .collect { (setting, locale) ->

                    val prevDevice =
                        wrappedSpeechDevice

                    val newDevice =
                        when (setting) {

                            null,
                            UNRECOGNIZED,
                            SPEECH_OUTPUT_DEVICE_UNSET,
                            SPEECH_OUTPUT_DEVICE_ANDROID_TTS -> {

                                createVoiceEngine(
                                    locale
                                )
                            }

                            SPEECH_OUTPUT_DEVICE_NOTHING ->

                                NothingSpeechDevice()

                            SPEECH_OUTPUT_DEVICE_TOAST ->

                                ToastSpeechDevice(
                                    context
                                )

                            SPEECH_OUTPUT_DEVICE_SNACKBAR ->

                                snackbarSpeechDevice
                        }

                    wrappedSpeechDevice =
                        newDevice

                    if (
                        prevDevice !== newDevice
                    ) {

                        try {

                            prevDevice.cleanup()

                        } catch (e: Exception) {

                            Log.w(
                                TAG,
                                "Previous speech device cleanup failed",
                                e
                            )
                        }
                    }

                    firstDeviceReady.complete(
                        Unit
                    )
                }
        }
    }

    private fun createVoiceEngine(
        locale: Locale
    ): SpeechOutputDevice {

        if (
            Build.VERSION.SDK_INT <
                Build.VERSION_CODES.M
        ) {

            Log.e(
                TAG,
                "Gemini TTS requires Android 6.0 or newer"
            )

            Toast.makeText(

                context,

                "JARVIS: syntezator Gemini " +
                    "jest niedostępny. " +
                    "Nie uruchomiono głosu awaryjnego.",

                Toast.LENGTH_LONG

            ).show()

            return NothingSpeechDevice()
        }

        Log.i(

            TAG,

            "JARVIS Audio State Integration 1.0; " +
                "engine=Gemini TTS; " +
                "voice=Charon; " +
                "fallback=disabled"
        )

        return GeminiSpeechDevice(

            context.applicationContext,

            locale
        )
    }

    suspend fun speakWhenReady(
        speechOutput: String
    ): Boolean = withContext(
        Dispatchers.Main
    ) {

        firstDeviceReady.await()

        val device =
            wrappedSpeechDevice

        val ready = when {

            Build.VERSION.SDK_INT >=
                Build.VERSION_CODES.M &&
                device is GeminiSpeechDevice -> {

                device.awaitInitialization()
            }

            else -> false
        }

        if (
            !ready ||
            device !== wrappedSpeechDevice
        ) {

            return@withContext false
        }

        device.speak(
            speechOutput
        )

        true
    }

    override fun speak(
        speechOutput: String
    ) {

        wrappedSpeechDevice.speak(
            speechOutput
        )
    }

    override fun stopSpeaking() {

        wrappedSpeechDevice
            .stopSpeaking()
    }

    // Busy state for wake word protection
    // and automatic listening coordination.

    override val isSpeaking: Boolean
        get() =
            wrappedSpeechDevice
                .isSpeaking

    // Actual audio playback state.
    // Used exclusively by the reactor UI.

    val isAudioPlaying: Boolean
        get() {

            val device =
                wrappedSpeechDevice

            return if (
                Build.VERSION.SDK_INT >=
                    Build.VERSION_CODES.M &&
                device is GeminiSpeechDevice
            ) {

                device.isAudioPlaying

            } else {

                false
            }
        }

    override fun runWhenFinishedSpeaking(
        runnable: Runnable
    ) {

        wrappedSpeechDevice

            .runWhenFinishedSpeaking(
                runnable
            )
    }

    override fun cleanup() {

        Log.w(

            TAG,

            "Unexpected call to " +
                "SpeechOutputDeviceWrapper.cleanup()"
        )
    }

    companion object {

        val TAG: String =

            SpeechOutputDeviceWrapper::class
                .simpleName!!
    }
}

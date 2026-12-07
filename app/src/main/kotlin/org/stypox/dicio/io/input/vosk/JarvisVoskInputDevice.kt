
/*
 * Based on VoskInputDevice from /e/OS Assistant.
 * Copyright (C) 2024 MURENA SAS
 *
 * Licensed under the GNU General Public License,
 * version 3 or any later version.
 * https://www.gnu.org/licenses/
 */

package org.stypox.dicio.io.input.vosk

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.stypox.dicio.BuildConfig
import org.stypox.dicio.di.LocaleManager
import org.stypox.dicio.io.input.InputEvent
import org.stypox.dicio.io.input.SttInputDevice
import org.stypox.dicio.io.input.SttState
import org.stypox.dicio.ui.util.Progress
import org.stypox.dicio.util.FileToDownload
import org.stypox.dicio.util.LocaleUtils
import org.stypox.dicio.util.distinctUntilChangedBlockingFirst
import org.stypox.dicio.util.downloadBinaryFilesWithPartial
import org.stypox.dicio.util.extractZip
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.io.IOException
import java.util.Locale

internal class JarvisVoskInputDevice(
    appContext: Context,
    private val okHttpClient: OkHttpClient,
    localeManager: LocaleManager,
    private val silencesBeforeStop: StateFlow<Int>
) : SttInputDevice {

    private val lock = Any()

    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default
    )

    private val _uiState =
        MutableStateFlow<SttState>(
            SttState.NotInitialized
        )

    override val uiState: StateFlow<SttState> =
        _uiState

    private val filesDir = appContext.filesDir

    private val cacheDir = appContext.cacheDir

    private val modelZip =
        File(filesDir, "vosk-model.zip")

    private val modelUrlFile =
        File(filesDir, "vosk-model-url")

    private val modelDirectory =
        File(filesDir, "vosk-model")

    private var modelUrl: String? = null

    private var operationJob: Job? = null

    private val localeJob: Job

    private var generation = 0L

    private var destroyed = false

    private var audioCore: JarvisAudioCore? = null

    private var pendingListener:
        ((InputEvent) -> Unit)? = null

    private var activeListener:
        JarvisVoskListener? = null

    private var activeCallback:
        ((InputEvent) -> Unit)? = null

    private var activeToken: Any? = null

    init {

        val (firstLocale, nextLocaleFlow) =
            localeManager.locale
                .distinctUntilChangedBlockingFirst()

        synchronized(lock) {

            initializeLocked(firstLocale)
        }

        localeJob = scope.launch {

            nextLocaleFlow.collect { locale ->

                releaseResources()

                synchronized(lock) {

                    if (!destroyed) {

                        initializeLocked(locale)
                    }
                }
            }
        }
    }

    private fun initializeLocked(
        locale: Locale
    ) {

        modelUrl =
            LocaleUtils.resolveValueForSupportedLocale(
                locale,
                VoskInputDevice.MODEL_URLS
            )

        val previousUrl = try {

            modelUrlFile.readText()

        } catch (_: IOException) {

            null
        }

        _uiState.value = when {

            modelUrl == null ->
                SttState.NotAvailable

            previousUrl != modelUrl ->
                SttState.NotDownloaded

            modelZip.exists() ->
                SttState.Downloaded

            File(
                modelDirectory,
                "ivector"
            ).isDirectory ->
                SttState.NotLoaded

            else ->
                SttState.NotDownloaded
        }
    }

    override fun tryLoad(
        thenStartListeningEventListener:
            ((InputEvent) -> Unit)?
    ): Boolean {

        return synchronized(lock) {

            if (destroyed) {

                return@synchronized false
            }

            when (_uiState.value) {

                SttState.NotLoaded,
                is SttState.ErrorLoading -> {

                    loadLocked(
                        thenStartListeningEventListener
                    )

                    true
                }

                is SttState.Loading -> {

                    if (
                        thenStartListeningEventListener != null
                    ) {

                        pendingListener =
                            thenStartListeningEventListener

                        _uiState.value =
                            SttState.Loading(true)

                        true

                    } else {

                        false
                    }
                }

                SttState.Loaded -> {

                    if (
                        thenStartListeningEventListener != null
                    ) {

                        startLocked(
                            thenStartListeningEventListener
                        )

                    } else {

                        false
                    }
                }

                else -> false
            }
        }
    }

    override fun onClick(
        eventListener: (InputEvent) -> Unit
    ) {

        synchronized(lock) {

            if (destroyed) {
                return
            }

            when (_uiState.value) {

                SttState.NotDownloaded,
                is SttState.ErrorDownloading -> {

                    downloadLocked()
                }

                SttState.Downloaded,
                is SttState.ErrorUnzipping -> {

                    unzipLocked()
                }

                SttState.NotLoaded,
                is SttState.ErrorLoading -> {

                    loadLocked(eventListener)
                }

                is SttState.Loading -> {

                    pendingListener =
                        if (pendingListener == null) {

                            eventListener

                        } else {

                            null
                        }

                    _uiState.value =
                        SttState.Loading(
                            pendingListener != null
                        )
                }

                SttState.Loaded -> {

                    startLocked(eventListener)
                }

                SttState.Listening -> {

                    stopLocked()
                }

                else -> {}
            }
        }
    }

    override fun stopListening() {

        synchronized(lock) {

            stopLocked()
        }
    }

    private fun stopLocked() {

        if (_uiState.value is SttState.Loading) {

            pendingListener = null

            _uiState.value =
                SttState.Loading(false)

            return
        }

        val callback =
            activeCallback

        if (activeToken == null) {
            return
        }

        activeToken = null

        activeListener?.cancelPending()

        activeListener = null

        activeCallback = null

        audioCore?.cancel()

        _uiState.value =
            SttState.Loaded

        callback?.invoke(
            InputEvent.None
        )
    }

    private fun publish(
        ticket: Long,
        state: SttState
    ) {

        synchronized(lock) {

            if (
                !destroyed &&
                generation == ticket
            ) {

                _uiState.value = state
            }
        }
    }

    private fun downloadLocked() {

        val url =
            modelUrl ?: return

        val ticket =
            ++generation

        _uiState.value =
            SttState.Downloading(
                Progress.UNKNOWN
            )

        operationJob = scope.launch(
            Dispatchers.IO
        ) {

            try {

                downloadBinaryFilesWithPartial(
                    urlsFiles = listOf(
                        FileToDownload(
                            url,
                            modelZip,
                            modelUrlFile
                        )
                    ),
                    httpClient = okHttpClient,
                    cacheDir = cacheDir
                ) { progress ->

                    publish(
                        ticket,
                        SttState.Downloading(
                            progress
                        )
                    )
                }

            } catch (e: CancellationException) {

                throw e

            } catch (e: Exception) {

                Log.e(
                    TAG,
                    "Model download failed",
                    e
                )

                publish(
                    ticket,
                    SttState.ErrorDownloading(e)
                )

                return@launch
            }

            extractModel(ticket)
        }
    }

    private fun unzipLocked() {

        val ticket =
            ++generation

        _uiState.value =
            SttState.Unzipping(
                Progress.UNKNOWN
            )

        operationJob = scope.launch(
            Dispatchers.IO
        ) {

            extractModel(ticket)
        }
    }

    private suspend fun extractModel(
        ticket: Long
    ) {

        publish(
            ticket,
            SttState.Unzipping(
                Progress.UNKNOWN
            )
        )

        try {

            modelDirectory.deleteRecursively()

            extractZip(
                sourceZip = modelZip,
                destinationDirectory =
                    modelDirectory
            ) { progress ->

                publish(
                    ticket,
                    SttState.Unzipping(progress)
                )
            }

            if (!modelZip.delete()) {

                Log.w(
                    TAG,
                    "Could not delete model archive"
                )
            }

            publish(
                ticket,
                SttState.NotLoaded
            )

        } catch (e: CancellationException) {

            throw e

        } catch (e: Exception) {

            Log.e(
                TAG,
                "Model extraction failed",
                e
            )

            publish(
                ticket,
                SttState.ErrorUnzipping(e)
            )
        }
    }

    private fun createAudioCore():
        JarvisAudioCore {

        LibVosk.setLogLevel(

            if (BuildConfig.DEBUG) {

                LogLevel.DEBUG

            } else {

                LogLevel.WARNINGS
            }
        )

        val model =
            Model(
                modelDirectory.absolutePath
            )

        try {

            val recognizer =
                Recognizer(
                    model,
                    SAMPLE_RATE.toFloat()
                )

            try {

                recognizer.setMaxAlternatives(
                    ALTERNATIVE_COUNT
                )

                return JarvisAudioCore(
                    recognizer = recognizer,
                    model = model,
                    sampleRate = SAMPLE_RATE
                )

            } catch (e: Exception) {

                recognizer.close()

                throw e
            }

        } catch (e: Exception) {

            model.close()

            throw e
        }
    }

    private fun loadLocked(
        listener: ((InputEvent) -> Unit)?
    ) {

        val ticket =
            ++generation

        pendingListener = listener

        _uiState.value =
            SttState.Loading(
                listener != null
            )

        operationJob = scope.launch(
            Dispatchers.IO
        ) {

            val created = try {

                createAudioCore()

            } catch (e: Exception) {

                Log.e(
                    TAG,
                    "Audio Core initialization failed",
                    e
                )

                synchronized(lock) {

                    if (
                        !destroyed &&
                        generation == ticket
                    ) {

                        pendingListener = null

                        _uiState.value =
                            SttState.ErrorLoading(e)
                    }
                }

                return@launch
            }

            synchronized(lock) {

                if (
                    destroyed ||
                    generation != ticket
                ) {

                    created.shutdown()

                    return@synchronized
                }

                audioCore = created

                val callback =
                    pendingListener

                pendingListener = null

                _uiState.value =
                    SttState.Loaded

                if (callback != null) {

                    startLocked(callback)
                }
            }
        }
    }

    private fun startLocked(
        callback: (InputEvent) -> Unit
    ): Boolean {

        val core =
            audioCore ?: return false

        if (
            destroyed ||
            activeToken != null ||
            _uiState.value != SttState.Loaded
        ) {

            return false
        }

        val token = Any()

        val listener =
            JarvisVoskListener(
                audioCore = core,

                eventListener = { event ->

                    synchronized(lock) {

                        if (
                            activeToken === token &&
                            !destroyed
                        ) {

                            callback(event)
                        }
                    }
                },

                isSessionActive = {

                    synchronized(lock) {

                        activeToken === token &&
                            !destroyed
                    }
                },

                finishSession = { event ->

                    synchronized(lock) {

                        if (
                            activeToken === token &&
                            !destroyed
                        ) {

                            finishLocked(
                                core,
                                callback,
                                event
                            )
                        }
                    }
                },

                silencesBeforeStop =
                    silencesBeforeStop.value
            )

        activeToken = token

        activeCallback = callback

        activeListener = listener

        _uiState.value =
            SttState.Listening

        val started = try {

            core.startListening(listener)

        } catch (e: Exception) {

            finishLocked(
                core,
                callback,
                InputEvent.Error(e)
            )

            return false
        }

        if (!started) {

            finishLocked(
                core,
                callback,
                InputEvent.Error(
                    IOException(
                        "Audio Core could not start"
                    )
                )
            )

            return false
        }

        Log.d(
            TAG,
            "Audio Core listening started"
        )

        return true
    }

    private fun finishLocked(
        core: JarvisAudioCore,
        callback: (InputEvent) -> Unit,
        event: InputEvent
    ) {

        activeToken = null

        activeListener?.cancelPending()

        activeListener = null

        activeCallback = null

        if (event is InputEvent.Error) {

            core.cancel()

        } else {

            core.stop()
        }

        _uiState.value =
            SttState.Loaded

        Log.d(
            TAG,
            "Audio Core listening finished"
        )

        callback(event)
    }

    private suspend fun releaseResources() {

        withContext(NonCancellable) {

            val job = synchronized(lock) {

                generation++

                pendingListener = null

                activeToken = null

                activeListener?.cancelPending()

                activeListener = null

                val callback =
                    activeCallback

                activeCallback = null

                _uiState.value =
                    SttState.NotInitialized

                audioCore?.shutdown()

                audioCore = null

                val previousJob =
                    operationJob

                operationJob = null

                previousJob?.cancel()

                callback?.invoke(
                    InputEvent.None
                )

                previousJob
            }

            job?.join()
        }
    }

    override suspend fun destroy() {

        synchronized(lock) {

            destroyed = true
        }

        localeJob.cancelAndJoin()

        releaseResources()

        scope.cancel()
    }

    companion object {

        private const val TAG =
            "JarvisVoskInputDevice"

        private const val SAMPLE_RATE =
            44100

        private const val ALTERNATIVE_COUNT =
            5
    }
}

package org.stypox.dicio.io.wake.oww

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.stypox.dicio.io.wake.WakeDevice
import org.stypox.dicio.io.wake.WakeState
import org.stypox.dicio.ui.util.Progress
import org.stypox.dicio.util.FileToDownload
import org.stypox.dicio.util.downloadBinaryFilesWithPartial
import java.io.File
import java.io.IOException
import java.util.Locale

class OpenWakeWordDevice(
    @param:ApplicationContext
    private val appContext: Context,
    private val okHttpClient: OkHttpClient,
) : WakeDevice {

    private val lock = Any()

    private val _state: MutableStateFlow<WakeState>

    override val state: StateFlow<WakeState>

    private val cacheDir: File =
        appContext.cacheDir

    private val owwFolder =
        File(
            appContext.filesDir,
            "openWakeWord"
        )

    private val melFile =
        FileToDownload(
            MEL_URL,
            File(
                owwFolder,
                "melspectrogram.tflite"
            )
        )

    private val embFile =
        FileToDownload(
            EMB_URL,
            File(
                owwFolder,
                "embedding.tflite"
            )
        )

    private val wakeFile =
        FileToDownload(
            WAKE_URL,
            File(
                owwFolder,
                "wake.tflite"
            )
        )

    private val userWakeFile =
        userWakeFile(appContext)

    private val singleWakeFile =
        singleWakeFile(appContext)

    private val userWakeFileExists =
        userWakeFile.exists()

    private val singleWakeFileExists =
        singleWakeFile.exists()

    private val allModelFiles =
        if (userWakeFileExists) {
            listOf(
                melFile,
                embFile
            )
        } else {
            listOf(
                melFile,
                embFile,
                wakeFile
            )
        }

    private val audio =
        FloatArray(
            OwwModel.MEL_INPUT_COUNT
        )

    private var model: OwwModel? = null

    private var singleModel: OwwModel? = null

    private var singleLoadAttempted = false

    private var destroyed = false

    private val scope =
        CoroutineScope(Dispatchers.IO)

    init {

        _state =
            if (
                allModelFiles.any(
                    FileToDownload::needsToBeDownloaded
                )
            ) {
                MutableStateFlow(
                    WakeState.NotDownloaded
                )
            } else {
                MutableStateFlow(
                    WakeState.NotLoaded
                )
            }

        state = _state
    }

    override fun download() {

        _state.value =
            WakeState.Downloading(
                Progress.UNKNOWN
            )

        scope.launch {

            try {

                owwFolder.mkdirs()

                downloadBinaryFilesWithPartial(
                    urlsFiles = allModelFiles,
                    httpClient = okHttpClient,
                    cacheDir = cacheDir,
                ) { progress ->

                    _state.value =
                        WakeState.Downloading(
                            progress
                        )
                }

            } catch (e: Throwable) {

                Log.e(
                    TAG,
                    "Wake model download failed",
                    e
                )

                _state.value =
                    WakeState.ErrorDownloading(e)

                return@launch
            }

            _state.value =
                WakeState.NotLoaded
        }
    }

    private fun loadPrimaryModel() {

        if (model != null) return

        if (
            _state.value.let {
                it != WakeState.NotLoaded &&
                    it !is WakeState.ErrorLoading
            }
        ) {
            throw IOException(
                "Wake model not downloaded"
            )
        }

        try {

            _state.value =
                WakeState.Loading

            model = OwwModel(
                melFile.file,
                embFile.file,

                if (userWakeFileExists) {
                    userWakeFile
                } else {
                    wakeFile.file
                }
            )

            _state.value =
                WakeState.Loaded

            Log.i(
                TAG,
                "Primary wake model loaded"
            )

        } catch (error: Throwable) {

            Log.e(
                TAG,
                "Primary wake model loading failed",
                error
            )

            _state.value =
                WakeState.ErrorLoading(error)

            throw error
        }
    }

    private fun loadSingleModel() {

        if (
            !singleWakeFileExists ||
            singleLoadAttempted
        ) {
            return
        }

        singleLoadAttempted = true

        try {

            singleModel = OwwModel(
                melFile.file,
                embFile.file,
                singleWakeFile
            )

            Log.i(
                TAG,
                "Single Jarvis model loaded"
            )

        } catch (error: Exception) {

            singleModel = null

            Log.e(
                TAG,
                "Single Jarvis model unavailable",
                error
            )
        }
    }

    override fun processFrame(
        audio16bitPcm: ShortArray
    ): Boolean = synchronized(lock) {

        if (destroyed) {
            return@synchronized false
        }

        if (
            audio16bitPcm.size !=
                OwwModel.MEL_INPUT_COUNT
        ) {

            throw IllegalArgumentException(
                "Invalid wake audio frame size"
            )
        }

        loadPrimaryModel()

        loadSingleModel()

        for (i in audio.indices) {

            audio[i] =
                audio16bitPcm[i].toFloat() /
                    32768.0f
        }

        val primaryScore =
            model!!.processFrame(audio)

        var singleScore = 0f

        singleModel?.let { detector ->

            try {

                singleScore =
                    detector.processFrame(audio)

            } catch (error: Exception) {

                Log.e(
                    TAG,
                    "Single Jarvis inference failed",
                    error
                )

                try {
                    detector.close()
                } catch (_: Exception) {
                }

                singleModel = null
            }
        }

        val primaryDetected =
            primaryScore > PRIMARY_THRESHOLD

        val singleDetected =
            singleScore > SINGLE_THRESHOLD

        if (
            primaryDetected ||
            singleDetected
        ) {

            Log.d(
                TAG,
                "Wake detected: " +
                    "primary=$primaryScore, " +
                    "single=$singleScore"
            )
        }

        primaryDetected || singleDetected
    }

    override fun frameSize(): Int {

        return OwwModel.MEL_INPUT_COUNT
    }

    override fun isOccupyingResources():
        Boolean = synchronized(lock) {

        model != null ||
            singleModel != null
    }

    override fun destroy() {

        synchronized(lock) {

            destroyed = true

            try {
                model?.close()
            } finally {

                model = null

                try {
                    singleModel?.close()
                } finally {
                    singleModel = null
                    scope.cancel()
                }
            }
        }
    }

    override fun isHeyDicio(): Boolean {

        return !userWakeFileExists &&
            !singleWakeFileExists
    }

    companion object {

        val TAG =
            OpenWakeWordDevice::class.simpleName

        private const val PRIMARY_THRESHOLD =
            0.80f

        private const val SINGLE_THRESHOLD =
            0.65f

        const val MEL_URL =
            "https://github.com/dscripka/openWakeWord/releases/download/v0.5.1/melspectrogram.tflite"

        const val EMB_URL =
            "https://github.com/dscripka/openWakeWord/releases/download/v0.5.1/embedding_model.tflite"

        const val WAKE_URL =
            "https://github.com/Stypox/dicio-android/releases/download/v2.0/hey_dicio_v6.0.tflite"

        private fun userWakeFile(
            context: Context
        ): File {

            return File(
                context.filesDir,
                "openWakeWord/userwake.tflite"
            )
        }

        private fun singleWakeFile(
            context: Context
        ): File {

            return File(
                context.filesDir,
                "openWakeWord/jarvis_single.tflite"
            )
        }

        private fun getDisplayName(
            context: Context,
            source: Uri
        ): String {

            return try {

                context.contentResolver.query(
                    source,
                    arrayOf(
                        OpenableColumns.DISPLAY_NAME
                    ),
                    null,
                    null,
                    null
                )?.use { cursor ->

                    if (cursor.moveToFirst()) {

                        cursor.getString(0)
                            .orEmpty()

                    } else {

                        ""
                    }

                }.orEmpty()

            } catch (_: Exception) {

                ""
            }
        }

        suspend fun addUserWakeFile(
            context: Context,
            source: Uri
        ) {

            withContext(Dispatchers.IO) {

                val name =
                    getDisplayName(
                        context,
                        source
                    ).lowercase(Locale.ROOT)

                val isSingleJarvis =
                    name == "jarvis_single.tflite" ||
                        (
                            name.startsWith(
                                "jarvis_20260313_215039"
                            ) &&
                                name.endsWith(".tflite")
                        )

                val destination =
                    if (isSingleJarvis) {

                        singleWakeFile(context)

                    } else {

                        userWakeFile(context)
                    }

                val folder =
                    destination.parentFile
                        ?: throw IOException(
                            "Wake model directory missing"
                        )

                folder.mkdirs()

                val partialFile =
                    File.createTempFile(
                        "wake_import_",
                        ".part",
                        folder
                    )

                try {

                    val stream =
                        context.contentResolver
                            .openInputStream(source)
                            ?: throw IOException(
                                "Cannot open wake model"
                            )

                    stream.use { input ->

                        partialFile.outputStream()
                            .use { output ->

                                input.copyTo(output)
                            }
                    }

                    if (partialFile.length() < 8L) {

                        throw IOException(
                            "Invalid wake model file"
                        )
                    }

                    val header = ByteArray(8)

                    partialFile.inputStream()
                        .use { input ->

                            if (input.read(header) != 8) {

                                throw IOException(
                                    "Cannot read model header"
                                )
                            }
                        }

                    val identifier =
                        String(
                            header,
                            4,
                            4,
                            Charsets.US_ASCII
                        )

                    if (identifier != "TFL3") {

                        throw IOException(
                            "Expected TFLite model"
                        )
                    }

                    if (
                        !partialFile.renameTo(
                            destination
                        )
                    ) {

                        throw IOException(
                            "Cannot install wake model"
                        )
                    }

                    Log.i(
                        TAG,
                        "Wake model imported: " +
                            destination.name
                    )

                } finally {

                    partialFile.delete()
                }
            }
        }

        suspend fun removeUserWakeFile(
            context: Context
        ) {

            withContext(Dispatchers.IO) {

                val single =
                    singleWakeFile(context)

                if (single.exists()) {

                    single.delete()

                } else {

                    userWakeFile(context).delete()
                }
            }
        }
    }
}

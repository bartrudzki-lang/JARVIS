
package org.stypox.dicio.io.input.vosk

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import java.io.IOException

internal class JarvisAudioCore(
    private val recognizer: Recognizer,
    private val model: Model,
    private val sampleRate: Int = 44100
) {

    data class CapturedAudio(
        val samples: ShortArray,
        val sampleRate: Int
    )

    private class Session(
        val generation: Long,
        capacity: Int
    ) {

        @Volatile
        var stopRequested = false

        val samples = ShortArray(capacity)

        var sampleCount = 0

        var overflow = false

        lateinit var worker: Thread

        fun append(
            input: ShortArray,
            count: Int
        ) {

            if (overflow) return

            if (count > samples.size - sampleCount) {

                overflow = true

                clear()

                return
            }

            input.copyInto(
                destination = samples,
                destinationOffset = sampleCount,
                startIndex = 0,
                endIndex = count
            )

            sampleCount += count
        }

        fun clear() {

            samples.fill(0)

            sampleCount = 0
        }
    }

    private val mainHandler =
        Handler(Looper.getMainLooper())

    @Volatile
    private var generation = 0L

    private var activeSession: Session? = null

    private var availableSession: Session? = null

    private var closed = false

    @Synchronized
    fun startListening(
        listener: RecognitionListener
    ): Boolean {

        if (closed || activeSession != null) {
            return false
        }

        generation++

        val session = Session(
            generation = generation,
            capacity = sampleRate * MAX_AUDIO_SECONDS
        )

        session.worker = Thread(
            {
                capture(session, listener)
            },
            "JarvisAudioCore"
        )

        activeSession = session

        session.worker.start()

        return true
    }

    @SuppressLint("MissingPermission")
    private fun capture(
        session: Session,
        listener: RecognitionListener
    ) {

        var recorder: AudioRecord? = null

        var finalResult: String? = null

        var failure: Exception? = null

        val frameSize =
            (sampleRate / 10).coerceAtLeast(1)

        val frame = ShortArray(frameSize)

        try {

            recognizer.reset()

            val minimumBuffer =
                AudioRecord.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                )

            if (minimumBuffer <= 0) {

                throw IOException(
                    "Invalid audio buffer size"
                )
            }

            val audioRecord = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(
                    minimumBuffer,
                    frameSize * 4
                )
            )

            recorder = audioRecord

            if (
                audioRecord.state !=
                AudioRecord.STATE_INITIALIZED
            ) {

                throw IOException(
                    "Cannot initialize microphone"
                )
            }

            if (!session.stopRequested) {

                audioRecord.startRecording()

                if (
                    audioRecord.recordingState !=
                    AudioRecord.RECORDSTATE_RECORDING
                ) {

                    throw IOException(
                        "Cannot start recording"
                    )
                }
            }

            while (!session.stopRequested) {

                val count = audioRecord.read(
                    frame,
                    0,
                    frame.size
                )

                if (count < 0) {

                    throw IOException(
                        "Audio read error: $count"
                    )
                }

                if (count == 0) {
                    continue
                }

                session.append(
                    frame,
                    count
                )

                val complete =
                    recognizer.acceptWaveForm(
                        frame,
                        count
                    )

                val result =
                    if (complete) {

                        recognizer.getResult()

                    } else {

                        recognizer.getPartialResult()
                    }

                mainHandler.post {

                    if (
                        generation ==
                        session.generation
                    ) {

                        if (complete) {

                            listener.onResult(result)

                        } else {

                            listener.onPartialResult(result)
                        }
                    }
                }
            }

            finalResult =
                recognizer.getFinalResult()

        } catch (e: Exception) {

            failure = e

        } finally {

            recorder?.let { audioRecord ->

                try {

                    if (
                        audioRecord.recordingState ==
                        AudioRecord.RECORDSTATE_RECORDING
                    ) {

                        audioRecord.stop()
                    }

                } catch (_: Exception) {

                } finally {

                    audioRecord.release()
                }
            }

            frame.fill(0)
        }

        val error = failure

        val result = finalResult ?: "{}"

        mainHandler.post {

            try {

                if (
                    generation ==
                    session.generation
                ) {

                    if (error != null) {

                        listener.onError(error)

                    } else {

                        availableSession = session

                        listener.onFinalResult(result)
                    }
                }

            } finally {

                availableSession = null

                session.clear()
            }
        }
    }

    fun takeCapturedAudio(): CapturedAudio? {

        check(
            Looper.myLooper() ==
                Looper.getMainLooper()
        )

        val session =
            availableSession ?: return null

        if (
            session.overflow ||
            session.sampleCount == 0
        ) {

            return null
        }

        val result = CapturedAudio(
            samples = session.samples.copyOf(
                session.sampleCount
            ),
            sampleRate = sampleRate
        )

        session.clear()

        availableSession = null

        return result
    }

    @Synchronized
    fun stop(): Boolean {

        val session =
            activeSession ?: return false

        session.stopRequested = true

        try {

            session.worker.join()

        } catch (_: InterruptedException) {

            Thread.currentThread().interrupt()

            return false
        }

        activeSession = null

        return true
    }

    @Synchronized
    fun cancel(): Boolean {

        generation++

        availableSession?.clear()

        availableSession = null

        return stop()
    }

    @Synchronized
    fun shutdown() {

        if (closed) return

        cancel()

        if (activeSession != null) {
            return
        }

        closed = true

        try {

            recognizer.close()

        } finally {

            model.close()
        }
    }

    companion object {

        private const val MAX_AUDIO_SECONDS = 30
    }
}

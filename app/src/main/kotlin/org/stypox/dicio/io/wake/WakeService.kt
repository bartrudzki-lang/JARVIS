package org.stypox.dicio.io.wake

import android.Manifest.permission.RECORD_AUDIO
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.Intent.FLAG_ACTIVITY_NEW_TASK
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.ContextCompat.getSystemService
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import org.stypox.dicio.MainActivity
import org.stypox.dicio.MainActivity.Companion.ACTION_WAKE_WORD
import org.stypox.dicio.R
import org.stypox.dicio.di.SpeechOutputDeviceWrapper
import org.stypox.dicio.di.SttInputDeviceWrapper
import org.stypox.dicio.di.WakeDeviceWrapper
import org.stypox.dicio.eval.SkillEvaluator
import org.stypox.dicio.io.input.SttState
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject

@AndroidEntryPoint
class WakeService : Service() {
    private val job = SupervisorJob()
    private val scope = CoroutineScope(Dispatchers.IO + job)
    private val listening = AtomicBoolean(false)
    @Inject lateinit var skillEvaluator: SkillEvaluator
    @Inject lateinit var sttInputDevice: SttInputDeviceWrapper
    @Inject lateinit var wakeDevice: WakeDeviceWrapper
    @Inject lateinit var speechOutputDevice: SpeechOutputDeviceWrapper
    private val handler = Handler(Looper.getMainLooper())
    private val releaseSttResourcesRunnable = Runnable {
        if (MainActivity.isCreated <= 0) {
            sttInputDevice.reinitializeToReleaseResources()
        }
    }
    private lateinit var notificationManager: NotificationManager
    @Volatile private var statusText = "Inicjalizacja nasłuchu"

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(this, NotificationManager::class.java)!!
        scope.launch {
            wakeDevice.isHeyDicio.drop(1).collect { _ ->
                if (listening.get()) {
                    handler.post {
                        if (listening.get()) refreshNotification()
                    }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_WAKE_SERVICE) {
            listening.set(false)
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            ensureForegroundChannel()
            startForeground(FOREGROUND_NOTIFICATION_ID, buildForegroundNotification())
        } catch (t: Throwable) {
            stopWithMessage("Could not create foreground notification", t)
            return START_NOT_STICKY
        }
        if (listening.getAndSet(true)) return START_STICKY
        lastHeard.set(Instant.now())
        if (ContextCompat.checkSelfPermission(this, RECORD_AUDIO) != PERMISSION_GRANTED) {
            stopWithMessage("Microphone permission not granted")
            return START_NOT_STICKY
        }
        when (wakeDevice.state.value) {
            WakeState.NotLoaded, WakeState.Loading, WakeState.Loaded -> Unit
            else -> {
                stopWithMessage("Wake word device not ready")
                return START_NOT_STICKY
            }
        }
        scope.launch {
            try {
                listenForWakeWord()
                stopWithMessage()
            } catch (t: Throwable) {
                stopWithMessage("Cannot continue listening for wake word", t)
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        listening.set(false)
        lastHeard.set(null)
        handler.removeCallbacks(releaseSttResourcesRunnable)
        job.cancel()
        wakeDevice.reinitializeToReleaseResources()
        super.onDestroy()
    }

    private fun stopWithMessage(message: String = "", throwable: Throwable? = null) {
        listening.set(false)
        lastHeard.set(null)
        if (throwable != null) Log.e(TAG, message, throwable)
        else if (message.isNotEmpty()) Log.e(TAG, message)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun ensureForegroundChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                FOREGROUND_NOTIFICATION_CHANNEL_ID,
                getString(R.string.wake_service_label),
                NotificationManager.IMPORTANCE_LOW
            )
            channel.description = getString(R.string.wake_service_foreground_notification_summary)
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun buildForegroundNotification(): android.app.Notification {
        val title = if (wakeDevice.isHeyDicio.value) {
            "JARVIS: domyślne hasło Hey Dicio"
        } else {
            "JARVIS: własne hasło budzące"
        }
        return NotificationCompat.Builder(this, FOREGROUND_NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_hearing_white)
            .setContentTitle(title)
            .setContentText(statusText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(statusText))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(NotificationCompat.Action(
                R.drawable.ic_stop_circle_white,
                getString(R.string.stop),
                PendingIntent.getService(this, 0,
                    Intent(this, WakeService::class.java).apply {
                        action = ACTION_STOP_WAKE_SERVICE
                    }, PendingIntent.FLAG_IMMUTABLE)
            )).build()
    }

    private fun refreshNotification() {
        try {
            notificationManager.notify(FOREGROUND_NOTIFICATION_ID, buildForegroundNotification())
        } catch (e: Exception) {
            Log.w(TAG, "Cannot update wake status", e)
        }
    }

    private fun updateStatus(message: String) {
        if (statusText == message) return
        statusText = message
        Log.i(TAG, message)
        handler.post { if (listening.get()) refreshNotification() }
    }

    private fun blockedReason(): String? {
        if (speechOutputDevice.isSpeaking) return "Synteza lub odtwarzanie odpowiedzi"
        if (skillEvaluator.state.value.pendingQuestion != null) return "Oczekiwanie na odpowiedź"
        return when (val state = sttInputDevice.uiState.value) {
            SttState.Listening -> "Rozpoznawanie mowy"
            SttState.WaitingForResult -> "Przetwarzanie mowy"
            is SttState.Loading -> if (state.thenStartListening) "Uruchamianie mikrofonu rozmowy" else null
            else -> null
        }
    }

    private fun isWakeDetectionBlocked(): Boolean = blockedReason() != null

    @SuppressLint("MissingPermission")
    private fun openRecorder(frameSize: Int): AudioRecord {
        if (ContextCompat.checkSelfPermission(this, RECORD_AUDIO) != PERMISSION_GRANTED) {
            throw SecurityException("Microphone permission not granted")
        }
        val minBuffer = AudioRecord.getMinBufferSize(
            16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        check(minBuffer > 0) { "AudioRecord minimum buffer: $minBuffer" }
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            16000, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(6400, minBuffer, frameSize * 4)
        )
        try {
            check(recorder.state == AudioRecord.STATE_INITIALIZED) { "AudioRecord not initialized" }
            recorder.startRecording()
            check(recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "AudioRecord not recording" }
            return recorder
        } catch (t: Throwable) {
            closeRecorder(recorder)
            throw t
        }
    }

    private fun closeRecorder(recorder: AudioRecord?) {
        if (recorder == null) return
        try {
            if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) recorder.stop()
        } catch (_: Exception) {
        } finally {
            try { recorder.release() } catch (_: Exception) {}
        }
    }

    private fun listenForWakeWord() {
        var recorder: AudioRecord? = null
        var audio = ShortArray(0)
        var nextWakeWordAllowed = Instant.MIN
        var suppressedUntil = 0L
        var silentSince = 0L
        var failures = 0
        var warmupUntil = 0L
        try {
            while (listening.get() && job.isActive) {
                lastHeard.set(Instant.now())
                val now = SystemClock.elapsedRealtime()
                val reason = blockedReason()
                if (reason != null) {
                    suppressedUntil = now + SPEECH_BACKOFF_MILLIS
                    closeRecorder(recorder)
                    recorder = null
                    silentSince = 0L
                    updateStatus("Wstrzymano: $reason")
                    Thread.sleep(80L)
                    continue
                }
                if (now < suppressedUntil) {
                    updateStatus("Ponowne uzbrajanie nasłuchu")
                    Thread.sleep(50L)
                    continue
                }
                val frameSize = wakeDevice.frameSize()
                if (frameSize <= 0) {
                    updateStatus("Brak aktywnego modelu wybudzania")
                    return
                }
                if (audio.size != frameSize) {
                    closeRecorder(recorder)
                    recorder = null
                    audio = ShortArray(frameSize)
                }
                if (recorder == null) {
                    try {
                        recorder = openRecorder(frameSize)
                        warmupUntil = SystemClock.elapsedRealtime() + 300L
                        silentSince = 0L
                        updateStatus("Nasłuch aktywny. Oczekuję na hasło.")
                    } catch (e: SecurityException) {
                        throw e
                    } catch (e: Exception) {
                        failures++
                        updateStatus("Błąd mikrofonu. Próba ponownego uruchomienia: $failures")
                        Log.w(TAG, "Wake recorder open failed", e)
                        if (failures >= 5) throw e
                        Thread.sleep(300L)
                        continue
                    }
                }
                val activeRecorder = recorder ?: continue
                audio.fill(0)
                var offset = 0
                var readError = 0
                while (offset < audio.size && listening.get() && job.isActive) {
                    if (isWakeDetectionBlocked()) break
                    val count = activeRecorder.read(audio, offset, audio.size - offset)
                    if (count < 0) { readError = count; break }
                    if (count == 0) break
                    offset += count
                }
                if (readError < 0) {
                    failures++
                    Log.w(TAG, "Wake recorder read error: $readError")
                    closeRecorder(recorder)
                    recorder = null
                    updateStatus("Błąd odczytu mikrofonu: $readError")
                    if (failures >= 5) throw IllegalStateException("AudioRecord error: $readError")
                    Thread.sleep(300L)
                    continue
                }
                if (offset != audio.size || isWakeDetectionBlocked()) {
                    Thread.sleep(20L)
                    continue
                }
                failures = 0
                lastHeard.set(Instant.now())
                val current = SystemClock.elapsedRealtime()
                if (audio.all { it == 0.toShort() }) {
                    if (silentSince == 0L) silentSince = current
                    if (current - silentSince >= 2500L) {
                        updateStatus("Brak sygnału mikrofonu. Sprawdź dostęp do mikrofonu.")
                    }
                } else {
                    silentSince = 0L
                    updateStatus("Nasłuch aktywny. Oczekuję na hasło.")
                }
                val warmingUp = current < warmupUntil
                if (warmingUp) audio.fill(0)
                val detected = wakeDevice.processFrame(audio)
                if (!warmingUp && detected && !isWakeDetectionBlocked() && Instant.now() > nextWakeWordAllowed) {
                    nextWakeWordAllowed = Instant.now().plusMillis(WAKE_WORD_BACKOFF_MILLIS)
                    suppressedUntil = current + SPEECH_BACKOFF_MILLIS
                    // Release the wake microphone before starting the STT recorder.
                    closeRecorder(recorder)
                    recorder = null
                    updateStatus("Hasło wykryte. Uruchamiam rozmowę.")
                    onWakeWordDetected()
                }
            }
        } finally {
            closeRecorder(recorder)
        }
    }

    private fun onWakeWordDetected() {
        if (!listening.get() || isWakeDetectionBlocked()) return
        Log.d(TAG, "Wake word detected")
        val intent = Intent(this, MainActivity::class.java).apply {
            action = ACTION_WAKE_WORD
            flags = FLAG_ACTIVITY_NEW_TASK
        }
        sttInputDevice.tryLoad(skillEvaluator::processInputEvent)
        handler.removeCallbacks(releaseSttResourcesRunnable)
        handler.postDelayed(releaseSttResourcesRunnable, RELEASE_STT_RESOURCES_MILLIS)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || MainActivity.isInForeground > 0) {
            startActivity(intent)
        } else {
            val channel = NotificationChannel(
                TRIGGERED_NOTIFICATION_CHANNEL_ID,
                getString(R.string.wake_service_triggered_notification),
                NotificationManager.IMPORTANCE_HIGH
            )
            channel.description = getString(R.string.wake_service_triggered_notification_summary)
            notificationManager.createNotificationChannel(channel)
            val pendingIntent = PendingIntent.getActivity(this, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val notification = NotificationCompat.Builder(this, TRIGGERED_NOTIFICATION_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_hearing_white)
                .setContentTitle(getString(R.string.wake_service_triggered_notification))
                .setStyle(NotificationCompat.BigTextStyle().bigText(getString(R.string.wake_service_triggered_notification_summary)))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setFullScreenIntent(pendingIntent, true)
                .build()
            notificationManager.cancel(TRIGGERED_NOTIFICATION_ID)
            notificationManager.notify(TRIGGERED_NOTIFICATION_ID, notification)
        }
    }

    companion object {
        @RequiresApi(Build.VERSION_CODES.R)
        fun createNotificationToStartLater(context: Context) {
            val notificationManager = getSystemService(context, NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                START_NOTIFICATION_CHANNEL_ID,
                context.getString(R.string.wake_service_start_notification),
                NotificationManager.IMPORTANCE_DEFAULT
            )
            channel.description = context.getString(R.string.wake_service_start_notification_summary)
            notificationManager.createNotificationChannel(channel)
            val pendingIntent = PendingIntent.getForegroundService(context, 0,
                Intent(context, WakeService::class.java), PendingIntent.FLAG_IMMUTABLE)
            val notification = NotificationCompat.Builder(context, START_NOTIFICATION_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_hearing_white)
                .setContentTitle(context.getString(R.string.wake_service_start_notification))
                .setStyle(NotificationCompat.BigTextStyle().bigText(context.getString(R.string.wake_service_start_notification_summary)))
                .setOngoing(false)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()
            notificationManager.notify(START_NOTIFICATION_ID, notification)
        }

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, WakeService::class.java))
        }

        fun stop(context: Context) {
            try {
                context.startService(Intent(context, WakeService::class.java).apply {
                    action = ACTION_STOP_WAKE_SERVICE
                })
            } catch (_: IllegalStateException) {}
        }

        fun isRunning(): Boolean = lastHeard.get()?.isAfter(Instant.now().minusMillis(500)) == true

        fun cancelTriggeredNotification(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                getSystemService(context, NotificationManager::class.java)?.cancel(TRIGGERED_NOTIFICATION_ID)
            }
        }

        private val lastHeard = AtomicReference<Instant>()
        private val TAG = WakeService::class.simpleName
        private const val FOREGROUND_NOTIFICATION_CHANNEL_ID = "org.stypox.dicio.io.wake.WakeService.FOREGROUND"
        private const val START_NOTIFICATION_CHANNEL_ID = "org.stypox.dicio.io.wake.WakeService.START"
        private const val TRIGGERED_NOTIFICATION_CHANNEL_ID = "org.stypox.dicio.io.wake.WakeService.TRIGGERED"
        private const val FOREGROUND_NOTIFICATION_ID = 19803672
        private const val START_NOTIFICATION_ID = 48019274
        private const val TRIGGERED_NOTIFICATION_ID = 601398647
        private const val WAKE_WORD_BACKOFF_MILLIS = 4000L
        private const val SPEECH_BACKOFF_MILLIS = 700L
        private const val ACTION_STOP_WAKE_SERVICE = "org.stypox.dicio.io.wake.WakeService.ACTION_STOP"
        private const val RELEASE_STT_RESOURCES_MILLIS = 1000L * 60 * 5
    }
}

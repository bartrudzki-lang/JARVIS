package org.stypox.dicio.ai

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@Composable
internal fun GeminiSettingsPanel() {

    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
        Text("Gemini wymaga nowszej wersji Androida.")
        return
    }

    val context =
        LocalContext.current.applicationContext

    val scope = rememberCoroutineScope()

    var apiKey by remember {
        mutableStateOf("")
    }

    var configured by remember {
        mutableStateOf(false)
    }

    var busy by remember {
        mutableStateOf(true)
    }

    var message by remember {
        mutableStateOf("")
    }

    var confirmDelete by remember {
        mutableStateOf(false)
    }

    var testText by remember {
        mutableStateOf(
            "Dzień dobry, Panie Rudzki. " +
            "Jestem JARVIS, Pański osobisty asystent. " +
            "Wszystkie systemy działają prawidłowo. " +
            "W czym mogę dzisiaj pomóc?"
        )
    }

    LaunchedEffect(context) {

        try {

            configured = withContext(Dispatchers.IO) {
                GeminiCredentialStore.read(context) != null
            }

        } catch (e: CancellationException) {

            throw e

        } catch (_: Exception) {

            message =
                "Nie można odczytać zapisanego klucza."

        } finally {

            busy = false
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement =
            Arrangement.spacedBy(12.dp)
    ) {

        HorizontalDivider()

        Text(
            text = "JARVIS Gemini",
            style = MaterialTheme.typography.titleLarge
        )

        Text(
            text = if (configured) {
                "Status: klucz API zapisany"
            } else {
                "Status: brak klucza API"
            }
        )

        Text("Głos: Charon")

        Text("Język: polski")

        Text(
            text = "Model: ${GeminiTtsClient.MODEL}",
            style = MaterialTheme.typography.bodySmall
        )

        Text(
            text = "Klucz API jest przechowywany " +
                "w zaszyfrowanej pamięci telefonu.",
            style = MaterialTheme.typography.bodySmall
        )

        OutlinedTextField(

            value = apiKey,

            onValueChange = {
                apiKey = it.take(4096)
            },

            modifier = Modifier.fillMaxWidth(),

            enabled = !busy,

            label = {
                Text("Klucz Gemini API")
            },

            visualTransformation =
                PasswordVisualTransformation(),

            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password
            ),

            singleLine = true
        )

        Button(

            modifier = Modifier.fillMaxWidth(),

            enabled = !busy &&
                apiKey.trim().length >= 16,

            onClick = {

                busy = true
                message = ""

                val keyToSave = apiKey.trim()

                scope.launch {

                    try {

                        withContext(Dispatchers.IO) {

                            GeminiCredentialStore.save(
                                context,
                                keyToSave
                            )
                        }

                        apiKey = ""
                        configured = true

                        message =
                            "Klucz został bezpiecznie zapisany."

                    } catch (e: CancellationException) {

                        throw e

                    } catch (_: Exception) {

                        message =
                            "Nie udało się zapisać klucza."

                    } finally {

                        busy = false
                    }
                }
            }

        ) {

            Text(
                if (configured) {
                    "Zmień klucz API"
                } else {
                    "Zapisz klucz API"
                }
            )
        }

        OutlinedButton(

            modifier = Modifier.fillMaxWidth(),

            enabled = !busy && configured,

            onClick = {
                confirmDelete = true
            }

        ) {

            Text("Usuń zapisany klucz")
        }

        HorizontalDivider()

        Text(
            text = "Test głosu Charon",
            style = MaterialTheme.typography.titleMedium
        )

        Text(
            text = "Tekst testowy zostanie przesłany " +
                "do Google w celu wygenerowania mowy.",
            style = MaterialTheme.typography.bodySmall
        )

        OutlinedTextField(

            value = testText,

            onValueChange = {
                testText = it.take(1000)
            },

            modifier = Modifier.fillMaxWidth(),

            enabled = !busy,

            label = {
                Text("Wypowiedź testowa")
            },

            minLines = 3,

            maxLines = 6
        )

        Button(

            modifier = Modifier.fillMaxWidth(),

            enabled = configured &&
                !busy &&
                testText.isNotBlank(),

            onClick = {

                busy = true

                message =
                    "Generowanie głosu Charon..."

                val transcript = testText.trim()

                scope.launch {

                    try {

                        val audio =
                            GeminiTtsClient.synthesize(
                                context,
                                transcript
                            )

                        try {

                            message =
                                "Odtwarzanie głosu Charon..."

                            playGeminiAudio(
                                context,
                                audio
                            )

                            message =
                                "Test głosu zakończony pomyślnie."

                        } finally {

                            audio.fill(0)
                        }

                    } catch (e: CancellationException) {

                        throw e

                    } catch (e: Exception) {

                        val http = Regex("HTTP (\\d{3})")
                            .find(e.message.orEmpty())
                            ?.groupValues
                            ?.getOrNull(1)

                        message = when (http) {

                            "400" ->
                                "Nieprawidłowe zapytanie. HTTP 400"

                            "401", "403" ->
                                "Brak dostępu do Gemini API. HTTP $http"

                            "404" ->
                                "Model głosowy niedostępny. HTTP 404"

                            "429" ->
                                "Osiągnięto limit Gemini API. HTTP 429"

                            null ->
                                "Nie udało się wygenerować " +
                                    "lub odtworzyć głosu."

                            else ->
                                "Błąd Gemini. HTTP $http"
                        }

                    } finally {

                        busy = false
                    }
                }
            }

        ) {

            Text("Odsłuchaj głos Charon")
        }

        if (busy) {

            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (message.isNotBlank()) {

            Text(message)
        }

        HorizontalDivider()
    }

    if (confirmDelete) {

        AlertDialog(

            onDismissRequest = {
                confirmDelete = false
            },

            title = {
                Text("Usuń klucz Gemini")
            },

            text = {

                Text(
                    "Czy chcesz usunąć klucz API " +
                        "z pamięci JARVIS?"
                )
            },

            confirmButton = {

                TextButton(

                    onClick = {

                        confirmDelete = false
                        busy = true
                        message = ""

                        scope.launch {

                            try {

                                withContext(
                                    Dispatchers.IO
                                ) {

                                    GeminiCredentialStore.clear(
                                        context
                                    )
                                }

                                configured = false
                                apiKey = ""

                                message =
                                    "Klucz został usunięty z telefonu."

                            } catch (e: CancellationException) {

                                throw e

                            } catch (_: Exception) {

                                message =
                                    "Nie udało się usunąć klucza."

                            } finally {

                                busy = false
                            }
                        }
                    }

                ) {

                    Text("Usuń")
                }
            },

            dismissButton = {

                TextButton(

                    onClick = {
                        confirmDelete = false
                    }

                ) {

                    Text("Anuluj")
                }
            }
        )
    }
}

private suspend fun playGeminiAudio(
    context: Context,
    audio: ByteArray
) = withContext(Dispatchers.Main) {

    val file = File.createTempFile(
        "jarvis_charon_",
        ".wav",
        context.cacheDir
    )

    try {

        withContext(Dispatchers.IO) {
            file.writeBytes(audio)
        }

        val player = MediaPlayer()

        try {

            suspendCancellableCoroutine<Unit> { continuation ->

                try {

                    player.setAudioAttributes(

                        AudioAttributes.Builder()

                            .setUsage(
                                AudioAttributes.USAGE_MEDIA
                            )

                            .setContentType(
                                AudioAttributes.CONTENT_TYPE_SPEECH
                            )

                            .build()
                    )

                    player.setDataSource(
                        file.absolutePath
                    )

                    player.setOnPreparedListener {

                        if (continuation.isActive) {

                            try {

                                it.start()

                            } catch (e: Exception) {

                                if (continuation.isActive) {
                                    continuation.resumeWithException(e)
                                }
                            }
                        }
                    }

                    player.setOnCompletionListener {

                        if (continuation.isActive) {

                            continuation.resume(Unit)
                        }
                    }

                    player.setOnErrorListener { _, _, _ ->

                        if (continuation.isActive) {

                            continuation.resumeWithException(
                                IOException(
                                    "Błąd odtwarzania dźwięku Gemini."
                                )
                            )
                        }

                        true
                    }

                    player.prepareAsync()

                } catch (e: Exception) {

                    if (continuation.isActive) {

                        continuation.resumeWithException(e)
                    }
                }
            }

        } finally {

            player.release()
        }

    } finally {

        withContext(
            NonCancellable + Dispatchers.IO
        ) {

            file.delete()
        }
    }
}

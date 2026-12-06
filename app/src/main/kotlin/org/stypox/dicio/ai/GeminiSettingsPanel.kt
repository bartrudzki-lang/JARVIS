package org.stypox.dicio.ai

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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
                "Status: brak aktywnego klucza API"
            }
        )

        Text(
            text = "Docelowy głos: Charon",
            style = MaterialTheme.typography.bodyMedium
        )

        Text(
            text = "Język: polski",
            style = MaterialTheme.typography.bodyMedium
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

            placeholder = {
                Text("Wklej klucz API")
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
                            "Klucz został bezpiecznie zapisany. " +
                            "Połączenie wymaga jeszcze testu."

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

            enabled = !busy,

            onClick = {
                confirmDelete = true
            }

        ) {

            Text("Usuń zapisany klucz")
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

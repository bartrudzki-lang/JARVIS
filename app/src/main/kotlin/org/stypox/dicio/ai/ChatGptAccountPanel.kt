package org.stypox.dicio.ai

import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun ChatGptAccountPanel() {

    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
        Text("Logowanie wymaga nowszej wersji Androida.")
        return
    }

    if (LocalInspectionMode.current) {
        Text("JARVIS AI")
        return
    }

    val context = LocalContext.current.applicationContext

    val manager = remember(context) {
        ChatGptSessionManager(context)
    }

    val scope = rememberCoroutineScope()

    var status by remember {
        mutableStateOf<ChatGptSessionManager.Status?>(null)
    }

    var busy by remember {
        mutableStateOf(true)
    }

    var message by remember {
        mutableStateOf("")
    }

    var confirmLogout by remember {
        mutableStateOf(false)
    }

    suspend fun refreshStatus() {

        try {

            status = manager.status()

        } catch (e: CancellationException) {

            throw e

        } catch (_: Exception) {

            status = null
            message = "Nie można odczytać stanu konta."
        }
    }

    LaunchedEffect(manager) {
        refreshStatus()
        busy = false
    }

    val statusText = when (status) {

        ChatGptSessionManager.Status.SIGNED_OUT ->
            "Niezalogowany"

        ChatGptSessionManager.Status.CONNECTED ->
            "Połączono z ChatGPT"

        ChatGptSessionManager.Status.PERMISSION_REQUIRED ->
            "Brak zgody na korzystanie z planu ChatGPT"

        ChatGptSessionManager.Status.RENEWAL_REQUIRED ->
            "Sesja wymaga odnowienia"

        ChatGptSessionManager.Status.RECOVERY_REQUIRED ->
            "Sesja wymaga ponownego logowania"

        null -> "Stan konta niedostępny"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),

        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {

        Text(
            text = "JARVIS AI",
            style = MaterialTheme.typography.titleLarge
        )

        Text("Status: $statusText")

        Text(
            "Korzystaj z dostępnych funkcji AI " +
                "w ramach swojego planu ChatGPT.",
            style = MaterialTheme.typography.bodyMedium
        )

        if (busy) {

            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (
            status ==
            ChatGptSessionManager.Status.SIGNED_OUT
        ) {

            Button(
                modifier = Modifier.fillMaxWidth(),

                enabled = !busy,

                onClick = {

                    busy = true
                    message = ""

                    scope.launch {

                        try {

                            status =
                                ChatGptSignIn.signIn(context)

                            message = if (
                                status ==
                                ChatGptSessionManager.Status.CONNECTED
                            ) {

                                "Konto zostało połączone."

                            } else {

                                "Sprawdź uprawnienia konta."
                            }

                        } catch (e: CancellationException) {

                            throw e

                        } catch (_: Exception) {

                            message =
                                "Logowanie nie zostało zakończone."

                        } finally {

                            busy = false
                        }

                        refreshStatus()
                    }
                }
            ) {

                Text("Continue with ChatGPT")
            }

        } else if (status != null) {

            OutlinedButton(
                modifier = Modifier.fillMaxWidth(),

                enabled = !busy,

                onClick = {
                    confirmLogout = true
                }
            ) {

                Text("Wyloguj z ChatGPT")
            }
        }

        OutlinedButton(
            modifier = Modifier.fillMaxWidth(),

            enabled = !busy,

            onClick = {

                busy = true
                message = ""

                scope.launch {

                    try {

                        refreshStatus()

                    } finally {

                        busy = false
                    }
                }
            }
        ) {

            Text("Odśwież status")
        }

        if (message.isNotBlank()) {

            Text(message)
        }

        if (
            status == ChatGptSessionManager.Status.CONNECTED ||
            status == ChatGptSessionManager.Status.RENEWAL_REQUIRED
        ) {

            ChatGptTestPanel(
                accountBusy = busy
            )
        }

        GeminiSettingsPanel()
    }

    if (confirmLogout) {

        AlertDialog(

            onDismissRequest = {
                confirmLogout = false
            },

            title = {
                Text("Wylogowanie")
            },

            text = {
                Text("Czy chcesz rozłączyć konto ChatGPT?")
            },

            confirmButton = {

                TextButton(
                    onClick = {

                        confirmLogout = false
                        busy = true
                        message = ""

                        scope.launch {

                            try {

                                val result =
                                    manager.signOut()

                                message = if (
                                    result ==
                                    ChatGptSessionRevocation.Result.CONFIRMED
                                ) {

                                    "Wylogowano z ChatGPT."

                                } else {

                                    "Nie potwierdzono unieważnienia sesji."
                                }

                            } catch (e: CancellationException) {

                                throw e

                            } catch (_: Exception) {

                                message =
                                    "Nie udało się zakończyć sesji."

                            } finally {

                                busy = false
                            }

                            refreshStatus()
                        }
                    }
                ) {

                    Text("Wyloguj")
                }
            },

            dismissButton = {

                TextButton(
                    onClick = {
                        confirmLogout = false
                    }
                ) {

                    Text("Anuluj")
                }
            }
        )
    }
}

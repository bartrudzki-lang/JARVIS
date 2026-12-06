package org.stypox.dicio.ai

import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun ChatGptTestPanel(
    accountBusy: Boolean
) {

    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
        return
    }

    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()

    var models by remember {
        mutableStateOf<List<ChatGptModelCatalog.Model>>(
            emptyList()
        )
    }

    var selected by remember {
        mutableStateOf<ChatGptModelCatalog.Model?>(null)
    }

    var expanded by remember {
        mutableStateOf(false)
    }

    var busy by remember {
        mutableStateOf(false)
    }

    var prompt by remember {
        mutableStateOf("JARVIS, czy mnie słyszysz?")
    }

    var answer by remember {
        mutableStateOf("")
    }

    var message by remember {
        mutableStateOf("")
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {

        HorizontalDivider()

        Text(
            text = "Diagnostyka JARVIS AI",
            style = MaterialTheme.typography.titleLarge
        )

        Text(
            text = "Korzystanie z planu ChatGPT",
            style = MaterialTheme.typography.bodySmall
        )

        OutlinedButton(
            modifier = Modifier.fillMaxWidth(),
            enabled = !busy && !accountBusy,
            onClick = {

                busy = true
                message = ""
                answer = ""
                models = emptyList()
                selected = null

                scope.launch {

                    try {

                        models = ChatGptModelCatalog.load(context)
                        selected = models.firstOrNull()

                        message =
                            "Dostępne modele: ${models.size}"

                    } catch (e: CancellationException) {
                        throw e

                    } catch (e: Exception) {

                        val http = Regex("HTTP (\\d{3})")
                            .find(e.message.orEmpty())
                            ?.value

                        message =
                            "Nie udało się pobrać modeli." +
                            if (http != null) " $http" else ""

                    } finally {
                        busy = false
                    }
                }
            }
        ) {
            Text("Pobierz dostępne modele")
        }

        if (models.isNotEmpty()) {

            Box(
                modifier = Modifier.fillMaxWidth()
            ) {

                OutlinedButton(
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy && !accountBusy,
                    onClick = {
                        expanded = true
                    }
                ) {
                    Text(
                        selected?.displayName
                            ?: "Wybierz model"
                    )
                }

                DropdownMenu(
                    expanded = expanded,
                    onDismissRequest = {
                        expanded = false
                    }
                ) {

                    models.forEach { model ->

                        DropdownMenuItem(
                            text = {
                                Text(model.displayName)
                            },
                            onClick = {
                                selected = model
                                expanded = false
                                answer = ""
                            }
                        )
                    }
                }
            }

            OutlinedTextField(
                value = prompt,
                onValueChange = {
                    prompt = it.take(4000)
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy && !accountBusy,
                label = {
                    Text("Wiadomość testowa")
                },
                minLines = 2,
                maxLines = 4
            )

            Button(
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy &&
                    !accountBusy &&
                    selected != null &&
                    prompt.isNotBlank(),

                onClick = {

                    val model = selected?.slug
                    val question = prompt.trim()

                    if (model != null) {

                        busy = true
                        answer = ""
                        message = "Łączenie z modelem AI..."

                        scope.launch {

                            try {

                                answer =
                                    ChatGptResponsesClient.ask(
                                        context = context,
                                        model = model,
                                        prompt = question
                                    )

                                message =
                                    "Odpowiedź AI odebrana."

                            } catch (e: CancellationException) {
                                throw e

                            } catch (e: Exception) {

                                val safe = e.message.orEmpty()

                                message = when {

                                    safe.startsWith("Sesja ChatGPT") ->
                                        "Sesja ChatGPT jest nieprawidłowa."

                                    safe.startsWith("Brak uprawnień") ->
                                        "Brak uprawnień do modelu AI."

                                    safe.startsWith("Osiągnięto limit") ->
                                        "Osiągnięto limit korzystania z AI."

                                    else -> {
                                        val http = Regex("HTTP (\\d{3})")
                                            .find(safe)?.value

                                        "Nie udało się uzyskać odpowiedzi." +
                                            if (http != null) " $http" else ""
                                    }
                                }

                            } finally {
                                busy = false
                            }
                        }
                    }
                }
            ) {
                Text("Wyślij zapytanie testowe")
            }
        }

        if (busy) {

            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (message.isNotBlank()) {
            Text(message)
        }

        if (answer.isNotBlank()) {

            Card(
                modifier = Modifier.fillMaxWidth()
            ) {

                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement =
                        Arrangement.spacedBy(8.dp)
                ) {

                    Text(
                        text = "Odpowiedź JARVIS",
                        style =
                            MaterialTheme.typography.titleMedium
                    )

                    Text(answer)
                }
            }
        }

        HorizontalDivider()
    }
}

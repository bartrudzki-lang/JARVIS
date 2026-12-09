package org.stypox.dicio.ai

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.text.NumberFormat
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@Composable
internal fun ChirpSettingsPanel() {

    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {

        Text("Chirp wymaga nowszej wersji Androida.")

        return
    }

    val context =
        LocalContext.current.applicationContext

    val scope = rememberCoroutineScope()

    var voice by remember {

        mutableStateOf(
            ChirpTtsClient.getVoice(context)
        )
    }

    var usage by remember {

        mutableStateOf(
            ChirpTtsClient.getUsage(context)
        )
    }

    var configured by remember {

        mutableStateOf(
            ChirpTtsClient.isConfigured(context)
        )
    }

    var credential by remember {
        mutableStateOf("")
    }

    var projectId by remember {
        mutableStateOf("")
    }

    var useOAuth by remember {
        mutableStateOf(false)
    }

    var busy by remember {
        mutableStateOf(false)
    }

    var message by remember {
        mutableStateOf("")
    }

    var error by remember {
        mutableStateOf(false)
    }

    var verifiedVoice by remember {
        mutableStateOf<String?>(null)
    }

    var confirmDelete by remember {
        mutableStateOf(false)
    }

    var testJob by remember {
        mutableStateOf<Job?>(null)
    }

    var limitText by remember {

        mutableStateOf(
            usage.limit.toString()
        )
    }

    var testText by remember {

        mutableStateOf(

            "Dzień dobry, Panie Rudzki. " +

                "Rozporządzenie Ministra Energii " +

                "w sprawie szczegółowych wymagań " +

                "dotyczących prowadzenia ruchu " +

                "podziemnych zakładów górniczych " +

                "określa zasady bezpiecznej eksploatacji " +

                "maszyn i urządzeń. " +

                "W przypadku wystąpienia wstrząsu " +

                "górotworu należy uwzględnić stan " +

                "obudowy kotwowej oraz zagrożenie " +

                "tąpaniami. Ciśnienie w akumulatorze " +

                "hydraulicznym wynosi 237,5 bara. " +

                "Czy mam szczegółowo omówić zasadę " +

                "działania układu hamulcowego?"
        )
    }

    val numberFormat = remember {

        NumberFormat.getIntegerInstance(
            Locale.forLanguageTag("pl-PL")
        )
    }

    val percentFormat = remember {

        NumberFormat.getNumberInstance(
            Locale.forLanguageTag("pl-PL")
        ).apply {

            minimumFractionDigits = 2

            maximumFractionDigits = 2
        }
    }

    LaunchedEffect(context) {

        while (true) {

            usage = withContext(
                Dispatchers.IO
            ) {

                ChirpTtsClient.getUsage(context)
            }

            delay(2000L)
        }
    }

    val requestedLimit =
        limitText.toLongOrNull()

    val validLimit =
        requestedLimit != null &&
            requestedLimit in
                1000L..ChirpTtsClient.DEFAULT_MONTHLY_LIMIT

    val warningColor = when {

        usage.isBlocked ->
            MaterialTheme.colorScheme.error

        usage.warningLevel >= 95 ->
            MaterialTheme.colorScheme.error

        usage.warningLevel >= 80 ->
            MaterialTheme.colorScheme.tertiary

        else ->
            MaterialTheme.colorScheme.primary
    }

    Column(

        modifier = Modifier

            .fillMaxWidth()

            .padding(16.dp),

        verticalArrangement =
            Arrangement.spacedBy(12.dp)

    ) {

        HorizontalDivider()

        Text(

            text = "JARVIS Voice Control",

            style =
                MaterialTheme.typography.titleLarge
        )

        Text(

            text = "Google Chirp 3 HD",

            style =
                MaterialTheme.typography.titleMedium
        )

        Text("Język: polski")

        Text(

            text = if (configured) {

                "Dane dostępowe: zapisane"

            } else {

                "Dane dostępowe: brak"
            }
        )

        Text(

            text = if (verifiedVoice == voice) {

                "Test wybranego głosu: poprawny"

            } else {

                "Test wybranego głosu: niepotwierdzony"
            },

            style =
                MaterialTheme.typography.bodySmall
        )

        Text(

            text = "Na tym etapie Chirp działa " +
                "w panelu odsłuchu.",

            style =
                MaterialTheme.typography.bodySmall
        )

        HorizontalDivider()

        Text(

            text = "Wybierz głos",

            style =
                MaterialTheme.typography.titleMedium
        )

        ChirpTtsClient.VOICES.forEach { name ->

            Row(

                modifier =
                    Modifier.fillMaxWidth(),

                verticalAlignment =
                    Alignment.CenterVertically

            ) {

                RadioButton(

                    selected = voice == name,

                    enabled = !busy,

                    onClick = {

                        try {

                            ChirpTtsClient.setVoice(
                                context,
                                name
                            )

                            voice = name

                            verifiedVoice = null

                            error = false

                            message =
                                "Wybrano głos $name."

                        } catch (_: Exception) {

                            error = true

                            message =
                                "Nie zapisano wyboru głosu."
                        }
                    }
                )

                Column {

                    Text(name)

                    Text(

                        text =
                            "pl-PL / Chirp 3 HD",

                        style =
                            MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        HorizontalDivider()

        Text(

            text = "Dostęp do Google Cloud",

            style =
                MaterialTheme.typography.titleMedium
        )

        Row(

            verticalAlignment =
                Alignment.CenterVertically

        ) {

            RadioButton(

                selected = !useOAuth,

                enabled = !busy,

                onClick = {

                    useOAuth = false

                    credential = ""
                }
            )

            Text("Klucz API")
        }

        Row(

            verticalAlignment =
                Alignment.CenterVertically

        ) {

            RadioButton(

                selected = useOAuth,

                enabled = !busy,

                onClick = {

                    useOAuth = true

                    credential = ""
                }
            )

            Text("Token OAuth")
        }

        if (useOAuth) {

            OutlinedTextField(

                value = projectId,

                onValueChange = {

                    projectId = it.take(128)
                },

                modifier =
                    Modifier.fillMaxWidth(),

                enabled = !busy,

                singleLine = true,

                label = {

                    Text("Identyfikator projektu")
                }
            )

            Text(

                text = "Token OAuth może wygasnąć " +
                    "i wymagać ponownego zapisania.",

                style =
                    MaterialTheme.typography.bodySmall
            )
        }

        OutlinedTextField(

            value = credential,

            onValueChange = {

                credential = it.take(8192)
            },

            modifier =
                Modifier.fillMaxWidth(),

            enabled = !busy,

            singleLine = true,

            label = {

                Text(

                    if (useOAuth) {

                        "Token dostępu"

                    } else {

                        "Klucz Google Cloud API"
                    }
                )
            },

            visualTransformation =
                PasswordVisualTransformation(),

            keyboardOptions =
                KeyboardOptions(

                    keyboardType =
                        KeyboardType.Password
                )
        )

        Text(

            text = "Dane dostępowe są szyfrowane " +
                "w pamięci telefonu. Nie zapisuj " +
                "klucza w repozytorium GitHub.",

            style =
                MaterialTheme.typography.bodySmall
        )

        Button(

            modifier =
                Modifier.fillMaxWidth(),

            enabled = !busy &&
                credential.trim().length >= 16 &&
                (!useOAuth || projectId.isNotBlank()),

            onClick = {

                busy = true

                message = ""

                error = false

                val key = credential.trim()

                val oauth = useOAuth

                val project = projectId.trim()

                scope.launch {

                    try {

                        withContext(Dispatchers.IO) {

                            if (oauth) {

                                ChirpTtsClient.saveAccessToken(
                                    context,
                                    key,
                                    project
                                )

                            } else {

                                ChirpTtsClient.saveKey(
                                    context,
                                    key
                                )
                            }
                        }

                        configured = true

                        credential = ""

                        verifiedVoice = null

                        message =
                            "Dane dostępowe zapisane. " +
                                "Wykonaj test głosu."

                    } catch (e: CancellationException) {

                        throw e

                    } catch (_: Exception) {

                        error = true

                        message =
                            "Nie udało się zapisać " +
                                "danych dostępowych."

                    } finally {

                        busy = false
                    }
                }
            }

        ) {

            Text("Zapisz dane dostępowe")
        }

        OutlinedButton(

            modifier =
                Modifier.fillMaxWidth(),

            enabled = configured && !busy,

            onClick = {

                confirmDelete = true
            }

        ) {

            Text("Usuń dane dostępowe")
        }

        HorizontalDivider()

        Text(

            text = "Kontrola wykorzystania",

            style =
                MaterialTheme.typography.titleMedium
        )

        Text("Okres: ${usage.month}")

        Text(

            text =
                numberFormat.format(
                    usage.characters
                ) +

                    " / " +

                    numberFormat.format(
                        usage.limit
                    ) +

                    " znaków",

            style =
                MaterialTheme.typography.titleMedium
        )

        LinearProgressIndicator(

            progress =
                (
                    usage.percent / 100.0
                ).toFloat()
                    .coerceIn(0f, 1f),

            modifier =
                Modifier.fillMaxWidth(),

            color = warningColor
        )

        Text(

            text = "Wykorzystano: " +

                percentFormat.format(
                    usage.percent
                ) +

                "%",

            color = warningColor
        )

        Text(

            text = "Automatyczna blokada: 99%",

            color = warningColor
        )

        Text(

            text = "Próg blokady: " +

                numberFormat.format(
                    usage.safetyLimit
                ) +

                " znaków"
        )

        Text(

            text = "Pozostało do blokady: " +

                numberFormat.format(
                    usage.remainingCharacters
                ) +

                " znaków"
        )

        Text(

            text = "Rezerwa bezpieczeństwa: " +

                numberFormat.format(
                    usage.safetyReserve
                ) +

                " znaków"
        )

        when {

            usage.isBlocked -> {

                Text(

                    text = "SYNTEZA ZABLOKOWANA. " +
                        "Osiągnięto próg bezpieczeństwa.",

                    color =
                        MaterialTheme.colorScheme.error
                )
            }

            usage.warningLevel >= 95 -> {

                Text(

                    text = "UWAGA: wykorzystano " +
                        "co najmniej 95% limitu.",

                    color =
                        MaterialTheme.colorScheme.error
                )
            }

            usage.warningLevel >= 80 -> {

                Text(

                    text = "Ostrzeżenie: wykorzystano " +
                        "co najmniej 80% limitu.",

                    color =
                        MaterialTheme.colorScheme.tertiary
                )
            }
        }

        OutlinedTextField(

            value = limitText,

            onValueChange = { input ->

                limitText = input

                    .filter { it in '0'..'9' }

                    .take(7)
            },

            modifier =
                Modifier.fillMaxWidth(),

            enabled = !busy,

            singleLine = true,

            isError = !validLimit,

            label = {

                Text("Miesięczny limit znaków")
            },

            keyboardOptions =
                KeyboardOptions(

                    keyboardType =
                        KeyboardType.Number
                )
        )

        OutlinedButton(

            modifier =
                Modifier.fillMaxWidth(),

            enabled = !busy && validLimit,

            onClick = {

                val limit =
                    limitText.toLongOrNull()

                if (limit != null) {

                    try {

                        ChirpTtsClient.setMonthlyLimit(
                            context,
                            limit
                        )

                        usage =
                            ChirpTtsClient.getUsage(
                                context
                            )

                        error = false

                        message =
                            "Zapisano limit. " +
                                "Blokada 99% pozostaje aktywna."

                    } catch (_: Exception) {

                        error = true

                        message =
                            "Nie udało się zapisać limitu."
                    }
                }
            }

        ) {

            Text("Zapisz limit")
        }

        Text(

            text = "Licznik lokalny obejmuje również " +
                "nieudane próby syntezy. " +
                "Nie zastępuje rozliczeń Google Cloud.",

            style =
                MaterialTheme.typography.bodySmall
        )

        HorizontalDivider()

        Text(

            text = "Test naturalnej polszczyzny",

            style =
                MaterialTheme.typography.titleMedium
        )

        OutlinedTextField(

            value = testText,

            onValueChange = {

                testText = it.take(1000)
            },

            modifier =
                Modifier.fillMaxWidth(),

            enabled = !busy,

            minLines = 4,

            maxLines = 8,

            label = {

                Text("Tekst do odsłuchu")
            }
        )

        Text(

            text = "Znaki: ${testText.length} / 1000",

            style =
                MaterialTheme.typography.bodySmall
        )

        Button(

            modifier =
                Modifier.fillMaxWidth(),

            enabled = configured &&
                !busy &&
                !usage.isBlocked &&
                testText.isNotBlank() &&
                ChirpTtsClient.canSynthesize(
                    context,
                    testText
                ),

            onClick = {

                busy = true

                error = false

                verifiedVoice = null

                val selected = voice

                val transcript = testText.trim()

                message =
                    "Generowanie głosu $selected..."

                testJob = scope.launch {

                    try {

                        val parts =
                            ChirpTtsClient.splitText(
                                transcript
                            )

                        for (part in parts) {

                            val audio =
                                ChirpTtsClient.synthesize(
                                    context,
                                    part,
                                    selected
                                )

                            try {

                                usage =
                                    ChirpTtsClient.getUsage(
                                        context
                                    )

                                message =
                                    "Odtwarzanie: " +
                                        "Chirp 3 HD $selected"

                                playChirpAudio(
                                    context,
                                    audio
                                )

                            } finally {

                                audio.fill(0)
                            }
                        }

                        verifiedVoice = selected

                        message =
                            "Test zakończony. " +
                                "Użyty silnik: Chirp 3 HD. " +
                                "Głos: $selected."

                    } catch (e: CancellationException) {

                        message =
                            "Test głosu przerwany."

                        throw e

                    } catch (e: Exception) {

                        error = true

                        val detail =
                            e.message.orEmpty()

                        val http =
                            Regex("HTTP (\\d{3})")

                                .find(detail)

                                ?.groupValues

                                ?.getOrNull(1)

                        message = when {

                            detail.startsWith(
                                "Chirp 3 HD: blokada"
                            ) -> detail

                            http == "400" ->
                                "Nieprawidłowe zapytanie. HTTP 400"

                            http == "401" ->
                                "Nieprawidłowe dane dostępowe " +
                                    "lub wygasły token. HTTP 401"

                            http == "403" ->
                                "Brak dostępu do Cloud TTS. " +
                                    "Sprawdź API i rozliczenia. HTTP 403"

                            http == "404" ->
                                "Wybrany głos niedostępny. HTTP 404"

                            http == "429" ->
                                "Osiągnięto limit Google Cloud. HTTP 429"

                            http != null ->
                                "Błąd Google Cloud. HTTP $http"

                            else ->
                                "Nie udało się wygenerować " +
                                    "lub odtworzyć głosu."
                        }

                        message +=
                            "\nNie zmieniono syntezatora."

                    } finally {

                        usage =
                            ChirpTtsClient.getUsage(
                                context
                            )

                        busy = false

                        testJob = null
                    }
                }
            }

        ) {

            Text("Odsłuchaj głos $voice")
        }

        if (testJob != null) {

            OutlinedButton(

                modifier =
                    Modifier.fillMaxWidth(),

                onClick = {

                    testJob?.cancel()
                }

            ) {

                Text("Przerwij odsłuch")
            }
        }

        if (busy) {

            LinearProgressIndicator(

                modifier =
                    Modifier.fillMaxWidth()
            )
        }

        if (message.isNotBlank()) {

            Text(

                text = message,

                color = if (error) {

                    MaterialTheme.colorScheme.error

                } else {

                    MaterialTheme.colorScheme.onSurface
                }
            )
        }

        Text(

            text = "Automatyczne przełączanie " +
                "syntezatora: wyłączone w panelu testowym.",

            style =
                MaterialTheme.typography.bodySmall
        )

        HorizontalDivider()
    }

    if (confirmDelete) {

        AlertDialog(

            onDismissRequest = {

                confirmDelete = false
            },

            title = {

                Text("Usuń dane Chirp")
            },

            text = {

                Text(

                    "Usunięcie danych dostępowych " +

                        "nie wyzeruje licznika znaków."
                )
            },

            confirmButton = {

                TextButton(

                    onClick = {

                        confirmDelete = false

                        try {

                            ChirpTtsClient.clearKey(
                                context
                            )

                            configured = false

                            credential = ""

                            verifiedVoice = null

                            error = false

                            message =
                                "Dane dostępowe usunięte."

                        } catch (_: Exception) {

                            error = true

                            message =
                                "Nie udało się usunąć danych."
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

private suspend fun playChirpAudio(

    context: Context,

    audio: ByteArray

) = withContext(Dispatchers.Main) {

    val file = withContext(Dispatchers.IO) {

        File.createTempFile(

            "jarvis_chirp_",

            ".wav",

            context.cacheDir
        )
    }

    try {

        withContext(Dispatchers.IO) {

            file.writeBytes(audio)
        }

        val player = MediaPlayer()

        try {

            suspendCancellableCoroutine<Unit> {

                continuation ->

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

                                    continuation
                                        .resumeWithException(e)
                                }
                            }
                        }
                    }

                    player.setOnCompletionListener {

                        if (continuation.isActive) {

                            continuation.resume(Unit)
                        }
                    }

                    player.setOnErrorListener {

                        _, _, _ ->

                        if (continuation.isActive) {

                            continuation.resumeWithException(

                                IOException(
                                    "Błąd odtwarzania Chirp."
                                )
                            )
                        }

                        true
                    }

                    player.prepareAsync()

                } catch (e: Exception) {

                    if (continuation.isActive) {

                        continuation
                            .resumeWithException(e)
                    }
                }
            }

        } finally {

            player.release()
        }

    } finally {

        withContext(

            NonCancellable +

                Dispatchers.IO

        ) {

            file.delete()
        }
    }
}

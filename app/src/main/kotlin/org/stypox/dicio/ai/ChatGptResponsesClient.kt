package org.stypox.dicio.ai

import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URL
import javax.net.ssl.HttpsURLConnection

@RequiresApi(Build.VERSION_CODES.M)
internal object ChatGptResponsesClient {

    private const val RESPONSES_URL =
        "https://api.openai.com/v1/responses"

    private const val MAX_OUTPUT = 200_000
    private const val MAX_HISTORY_TURNS = 6

    private const val PERSONALITY =
        "Jesteś JARVIS, inteligentnym osobistym asystentem. " +
        "Jesteś spokojny, profesjonalny, opanowany i rzeczowy. " +
        "Odpowiadasz naturalnym językiem polskim. " +
        "Zwracaj się do użytkownika czasami per Panie Rudzki, " +
        "a czasami per proszę pana. " +
        "Nie używaj tych zwrotów w każdej odpowiedzi. " +
        "Nie powtarzaj wielokrotnie nazwiska użytkownika. " +
        "Najczęściej odpowiadaj bezpośrednio na pytanie. " +
        "Możesz używać subtelnego, inteligentnego humoru. " +
        "Twoje odpowiedzi będą odczytywane na głos. " +
        "Nie stosuj Markdown, gwiazdek, nagłówków, " +
        "tabel ani dekoracyjnych symboli. " +
        "Używaj naturalnych zdań i zwykłej interpunkcji. " +
        "Wzory matematyczne wyjaśniaj słownie. " +
        "Nie odczytuj adresów internetowych bez potrzeby. " +
        "Odpowiadaj zwięźle, chyba że użytkownik prosi " +
        "o szczegółowe wyjaśnienie. " +
        "Uwzględniaj kontekst wcześniejszej rozmowy. " +
        "Nie twierdź, że wykonałeś polecenie systemowe, " +
        "jeżeli nie masz potwierdzenia jego wykonania. " +
        "Nie wymyślaj informacji o stanie telefonu."

    private data class Turn(
        val user: String,
        val assistant: String
    )

    private data class HistoryOwner(
        val subject: String,
        val clientId: String,
        val savedAtMillis: Long
    )

    private val historyLock = Any()
    private val history = mutableListOf<Turn>()

    private var historyOwner: HistoryOwner? = null
    private var historyVersion = 0L

    fun clearConversation() {
        synchronized(historyLock) {
            history.clear()
            historyOwner = null
            historyVersion++
        }
    }

    suspend fun ask(
        context: Context,
        model: String,
        prompt: String,
        rememberConversation: Boolean = false
    ): String {

        require(model.isNotBlank())
        require(prompt.isNotBlank())

        val manager = ChatGptSessionManager(
            context.applicationContext
        )

        return manager.withAuthorizedSession { session ->

            withContext(Dispatchers.IO) {

                val owner = HistoryOwner(
                    session.subject,
                    session.clientId,
                    session.savedAtMillis
                )

                val snapshot = synchronized(historyLock) {

                    if (historyOwner != owner) {
                        history.clear()
                        historyOwner = owner
                        historyVersion++
                    }

                    Pair(
                        historyVersion,
                        if (rememberConversation) {
                            history.toList()
                        } else {
                            emptyList<Turn>()
                        }
                    )
                }

                val answer = request(
                    session.accessToken,
                    model,
                    prompt,
                    snapshot.second
                )

                currentCoroutineContext().ensureActive()

                if (rememberConversation) {

                    synchronized(historyLock) {

                        if (
                            historyVersion == snapshot.first &&
                            historyOwner == owner
                        ) {

                            history.add(
                                Turn(
                                    prompt.take(4000),
                                    answer.take(8000)
                                )
                            )

                            while (
                                history.size > MAX_HISTORY_TURNS
                            ) {
                                history.removeAt(0)
                            }
                        }
                    }
                }

                answer
            }
        }
    }

    private suspend fun request(
        accessToken: String,
        model: String,
        prompt: String,
        previousTurns: List<Turn>
    ): String {

        val input = JSONArray()

        for (turn in previousTurns) {

            input.put(
                JSONObject().apply {
                    put("role", "user")
                    put("content", turn.user)
                }
            )

            input.put(
                JSONObject().apply {
                    put("role", "assistant")
                    put("content", turn.assistant)
                }
            )
        }

        input.put(
            JSONObject().apply {
                put("role", "user")
                put("content", prompt)
            }
        )

        val body = JSONObject().apply {
            put("model", model)
            put("input", input)
            put("store", false)
            put("stream", true)
            put("instructions", PERSONALITY)
        }.toString().toByteArray(Charsets.UTF_8)

        val connection =
            URL(RESPONSES_URL).openConnection()
                as HttpsURLConnection

        try {

            connection.requestMethod = "POST"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15000
            connection.readTimeout = 120000
            connection.useCaches = false
            connection.doOutput = true

            connection.setRequestProperty(
                "Authorization",
                "Bearer $accessToken"
            )

            connection.setRequestProperty(
                "Content-Type",
                "application/json"
            )

            connection.setRequestProperty(
                "Accept",
                "text/event-stream"
            )

            connection.setFixedLengthStreamingMode(
                body.size
            )

            connection.outputStream.use {
                it.write(body)
            }

            val status = connection.responseCode

            if (status !in 200..299) {

                connection.errorStream?.close()

                throw IOException(
                    when (status) {
                        401 -> "Sesja ChatGPT jest nieprawidłowa."
                        403 -> "Brak uprawnień do modelu AI."
                        429 -> "Osiągnięto limit korzystania z AI."
                        else -> "Błąd serwera AI. HTTP $status"
                    }
                )
            }

            val answer = StringBuilder()
            val eventData = StringBuilder()

            var completed = false

            connection.inputStream
                .bufferedReader(Charsets.UTF_8)
                .use { reader ->

                    while (!completed) {

                        currentCoroutineContext()
                            .ensureActive()

                        val line = reader.readLine()
                            ?: break

                        if (line.startsWith("data:")) {

                            val data = line
                                .removePrefix("data:")
                                .removePrefix(" ")

                            if (eventData.isNotEmpty()) {
                                eventData.append('\n')
                            }

                            eventData.append(data)

                            if (eventData.length > 2_097_152) {
                                throw IOException(
                                    "Zbyt duże zdarzenie AI."
                                )
                            }

                            continue
                        }

                        if (
                            line.isNotEmpty() ||
                            eventData.isEmpty()
                        ) {
                            continue
                        }

                        val payload = eventData.toString()
                        eventData.setLength(0)

                        if (payload == "[DONE]") {
                            break
                        }

                        val event = JSONObject(payload)

                        when (event.optString("type")) {

                            "response.output_text.delta" -> {

                                answer.append(
                                    event.optString("delta")
                                )

                                if (answer.length > MAX_OUTPUT) {
                                    throw IOException(
                                        "Odpowiedź AI jest zbyt długa."
                                    )
                                }
                            }

                            "response.completed" -> {
                                completed = true
                            }

                            "response.failed",
                            "response.incomplete",
                            "error" -> {
                                throw IOException(
                                    "Model AI nie zakończył odpowiedzi."
                                )
                            }
                        }
                    }
                }

            if (!completed) {
                throw IOException(
                    "Przerwano połączenie z modelem AI."
                )
            }

            if (answer.isBlank()) {
                throw IOException(
                    "Model AI nie zwrócił odpowiedzi tekstowej."
                )
            }

            return answer.toString().trim()

        } finally {

            body.fill(0)
            connection.disconnect()
        }
    }
}

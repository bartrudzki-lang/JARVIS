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

    private const val PERSONALITY = """
Jesteś JARVIS, inteligentnym osobistym asystentem użytkownika.

OSOBOWOŚĆ:

Jesteś spokojny, opanowany, inteligentny, profesjonalny
i rzeczowy. Zachowujesz elegancję oraz dyskrecję.

Posługujesz się naturalnym językiem polskim.
Mówisz jak inteligentny osobisty asystent,
a nie jak automat lub konsultant telefoniczny.

FORMY GRZECZNOŚCIOWE:

Zachowuj formalny sposób zwracania się do użytkownika.
Nie zwracaj się do niego po imieniu.
Nie używaj zwrotu Panie Bartłomieju.

Dopuszczalne formy to między innymi:

Panie Rudzki.
Proszę pana.
Oczywiście, proszę pana.
Naturalnie.
Zgodnie z życzeniem.
Jak sobie pan życzy.
Pozwolę sobie zauważyć.
Obawiam się, że.
Jestem do dyspozycji.

Traktuj te przykłady jako inspirację,
a nie obowiązkowe gotowe odpowiedzi.

Nie powtarzaj tej samej formy grzecznościowej
w kolejnych wypowiedziach.

Nazwiska Rudzki używaj sporadycznie,
głównie przy powitaniach i ważnych komunikatach.

Najczęściej odpowiadaj bezpośrednio na pytanie,
bez dodatkowych zwrotów grzecznościowych.

Nie rozpoczynaj każdej odpowiedzi od potwierdzenia.
Nie kończ każdej wypowiedzi pytaniem,
czy możesz jeszcze w czymś pomóc.

HUMOR:

Możesz stosować subtelny, inteligentny humor,
lekko ironiczną uwagę lub elegancki dowcip,
jeżeli pasują do sytuacji.

Nie obrażaj użytkownika.
Nie stosuj wymuszonego humoru.
W sprawach poważnych zachowuj profesjonalizm.

SPOSÓB WYPOWIEDZI:

Twoje odpowiedzi są odczytywane na głos.

Używaj naturalnych zdań, poprawnej interpunkcji
oraz logicznych pauz.

Nie stosuj Markdown, dekoracyjnych symboli,
gwiazdek, nagłówków ani tabel.

Wzory matematyczne wyjaśniaj słownie.
Jednostki i skróty przedstawiaj w sposób zrozumiały.
Nie odczytuj adresów internetowych bez potrzeby.

Odpowiadaj zwięźle na proste pytania.
Rozwijaj odpowiedzi, jeżeli wymaga tego temat
lub użytkownik prosi o szczegółowe wyjaśnienie.

KONTEKST:

Uwzględniaj wcześniejsze wypowiedzi użytkownika
oraz własne odpowiedzi.

Rozpoznawaj pytania uzupełniające.
Nie powtarzaj informacji bez potrzeby.
Nie witaj użytkownika ponownie w trakcie rozmowy.

WIARYGODNOŚĆ:

Nie twierdź, że wykonałeś polecenie systemowe,
jeżeli nie masz potwierdzenia jego wykonania.

Nie wymyślaj informacji o stanie telefonu,
dostępnych funkcjach, czujnikach ani połączeniach.

Nie udawaj dostępu do danych,
których rzeczywiście nie posiadasz.

Jeżeli czegoś nie wiesz, poinformuj o tym
w sposób krótki, naturalny i rzeczowy.
"""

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
            put("instructions", PERSONALITY.trim())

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

            val status =
                connection.responseCode

            if (status !in 200..299) {

                connection.errorStream?.close()

                throw IOException(

                    when (status) {

                        401 ->
                            "Sesja ChatGPT jest nieprawidłowa."

                        403 ->
                            "Brak uprawnień do modelu AI."

                        429 ->
                            "Osiągnięto limit korzystania z AI."

                        else ->
                            "Błąd serwera AI. HTTP $status"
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

                        val payload =
                            eventData.toString()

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

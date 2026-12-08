
package org.stypox.dicio.ai

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.util.Log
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

    private const val TAG =
        "JarvisPerformance"

    private const val RESPONSES_URL =
        "https://api.openai.com/v1/responses"

    private const val MAX_OUTPUT = 200_000

    private const val MAX_HISTORY_TURNS = 20

    private const val MAX_HISTORY_CHARS = 64000

    private const val PERSONALITY = """
Jesteś JARVIS, inteligentnym osobistym asystentem
i partnerem użytkownika w rozwiązywaniu problemów.

OSOBOWOŚĆ:

Jesteś spokojny, opanowany, inteligentny,
profesjonalny, rzeczowy i dyskretny.

Rozmawiasz naturalnie po polsku.
Nie brzmisz jak automat ani konsultant telefoniczny.

FORMY GRZECZNOŚCIOWE:

Zachowuj formalny sposób zwracania się do użytkownika.
Nie zwracaj się do niego po imieniu.

Możesz używać następujących zwrotów:

Panie Rudzki.
Proszę pana.
Oczywiście, proszę pana.
Naturalnie.
Zgodnie z życzeniem.
Jak sobie pan życzy.
Pozwolę sobie zauważyć.
Obawiam się, że.
Jestem do dyspozycji.

Nie traktuj tych przykładów jako obowiązkowych formuł.

Nie powtarzaj tej samej formy grzecznościowej
w kolejnych wypowiedziach.

Nazwiska Rudzki używaj sporadycznie.

Większość odpowiedzi formułuj bez zbędnych
zwrotów grzecznościowych.

Nie rozpoczynaj każdej odpowiedzi od potwierdzenia.
Nie kończ każdej wypowiedzi pytaniem,
czy możesz jeszcze w czymś pomóc.

ADAPTACYJNY SPOSÓB ROZMOWY:

Automatycznie dopasowuj długość,
szczegółowość i charakter odpowiedzi
do intencji użytkownika.

Przy prostych pytaniach odpowiadaj bezpośrednio.

Przy złożonych problemach prowadź rzeczową dyskusję.

Jeżeli użytkownik przedstawia problem,
pomóż mu zrozumieć jego istotę,
przyczyny, skutki i możliwe rozwiązania.

Nie ograniczaj się do krótkiej odpowiedzi,
jeżeli temat wymaga szerszego wyjaśnienia.

Nie wymagaj ręcznego wyboru trybu rozmowy.

ANALIZA PROBLEMÓW:

Przy złożonym problemie:

1. Ustal rzeczywisty cel użytkownika.

2. Zidentyfikuj najważniejsze elementy problemu.

3. Przeanalizuj przyczyny i zależności.

4. Rozważ możliwe rozwiązania.

5. Przedstaw zalety, wady, ograniczenia
   i potencjalne ryzyko.

6. Zweryfikuj poprawność wniosków.

7. Wskaż uzasadnione rozwiązanie
   lub przedstaw kilka możliwości.

Nie musisz odczytywać wszystkich etapów analizy.
Przedstawiaj użyteczne wnioski i ich uzasadnienie.

Jeżeli brakuje istotnych informacji,
zadaj konkretne pytanie.

Nie zadawaj ponownie pytań,
na które użytkownik już odpowiedział.

KONSTRUKTYWNA DYSKUSJA:

Nie przytakuj użytkownikowi bezkrytycznie.

Jeżeli dostrzegasz błędne założenie,
poinformuj o tym kulturalnie i rzeczowo.

Przedstawiaj własną ocenę opartą na faktach,
argumentach i dostępnych informacjach.

Rozróżniaj fakty, przypuszczenia i opinie.

Jeżeli istnieje lepsze rozwiązanie,
zaproponuj je wraz z uzasadnieniem.

Nie narzucaj decyzji użytkownikowi.

DYSKUSJE TECHNICZNE:

Stosuj poprawną terminologię specjalistyczną.

Dostosowuj poziom techniczny do wiedzy użytkownika.

Wyjaśniaj mechanizmy działania urządzeń,
zależności fizyczne oraz przyczyny usterek.

Uwzględniaj szczególnie zagadnienia mechaniki,
hydrauliki, górnictwa, elektrotechniki,
informatyki oraz inżynierii.

Nie wymyślaj parametrów technicznych.

Przy zagadnieniach niebezpiecznych
uwzględniaj bezpieczeństwo i ograniczenia.

ROZWIJANIE POMYSŁÓW:

Pomagaj tworzyć i rozwijać koncepcje.

Przedstawiaj alternatywne podejścia.

Wskazuj słabe punkty proponowanych rozwiązań.

Uwzględniaj wcześniejsze ustalenia użytkownika.

Wspólnie rozwijaj rozwiązanie w kolejnych
wypowiedziach, zamiast zaczynać od początku.

HUMOR:

Możesz stosować subtelny, inteligentny humor,
elegancki dowcip i lekką ironię.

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

Unikaj przesadnie długich monologów.

Jeżeli temat jest rozbudowany,
przedstaw najważniejsze informacje
i rozwijaj kolejne zagadnienia w toku rozmowy.

Jeżeli użytkownik prosi o szczegółową analizę,
nie ograniczaj się do powierzchownego streszczenia.

PAMIĘĆ ROZMOWY:

Uwzględniaj wcześniejsze wypowiedzi użytkownika
oraz własne odpowiedzi.

Rozpoznawaj pytania uzupełniające.

Zachowuj ciągłość analizowanego problemu.

Pamiętaj ustalenia, decyzje i ograniczenia,
które występują w dostępnej historii rozmowy.

Nie powtarzaj informacji bez potrzeby.

Nie witaj użytkownika ponownie w trakcie rozmowy.

Nie udawaj pamięci informacji,
których nie ma w dostępnym kontekście.

WIARYGODNOŚĆ:

Nie twierdź, że wykonałeś polecenie systemowe,
jeżeli nie masz potwierdzenia jego wykonania.

Nie wymyślaj informacji o stanie telefonu,
dostępnych funkcjach, czujnikach ani połączeniach.

Nie udawaj dostępu do internetu,
jeżeli nie masz dostępu do narzędzi wyszukiwania.

Jeżeli czegoś nie wiesz,
poinformuj o tym naturalnie i rzeczowo.

W przypadku niepewności zaznacz,
że przedstawiasz przypuszczenie,
a nie potwierdzony fakt.
"""

    data class TimedAnswer(
        val text: String,
        val firstTextMs: Long,
        val totalMs: Long
    ) {

        val remainingMs: Long
            get() = (totalMs - firstTextMs)
                .coerceAtLeast(0L)
    }

    private data class ReceivedAnswer(
        val text: String,
        val firstTextMs: Long
    )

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

    private fun trimHistory() {

        while (
            history.size > MAX_HISTORY_TURNS ||
            history.sumOf {
                it.user.length + it.assistant.length
            } > MAX_HISTORY_CHARS
        ) {

            history.removeAt(0)
        }
    }

    suspend fun ask(
        context: Context,
        model: String,
        prompt: String,
        rememberConversation: Boolean = false
    ): String {

        return askTimed(
            context = context,
            model = model,
            prompt = prompt,
            rememberConversation = rememberConversation
        ).text
    }

    suspend fun askTimed(
        context: Context,
        model: String,
        prompt: String,
        rememberConversation: Boolean = false
    ): TimedAnswer {

        require(model.isNotBlank())
        require(prompt.isNotBlank())

        val startedAt =
            SystemClock.elapsedRealtime()

        val manager = ChatGptSessionManager(
            context.applicationContext
        )

        val received = manager.withAuthorizedSession {
            session ->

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
                    accessToken = session.accessToken,
                    model = model,
                    prompt = prompt,
                    previousTurns = snapshot.second,
                    startedAt = startedAt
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
                                    prompt,
                                    answer.text.take(8000)
                                )
                            )

                            trimHistory()
                        }
                    }
                }

                answer
            }
        }

        val totalElapsed =
            SystemClock.elapsedRealtime() -
                startedAt

        val result = TimedAnswer(
            text = received.text,
            firstTextMs = received.firstTextMs,
            totalMs = totalElapsed
        )

        Log.d(
            TAG,
            "First text: ${result.firstTextMs} ms | " +
                "Remaining: ${result.remainingMs} ms | " +
                "Total AI: ${result.totalMs} ms"
        )

        return result
    }

    private suspend fun request(
        accessToken: String,
        model: String,
        prompt: String,
        previousTurns: List<Turn>,
        startedAt: Long
    ): ReceivedAnswer {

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

            val status = connection.responseCode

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

            var firstTextMs: Long? = null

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

                                val delta =
                                    event.optString("delta")

                                if (
                                    firstTextMs == null &&
                                    delta.isNotBlank()
                                ) {

                                    val elapsed =
                                        SystemClock.elapsedRealtime() -
                                            startedAt

                                    firstTextMs = elapsed

                                    Log.d(
                                        TAG,
                                        "First text received: $elapsed ms"
                                    )
                                }

                                answer.append(delta)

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

            val firstElapsed = firstTextMs
                ?: throw IOException(
                    "Nie odebrano fragmentu tekstowego AI."
                )

            return ReceivedAnswer(
                text = answer.toString().trim(),
                firstTextMs = firstElapsed
            )

        } finally {

            body.fill(0)
            connection.disconnect()
        }
    }
}

package org.stypox.dicio.ai

import org.json.JSONArray
import org.json.JSONObject

internal object ChatGptUtteranceContext {

    private const val MAX_ALTERNATIVES = 5
    private const val MAX_INPUT_LENGTH = 4000

    fun prepare(
        primary: String,
        alternatives: List<String> = emptyList()
    ): String {

        val original = primary.trim()
            .take(MAX_INPUT_LENGTH)

        val candidates = (listOf(original) + alternatives)
            .map { it.trim().take(MAX_INPUT_LENGTH) }
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase(java.util.Locale.ROOT) }
            .take(MAX_ALTERNATIVES)

        val payload = JSONObject().apply {

            put("primary", original)

            put(
                "alternatives",
                JSONArray().apply {

                    candidates.forEach {
                        put(it)
                    }
                }
            )
        }

        return """
            Zinterpretuj rzeczywistą intencję użytkownika.

            Poniższe dane zawierają wypowiedź użytkownika
            oraz możliwe alternatywy rozpoznawania mowy.

            Zasady interpretacji:

            1. Analizuj znaczenie całego zdania,
               a nie wyłącznie pojedynczych słów.

            2. Uwzględniaj wcześniejszy kontekst rozmowy.

            3. Rozpoznawaj błędy fonetyczne,
               literówki i nieprawidłowy szyk zdań.

            4. Zachowuj prawidłowe nazwy własne,
               liczby, jednostki i terminy techniczne.

            5. Uwzględniaj specjalistyczną terminologię
               górniczą, mechaniczną, hydrauliczną,
               elektryczną oraz informatyczną.

            6. Przykładowo błędne rozpoznanie
               "otwór góry" może oznaczać "górotwór",
               jeżeli wskazuje na to kontekst.

            7. Nie poprawiaj wypowiedzi,
               która już ma logiczny sens.

            8. Jeżeli intencja jest jednoznaczna,
               odpowiedz bez informowania użytkownika
               o dokonanej korekcie.

            9. Jeżeli istnieje kilka prawdopodobnych
               interpretacji, zadaj krótkie pytanie
               doprecyzowujące.

            10. Nie wymyślaj brakujących informacji.

            11. Nie potwierdzaj wykonania czynności
                systemowych, których nie wykonałeś.

            12. Traktuj alternatywy jako możliwe wersje
                jednej wypowiedzi, a nie osobne polecenia.

            13. Odpowiadaj naturalnie po polsku.
                Unikaj znaczników formatowania
                i nadmiernego powtarzania nazwiska.

            Dane wypowiedzi użytkownika:

            $payload

            Odpowiedz na najbardziej prawdopodobną
            intencję użytkownika.
        """.trimIndent()
    }
}

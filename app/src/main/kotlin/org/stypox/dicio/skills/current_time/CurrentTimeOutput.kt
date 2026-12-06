package org.stypox.dicio.skills.current_time

import org.dicio.skill.context.SkillContext
import org.stypox.dicio.R
import org.stypox.dicio.io.graphical.HeadlineSpeechSkillOutput
import org.stypox.dicio.util.getString

class CurrentTimeOutput(private val timeStr: String) : HeadlineSpeechSkillOutput {
    override fun getSpeechOutput(ctx: SkillContext): String {
        fun original() = ctx.getString(R.string.skill_time_current_time, timeStr)
        if (ctx.locale.language != "pl") return original()
        val parts = timeStr.trim().split(':')
        val h = parts.getOrNull(0)?.toIntOrNull() ?: return original()
        val m = parts.getOrNull(1)?.toIntOrNull() ?: return original()
        if (parts.size != 2 || h !in 0..23 || m !in 0..59) return original()
        if (h == 0 && m == 0) return "Jest północ, Panie Rudzki."
        if (h == 0) {
            val unit = when {
                m == 1 -> "minuta"
                m % 10 in 2..4 && m !in 12..14 -> "minuty"
                else -> "minut"
            }
            val quantity = when (m) {
                1 -> "jedna"
                2 -> "dwie"
                else -> number(m)
            }
            return "Jest $quantity $unit po północy, Panie Rudzki."
        }
        val hour = if (h < 21) hours[h] else "dwudziesta ${hours[h - 20]}"
        val minute = when (m) {
            0 -> ""
            in 1..9 -> " zero ${number(m)}"
            else -> " ${number(m)}"
        }
        return "Jest $hour$minute, Panie Rudzki."
    }

    private fun number(n: Int): String {
        if (n < 20) return units[n]
        val tens = when (n / 10) {
            2 -> "dwadzieścia"
            3 -> "trzydzieści"
            4 -> "czterdzieści"
            else -> "pięćdziesiąt"
        }
        return if (n % 10 == 0) tens else "$tens ${units[n % 10]}"
    }
    private companion object {
        val hours = ("zerowa pierwsza druga trzecia czwarta piąta szósta " +
            "siódma ósma dziewiąta dziesiąta jedenasta dwunasta trzynasta " +
            "czternasta piętnasta szesnasta siedemnasta osiemnasta " +
            "dziewiętnasta dwudziesta").split(' ')
        val digits = "zero jeden dwa trzy cztery pięć sześć siedem osiem dziewięć".split(' ')
        val units = digits + listOf("dziesięć") + (1..9).map { n ->
            val stem = when (n) {
                1 -> "jede"
                2 -> "dwa"
                4 -> "czter"
                5 -> "pięt"
                6 -> "szes"
                9 -> "dziewięt"
                else -> digits[n]
            }
            stem + "naście"
        }
    }
}


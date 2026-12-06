package org.stypox.dicio.skills.current_time

import org.dicio.skill.context.SkillContext
import org.stypox.dicio.R
import org.stypox.dicio.io.graphical.HeadlineSpeechSkillOutput
import org.stypox.dicio.util.getString

class CurrentTimeOutput(
    private val timeStr: String,
) : HeadlineSpeechSkillOutput {

    private val hours = listOf(
        "zerowa", "pierwsza", "druga",
        "trzecia", "czwarta", "piąta",
        "szósta", "siódma", "ósma",
        "dziewiąta", "dziesiąta", "jedenasta",
        "dwunasta", "trzynasta", "czternasta",
        "piętnasta", "szesnasta", "siedemnasta",
        "osiemnasta", "dziewiętnasta",
        "dwudziesta", "dwudziesta pierwsza",
        "dwudziesta druga", "dwudziesta trzecia"
    )

    private val numbers = listOf(
        "zero", "jeden", "dwa", "trzy",
        "cztery", "pięć", "sześć", "siedem",
        "osiem", "dziewięć", "dziesięć",
        "jedenaście", "dwanaście", "trzynaście",
        "czternaście", "piętnaście", "szesnaście

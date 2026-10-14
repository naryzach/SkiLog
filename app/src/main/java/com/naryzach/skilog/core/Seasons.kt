package com.naryzach.skilog.core

import java.time.LocalDate
import java.time.Month
import java.time.format.TextStyle
import java.util.Locale

/** A ski season runs from [startMonth] of [startYear] for twelve months (July to June by default, so 2026/27). */
data class Season(val startYear: Int, val startMonth: Int = DEFAULT_START_MONTH) : Comparable<Season> {
    val first: LocalDate get() = LocalDate.of(startYear, startMonth, 1)
    val last: LocalDate get() = first.plusYears(1).minusDays(1)

    val label: String
        get() = if (startMonth == 1) "$startYear" else "$startYear/${((startYear + 1) % 100).toString().padStart(2, '0')}"

    operator fun contains(date: LocalDate): Boolean = date >= first && date <= last

    override fun compareTo(other: Season): Int = startYear.compareTo(other.startYear)

    companion object {
        const val DEFAULT_START_MONTH = 7

        fun of(date: LocalDate, startMonth: Int = DEFAULT_START_MONTH): Season =
            Season(if (date.monthValue >= startMonth) date.year else date.year - 1, startMonth)

        fun monthName(month: Int): String = Month.of(month).getDisplayName(TextStyle.FULL, Locale.getDefault())
    }
}

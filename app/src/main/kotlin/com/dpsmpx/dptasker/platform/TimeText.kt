package com.dpsmpx.dptasker.platform

import android.content.Context
import android.text.format.DateFormat
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/** Даты и время строкой: язык и 12/24 часа — как в системе. */
object TimeText {
    fun time(context: Context, hour: Int, minute: Int): String {
        val locale = context.resources.configuration.locales[0]
        val pattern = DateFormat.getBestDateTimePattern(locale, if (DateFormat.is24HourFormat(context)) "Hm" else "hm")
        return DateTimeFormatter.ofPattern(pattern, locale).format(LocalTime.of(hour, minute))
    }

    fun date(context: Context, date: LocalDate): String {
        val locale = context.resources.configuration.locales[0]
        val skeleton = if (date.year != LocalDate.now().year) "EEEdMMMyyyy" else "EEEdMMM"
        return DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale).format(date)
    }
}

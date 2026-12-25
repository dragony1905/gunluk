package com.dragony.gunluk.ui

import android.content.Context
import com.dragony.gunluk.R
import com.dragony.gunluk.data.GnlPrefs
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** Words for dates and times in the app's language: "Today", "Yesterday", "Fri, 28 March", "21:30". */
object GnlText {

    fun locale(ctx: Context): Locale = ctx.resources.configuration.locales[0] ?: Locale.getDefault()

    /** "Today", "Yesterday", else a long date ("28 March, Friday" / "28 Mart Cuma"). */
    fun dayTitle(ctx: Context, d: LocalDate, today: LocalDate = LocalDate.now()): String = when (d) {
        today -> ctx.getString(R.string.gnl_today)
        today.minusDays(1) -> ctx.getString(R.string.gnl_yesterday)
        else -> longDate(ctx, d)
    }

    /** "28 March, Friday" (tr: "28 Mart Cuma"); adds the year when it is not this year. */
    fun longDate(ctx: Context, d: LocalDate): String {
        val loc = locale(ctx)
        val thisYear = d.year == LocalDate.now().year
        val pattern = if (loc.language == "tr") {
            if (thisYear) "d MMMM EEEE" else "d MMMM yyyy EEEE"
        } else {
            if (thisYear) "EEEE, d MMMM" else "EEEE, d MMMM yyyy"
        }
        return d.format(DateTimeFormatter.ofPattern(pattern, loc))
    }

    /** "28 Mar" (adds the year when not this year). */
    fun shortDate(ctx: Context, d: LocalDate): String {
        val loc = locale(ctx)
        val pattern = if (d.year == LocalDate.now().year) "d MMM" else "d MMM yyyy"
        return d.format(DateTimeFormatter.ofPattern(pattern, loc))
    }

    /** "March 2026" / "Mart 2026". */
    fun monthYear(ctx: Context, ym: YearMonth): String {
        val m = ym.month.getDisplayName(TextStyle.FULL_STANDALONE, locale(ctx))
        return m.replaceFirstChar { it.titlecase(locale(ctx)) } + " " + ym.year
    }

    /** "21:30" (24-hour, as in Turkey). */
    fun time(minute: Int): String = GnlPrefs.formatMinute(minute)

    /** Short weekday names, Monday first ("Mon".."Sun" / "Pzt".."Paz"). */
    fun weekdaysShort(ctx: Context): List<String> =
        DayOfWeek.values().map { it.getDisplayName(TextStyle.SHORT_STANDALONE, locale(ctx)) }

    /** One-letter weekday names for the calendar header, Monday first. */
    fun weekdaysNarrow(ctx: Context): List<String> =
        DayOfWeek.values().map { it.getDisplayName(TextStyle.NARROW_STANDALONE, locale(ctx)) }

    /** "3.6" with the locale's decimal sign. */
    fun oneDecimal(ctx: Context, v: Float): String = String.format(locale(ctx), "%.1f", v)

    /** Greeting for the time of day: "Good morning" / "Günaydın" etc. */
    fun greeting(ctx: Context, hour: Int): String = ctx.getString(
        when (hour) {
            in 5..11 -> R.string.gnl_greet_morning
            in 12..17 -> R.string.gnl_greet_day
            in 18..22 -> R.string.gnl_greet_evening
            else -> R.string.gnl_greet_night
        }
    )
}

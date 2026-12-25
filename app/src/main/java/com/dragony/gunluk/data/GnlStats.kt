package com.dragony.gunluk.data

import java.time.DayOfWeek
import java.time.LocalDate

/** Numbers for the stats tab and the today screen. All pure functions over a list of entries. */
object GnlStats {

    data class TagStat(val tag: String, val count: Int, val average: Float)

    /** Average mood per day for days that have entries. */
    fun dayAverages(entries: List<GnlEntry>): Map<LocalDate, Float> =
        entries.groupBy { it.date }.mapValues { (_, l) -> l.map { it.mood }.average().toFloat() }

    fun average(entries: List<GnlEntry>): Float? =
        if (entries.isEmpty()) null else entries.map { it.mood }.average().toFloat()

    /** Count of entries per mood: index 0 = mood 1 (awful) ... index 4 = mood 5 (great). */
    fun distribution(entries: List<GnlEntry>): IntArray {
        val out = IntArray(5)
        entries.forEach { out[(it.mood - 1).coerceIn(0, 4)]++ }
        return out
    }

    /**
     * Days in a row with at least one entry, ending today (or yesterday, so the streak is not
     * shown as broken before today's entry is written).
     */
    fun currentStreak(entries: List<GnlEntry>, today: LocalDate = LocalDate.now()): Int {
        val days = entries.map { it.date }.toHashSet()
        var d = if (today in days) today else today.minusDays(1)
        var n = 0
        while (d in days) {
            n++
            d = d.minusDays(1)
        }
        return n
    }

    fun bestStreak(entries: List<GnlEntry>): Int {
        val days = entries.map { it.date }.distinct().sorted()
        var best = 0
        var run = 0
        var prev: LocalDate? = null
        for (d in days) {
            run = if (prev != null && prev.plusDays(1) == d) run + 1 else 1
            if (run > best) best = run
            prev = d
        }
        return best
    }

    /** Number of distinct days with an entry. */
    fun daysWritten(entries: List<GnlEntry>): Int = entries.map { it.date }.distinct().size

    /** Tags by how often they were used, with the average mood of the entries that had them. */
    fun tagStats(entries: List<GnlEntry>): List<TagStat> {
        val map = HashMap<String, MutableList<Int>>()
        entries.forEach { e -> e.tags.forEach { t -> map.getOrPut(t) { mutableListOf() } += e.mood } }
        return map.map { (t, moods) -> TagStat(t, moods.size, moods.average().toFloat()) }
            .sortedWith(compareByDescending<TagStat> { it.count }.thenByDescending { it.average })
    }

    /** Average mood per weekday, Monday first (null where there is no entry). */
    fun weekdayAverages(entries: List<GnlEntry>): List<Float?> =
        DayOfWeek.values().map { dow ->
            val l = entries.filter { it.date.dayOfWeek == dow }
            if (l.isEmpty()) null else l.map { it.mood }.average().toFloat()
        }

    /** One value per day from [from] to [to] inclusive: the day's average or null. */
    fun series(entries: List<GnlEntry>, from: LocalDate, to: LocalDate): List<Pair<LocalDate, Float?>> {
        val avg = dayAverages(entries)
        val out = ArrayList<Pair<LocalDate, Float?>>()
        var d = from
        while (!d.isAfter(to)) {
            out += d to avg[d]
            d = d.plusDays(1)
        }
        return out
    }
}

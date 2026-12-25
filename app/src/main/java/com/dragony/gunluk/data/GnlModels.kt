package com.dragony.gunluk.data

import androidx.annotation.ColorInt
import androidx.annotation.StringRes
import com.dragony.gunluk.R
import java.time.LocalDate

/** The five moods, worst (1) to best (5). Colors are fixed (they mean the same in every theme). */
enum class GnlMood(
    val level: Int,
    @StringRes val label: Int,
    @ColorInt val color: Int,
    @ColorInt val color2: Int,
) {
    AWFUL(1, R.string.gnl_mood_1, 0xFFEF4444.toInt(), 0xFFF87171.toInt()),
    BAD(2, R.string.gnl_mood_2, 0xFFF97316.toInt(), 0xFFFBBF24.toInt()),
    OKAY(3, R.string.gnl_mood_3, 0xFF6366F1.toInt(), 0xFF38BDF8.toInt()),
    GOOD(4, R.string.gnl_mood_4, 0xFF14B8A6.toInt(), 0xFF84CC16.toInt()),
    GREAT(5, R.string.gnl_mood_5, 0xFF16A34A.toInt(), 0xFF4ADE80.toInt());

    companion object {
        /** Best first, as the pickers show them. */
        val bestFirst: List<GnlMood> = values().sortedByDescending { it.level }

        fun of(level: Int): GnlMood = values().firstOrNull { it.level == level } ?: OKAY

        /** Mood for an average such as 3.6 (rounded). */
        fun ofAverage(avg: Float): GnlMood = of(Math.round(avg).coerceIn(1, 5))

        /** Color for an average between two moods, blended. */
        @ColorInt
        fun colorFor(avg: Float): Int {
            val a = avg.coerceIn(1f, 5f)
            val lo = of(kotlin.math.floor(a).toInt())
            val hi = of(kotlin.math.ceil(a).toInt())
            val t = a - kotlin.math.floor(a)
            return blend(lo.color, hi.color, t)
        }

        @ColorInt
        fun blend(@ColorInt c1: Int, @ColorInt c2: Int, t: Float): Int {
            val f = t.coerceIn(0f, 1f)
            fun ch(shift: Int): Int {
                val a = (c1 shr shift) and 0xFF
                val b = (c2 shr shift) and 0xFF
                return (a + (b - a) * f).toInt() and 0xFF
            }
            return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
        }
    }
}

/** A ready-made activity tag. The id is stored; the label comes from strings. */
data class GnlTagDef(val id: String, val emoji: String, @StringRes val label: Int)

object GnlTags {
    const val CUSTOM_PREFIX = "c:"

    val presets: List<GnlTagDef> = listOf(
        GnlTagDef("work", "\uD83D\uDCBC", R.string.gnl_tag_work),
        GnlTagDef("family", "\uD83C\uDFE1", R.string.gnl_tag_family),
        GnlTagDef("friends", "\uD83E\uDEC2", R.string.gnl_tag_friends),
        GnlTagDef("love", "\u2764\uFE0F", R.string.gnl_tag_love),
        GnlTagDef("sport", "\uD83C\uDFC3", R.string.gnl_tag_sport),
        GnlTagDef("sleep", "\uD83D\uDE34", R.string.gnl_tag_sleep),
        GnlTagDef("food", "\uD83C\uDF7D\uFE0F", R.string.gnl_tag_food),
        GnlTagDef("study", "\uD83D\uDCDA", R.string.gnl_tag_study),
        GnlTagDef("hobby", "\uD83C\uDFA8", R.string.gnl_tag_hobby),
        GnlTagDef("music", "\uD83C\uDFB5", R.string.gnl_tag_music),
        GnlTagDef("games", "\uD83C\uDFAE", R.string.gnl_tag_games),
        GnlTagDef("nature", "\uD83C\uDF33", R.string.gnl_tag_nature),
        GnlTagDef("travel", "\u2708\uFE0F", R.string.gnl_tag_travel),
        GnlTagDef("shopping", "\uD83D\uDECD\uFE0F", R.string.gnl_tag_shopping),
        GnlTagDef("health", "\uD83E\uDE7A", R.string.gnl_tag_health),
        GnlTagDef("rest", "\uD83D\uDECB\uFE0F", R.string.gnl_tag_rest),
        GnlTagDef("stress", "\uD83D\uDE23", R.string.gnl_tag_stress),
        GnlTagDef("weather", "\u26C5", R.string.gnl_tag_weather),
    )

    fun preset(id: String): GnlTagDef? = presets.firstOrNull { it.id == id }

    fun isCustom(id: String): Boolean = id.startsWith(CUSTOM_PREFIX)

    fun customId(name: String): String = CUSTOM_PREFIX + name.trim()

    /** Emoji for a tag id (custom tags get a small dot). */
    fun emoji(id: String): String = preset(id)?.emoji ?: "\u2022"

    /** "Work" / "İş", or the custom name the user typed. */
    fun label(ctx: android.content.Context, id: String): String =
        preset(id)?.let { ctx.getString(it.label) } ?: id.removePrefix(CUSTOM_PREFIX)
}

/**
 * One diary entry. [minute] is minutes after midnight. [mood] is 1..5.
 * [id] is 0 for an entry that has not been saved yet.
 */
data class GnlEntry(
    val id: Long = 0L,
    val date: LocalDate,
    val minute: Int,
    val mood: Int,
    val tags: List<String> = emptyList(),
    val note: String = "",
    val created: Long = 0L,
    val updated: Long = 0L,
) {
    val moodEnum: GnlMood get() = GnlMood.of(mood)
}

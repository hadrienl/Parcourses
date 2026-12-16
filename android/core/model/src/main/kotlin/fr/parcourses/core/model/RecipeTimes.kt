package fr.parcourses.core.model

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.ceil

// Temps d'une recette et rappel « à lancer la veille » (#225). Fonctions pures, mêmes noms que sur iOS ;
// règles et vecteurs : shared/reference/recipe_times.ts, shared/test-vectors/recipe-times/.

/** Durées ISO 8601 `PT…H…M…S` des recettes (`prepTime`, `cookTime`, `totalTime`). */
object RecipeDuration {
    /** Plafond de lecture : 100 h, comme `menus.recipe_minutes` en base. */
    const val MAX_MINUTES = 6000
    private const val SECONDS_PER_MINUTE = 60.0
    private const val MINUTES_PER_HOUR = 60
    private const val MILLIS = 1000.0
    private val TOKEN = Regex("([0-9.]+)([HMS])")
    private val UNIT_SECONDS = mapOf("H" to 3600.0, "M" to SECONDS_PER_MINUTE, "S" to 1.0)

    /**
     * Minutes d'une durée, arrondies à la minute supérieure. Lecture tolérante (secondes et décimales des recettes
     * antérieures à #225) ; `null` si la valeur manque, est illisible ou dépasse 100 h. `PT0M` vaut 0.
     */
    fun minutes(iso: String?): Int? = seconds(iso)?.let { ceil(it / SECONDS_PER_MINUTE).toInt() }

    /**
     * Secondes d'une durée, lues comme [minutes] : base des minuteurs d'étape (#229). Arrondies au millième, pour la
     * minute ou la seconde supérieure : 1.1 × 3600 vaut 3960,0000000000005.
     */
    fun seconds(iso: String?): Double? {
        val body = iso?.takeIf { it.startsWith("PT") }?.substring(2).orEmpty()
        val tokens = TOKEN.findAll(body).toList()
        // Un nombre illisible (« 1.2.3 ») rend la somme NaN, donc la durée invalide.
        val seconds =
            tokens.sumOf {
                (it.groupValues[1].toDoubleOrNull() ?: Double.NaN) *
                    UNIT_SECONDS.getValue(
                        it.groupValues[2],
                    )
            }
        val valid =
            tokens.isNotEmpty() && tokens.sumOf { it.value.length } == body.length && !seconds.isNaN() &&
                seconds <= MAX_MINUTES * SECONDS_PER_MINUTE
        return if (valid) Math.round(seconds * MILLIS) / MILLIS else null
    }

    /** « 35 min », « 1 h », « 1 h 05 ». */
    fun text(minutes: Int): String {
        val hours = minutes / MINUTES_PER_HOUR
        val rest = minutes % MINUTES_PER_HOUR
        return when {
            hours == 0 -> "$minutes min"
            rest == 0 -> "$hours h"
            else -> "$hours h ${rest.toString().padStart(2, '0')}"
        }
    }

    /** Pour TalkBack : « 35 minutes », « 1 heure 5 minutes ». */
    fun spoken(minutes: Int): String {
        val hours = minutes / MINUTES_PER_HOUR
        val rest = minutes % MINUTES_PER_HOUR
        val parts = mutableListOf<String>()
        if (hours > 0) parts += "$hours heure${if (hours > 1) "s" else ""}"
        if (rest > 0 || hours == 0) parts += "$rest minute${if (rest > 1) "s" else ""}"
        return parts.joinToString(" ")
    }
}

/** Temps calculés d'une recette. */
data class RecipeTimes(
    /** Préparation ; `null` si absente ou nulle. */
    val prepMinutes: Int?,
    /** Cuisson ; 0 = sans cuisson ; `null` si absente. */
    val cookMinutes: Int?,
    /** Avant de passer à table : `totalTime`, sinon préparation + cuisson ; `null` sans aucun temps. */
    val totalMinutes: Int?,
    /** Attente (repos, marinade…), seulement si les trois temps sont connus. */
    val waitMinutes: Int?,
    /** Temps passé à cuisiner = préparation + cuisson ; `null` s'il est nul. */
    val activeMinutes: Int?,
    /** Jours d'avance pour lancer la recette ; `null` sous 8 h. */
    val startDaysBefore: Int?,
) {
    companion object {
        /** Temps lus dans le JSON de la recette ; un `totalTime` plus court que préparation + cuisson est ignoré. */
        fun of(
            prepTime: String?,
            cookTime: String?,
            totalTime: String?,
        ): RecipeTimes {
            val prep = RecipeDuration.minutes(prepTime)?.takeIf { it > 0 }
            val cook = RecipeDuration.minutes(cookTime)
            val sum = if (prep == null && cook == null) null else (prep ?: 0) + (cook ?: 0)
            val total = total(RecipeDuration.minutes(totalTime), sum)
            val wait = if (total != null && prep != null && cook != null) total - prep - cook else 0
            return RecipeTimes(
                prepMinutes = prep,
                cookMinutes = cook,
                totalMinutes = total,
                waitMinutes = wait.takeIf { it > 0 },
                activeMinutes = sum?.takeIf { it > 0 },
                startDaysBefore = RecipeStart.startDaysBefore(total),
            )
        }

        /** `totalTime` s'il couvre préparation + cuisson, sinon leur somme ; `null` si rien n'est positif. */
        private fun total(
            given: Int?,
            sum: Int?,
        ): Int? =
            when {
                given != null && given > 0 && given >= (sum ?: 0) -> given
                sum != null && sum > 0 -> sum
                else -> null
            }
    }
}

/** Rappel « à lancer la veille » : puce, bandeau et notifications locales. */
object RecipeStart {
    /** Seuil : un total d'au moins 8 h se lance un jour avant. */
    const val THRESHOLD_MINUTES = 8 * 60

    /** Jusqu'à 26 h : lancé la veille à 18 h pour un repas vers 20 h le lendemain. */
    private const val EVE_MINUTES = 26 * 60
    private const val DAY_MINUTES = 24.0 * 60

    /** Heure du rappel, le jour du lancement (heure locale). */
    val REMINDER_TIME: LocalTime = LocalTime.of(18, 0)

    /** Nombre de rappels programmés au plus. */
    const val MAX_REMINDERS = 20

    /** 1 (la veille) de 8 h à 26 h, un jour de plus par tranche de 24 h au-delà ; `null` sous 8 h. */
    fun startDaysBefore(totalMinutes: Int?): Int? {
        if (totalMinutes == null || totalMinutes < THRESHOLD_MINUTES) return null
        return 1 + maxOf(0, ceil((totalMinutes - EVE_MINUTES) / DAY_MINUTES).toInt())
    }

    /** « À lancer la veille », « À lancer l'avant-veille », « À lancer 3 jours avant ». */
    fun startLabel(days: Int): String =
        when {
            days <= 1 -> "À lancer la veille"
            days == 2 -> "À lancer l'avant-veille"
            else -> "À lancer $days jours avant"
        }

    /** « demain » si le repas est le lendemain de [from], sinon le jour de la semaine (« jeudi »). */
    fun mealDayText(
        from: LocalDate,
        meal: LocalDate,
    ): String = if (from.plusDays(1) == meal) "demain" else meal.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.FRENCH)

    /** Plat du calendrier vu par le rappel. */
    data class Entry(
        val entryId: String,
        val date: LocalDate,
        val name: String,
        val times: RecipeTimes,
    ) {
        companion object
    }

    data class Notice(
        val entryId: String,
        /** Jour où lancer la recette. */
        val startDate: LocalDate,
        /** « Pour demain : Bœuf mariné, à lancer ce soir ». */
        val banner: String,
        /** « À lancer ce soir, pour demain : 12 h 35 avant de passer à table ». */
        val body: String,
    )

    data class Reminder(
        val notice: Notice,
        /** Identifiant de la notification : `recipe-start-<entryId>`. */
        val id: String,
        val fireAt: LocalDateTime,
        /** Titre : le nom du plat. */
        val title: String,
    )

    private fun notice(entry: Entry): Notice? {
        val days = entry.times.startDaysBefore
        val total = entry.times.totalMinutes
        if (days == null || total == null) return null
        val startDate = entry.date.minusDays(days.toLong())
        val day = mealDayText(startDate, entry.date)
        return Notice(
            entryId = entry.entryId,
            startDate = startDate,
            banner = "Pour $day : ${entry.name}, à lancer ce soir",
            body = "À lancer ce soir, pour $day : ${RecipeDuration.text(total)} avant de passer à table",
        )
    }

    /** Plats à lancer [today], dans l'ordre reçu (jour puis position du plat). */
    fun startsToday(
        today: LocalDate,
        entries: List<Entry>,
    ): List<Notice> = entries.mapNotNull(::notice).filter { it.startDate == today }

    /** Bandeau d'un jour affiché : son titre, et le texte de chaque plat à lancer ce jour-là. */
    data class Banner(
        val title: String,
        val lines: List<Line>,
    ) {
        data class Line(
            val entryId: String,
            val text: String,
        )
    }

    /**
     * Bandeau de [day], vu [today]. « Ce soir » et « demain » ne valent que pour aujourd'hui : un jour à venir (vue
     * jour) nomme le jour du repas. `null` pour un jour passé ou sans plat à lancer.
     */
    fun banner(
        day: LocalDate,
        today: LocalDate,
        entries: List<Entry>,
    ): Banner? {
        val notices = if (day < today) emptyList() else startsToday(day, entries)
        if (notices.isEmpty() || day == today) {
            val lines = notices.map { Banner.Line(it.entryId, it.banner) }
            return Banner("À lancer aujourd'hui", lines).takeIf { lines.isNotEmpty() }
        }
        val starting = notices.map { it.entryId }.toSet()
        val lines =
            entries.filter { it.entryId in starting }.map { entry ->
                val meal = entry.date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.FRENCH)
                Banner.Line(entry.entryId, "Pour $meal : ${entry.name}")
            }
        return Banner("À lancer ce jour-là", lines)
    }

    /** Rappels à programmer : à 18 h le jour du lancement, encore à venir, triés, au plus 20. */
    fun startReminders(
        now: LocalDateTime,
        entries: List<Entry>,
    ): List<Reminder> =
        entries
            .mapNotNull { entry ->
                notice(entry)?.let {
                    Reminder(it, "recipe-start-${entry.entryId}", it.startDate.atTime(REMINDER_TIME), entry.name)
                }
            }.filter { it.fireAt.isAfter(now) }
            .sortedBy { it.fireAt } // tri stable : l'ordre reçu départage
            .take(MAX_REMINDERS)
}

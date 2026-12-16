package fr.parcourses.feature.lists

import fr.parcourses.core.data.repository.ListSummary
import fr.parcourses.core.model.MenuEntry
import fr.parcourses.core.model.RecipeStart
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/** Un jour de la bande de la semaine (`WeekStrip`, #202). Mêmes noms qu'iOS. */
data class WeekDay(
    /** Jour au format des menus (`yyyy-MM-dd`). */
    val id: String,
    /** Initiale du jour (« L », « M »…), affichée. */
    val letter: String,
    /** Nom complet (« mercredi 10 décembre »), pour le lecteur d'écran. */
    val fullName: String,
    val number: Int,
    val isToday: Boolean,
    val isPast: Boolean,
    /** Noms des plats du jour, dans l'ordre du calendrier. */
    val dishes: List<String>,
    /** Premier plat, pour la pastille du jour (vignette composée). */
    val firstEntry: MenuEntry? = null,
)

/**
 * Contenu de l'accueil (#202, lot 2 ; Android #226), calculé à partir des données déjà présentes dans l'app : menus
 * reçus du serveur et listes locales. Fonctions pures, mêmes noms et mêmes règles qu'iOS (`HomeSummary`).
 */
object HomeSummary {
    /** Français, quelle que soit la langue de l'appareil : l'app n'est pas localisée. */
    val locale: Locale = Locale.FRANCE

    private const val MORNING = 5
    private const val EVENING = 18

    /** « Bonjour » de 5 h à 17 h 59, « Bonsoir » ensuite. */
    fun greeting(hour: Int): String = if (hour in MORNING until EVENING) "Bonjour" else "Bonsoir"

    /** « Mercredi 10 décembre ». */
    fun dateTitle(date: LocalDate): String =
        capitalized(date.format(DateTimeFormatter.ofPattern("EEEE d MMMM", locale)))

    /** Plats du jour : ceux du jour dans le calendrier choisi, dans l'ordre du calendrier. */
    fun tonight(
        entries: List<MenuEntry>,
        calendarId: String?,
        day: String,
    ): List<MenuEntry> = entries.filter { it.calendarId == calendarId && it.date == day }.sortedBy { it.position }

    /** Plats de tous les calendriers à lancer [today], pour un repas d'un jour suivant (#225). */
    fun startsToday(
        entries: List<MenuEntry>,
        today: LocalDate,
    ): List<RecipeStart.Notice> =
        RecipeStart.startsToday(
            today,
            entries.mapNotNull { entry ->
                val date = runCatching { LocalDate.parse(entry.date) }.getOrNull() ?: return@mapNotNull null
                RecipeStart.Entry(entry.id, date, entry.recipe.name, entry.recipe.times)
            },
        )

    /** Les sept jours de la semaine (lundi à dimanche) qui contient [today], avec leurs plats. */
    fun week(
        today: LocalDate,
        entries: List<MenuEntry>,
        calendarId: String?,
    ): List<WeekDay> {
        val start = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val names = DateTimeFormatter.ofPattern("EEEE d MMMM", locale)
        return (0L until DAYS_IN_WEEK).map { offset ->
            val day = start.plusDays(offset)
            val id = dayString(day)
            val dishes = tonight(entries, calendarId, id)
            WeekDay(
                id = id,
                letter = day.dayOfWeek.getDisplayName(TextStyle.NARROW, locale).uppercase(locale),
                fullName = day.format(names),
                number = day.dayOfMonth,
                isToday = day == today,
                isPast = day < today,
                dishes = dishes.map { it.recipe.name },
                firstEntry = dishes.firstOrNull(),
            )
        }
    }

    /**
     * Courses en cours : une liste qui a encore des articles à prendre. Une liste entamée (un article coché au moins)
     * passe devant ; puis la plus récemment active ; puis l'ordre des noms, pour un résultat stable.
     */
    fun currentShopping(lists: List<ListSummary>): ListSummary? =
        lists
            .filter { it.remaining > 0 }
            .minWithOrNull(
                compareBy<ListSummary> { it.remaining == it.total }
                    .thenByDescending { it.lastActivity }
                    .thenBy { it.name },
            )

    /** Demain, au format des menus. */
    fun tomorrow(after: LocalDate): String = dayString(after.plusDays(1))

    /** Jour au format des menus (date ISO, toujours grégorienne). */
    fun dayString(date: LocalDate): String = date.toString()

    private const val DAYS_IN_WEEK = 7L

    private fun capitalized(text: String) = text.replaceFirstChar { it.titlecase(locale) }
}

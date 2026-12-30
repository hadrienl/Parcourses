package fr.parcourses.feature.lists

import fr.parcourses.core.model.MenuEntry
import fr.parcourses.core.model.MenuSnapshot
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/** Un jour de l'écran Menus et de la vue jour (#202, lot 3). Mêmes noms qu'iOS. */
data class MenuDay(
    val date: LocalDate,
    val isToday: Boolean,
    val isPast: Boolean,
    /** Plats du calendrier choisi, dans l'ordre du calendrier. */
    val entries: List<MenuEntry>,
) {
    /** Jour au format des menus (`yyyy-MM-dd`). */
    val id: String get() = HomeSummary.dayString(date)
}

/**
 * Semaines de l'écran Menus, du lundi au dimanche (comme la bande de l'accueil), et textes des jours. Fonctions pures,
 * mêmes noms et mêmes règles qu'iOS (`MenuWeek`), donc réunies ici malgré leur nombre.
 */
@Suppress("TooManyFunctions")
object MenuWeek {
    const val DAYS = 7L

    /** Ordre du calendrier : jour, puis position. */
    internal val calendarOrder = compareBy<MenuEntry>({ it.date }, { it.position })

    private val dayAndMonth = format("d MMMM")
    private val weekdayAndDay = format("EEEE d")
    private val full = format("EEEE d MMMM")
    private val weekday = format("EEEE")
    private val shortWeekday = format("EEE")
    private val month = format("MMMM")

    /** Lundi de la semaine qui contient [date]. */
    fun start(of: LocalDate): LocalDate = of.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

    /** Date d'un jour des menus (`yyyy-MM-dd`) ; `null` s'il est illisible. */
    fun date(day: String): LocalDate? = runCatching { LocalDate.parse(day) }.getOrNull()

    /** Un jour, avec ses plats du calendrier choisi. */
    fun menuDay(
        date: LocalDate,
        entries: List<MenuEntry>,
        calendarId: String?,
        today: LocalDate,
    ): MenuDay =
        MenuDay(
            date,
            isToday = date == today,
            isPast = date < today,
            entries = HomeSummary.tonight(entries, calendarId, HomeSummary.dayString(date)),
        )

    /** Les sept jours de la semaine qui commence à [start]. */
    fun days(
        start: LocalDate,
        entries: List<MenuEntry>,
        calendarId: String?,
        today: LocalDate,
    ): List<MenuDay> = (0 until DAYS).map { menuDay(start.plusDays(it), entries, calendarId, today) }

    /** « Cette semaine », « Semaine prochaine », « Semaine dernière », sinon « Semaine du 15 décembre ». */
    fun title(
        start: LocalDate,
        today: LocalDate,
    ): String =
        when (ChronoUnit.WEEKS.between(start(of = today), start)) {
            0L -> "Cette semaine"
            1L -> "Semaine prochaine"
            -1L -> "Semaine dernière"
            else -> "Semaine du ${start.format(dayAndMonth)}"
        }

    /** « 8 – 14 décembre », « 29 décembre – 4 janvier ». */
    fun range(start: LocalDate): String {
        val end = start.plusDays(DAYS - 1)
        return "${startText(start, end)} – ${end.format(dayAndMonth)}"
    }

    /** Pour le lecteur d'écran : « du 8 décembre au 14 décembre ». */
    fun spokenRange(start: LocalDate): String =
        "du ${start.format(dayAndMonth)} au ${start.plusDays(DAYS - 1).format(dayAndMonth)}"

    /** Titre d'un jour dans la semaine : « Mercredi 10 ». */
    fun dayTitle(date: LocalDate): String = capitalized(date.format(weekdayAndDay))

    /** Nom complet : « mercredi 10 décembre ». */
    fun fullName(date: LocalDate): String = date.format(full)

    /** Sous le grand numéro de la vue jour : « Jeudi · décembre ». */
    fun daySubtitle(date: LocalDate): String = "${capitalized(date.format(weekday))} · ${date.format(month)}"

    /** « 1 plat », « 2 plats ». */
    fun dishCount(count: Int): String = "$count plat${if (count > 1) "s" else ""}"

    /** Vue jour : « 2 plats · courses faites » quand tous les plats sont prêts ; « Soirée libre » sans plat. */
    fun dayMeta(entries: List<MenuEntry>): String =
        when {
            entries.isEmpty() -> "Soirée libre"
            entries.all { it.ready } -> "${dishCount(entries.size)} · courses faites"
            else -> dishCount(entries.size)
        }

    /** Jours passés repliés : « Lundi · 1 plat », « Lun. et mar. · 2 plats », « Lun. au jeu. · 0 plat ». */
    fun pastSummary(days: List<MenuDay>): String {
        if (days.isEmpty()) return ""
        val first = days.first().date
        val last = days.last().date
        val names =
            when (days.size) {
                1 -> capitalized(first.format(weekday))
                2 -> "${capitalized(first.format(shortWeekday))} et ${last.format(shortWeekday)}"
                else -> "${capitalized(first.format(shortWeekday))} au ${last.format(shortWeekday)}"
            }
        return "$names · ${dishCount(days.sumOf { it.entries.size })}"
    }

    /**
     * Plat suivant du même calendrier pour la fin de recette : après celui-ci dans l'ordre du calendrier (jour, puis
     * position), et pas avant aujourd'hui (une recette d'hier cuisinée en retard ne propose pas un plat passé). Les
     * plats de [cooked] sont sautés (#408) ; `null` s'il n'en reste aucun à cuisiner.
     */
    fun next(
        after: MenuEntry,
        snapshot: MenuSnapshot,
        today: LocalDate,
        cooked: Set<String>,
    ): MenuEntry? {
        val day = HomeSummary.dayString(today)
        return snapshot.entries
            .filter { it.calendarId == after.calendarId && calendarOrder.compare(it, after) > 0 && it.date >= day }
            .filter { it.id !in cooked }
            .minWithOrNull(calendarOrder)
    }

    /** Surtitre du plat suivant : « Aujourd'hui », « Demain soir », sinon « Jeudi 11 ». */
    fun upNextTitle(
        next: MenuEntry,
        today: LocalDate,
    ): String =
        when (val day = date(next.date)) {
            null -> next.date
            today -> "Aujourd'hui"
            today.plusDays(1) -> "Demain soir"
            else -> dayTitle(day)
        }

    /** Période d'une liste de courses préparée : « Du 8 au 14 décembre ». */
    fun period(
        start: String,
        end: String,
    ): String {
        val from = date(start)
        val to = date(end)
        if (from == null || to == null) return "Du $start au $end"
        return "Du ${startText(from, to)} au ${to.format(dayAndMonth)}"
    }

    /** Premier jour d'une période : sans son mois s'il est celui du dernier. */
    private fun startText(
        start: LocalDate,
        end: LocalDate,
    ): String = if (start.month == end.month) start.dayOfMonth.toString() else start.format(dayAndMonth)

    private fun format(pattern: String) = DateTimeFormatter.ofPattern(pattern, HomeSummary.locale)

    private fun capitalized(text: String) = text.replaceFirstChar { it.titlecase(HomeSummary.locale) }
}

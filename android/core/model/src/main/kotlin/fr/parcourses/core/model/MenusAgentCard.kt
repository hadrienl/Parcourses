package fr.parcourses.core.model

import java.time.LocalDate

/** Mon agent connecté (#385), tel que l'instantané le donne : jetons expirés ou révoqués exclus. Mêmes noms qu'iOS. */
data class MenuAgent(
    val clientId: String,
    /** Nom reçu du serveur ; vide s'il manque. */
    val name: String,
    /** Calendriers partagés avec lui. */
    val calendars: List<MenuAgentCalendar> = emptyList(),
) {
    /** Jeton personnel : ses droits ne changent pas, il faut en créer un autre. */
    val isToken get() = clientId.startsWith("pat:")

    fun canWrite(calendarId: String) = calendars.any { it.id == calendarId && it.writable }

    fun canRead(calendarId: String) = calendars.any { it.id == calendarId }
}

/** Droit d'un agent sur un calendrier. */
data class MenuAgentCalendar(
    val id: String,
    val writable: Boolean,
)

/**
 * Carte de l'écran Menus quand le calendrier choisi n'a aucun plat (#385). Règle et vecteurs communs avec iOS :
 * `shared/test-vectors/menus-agent-card/`.
 */
enum class MenusAgentCard {
    /** Semaine seule. */
    None,

    /** Aucun agent connecté. */
    Connect,

    /** Un agent au moins peut écrire dans ce calendrier. */
    Ask,

    /** Agents connectés, aucun ne peut écrire dans ce calendrier. */
    ReadOnly,
    ;

    companion object {
        fun of(
            snapshot: MenuSnapshot,
            calendarId: String?,
        ): MenusAgentCard {
            val calendar = snapshot.calendars.find { it.id == calendarId }
            // Inconnus (ancien cache, ancien serveur) : rien n'est affirmé.
            val agents = snapshot.agents
            return when {
                calendar == null || !calendar.canWrite || agents == null -> None
                snapshot.entries.any { it.calendarId == calendar.id } -> None
                agents.isEmpty() -> Connect
                agents.any { it.canWrite(calendar.id) } -> Ask
                else -> ReadOnly
            }
        }

        /**
         * Jour à montrer quand les premiers plats du calendrier arrivent : le prochain, sinon le dernier passé.
         * `null` si la semaine du [monday] en a déjà un, ou sans date lisible.
         */
        fun firstDishDay(
            entries: List<MenuEntry>,
            calendarId: String,
            monday: LocalDate,
            today: LocalDate,
        ): LocalDate? {
            val days =
                entries
                    .filter { it.calendarId == calendarId }
                    .mapNotNull { runCatching { LocalDate.parse(it.date) }.getOrNull() }
                    .sorted()
            if (days.any { it in monday..monday.plusDays(LAST_DAY) }) return null
            return days.firstOrNull { it >= today } ?: days.lastOrNull()
        }

        /** Du lundi au dimanche. */
        private const val LAST_DAY = 6L
    }
}

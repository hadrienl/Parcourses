package fr.parcourses.core.model

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/**
 * Mon agent connecté (#385), tel que l'instantané le donne : jetons expirés ou révoqués exclus, calendriers encore
 * accessibles seulement. Mêmes noms qu'iOS.
 */
data class MenuAgent(
    val clientId: String,
    /** Nom reçu du serveur ; `null` s'il manque. */
    val name: String?,
    val kind: Kind,
    val calendars: List<MenuAgentCalendar> = emptyList(),
) {
    /** [Token] : ses droits sont fixés à sa création. */
    enum class Kind { OAuth, Token }

    fun rights(calendarId: String): MenuAgentCalendar? = calendars.find { it.id == calendarId }

    fun canWrite(calendarId: String) = rights(calendarId)?.writable == true
}

/** Nom montré, ou « Votre agent ». */
val MenuAgent.shownName: String get() = name?.trim().orEmpty().ifEmpty { "Votre agent" }

/** Droit d'un agent sur un calendrier. */
data class MenuAgentCalendar(
    val id: String,
    val writable: Boolean,
)

/**
 * Carte « agent » de l'écran Menus, quand le calendrier choisi n'a aucun plat (#385). Règles, textes et vecteurs
 * communs avec iOS : `shared/test-vectors/menus-agent-card/`.
 */
data class MenusAgentCard(
    val state: State,
    val title: String,
    val text: String,
    val button: String,
    /** Agent auquel le bouton donne l'écriture ; `null` : le bouton n'en donne pas. */
    val grantClientId: String? = null,
) {
    enum class State {
        /** Aucun agent connecté. */
        Connect,

        /** Un agent au moins peut écrire dans ce calendrier. */
        Ask,

        /** Agents connectés, aucun ne peut écrire dans ce calendrier. */
        ReadOnly,
    }

    companion object {
        /**
         * Carte de [calendar] ; `null` : pas de carte. [agents] à `null` : inconnus (ancien serveur ou ancien cache).
         * [entries] : calendrier de chaque plat reçu, toutes dates confondues.
         */
        fun card(
            agents: List<MenuAgent>?,
            calendar: MenuCalendar?,
            entries: List<String>,
        ): MenusAgentCard? {
            if (calendar == null || agents == null) return null
            val writers = agents.filter { it.canWrite(calendar.id) }
            return when {
                !calendar.canWrite || calendar.id in entries -> null
                agents.isEmpty() -> connect
                writers.isNotEmpty() -> ask(writers)
                else -> readOnly(agents, calendar.id)
            }
        }

        private val connect =
            MenusAgentCard(
                State.Connect,
                "Vos menus, préparés par votre agent IA",
                "Demandez vos repas à Claude, Grok ou ChatGPT. L’agent choisit les recettes et les pose ici, " +
                    "jour par jour.",
                "Connecter un agent",
            )

        private fun ask(writers: List<MenuAgent>): MenusAgentCard {
            val only = writers.singleOrNull()
            return MenusAgentCard(
                State.Ask,
                if (only != null) {
                    "${only.shownName} peut remplir ce calendrier"
                } else {
                    "Vos agents peuvent remplir ce calendrier"
                },
                if (only != null) {
                    "Demandez-lui vos repas, ils arriveront ici."
                } else {
                    "Demandez vos repas à l’un d’eux, ils arriveront ici."
                },
                "Copier la demande",
            )
        }

        private fun readOnly(
            agents: List<MenuAgent>,
            calendarId: String,
        ): MenusAgentCard {
            val only = agents.singleOrNull()
            val title = "${only?.shownName} ne peut pas encore ajouter de plats"
            return when {
                // Les droits d'un jeton sont fixés à sa création : seuls des jetons, il en faut un autre.
                agents.all { it.kind == MenuAgent.Kind.Token } -> {
                    MenusAgentCard(
                        State.ReadOnly,
                        if (only == null) SEVERAL_READ_ONLY else title,
                        "Les droits d’un jeton ne changent pas. Créez-en un autre, avec l’écriture.",
                        SHOW_AGENTS,
                    )
                }

                only == null -> {
                    MenusAgentCard(
                        State.ReadOnly,
                        SEVERAL_READ_ONLY,
                        "Donnez l’écriture à l’un de vos agents en le connectant de nouveau.",
                        SHOW_AGENTS,
                    )
                }

                else -> {
                    val text =
                        if (only.rights(calendarId) != null) {
                            "Il lit ce calendrier, sans pouvoir le modifier. Vous pouvez lui en donner le droit ici."
                        } else {
                            "Il n’a pas accès à ce calendrier. Vous pouvez le lui donner ici."
                        }
                    MenusAgentCard(State.ReadOnly, title, text, "Autoriser l’écriture", only.clientId)
                }
            }
        }

        /** Droits à envoyer avec `agent_grant`, qui remplace tous ceux de l'agent : les siens, plus l'écriture ici. */
        fun grantCalendars(
            agent: MenuAgent,
            calendarId: String,
        ): List<MenuAgentCalendar> =
            agent.calendars.filter { it.id != calendarId } + MenuAgentCalendar(calendarId, writable = true)

        /**
         * Premiers plats reçus : lundi de la semaine à montrer, ou `null` pour ne pas bouger. Seulement si ce
         * calendrier était connu et vide ([wasEmpty]), si la semaine en cours est affichée et si elle reste vide.
         */
        fun firstMealWeek(
            wasEmpty: Boolean,
            dates: List<LocalDate>,
            shownWeek: LocalDate,
            today: LocalDate,
        ): LocalDate? {
            if (!wasEmpty || shownWeek != today.monday || dates.any { it.monday == shownWeek }) return null
            return dates.filter { it > today }.minOrNull()?.monday
        }

        private const val SEVERAL_READ_ONLY = "Vos agents ne peuvent pas encore ajouter de plats"
        private const val SHOW_AGENTS = "Voir mes agents"

        private val LocalDate.monday get() = with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    }
}

/** Carte du calendrier [calendarId] ; `null` : pas de carte. */
fun MenuSnapshot.agentCard(calendarId: String?): MenusAgentCard? =
    MenusAgentCard.card(agents, calendars.find { it.id == calendarId }, entries.map { it.calendarId })

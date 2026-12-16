package fr.parcourses.core.model

import fr.parcourses.core.model.TimeChip.Kind

/** Puce de temps : texte affiché, texte lu par TalkBack, mise en avant (total). */
data class TimeChip(
    val text: String,
    val spoken: String,
    val kind: Kind,
    val emphasized: Boolean = false,
) {
    enum class Kind { Total, Preparation, Cooking, Waiting, StartAhead }
}

/**
 * Puces de la fiche : « À table en 1 h 05 » en tête, puis « Prép. 20 min », « Cuisson 30 min » ou « Sans cuisson »,
 * « Attente 15 min » s'il y en a une, et « À lancer la veille » à partir de 8 h. Vide sans aucun temps.
 */
fun RecipeTimes.chips(): List<TimeChip> =
    buildList {
        totalMinutes?.let {
            add(TimeChip("À table en ${RecipeDuration.text(it)}", "À table en ${RecipeDuration.spoken(it)}", Kind.Total, true))
        }
        prepMinutes?.let {
            add(TimeChip("Prép. ${RecipeDuration.text(it)}", "Préparation ${RecipeDuration.spoken(it)}", Kind.Preparation))
        }
        cookMinutes?.let {
            if (it == 0) {
                add(TimeChip("Sans cuisson", "Sans cuisson", Kind.Cooking))
            } else {
                add(TimeChip("Cuisson ${RecipeDuration.text(it)}", "Cuisson ${RecipeDuration.spoken(it)}", Kind.Cooking))
            }
        }
        waitMinutes?.let {
            add(TimeChip("Attente ${RecipeDuration.text(it)}", "Attente ${RecipeDuration.spoken(it)}", Kind.Waiting))
        }
        startDaysBefore?.let(RecipeStart::startLabel)?.let { add(TimeChip(it, it, Kind.StartAhead, true)) }
    }

package fr.parcourses.feature.lists

import fr.parcourses.core.designsystem.KitchenChipKind
import fr.parcourses.core.model.MenuEntry
import fr.parcourses.core.model.RecipeDuration
import fr.parcourses.core.model.TimeChip
import fr.parcourses.core.model.chips

/** Ligne d'informations d'un plat. Mêmes noms qu'iOS (`DishMeta`). */
object DishMeta {
    /** « 2 parts », « 1 part », « 1,5 part », « Parts à préciser ». */
    fun servings(servings: Double?): String {
        if (servings == null) return "Parts à préciser"
        val number =
            if (servings % 1.0 == 0.0) {
                servings.toLong().toString()
            } else {
                java.text.DecimalFormat("0.###", java.text.DecimalFormatSymbols(HomeSummary.locale)).format(servings)
            }
        return "$number part${if (servings > 1) "s" else ""}"
    }

    /** Carte de plat : « 35 min · 4 parts ». */
    fun compact(entry: MenuEntry): String =
        listOfNotNull(
            entry.recipe.times.totalMinutes
                ?.let(RecipeDuration::text),
            servings(entry.servings),
        ).joinToString(" · ")

    /** Vue jour : « Prép. 20 min · cuisson 30 min · 4 parts » ; une seule durée : « Cuisson 30 min · 4 parts ». */
    fun detailed(entry: MenuEntry): String {
        val chips = detailChips(entry)
        val texts =
            chips.mapIndexed { index, chip ->
                val follows = index == 1 && chips[0].kind == TimeChip.Kind.Preparation
                if (follows && chip.text.startsWith("Cuisson")) chip.text.lowercase(HomeSummary.locale) else chip.text
            }
        return (texts + servings(entry.servings)).joinToString(" · ")
    }

    /**
     * Lecteur d'écran : « 35 minutes, 4 parts » ; [detailed] : « préparation 20 minutes, cuisson 30 minutes,
     * 4 parts ».
     */
    fun spoken(
        entry: MenuEntry,
        detailed: Boolean = false,
    ): String {
        val times =
            if (detailed) {
                detailChips(entry).map { it.spoken.lowercase(HomeSummary.locale) }
            } else {
                listOfNotNull(
                    entry.recipe.times.totalMinutes
                        ?.let(RecipeDuration::spoken),
                )
            }
        return (times + servings(entry.servings)).joinToString(", ")
    }

    /** Temps de la vue jour : le total seulement s'il est écrit dans la recette ; le lancement a sa pastille. */
    private fun detailChips(entry: MenuEntry): List<TimeChip> =
        entry.recipe.times.chips().filter {
            it.kind != TimeChip.Kind.StartAhead &&
                (it.kind != TimeChip.Kind.Total || entry.recipe.totalTime != null)
        }
}

/** Libellé d'un plat pour le lecteur d'écran : « Curry, 35 minutes, 4 parts, prêt à cuisiner ». Même nom qu'iOS. */
object DishSpeech {
    fun label(
        entry: MenuEntry,
        cooked: Boolean,
        detailed: Boolean = false,
    ): String =
        (
            listOf(entry.recipe.name, DishMeta.spoken(entry, detailed)) +
                KitchenChipKind.spoken(entry.chipKinds(cooked))
        ).joinToString(", ")
}

/** Pastilles d'un plat (`KitchenChip.Kind.of(entry, cooked)` d'iOS). */
fun MenuEntry.chipKinds(cooked: Boolean): List<KitchenChipKind> =
    KitchenChipKind.of(ready, shoppingOutdated, cooked, recipe.times.startDaysBefore)

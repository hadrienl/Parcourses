package fr.parcourses.feature.lists

import fr.parcourses.core.designsystem.KitchenChipKind
import fr.parcourses.core.model.MenuEntry
import fr.parcourses.core.model.RecipeDuration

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

    /** Lecteur d'écran : « 35 minutes, 4 parts ». */
    fun spoken(entry: MenuEntry): String =
        listOfNotNull(
            entry.recipe.times.totalMinutes
                ?.let(RecipeDuration::spoken),
            servings(entry.servings),
        ).joinToString(", ")
}

/** Libellé d'un plat pour le lecteur d'écran : « Curry, 35 minutes, 4 parts, prêt à cuisiner ». Même nom qu'iOS. */
object DishSpeech {
    fun label(
        entry: MenuEntry,
        cooked: Boolean,
    ): String =
        (
            listOf(entry.recipe.name, DishMeta.spoken(entry)) + KitchenChipKind.spoken(entry.chipKinds(cooked))
        ).joinToString(", ")
}

/** Pastilles d'un plat (`KitchenChip.Kind.of(entry, cooked)` d'iOS). */
fun MenuEntry.chipKinds(cooked: Boolean): List<KitchenChipKind> =
    KitchenChipKind.of(ready, shoppingOutdated, cooked, recipe.times.startDaysBefore)

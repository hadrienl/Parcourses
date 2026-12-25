package fr.parcourses.core.designsystem

import androidx.compose.runtime.Immutable

/** Article ouvert dans le panneau (#110, même nom qu'iOS) : son identifiant, son libellé, sa quantité et son rayon. */
@Immutable
data class ItemEditTarget(
    val id: String,
    val label: String,
    val quantity: String?,
    /** Rayon affiché de l'article, et rayon choisi à la main s'il y en a un (#186). */
    val categoryId: String = "other",
    val chosenCategoryId: String? = null,
)

/** Article à ranger (#186), choisi depuis la pastille « Ranger « X » » ou l'action TalkBack de sa ligne. */
@Immutable
data class AisleTarget(
    val id: String,
    val label: String,
    val categoryId: String,
)

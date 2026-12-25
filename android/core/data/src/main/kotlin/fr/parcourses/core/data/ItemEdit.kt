package fr.parcourses.core.data

import fr.parcourses.core.categorizer.ItemQuantity
import fr.parcourses.core.data.repository.ListRepository
import fr.parcourses.core.data.repository.RepositoryException
import kotlin.time.Instant

/**
 * Ce que l'utilisateur a changé dans le panneau de l'article (#110, même nom qu'iOS), par rapport à l'instantané
 * pris à l'ouverture : seul ce qui a changé est écrit, un changement venu d'un autre appareil pendant que le panneau
 * était ouvert n'est pas annulé.
 *
 * [label] : nouveau libellé sans blancs de bord, au plus [MAX_LABEL_LENGTH] points de code ; `null` s'il est
 * identique à celui de l'ouverture. [changesQuantity] : la quantité nettoyée ([ItemQuantity.quantityInput]) diffère
 * de celle de l'ouverture ; [quantity] est alors la nouvelle valeur (`null` : quantité effacée). [chosenCategoryId] :
 * rayon choisi dans le panneau (#186), `null` si la personne n'en a pas choisi.
 */
data class ItemEdit(
    val label: String?,
    val changesQuantity: Boolean,
    val quantity: String?,
    val chosenCategoryId: String? = null,
) {
    /** Rien n'a changé : aucune écriture. */
    val isEmpty: Boolean get() = label == null && !changesQuantity && chosenCategoryId == null

    companion object {
        /** Retours à la ligne au sens de Swift (`Character.isNewline`) : LF, CR, VT, FF, U+0085, U+2028, U+2029. */
        private val NEWLINES = Regex("[\\n\\r\\u000B\\u000C\\u0085\\u2028\\u2029]+")

        /** `list_items.label` : 200 caractères au plus (`char_length`, en points de code). */
        const val MAX_LABEL_LENGTH = 200

        /** Coupe un libellé à [MAX_LABEL_LENGTH] points de code. Même nom qu'iOS. */
        fun cut(label: String): String =
            if (label.codePointCount(0, label.length) > MAX_LABEL_LENGTH) {
                label.substring(0, label.offsetByCodePoints(0, MAX_LABEL_LENGTH))
            } else {
                label
            }

        /**
         * Valeurs du formulaire comparées à l'instantané d'ouverture ([originalLabel], [originalQuantity],
         * [originalChosenCategoryId]) ; `null` si le libellé est vide. [pickedCategoryId] : rayon choisi dans le
         * panneau.
         */
        @Suppress("LongParameterList") // L'instantané, puis le formulaire.
        fun of(
            originalLabel: String,
            originalQuantity: String?,
            label: String,
            quantityText: String,
            originalChosenCategoryId: String? = null,
            pickedCategoryId: String? = null,
        ): ItemEdit? {
            // Chaque suite de retours à la ligne (collés, ou venus d'iOS) devient une espace : le libellé tient sur une
            // ligne. Même règle qu'iOS (`Character.isNewline`).
            val trimmed = label.replace(NEWLINES, " ").trim()
            if (trimmed.isEmpty()) return null
            val newLabel = cut(trimmed)
            val quantity = ItemQuantity.quantityInput(quantityText)
            val changedLabel = newLabel.takeIf { it != originalLabel }
            // Le même choix qu'avant ne se renvoie pas, sauf avec un autre libellé : il vaut alors pour le nouveau mot.
            val repeated = changedLabel == null && pickedCategoryId == originalChosenCategoryId
            return ItemEdit(
                label = changedLabel,
                changesQuantity = quantity != originalQuantity,
                quantity = quantity,
                chosenCategoryId = pickedCategoryId.takeUnless { repeated },
            )
        }
    }
}

/**
 * Enregistre le panneau de l'article (#110). L'article est relu en base : ce qui n'a pas été changé dans le panneau
 * garde sa valeur actuelle. Un nouveau libellé est reclassé tel quel (forme normalisée et rayon, comme à l'ajout, sans
 * en séparer de quantité), puis [ListRepository.updateItem] n'écrit que ce qui change. Une édition vide n'écrit rien ;
 * un article disparu donne [RepositoryException.NotFound]. `apply(_:to:)` d'iOS (renommée : `apply` est une fonction
 * de portée de Kotlin).
 */
suspend fun ListRepository.applyEdit(
    edit: ItemEdit,
    itemId: String,
    analyzer: EntryAnalyzer,
    at: Instant,
) {
    if (edit.isEmpty) return
    val item = item(itemId) ?: throw RepositoryException.NotFound(itemId)
    val relabeled = edit.label?.let(analyzer::analyzeLabel)
    updateItem(
        itemId = itemId,
        label = relabeled?.label ?: item.label,
        normalizedName = relabeled?.normalizedName ?: item.normalizedName,
        categoryId = relabeled?.categoryId ?: item.categoryId,
        quantity = if (edit.changesQuantity) edit.quantity else item.quantity,
        at = at,
        chosenCategoryId = edit.chosenCategoryId,
    )
}

/** Saisie avec le rayon qu'elle aura une fois ajoutée (#186) : choix retenu pour le mot, catalogue, classifieur. */
suspend fun ListRepository.resolving(entry: AnalyzedEntry): AnalyzedEntry =
    entry.copy(categoryId = automaticCategoryId(entry.label, entry.normalizedName, null, entry.categoryId))

/**
 * Rayon montré dans le panneau pour le libellé en cours de saisie (#186) : même forme normalisée que [original] (ou
 * libellé vide), celui de l'article ; autre forme, celui qu'aura le nouveau mot.
 */
suspend fun categoryOfLabel(
    label: String,
    original: String,
    categoryId: String,
    analyze: (String) -> AnalyzedEntry,
    resolving: suspend (AnalyzedEntry) -> AnalyzedEntry,
): String {
    if (label.isBlank()) return categoryId
    val entry = analyze(label)
    return if (entry.normalizedName == analyze(original).normalizedName) categoryId else resolving(entry).categoryId
}

package fr.parcourses.core.data.repository

import fr.parcourses.core.categorizer.CategoryChoice
import fr.parcourses.core.categorizer.CategoryResources
import fr.parcourses.core.categorizer.ChoiceHistoryItem
import fr.parcourses.core.categorizer.ChosenCategory
import fr.parcourses.core.categorizer.LabelNormalizer
import fr.parcourses.core.database.ParcoursesDatabase
import fr.parcourses.core.database.entity.ListItemEntity
import fr.parcourses.core.database.entity.ProductEntity

// Rayon d'un article (#186), calculé puis enregistré à l'ajout, à la réception, au renommage et au choix : même calcul
// pour le dépôt et la descente (`SyncStore`). Port de `CategoryResolution` d'iOS.

/** Rayons de cette version de l'app : un choix venu d'une version plus récente est gardé, mais ignoré ici. */
private val knownCategoryIds: Set<String> by lazy { CategoryResources.categories().map { it.id }.toSet() }

/** Le catalogue garde les libellés au pluriel, la forme de l'article est au singulier : les deux sont cherchées. */
private val normalizer by lazy { LabelNormalizer() }

/** Choix retenu pour un mot : le plus récent des listes non supprimées ([ChosenCategory.rememberedChoice]). */
internal suspend fun ParcoursesDatabase.rememberedChoice(normalizedName: String): CategoryChoice? {
    if (normalizedName.isEmpty()) return null
    val history =
        items().withChoice(normalizedName).map {
            ChoiceHistoryItem(it.id, it.normalizedName, it.chosenCategoryId, it.chosenCategoryAt)
        }
    return ChosenCategory.rememberedChoice(normalizedName, history, knownCategoryIds)
}

/** Rayon enregistré dans [item] : son choix, le choix retenu, le produit du catalogue, le classifieur. */
internal suspend fun ParcoursesDatabase.resolvedCategoryId(
    item: ListItemEntity,
    remembered: String?,
    classified: String,
): String =
    ChosenCategory.resolvedCategory(
        chosen = item.chosenCategoryId,
        remembered = remembered,
        product = productCategoryId(item.productId, item.label, item.normalizedName),
        classified = classified,
        known = knownCategoryIds,
    )

/** Rayon d'un libellé sans choix propre : choix retenu, produit du catalogue, classifieur. */
internal suspend fun ParcoursesDatabase.automaticCategoryId(
    label: String,
    normalizedName: String,
    productId: String?,
    classified: String,
): String =
    ChosenCategory.resolvedCategory(
        chosen = null,
        remembered = rememberedChoice(normalizedName)?.categoryId,
        product = productCategoryId(productId, label, normalizedName),
        classified = classified,
        known = knownCategoryIds,
    )

/**
 * Rayon du produit de l'article, sinon de celui de même nom au catalogue local : un mot rangé par d'autres n'attend pas
 * la synchronisation.
 */
private suspend fun ParcoursesDatabase.productCategoryId(
    productId: String?,
    label: String,
    normalizedName: String,
): String? {
    val own = productId?.let { products().get(it) }
    val text = normalizer.normalizeText(label)
    if (own != null || text.isEmpty()) return own?.categoryId
    // Le libellé tel quel avant sa forme au singulier, puis l'id : même réponse quel que soit l'ordre de la base.
    return products()
        .named(listOf(text, normalizedName).distinct())
        .minWithOrNull(compareBy<ProductEntity> { it.normalizedName != text }.thenBy { it.id })
        ?.categoryId
}

package fr.parcourses.core.categorizer

import kotlin.time.Instant

/**
 * Rayon choisi à la main pour un article (#186), et heure de ce choix selon l'appareil. Sans heure connue, le choix
 * passe pour le plus ancien. Même nom qu'iOS.
 */
data class CategoryChoice(
    val categoryId: String,
    val chosenAt: Instant?,
)

/** Article de l'historique (listes non supprimées), vu par la mémoire des rayons choisis. */
data class ChoiceHistoryItem(
    val id: String,
    val normalizedName: String,
    val chosenCategoryId: String?,
    val chosenCategoryAt: Instant?,
)

/**
 * Règles du rayon choisi (#186), identiques à `shared/reference/chosen_category.ts` et vérifiées par
 * `shared/test-vectors/chosen-category/`. `known` : rayons connus de cette version de l'app.
 */
object ChosenCategory {
    /** Un choix inconnu de cette version est ignoré, sans être effacé. « bio » dépend du magasin (#28). */
    private fun usable(
        categoryId: String?,
        known: Set<String>,
    ): String? = categoryId?.takeIf { it != ORGANIC_CATEGORY_ID && it in known }

    /**
     * Choix retenu pour un mot : celui de l'article de même forme normalisée dont l'heure du choix est la plus récente.
     * À heure égale, le plus petit `id`, en minuscules, comparé octet par octet. Une forme vide n'est jamais retenue.
     */
    fun rememberedChoice(
        normalizedName: String,
        history: List<ChoiceHistoryItem>,
        known: Set<String>,
    ): CategoryChoice? {
        if (normalizedName.isEmpty()) return null
        return history
            .filter { it.normalizedName == normalizedName && usable(it.chosenCategoryId, known) != null }
            .minWithOrNull(
                compareByDescending<ChoiceHistoryItem> { it.chosenCategoryAt ?: Instant.DISTANT_PAST }
                    .thenComparator { a, b -> compareUtf8(a.id.lowercase(), b.id.lowercase()) },
            )?.let { item -> item.chosenCategoryId?.let { CategoryChoice(it, item.chosenCategoryAt) } }
    }

    /**
     * Rayon d'un article : choix porté par l'article, sinon choix retenu pour le mot, sinon rayon du produit au
     * catalogue (« Autres » ne dit rien), sinon rayon du classifieur.
     */
    fun resolvedCategory(
        chosen: String?,
        remembered: String?,
        product: String?,
        classified: String,
        known: Set<String>,
    ): String =
        usable(chosen, known)
            ?: usable(remembered, known)
            ?: product?.takeIf { it != CategoryClassifier.OTHER_CATEGORY_ID && it in known }
            ?: classified

    /** Vrai si l'app propose de ranger l'article qui vient d'être ajouté : rien ni personne ne connaît son rayon. */
    fun offersCategoryChoice(
        match: MatchKind,
        remembered: String?,
        product: String?,
        known: Set<String>,
    ): Boolean {
        val other = CategoryClassifier.OTHER_CATEGORY_ID
        return match == MatchKind.None && usable(remembered, known) == null &&
            resolvedCategory(null, null, product, classified = other, known = known) == other
    }

    /**
     * Choix porté par l'article après « Enregistrer » dans son panneau. Un rayon choisi dans le panneau l'emporte ;
     * sinon un libellé de même forme garde le choix, et une autre forme prend celui retenu pour le nouveau mot, ou
     * aucun.
     */
    fun choiceAfterEdit(
        current: CategoryChoice?,
        picked: CategoryChoice?,
        sameForm: Boolean,
        remembered: CategoryChoice?,
    ): CategoryChoice? = picked ?: if (sameForm) current else remembered
}

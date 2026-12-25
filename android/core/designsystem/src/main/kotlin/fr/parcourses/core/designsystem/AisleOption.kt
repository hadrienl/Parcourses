package fr.parcourses.core.designsystem

import androidx.compose.runtime.Immutable
import fr.parcourses.core.categorizer.CategoryClassifier
import fr.parcourses.core.categorizer.CategoryResources
import fr.parcourses.core.categorizer.ORGANIC_CATEGORY_ID

/**
 * Rayon proposé au choix (#186, même nom qu'iOS) : ceux de `shared/categories/`, dans leur ordre, « Autres » à la fin.
 * Sans « Bio », qui dépend du magasin (#28).
 */
@Immutable
data class AisleOption(
    val id: String,
    val label: String,
) {
    companion object {
        val all: List<AisleOption> by lazy {
            CategoryResources
                .categories()
                .filter { it.id != ORGANIC_CATEGORY_ID }
                .map { AisleOption(it.id, it.labelFr) }
        }

        /** Nom d'un rayon ; un rayon inconnu de cette version se lit « Autres », comme il s'affiche dans la liste. */
        fun label(categoryId: String): String =
            (all.firstOrNull { it.id == categoryId } ?: all.first { it.id == CategoryClassifier.OTHER_CATEGORY_ID })
                .label
    }
}

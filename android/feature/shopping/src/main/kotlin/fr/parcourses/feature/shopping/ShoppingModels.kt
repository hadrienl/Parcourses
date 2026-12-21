package fr.parcourses.feature.shopping

import androidx.compose.runtime.Immutable
import fr.parcourses.core.designsystem.ItemEditTarget
import fr.parcourses.feature.shopping.recipes.ListRecipes
import fr.parcourses.feature.shopping.recipes.RecipeSheetTarget
import kotlinx.serialization.Serializable
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Ce que l'app sait du trajet dans ce magasin (#6). Pourcentages entiers. */
@Serializable
sealed interface RouteKnowledge {
    /** Pas de magasin choisi. */
    @Serializable
    data object NoStore : RouteKnowledge

    /** Aucun instantané : ordre générique. */
    @Serializable
    data object Unknown : RouteKnowledge

    /** Graphe trop peu fiable : ordre générique. */
    @Serializable
    data class Learning(
        val percent: Int,
    ) : RouteKnowledge

    @Serializable
    data class Learned(
        val percent: Int,
    ) : RouteKnowledge
}

/** Une ligne du mode courses. */
@Immutable
data class ShoppingRow(
    val id: String,
    val label: String,
    val quantity: String?,
    val isChecked: Boolean,
    /** Rayon effectif (bio compris si le magasin en a un) : celui de la section en ordre générique. */
    val aisleId: String = "",
    /**
     * Coché par un autre membre d'une liste partagée (#87 §7) : son initiale dans le panier ([checkedByName] : son
     * prénom, lu par TalkBack). Une telle coche ne crée aucune coche dans ma visite.
     */
    val checkedBy: String? = null,
    val checkedByName: String? = null,
) {
    /** « Tomates, 2 » : l'état est lu à part par TalkBack. */
    val accessibilityLabel: String get() = listOfNotNull(label, quantity).joinToString(", ")
}

/**
 * Un rayon du mode courses : titre et articles, dans l'ordre affiché. En ordre générique, un rayon n'a qu'une
 * section ; en mode appris, chaque suite d'articles consécutifs du même rayon en forme une (le trajet peut repasser
 * par un rayon).
 */
@Immutable
data class ShoppingSection(
    val aisleId: String,
    val title: String,
    val rows: List<ShoppingRow>,
    /** Rang de cette suite parmi celles du même rayon (0 pour la première). */
    val occurrence: Int = 0,
) {
    /** Identité de la suite, comme iOS : `aisleId` pour la première, « <aisleId>#<n> » ensuite. */
    val id: String get() = if (occurrence == 0) aisleId else "$aisleId#$occurrence"

    /** Articles encore à prendre : une ligne juste cochée reste dans sa section sans compter. */
    val remainingCount: Int get() = rows.count { !it.isChecked }
}

/** Dernière action, annulable quelques secondes. */
@Immutable
data class ShoppingUndo(
    val kind: Kind,
    val itemId: String,
    val label: String,
    /** Coche locale à retirer ; `null` sans visite. */
    val checkId: String?,
    /** Place de la ligne avant l'action. */
    val index: Int,
) {
    enum class Kind { Check, NotFound }
}

/**
 * Résumé de fin de visite. [visitId] est celui de la visite qui vient d'être close, `null` sans magasin ou quand
 * `closeVisit` l'a supprimée (sans coche, jamais partie). Sérialisable : il survit à la mort du processus.
 */
@Immutable
@Serializable
data class ShoppingSummary(
    val checkedCount: Int,
    val minutes: Int,
    val storeName: String?,
    val knowledge: RouteKnowledge,
    val visitId: String? = null,
)

/** Réordonnancement à annoncer à TalkBack : [seq] distingue deux annonces identiques. */
@Immutable
data class ReorderAnnouncement(
    val seq: Int,
    /** Libellé du prochain article à prendre. */
    val next: String,
)

/**
 * Changements venus d'un autre membre, annoncés poliment comme sur iOS (#226, écart 10) : « Léa a pris Lait. 5
 * restants. », « Léa a remis Pâtes dans la liste. ». [seq] distingue deux annonces identiques.
 */
@Immutable
data class RemoteAnnouncement(
    val seq: Int,
    /** Articles cochés ailleurs : prénom du membre, libellé. */
    val checked: List<Pair<String, String>>,
    /** Articles remis dans la liste ailleurs : prénom du membre, libellé. */
    val returned: List<Pair<String, String>>,
    /** Articles encore à prendre après ces changements. */
    val remaining: Int,
)

@Immutable
data class ShoppingUiState(
    val isLoaded: Boolean = false,
    val name: String = "",
    val storeName: String? = null,
    /** À acheter, dans l'ordre affiché. Une ligne juste cochée y reste le temps du délai d'inactivité. */
    val toBuy: List<ShoppingRow> = emptyList(),
    val basket: List<ShoppingRow> = emptyList(),
    val notFound: List<ShoppingRow> = emptyList(),
    /**
     * Articles à prendre par rayon, dans l'ordre affiché : regroupés par rayon en ordre générique, en suites de rayon
     * le long du trajet en mode appris. Les mêmes lignes que [toBuy].
     */
    val sections: List<ShoppingSection> = emptyList(),
    /** Ordre non appris : un titre par rayon. En mode appris : un titre à chaque changement de rayon du trajet. */
    val groupsByAisle: Boolean = true,
    val knowledge: RouteKnowledge = RouteKnowledge.NoStore,
    val undo: ShoppingUndo? = null,
    /** Article tout juste ajouté, à repérer un court instant. */
    val highlightedItemIds: Set<String> = emptySet(),
    /** Visite terminée d'office après 45 min : il ne reste qu'à décider des articles restants. */
    val expired: Boolean = false,
    val summary: ShoppingSummary? = null,
    val reorder: ReorderAnnouncement? = null,
    val remote: RemoteAnnouncement? = null,
    val errorMessage: String? = null,
    /** Pourquoi les courses s'arrêtent d'office (#87 §1.5) ; la visite garde ses coches. `null` : elles continuent. */
    val accessEnd: AccessEnd? = null,
    /** Article ouvert dans le panneau de l'article (#110), `null` : panneau fermé. */
    val editing: ItemEditTarget? = null,
    /** Recettes des articles (#181) : `null` sans cache pour cette liste. */
    val listRecipes: ListRecipes? = null,
    /** La liste vient d'un lot de menus : sans cache, le menu dit « Recettes indisponibles ». */
    val listFromBatch: Boolean = false,
    /** Recette ouverte dans la feuille, `null` : feuille fermée. */
    val recipeSheet: RecipeSheetTarget? = null,
    /** Astuce unique « Un doute sur un ingrédient ? » (#181). */
    val showsRecipeTip: Boolean = false,
) {
    /** Les courses se sont arrêtées faute d'accès. */
    val accessLost: Boolean get() = accessEnd != null

    /** Articles ni cochés ni décidés : la feuille de fin demande s'il faut les garder. */
    val remainingCount: Int get() = toBuy.count { !it.isChecked } + notFound.size

    /** À prendre, hors lignes juste cochées. */
    val toBuyCount: Int get() = toBuy.count { !it.isChecked }

    val isEverythingChecked: Boolean get() = remainingCount == 0 && !(toBuy.isEmpty() && basket.isEmpty())
}

/** Délais du mode courses, réglables par les tests. */
data class ShoppingTimings(
    /** Inactivité avant le tri en direct (#6). */
    val settle: Duration = 600.milliseconds,
    val undo: Duration = 4.seconds,
    val highlight: Duration = 300.milliseconds,
    /** Attente maximale de l'instantané du serveur au début de la visite. */
    val preload: Duration = 3.seconds,
    /** L'envoi d'une coche ne part pas pendant que « Annuler » est encore affiché. */
    val sendMargin: Duration = 1.seconds,
    /** Sans coche depuis ce délai, la visite se termine au retour au premier plan (#9 §5.5). */
    val expiry: Duration = 45.minutes,
)

/** Pourquoi les courses s'arrêtent d'office (#87 §1.5), même nom qu'iOS (`ShoppingSession.AccessEnd`). */
sealed interface AccessEnd {
    /** La liste a quitté l'appareil (retrait, liste supprimée). */
    data object Removed : AccessEnd

    /** Mon rôle est passé lecteur : ni coche ni visite. [ownerName] : prénom du propriétaire, s'il est connu. */
    data class ReadOnly(
        val ownerName: String?,
    ) : AccessEnd
}

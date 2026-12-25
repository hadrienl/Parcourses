package fr.parcourses.feature.shopping

import fr.parcourses.core.data.AnalyzedEntry
import fr.parcourses.core.designsystem.ItemEditTarget

/** Ce que l'écran peut demander. Une seule valeur à passer, stable d'une recomposition à l'autre. */
class ShoppingActions(
    val onBack: () -> Unit = {},
    val onToggle: (ShoppingRow) -> Unit = {},
    val onNotFound: (ShoppingRow) -> Unit = {},
    val onRestore: (ShoppingRow) -> Unit = {},
    val onSubmit: () -> Unit = {},
    /** Articles dictés et relus (#166) ; rend le nombre d'articles écrits. */
    val onDictated: suspend (List<AnalyzedEntry>) -> Int = { 0 },
    val onUndo: () -> Unit = {},
    val onFinish: (keepRemaining: Boolean) -> Unit = {},
    val onDismissError: () -> Unit = {},
    val onScrolling: (Boolean) -> Unit = {},
    val onEditing: (Boolean) -> Unit = {},
    /** Balayage horizontal d'une ligne en cours : le tri attend, comme pendant un défilement. */
    val onSwiping: (Boolean) -> Unit = {},
    val onAnnouncementShown: (Int) -> Unit = {},
    val onClose: () -> Unit = {},
    /** Retour haptique d'une coche (appelé avant [onToggle], seulement pour cocher). */
    val onCheckFeedback: () -> Unit = {},
    /** Retour haptique léger d'une décoche (appelé avant [onToggle]), comme l'impact léger d'iOS. */
    val onUncheckFeedback: () -> Unit = {},
    /** « Quantité et rayon » du menu d'appui long, ou action TalkBack : ouvre le panneau de l'article (#110). */
    val onEditItem: (ShoppingRow) -> Unit = {},
    /** « Enregistrer » du panneau : texte des deux champs, et rayon choisi (#186). */
    val onSaveItem: (label: String, quantityText: String, pickedCategoryId: String?) -> Unit = { _, _, _ -> },
    /** Rayon du libellé en cours de saisie dans le panneau (#186). */
    val categoryOf: suspend (target: ItemEditTarget, label: String) -> String = { target, _ -> target.categoryId },
    /** Panneau fermé sans enregistrer. */
    val onCloseItemEditor: () -> Unit = {},
    /** Recette d'un article (#181) : menu d'appui long, action TalkBack ou puce « Aussi dans ». */
    val onOpenRecipe: (itemId: String, entryId: String) -> Unit = { _, _ -> },
    /** Feuille de recette fermée (glissement, retour, « Fermer »). */
    val onCloseRecipe: () -> Unit = {},
    /** Astuce « Un doute sur un ingrédient ? » fermée. */
    val onDismissRecipeTip: () -> Unit = {},
)

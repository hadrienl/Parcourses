package fr.parcourses.core.data

import fr.parcourses.core.categorizer.CategoryClassifier
import fr.parcourses.core.categorizer.ItemQuantity
import fr.parcourses.core.categorizer.MatchKind
import fr.parcourses.core.categorizer.QuickEntryParser
import fr.parcourses.core.categorizer.SpokenEntrySplitter

/** Saisie rapide analysée : quantité, libellé, forme normalisée et rayon. */
data class AnalyzedEntry(
    val quantity: String?,
    val label: String,
    val normalizedName: String,
    /** Rayon du classifieur, ou celui de [resolving] pendant la relecture d'une dictée. */
    val categoryId: String,
    val organic: Boolean,
    /** [MatchKind.None] : le classifieur n'a rien reconnu, l'app propose de ranger l'article (#186). */
    val match: MatchKind,
    /** Rayon choisi à la main à la relecture de la dictée (#186). */
    val chosenCategoryId: String? = null,
)

/** Réunit l'analyseur de saisie et le classifieur (`EntryAnalyzer` d'iOS). Immuable : partagé entre threads. */
class EntryAnalyzer(
    private val parser: QuickEntryParser = QuickEntryParser(),
    private val classifier: CategoryClassifier = CategoryClassifier(),
) {
    /** Normaliseur du classifieur, pour comparer des libellés avec les mêmes règles. */
    val normalizer get() = classifier.normalizer

    private val splitter by lazy { SpokenEntrySplitter(classifier) }

    /**
     * Phrase dictée (#166) → saisies analysées, dans l'ordre dit, chacune lue comme une saisie au clavier. Les libellés
     * connus (liste, historique) ne sont jamais coupés sur « et ». Chaque saisie est coupée aux limites du serveur
     * (`list_items` : libellé de 200 points de code, quantité de 50) : 30 s de parole sans séparateur reconnu
     * donneraient sinon un libellé qu'il refuserait pour toujours. `analyze(spoken:knownLabels:)` d'iOS.
     */
    fun analyzeSpoken(
        text: String,
        knownLabels: List<String>,
    ): List<AnalyzedEntry> =
        splitter
            .split(text, knownLabels)
            .map { analyze(ItemEdit.cut(it)) }
            .filter { it.label.isNotEmpty() }
            .map { entry -> entry.copy(quantity = entry.quantity?.let(ItemQuantity::quantityInput)) }

    fun analyze(raw: String): AnalyzedEntry {
        val entry = parser.parse(raw)
        val classification = classifier.classify(entry.label)
        return AnalyzedEntry(
            quantity = entry.quantity,
            label = entry.label,
            normalizedName = classification.normalized,
            categoryId = classification.categoryId,
            organic = classification.organic,
            match = classification.match,
        )
    }

    /**
     * Libellé tapé dans le panneau de l'article (#110) : classé tel quel, sans en séparer de quantité (« 2 lait »
     * reste le libellé « 2 lait »). `analyze(label:)` d'iOS.
     */
    fun analyzeLabel(label: String): AnalyzedEntry {
        val classification = classifier.classify(label)
        return AnalyzedEntry(
            quantity = null,
            label = label,
            normalizedName = classification.normalized,
            categoryId = classification.categoryId,
            organic = classification.organic,
            match = classification.match,
        )
    }

    /** Résultat du classifieur pour un libellé déjà séparé de sa quantité. */
    fun classify(label: String): Pair<String, Boolean> = classifier.classify(label).let { it.categoryId to it.organic }

    /** Formes à chercher pour l'autocomplétion : le texte brut (« lai ») et le singulier (« laits » → « lait »). */
    fun searchForms(label: String): List<String> =
        listOf(classifier.normalizer.normalizeText(label), classifier.normalizer.normalize(label))
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()
}

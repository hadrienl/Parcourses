package fr.parcourses.core.categorizer

import java.text.Normalizer
import java.util.Locale

// Échappements obligatoires (shared/README.md) : des caractères combinants littéraux seraient invisibles.
private val DIACRITICS = Regex("[\\u0300-\\u036f]")
private val NON_LETTER = Regex("[^a-z0-9\\u0300-\\u036f]")
private val NON_ALPHANUMERIC = Regex("[^a-z0-9]+")
private val WORD_BREAK = Regex("[^a-z0-9\\u0300-\\u036f]+")
private val ACCENTED_LETTER = Regex("[a-z0-9][\\u0300-\\u036f]*")
private val COMPOSED_QUANTITY = Regex("^[0-9]*x[0-9]+[a-z]*$")
private val NUMBER_WITH_SUFFIX = Regex("^[0-9]+([a-z]*)$")
private val SILENT_X_SUFFIXES = listOf("eux", "aux", "oux")
private const val PLURAL_AL_SUFFIX_LENGTH = 3
private const val MIN_LENGTH_TO_DROP_S = 4

/** Normalisation des libellés (#7 §2.1), identique à `shared/reference/normalize.ts`. */
class LabelNormalizer(
    private val rules: NormalizationRules,
) {
    /** Normaliseur sur les règles françaises embarquées. */
    constructor() : this(CategoryResources.normalizationRules())

    // Ligatures triées par octets UTF-8, pour un résultat indépendant de l'ordre de la table.
    private val ligatures: List<Pair<String, String>> =
        rules.ligatures.toList().sortedWith { a, b -> compareUtf8(a.first, b.first) }

    /**
     * Forme « texte » : minuscules, ligatures, sans diacritiques, `[a-z0-9]` séparés par une espace.
     * C'est le `normalizedName` utilisé par le tri de repli.
     */
    fun normalizeText(raw: String): String =
        decompose(raw)
            .replace(DIACRITICS, "")
            .replace(NON_ALPHANUMERIC, " ")
            .trim()

    /** Lettres et chiffres d'un mot, en minuscules et NFC, **accents gardés** (#166) : « Pâté » → `pâté`. */
    internal fun accentedLetters(raw: String): String =
        Normalizer.normalize(decompose(raw).replace(NON_LETTER, ""), Normalizer.Form.NFC)

    /** Minuscules et ligatures, accents séparés des lettres (NFD). */
    private fun decompose(raw: String): String {
        // Locale.ROOT : le « I » reste « i » sur un appareil en turc.
        // Le remplacement est littéral et précède NFD : « œ » suivi d'un accent combinant est bien remplacé.
        val withoutLigatures =
            ligatures.fold(raw.lowercase(Locale.ROOT)) { text, (from, to) -> text.replace(from, to) }
        return Normalizer.normalize(withoutLigatures, Normalizer.Form.NFD)
    }

    /**
     * Forme de comparaison avec le dictionnaire : forme texte sans quantités, unités
     * ni mots vides, chaque mot au singulier.
     */
    fun normalize(raw: String): String =
        normalizeText(raw)
            .split(' ')
            .filter { it.isNotEmpty() && it !in rules.stopwords && !isQuantity(it) }
            .joinToString(" ", transform = ::singularize)

    /** Singulier par règles simples ; les exceptions sont prioritaires. */
    fun singularize(token: String): String =
        when {
            token in rules.pluralExceptions -> token
            token in rules.pluralAl -> token.dropLast(PLURAL_AL_SUFFIX_LENGTH) + "al"
            SILENT_X_SUFFIXES.any(token::endsWith) -> token.dropLast(1)
            token.endsWith("s") && token.length >= MIN_LENGTH_TO_DROP_S -> token.dropLast(1)
            else -> token
        }

    /**
     * Nom d'un article à la casse, au pluriel et aux mots vides près, **accents gardés** (#166) : « pâte » et « pâté »
     * restent distincts. Contrairement à [normalize], les quantités du libellé restent aussi (« coca 33cl » n'est pas
     * « coca 1,5l »). Un mot vide accentué est gardé (« dés » n'est pas « des »), sauf « à ». Un libellé sans aucun mot
     * (émoji) est rendu tel quel, sans ses blancs de bord.
     */
    fun normalizeAccented(raw: String): String {
        val text = ligatures.fold(raw.lowercase(Locale.ROOT)) { text, (from, to) -> text.replace(from, to) }
        val words = Normalizer.normalize(text, Normalizer.Form.NFD).split(WORD_BREAK).mapNotNull(::accentedStem)
        if (words.isEmpty()) return raw.trim()
        return Normalizer.normalize(words.joinToString(" "), Normalizer.Form.NFC)
    }

    /** Singulier d'un mot décomposé (NFD), avec ses accents ; `null` pour un mot vide. */
    private fun accentedStem(word: String): String? {
        // Chaque lettre avec ses accents.
        val letters = ACCENTED_LETTER.findAll(word).map { it.value }.toList()
        val base = letters.joinToString("") { it.take(1) }
        val isStopword = base in rules.stopwords && (letters.all { it.length == 1 } || base == "a")
        if (base.isEmpty() || isStopword) return null
        // Le singulier se calcule sans accent ; ce qu'il garde du mot reprend les siens.
        val stem = singularize(base)
        val kept = stem.commonPrefixWith(base).length
        return letters.take(kept).joinToString("") + stem.drop(kept)
    }

    /** Vrai pour un nombre, une unité, un nombre collé à une unité (`2kg`) ou `x6`, `6x33cl`. */
    private fun isQuantity(token: String): Boolean =
        token in rules.units ||
            COMPOSED_QUANTITY.matches(token) ||
            NUMBER_WITH_SUFFIX
                .matchEntire(token)
                ?.groupValues
                ?.get(1)
                ?.let { it.isEmpty() || it in rules.units } ==
            true
}

/** Comparaison sur les octets UTF-8 non signés, sans dépendre de la locale. */
internal fun compareUtf8(
    a: String,
    b: String,
): Int {
    val x = a.encodeToByteArray().map { it.toUByte() }
    val y = b.encodeToByteArray().map { it.toUByte() }
    val firstDifference = x.indices.firstOrNull { it < y.size && x[it] != y[it] }
    return firstDifference?.let { x[it].compareTo(y[it]) } ?: x.size.compareTo(y.size)
}

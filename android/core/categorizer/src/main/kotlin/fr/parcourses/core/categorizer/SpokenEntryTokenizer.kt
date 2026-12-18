package fr.parcourses.core.categorizer

import java.util.Locale

/** Mot d'une phrase dictée. */
internal data class SpokenToken(
    /** Ce qui le relie au précédent : espace, trait d'union, rien après « l' ». */
    val separator: String,
    val text: String,
    /**
     * Forme comparée aux listes de mots ; vide pour un nom propre (« La Laitière ») ou « dés ». L'article élidé garde
     * son apostrophe (`l'`) : « l » seul est l'abréviation de « litre ».
     */
    val norm: String,
    /** Au singulier, sans accent : reconnaît les expressions connues. */
    val stem: String,
    /** Au singulier, avec ses accents : « pâte » et « pâté » sont deux articles. */
    val key: String,
    /** Une hésitation (« euh ») le précède. */
    val pause: Boolean = false,
)

/** Morceau entre deux signes de ponctuation. */
internal class SpokenSegment(
    val tokens: List<SpokenToken>,
    val startsWithFiller: Boolean,
    val endsWithFiller: Boolean,
)

internal fun List<SpokenToken>.joinText(): String =
    withIndex().joinToString("") { (i, token) -> (if (i == 0) "" else token.separator) + token.text }

/** Vrai si le mot en [i] est lié au précédent par un trait d'union. */
internal fun List<SpokenToken>.isGlued(i: Int): Boolean =
    getOrNull(i)?.separator?.firstOrNull()?.let { it in SpokenEntryTokenizer.HYPHENS } ?: false

/** Vrai si [phrase] se trouve en [i], avant [end]. */
internal fun List<SpokenToken>.matches(
    phrase: List<String>,
    i: Int,
    end: Int,
): Boolean = i + phrase.size <= end && phrase.indices.all { this[i + it].norm == phrase[it] }

/** Longueur de la plus longue expression de [phrases] qui commence en [i] ; 0 sinon. */
internal fun List<SpokenToken>.phraseLength(
    phrases: List<List<String>>,
    i: Int,
    end: Int = size,
): Int = phrases.firstOrNull { matches(it, i, end) }?.size ?: 0

/** Coupe une phrase dictée en morceaux sur la ponctuation, puis en mots. « 1,5 » et « 1.5 » restent entiers. */
internal class SpokenEntryTokenizer(
    private val normalizer: LabelNormalizer,
    private val rules: SpokenEntryRules,
) {
    private val fillers = rules.fillers

    fun tokenize(text: String): List<SpokenSegment> = Reader(text).read()

    private inner class Reader(
        private val text: String,
    ) {
        private val segments = mutableListOf<SpokenSegment>()
        private var tokens = mutableListOf<SpokenToken>()
        private val word = StringBuilder()
        private var separator = " "

        fun read(): List<SpokenSegment> {
            text.forEachIndexed(::readChar)
            endWord(" ")
            endSegment()
            return segments
        }

        private fun readChar(
            i: Int,
            c: Char,
        ) {
            val next = text.getOrNull(i + 1)
            when {
                c in SEPARATORS && !isDecimal(i) -> {
                    endWord(" ")
                    endSegment()
                }

                isBlank(c) -> {
                    endWord(" ")
                }

                c in APOSTROPHES && normalizer.normalizeText(word.toString()) in ELIDED -> {
                    word.append(c)
                    endWord("")
                }

                c in HYPHENS && word.isNotEmpty() && next != null && !isBlank(next) -> {
                    endWord(c.toString())
                }

                else -> {
                    word.append(c)
                }
            }
        }

        private fun isDecimal(i: Int): Boolean =
            text[i] in DECIMAL_MARKS && isDigit(text.getOrNull(i - 1)) && isDigit(text.getOrNull(i + 1))

        private fun endWord(nextSeparator: String) {
            if (word.length == 1 && word[0] in DASHES) {
                endSegment()
            } else if (word.isNotEmpty()) {
                tokens += token(word.toString(), separator, isFirst = tokens.isEmpty())
            }
            word.clear()
            separator = nextSeparator
        }

        private fun endSegment() {
            if (tokens.isNotEmpty()) segments += withoutFillers(tokens)
            tokens = mutableListOf()
        }
    }

    private fun token(
        text: String,
        separator: String,
        isFirst: Boolean,
    ): SpokenToken {
        val plain = normalizer.normalizeText(text)
        val norm = if (plain == "l" && text.any { it in APOSTROPHES }) "l'" else plain
        val letters = normalizer.accentedLetters(text)
        // « dés » n'est pas « des » ; « La Laitière » ou « Merci », en cours de phrase, sont des noms.
        val isProperName = !isFirst && norm in rules.titleNames && isTitleCase(text)
        val isAccentedArticle = norm in rules.articles && letters.any { it > '\u007F' }
        return SpokenToken(
            separator = separator,
            text = text,
            norm = if (isProperName || isAccentedArticle) "" else norm,
            stem = if (plain.isEmpty()) text else normalizer.singularize(plain),
            // Un mot sans lettre ni chiffre (émoji) garde son texte : il ne doit pas se confondre avec un autre.
            key = if (letters.isEmpty()) text else normalizer.singularize(letters),
        )
    }

    /** « La », « Merci » : une majuscule puis rien d'autre en majuscule. */
    private fun isTitleCase(text: String): Boolean {
        val tail = text.drop(1)
        return text.take(1) != text.take(1).lowercase(Locale.ROOT) && tail == tail.lowercase(Locale.ROOT)
    }

    /** Retire les hésitations ; le mot qui suit garde la trace de la pause. */
    private fun withoutFillers(tokens: List<SpokenToken>): SpokenSegment {
        val kept =
            tokens.mapIndexedNotNull { i, token ->
                when {
                    token.norm in fillers -> null
                    i > 0 && tokens[i - 1].norm in fillers -> token.copy(separator = " ", pause = true)
                    else -> token
                }
            }
        return SpokenSegment(kept, tokens.first().norm in fillers, tokens.last().norm in fillers)
    }

    internal companion object {
        val HYPHENS = setOf('-', '\u2010', '\u2011')
        val APOSTROPHES = setOf('\'', '’', 'ʼ')
        private val DASHES = HYPHENS + setOf('–', '—', '*')
        private val DECIMAL_MARKS = setOf(',', '.')
        private val SEPARATORS = setOf(',', ';', '.', '!', '?', ':', '…', '•', '\n', '\r', '\u2028', '\u2029')
        private val ELIDED = setOf("l", "d", "j", "s", "n", "m", "c", "t", "qu")

        // Blancs de « \s » en JavaScript, la référence : ni « \s » ni isWhitespace() n'en ont la même liste en Kotlin.
        private val BLANKS =
            ('\u0009'..'\u000D').toSet() + ('\u2000'..'\u200A') +
                setOf(' ', '\u00A0', '\u1680', '\u2028', '\u2029', '\u202F', '\u205F', '\u3000', '\uFEFF')

        private fun isBlank(c: Char) = c in BLANKS

        private fun isDigit(c: Char?) = c != null && c in '0'..'9'
    }
}

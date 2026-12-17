package fr.parcourses.core.categorizer

import java.util.Locale

/** Quantité lue en tête, en millièmes. [other] : seconde valeur de « deux ou trois ». [end] : premier mot non lu. */
internal data class SpokenQuantity(
    val value: Int,
    val end: Int,
    val unit: String? = null,
    val other: Int? = null,
)

/** Nombre lu, en millièmes. [article] : « un » ou « une » seul. */
internal class SpokenNumber(
    val value: Int,
    val end: Int,
    val article: Boolean,
)

/** Lit nombres, demis, unités et contenants d'une phrase dictée (#166). */
@Suppress("TooManyFunctions") // une fonction par forme de nombre, comme dans la référence
internal class SpokenQuantityReader(
    private val rules: SpokenEntryRules,
) {
    /** Nombre en lettres et fin de lecture. */
    private class Words(
        val value: Int,
        val end: Int,
    )

    /** Quantité en tête de morceau. « Un » et « une » n'en sont une que devant une unité, « ou », « douzaine ». */
    fun readQuantity(
        tokens: List<SpokenToken>,
        i: Int,
        end: Int,
    ): SpokenQuantity? {
        val first = readNumber(tokens, i, end)
        // « une demi-douzaine », « un demi-litre », « demi-litre ».
        val half = if (first?.article == true) first.end else i
        return when {
            isHalf(tokens, half, end) -> readHalf(tokens, half + 1, end)
            first == null -> null
            else -> readRange(tokens, first, end) ?: readCollective(tokens, first, end) ?: readUnit(tokens, first, end)
        }
    }

    private fun readHalf(
        tokens: List<SpokenToken>,
        i: Int,
        end: Int,
    ): SpokenQuantity? {
        val group = if (i < end) rules.collectives[tokens[i].norm] else null
        if (group != null) return SpokenQuantity(group * HALF, i + 1)
        return unit(tokens, i, end)?.let { SpokenQuantity(HALF, i + 1, it) }
    }

    /** « deux ou trois », « deux trois » : les deux valeurs sont gardées. */
    private fun readRange(
        tokens: List<SpokenToken>,
        first: SpokenNumber,
        end: Int,
    ): SpokenQuantity? {
        val or = first.end < end && tokens[first.end].norm == "ou"
        val second =
            readNumber(tokens, first.end + (if (or) 1 else 0), end)?.takeIf {
                !it.article && if (or) it.value > first.value else !first.article && it.value == first.value + ONE
            } ?: return null
        val unit = unit(tokens, second.end, end)
        return SpokenQuantity(first.value, second.end + (if (unit == null) 0 else 1), unit, second.value)
    }

    /** « une douzaine », « deux douzaines et demie ». */
    private fun readCollective(
        tokens: List<SpokenToken>,
        first: SpokenNumber,
        end: Int,
    ): SpokenQuantity? {
        val group = (if (first.end < end) rules.collectives[tokens[first.end].norm] else null) ?: return null
        val value = first.value * group
        val next = first.end + 1
        return if (isAndHalf(tokens, next, end)) {
            SpokenQuantity(value + group * HALF, next + 2)
        } else {
            SpokenQuantity(value, next)
        }
    }

    /** « deux », « deux kilos », « un kilo et demi », « un et demi kilo ». */
    private fun readUnit(
        tokens: List<SpokenToken>,
        first: SpokenNumber,
        end: Int,
    ): SpokenQuantity? {
        val halfBefore = isAndHalf(tokens, first.end, end) && unit(tokens, first.end + 2, end) != null
        val value = first.value + if (halfBefore) HALF else 0
        val i = first.end + if (halfBefore) 2 else 0
        val unit = unit(tokens, i, end)
        return when {
            unit == null -> SpokenQuantity(value, i).takeUnless { first.article || value > MAX_BARE_VALUE }

            isAndHalf(tokens, i + 1, end) -> SpokenQuantity(value + HALF, i + 1 + 2, unit)

            // « une boîte à œufs », « un pack familial » : un nom, pas une quantité.
            first.article && tokens[i].norm in rules.containers && !isPartitive(tokens, i + 1, end) -> null

            else -> SpokenQuantity(value, i + 1, unit)
        }
    }

    /** Nombre en chiffres ou en lettres, jusqu'à 999 en lettres. */
    fun readNumber(
        tokens: List<SpokenToken>,
        i: Int,
        end: Int,
    ): SpokenNumber? {
        if (i >= end) return null
        val digits = DIGITS.matchEntire(tokens[i].text)
        val number =
            if (digits != null) {
                digitsValue(digits)?.let { SpokenNumber(it, i + 1, article = false) }
            } else {
                readWords(tokens, i, end)
            }
        // « quatre-quarts », « trois-mâts » : un mot composé, pas un nombre.
        return number?.takeUnless { tokens.isGlued(it.end) }
    }

    private fun digitsValue(match: MatchResult): Int? {
        val (integer, fraction) = match.destructured
        if (integer.length > MAX_INTEGER_DIGITS || fraction.length > MAX_FRACTION_DIGITS) return null
        return integer.toInt() * ONE + fraction.padEnd(MAX_FRACTION_DIGITS, '0').toInt()
    }

    private fun readWords(
        tokens: List<SpokenToken>,
        i: Int,
        end: Int,
    ): SpokenNumber? {
        val isHundred = { k: Int -> k < end && tokens[k].norm in HUNDREDS }
        val factor = rules.numbers[tokens[i].norm] ?: 0
        val (hundreds, next) =
            when {
                isHundred(i) -> 1 to i + 1
                factor in MULTIPLIERS && isHundred(i + 1) -> factor to i + 2
                else -> 0 to i
            }
        val rest = below100(tokens, next, end)
        if (hundreds == 0 && rest == null) return null
        val stop = rest?.end ?: next
        val value = hundreds * HUNDRED + (rest?.value ?: 0)
        return SpokenNumber(value * ONE, stop, article = value == 1 && stop == i + 1)
    }

    /** Nombre de 1 à 99 en lettres. */
    private fun below100(
        tokens: List<SpokenToken>,
        i: Int,
        end: Int,
    ): Words? {
        if (i >= end) return null
        val isEighty = tokens[i].norm == "quatre" && i + 1 < end && tokens[i + 1].norm in TWENTIES
        val base = if (isEighty) EIGHTY else rules.tens[tokens[i].norm]
        return if (base == null) below20(tokens, i, end) else addUnits(tokens, base, i + (if (isEighty) 2 else 1), end)
    }

    /** Unités après une dizaine : « vingt-deux », « vingt et un », « soixante et onze », « quatre-vingt-dix ». */
    private fun addUnits(
        tokens: List<SpokenToken>,
        base: Int,
        next: Int,
        end: Int,
    ): Words {
        val joined = if (next < end && tokens[next].norm == "et") below20(tokens, next + 1, end) else null
        val added = below20(tokens, next, end)
        return when {
            joined != null && (joined.value == 1 || (base == SIXTY && joined.value == ELEVEN)) -> {
                Words(base + joined.value, joined.end)
            }

            added != null && added.value <= (if (base == SIXTY || base == EIGHTY) MAX_TEENS else MAX_UNITS) -> {
                Words(base + added.value, added.end)
            }

            else -> {
                Words(base, next)
            }
        }
    }

    /** Nombre de 1 à 19 en lettres, « dix-sept » compris. */
    private fun below20(
        tokens: List<SpokenToken>,
        i: Int,
        end: Int,
    ): Words? {
        val value = (if (i < end) rules.numbers[tokens[i].norm] else null) ?: return null
        val more = if (value == TEN && i + 1 < end) rules.numbers[tokens[i + 1].norm] else null
        return if (more != null && more in AFTER_TEN) Words(TEN + more, i + 2) else Words(value, i + 1)
    }

    /** Unité de mesure (abrégée) ou contenant (tel que dit) en [i]. */
    private fun unit(
        tokens: List<SpokenToken>,
        i: Int,
        end: Int,
    ): String? {
        if (i >= end || tokens.isGlued(i + 1)) return null
        val token = tokens[i]
        return when {
            token.text.any { it in SpokenEntryTokenizer.APOSTROPHES } -> null
            token.norm in rules.measures -> rules.measures[token.norm]
            token.norm in rules.containers -> token.text.lowercase(Locale.ROOT)
            else -> null
        }
    }

    fun isHalf(
        tokens: List<SpokenToken>,
        i: Int,
        end: Int,
    ): Boolean = i < end && (tokens[i].norm in rules.half || tokens[i].text in HALF_SIGNS)

    fun isPartitive(
        tokens: List<SpokenToken>,
        i: Int,
        end: Int,
    ): Boolean = i < end && tokens[i].norm in PARTITIVES

    private fun isAndHalf(
        tokens: List<SpokenToken>,
        i: Int,
        end: Int,
    ): Boolean = i + 1 < end && tokens[i].norm == "et" && isHalf(tokens, i + 1, end)

    /** « 2 », « 1,5 ». */
    fun format(value: Int): String {
        val fraction = (value % ONE).toString().padStart(MAX_FRACTION_DIGITS, '0').trimEnd('0')
        return "${value / ONE}" + if (fraction.isEmpty()) "" else ",$fraction"
    }

    private companion object {
        const val ONE = 1000
        const val HALF = 500
        const val TEN = 10
        const val ELEVEN = 11
        const val SIXTY = 60
        const val EIGHTY = 80
        const val HUNDRED = 100
        const val MAX_UNITS = 9
        const val MAX_TEENS = 19
        const val MAX_INTEGER_DIGITS = 6
        const val MAX_FRACTION_DIGITS = 3

        /** Au-delà, un nombre sans unité est un nom (« 1664 bière »), comme dans [QuickEntryParser]. */
        const val MAX_BARE_VALUE = 999_999
        val AFTER_TEN = 7..9
        val MULTIPLIERS = 2..9
        val HUNDREDS = setOf("cent", "cents")
        val TWENTIES = setOf("vingt", "vingts")
        val PARTITIVES = setOf("de", "d")
        val HALF_SIGNS = setOf("½", "1/2")
        val DIGITS = Regex("([0-9]+)(?:[.,]([0-9]+))?")
    }
}

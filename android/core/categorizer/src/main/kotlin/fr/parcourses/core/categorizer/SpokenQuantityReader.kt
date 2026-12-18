package fr.parcourses.core.categorizer

import java.util.Locale

/**
 * Quantité lue dans une phrase dictée, en millièmes. [other] : seconde valeur de « deux ou trois ». [unit] : mesure
 * abrégée, ou contenant au singulier. [end] : premier mot non lu.
 */
internal data class SpokenQuantity(
    val value: Long,
    val end: Int,
    val unit: String? = null,
    val other: Long? = null,
)

/** Lit nombres, demis, unités et contenants d'une phrase dictée (#166). */
@Suppress("TooManyFunctions") // une fonction par forme de nombre, comme dans la référence
internal class SpokenQuantityReader(
    private val rules: SpokenEntryRules,
    private val normalizer: LabelNormalizer,
) {
    /** Nombre entier en lettres. [scale] : 100 ou 1000 pour « cinq cents », « trois mille ». */
    private class Words(
        val value: Long,
        val end: Int,
        val scale: Int = 1,
    )

    /** Nombre lu, en millièmes. [article] : « un » ou « une » seul. */
    private class Number(
        val value: Long,
        val end: Int,
        val scale: Int = 1,
        val article: Boolean = false,
    )

    /**
     * Quantité en [i]. « Un » et « une » n'en sont une que devant une unité, « ou », « douzaine ». [isTrailing] : elle
     * suit le nom, « un paquet » final compte donc (« du riz un paquet »).
     */
    fun read(
        tokens: List<SpokenToken>,
        i: Int,
        end: Int,
        isTrailing: Boolean = false,
    ): SpokenQuantity? {
        val first = readNumber(tokens, i, end)
        // « une demi-douzaine », « un demi-litre », « demi-litre ».
        val half = if (first?.article == true) first.end else i
        return when {
            isHalf(tokens, half, end) -> {
                readHalf(tokens, half + 1, end)
            }

            i + 1 < end && tokens[i + 1].norm in rules.quarter -> {
                readQuarters(tokens, i, end)
            }

            first == null -> {
                null
            }

            else -> {
                readRange(tokens, first, end)
                    ?: readCollective(tokens, first, end)
                    ?: readUnit(tokens, first, end, isTrailing)
            }
        }
    }

    private fun readHalf(
        tokens: List<SpokenToken>,
        i: Int,
        end: Int,
    ): SpokenQuantity? {
        val group = collective(tokens, i, end)
        if (group != null) return SpokenQuantity(group * HALF, i + 1)
        return unit(tokens, i, end)?.let { SpokenQuantity(HALF, i + 1, it) }
    }

    /** « trois quarts de litre », « un quart de litre » ; `null` sans mesure : « un quart de brie ». */
    private fun readQuarters(
        tokens: List<SpokenToken>,
        i: Int,
        end: Int,
    ): SpokenQuantity? {
        val count = rules.numbers[tokens[i].norm]?.takeIf { it in QUARTER_COUNTS }
        val at = i + 2 + if (isPartitive(tokens, i + 2, end)) 1 else 0
        val unit = if (at < end) rules.measures[tokens[at].norm] else null
        return if (count == null || unit == null) null else SpokenQuantity(count * QUARTER, at + 1, unit)
    }

    /** « deux ou trois », « deux trois », « quatre ou cinq cents » : les deux valeurs sont gardées. */
    private fun readRange(
        tokens: List<SpokenToken>,
        first: Number,
        end: Int,
    ): SpokenQuantity? {
        val or = first.end < end && tokens[first.end].norm == "ou"
        val second =
            readNumber(tokens, first.end + (if (or) 1 else 0), end)?.takeUnless { it.article } ?: return null
        // « quatre ou cinq cents » : 400 ou 500.
        val value = if (first.value < TEN * ONE) first.value * second.scale else first.value
        val isRange = if (or) second.value > value else !first.article && second.value == value + ONE * second.scale
        val unit = unit(tokens, second.end, end)
        return SpokenQuantity(value, second.end + (if (unit == null) 0 else 1), unit, second.value).takeIf { isRange }
    }

    /** « une douzaine », « deux douzaines et demie ». */
    private fun readCollective(
        tokens: List<SpokenToken>,
        first: Number,
        end: Int,
    ): SpokenQuantity? {
        val group = collective(tokens, first.end, end) ?: return null
        val value = first.value * group
        val next = first.end + 1
        return if (isAndHalf(tokens, next, end)) {
            SpokenQuantity(value + group * HALF, next + 2)
        } else {
            SpokenQuantity(value, next)
        }
    }

    /** « deux », « deux kilos », « un kilo et demi ». */
    private fun readUnit(
        tokens: List<SpokenToken>,
        first: Number,
        end: Int,
        isTrailing: Boolean,
    ): SpokenQuantity? {
        val i = first.end
        val unit = unit(tokens, i, end)
        val isCounted = isPartitive(tokens, i + 1, end) || (isTrailing && i + 1 == end)
        return when {
            unit == null -> SpokenQuantity(first.value, i).takeUnless { first.article || first.value > MAX_BARE_VALUE }

            isAndHalf(tokens, i + 1, end) -> SpokenQuantity(first.value + HALF, i + 1 + 2, unit)

            // « une boîte à œufs », « un pack familial » : un nom, pas une quantité.
            first.article && tokens[i].norm in rules.containers && !isCounted -> null

            else -> SpokenQuantity(first.value, i + 1, unit)
        }
    }

    /** Nombre en chiffres ou en lettres. « quatre-quarts », « trois-mâts » : un mot composé, pas un nombre. */
    private fun readNumber(
        tokens: List<SpokenToken>,
        i: Int,
        end: Int,
    ): Number? {
        if (i >= end) return null
        val number = if (tokens[i].text.first() in '0'..'9') readDigits(tokens, i, end) else readWords(tokens, i, end)
        return number?.takeUnless { tokens.isGlued(it.end) }
    }

    /** `2`, `1,5`, et les milliers séparés par une espace : « 1 000 ». */
    private fun readDigits(
        tokens: List<SpokenToken>,
        i: Int,
        end: Int,
    ): Number? {
        var text = tokens[i].text
        var next = i + 1
        while (next < end && SHORT_INTEGER.matches(text) && isThousandsGroup(tokens[next])) {
            text += tokens[next].text
            next += 1
        }
        val (integer, fraction) = DIGITS.matchEntire(text)?.destructured ?: return null
        val isTooLong = integer.length > MAX_INTEGER_DIGITS || fraction.length > MAX_FRACTION_DIGITS
        return if (isTooLong) {
            null
        } else {
            Number(integer.toLong() * ONE + fraction.padEnd(MAX_FRACTION_DIGITS, '0').toLong(), next)
        }
    }

    private fun isThousandsGroup(token: SpokenToken) =
        token.separator == " " && !token.pause && THOUSANDS_GROUP.matches(token.text)

    /** Nombre en lettres, jusqu'à 999 999. */
    private fun readWords(
        tokens: List<SpokenToken>,
        i: Int,
        end: Int,
    ): Number? {
        val head = below1000(tokens, i, end)
        val mille = head?.end ?: i
        // « deux mille-feuilles » : deux, pas deux mille.
        val isThousands = mille < end && tokens[mille].norm == "mille" && !tokens.isGlued(mille + 1)
        val read = if (isThousands) addThousands(head, below1000(tokens, mille + 1, end), mille + 1) else head
        return read?.let { Number(it.value * ONE, it.end, it.scale, article = it.value == 1L && it.end == i + 1) }
    }

    private fun addThousands(
        head: Words?,
        rest: Words?,
        next: Int,
    ): Words {
        val thousands = head?.value ?: 1
        val isRound = rest == null && head != null && thousands < TEN
        return Words(thousands * THOUSAND + (rest?.value ?: 0), rest?.end ?: next, if (isRound) THOUSAND else 1)
    }

    private fun below1000(
        tokens: List<SpokenToken>,
        i: Int,
        end: Int,
    ): Words? {
        val isHundred = { k: Int -> k < end && tokens[k].norm in HUNDREDS }
        val factor = if (i < end) rules.numbers[tokens[i].norm] ?: 0 else 0
        val (hundreds, next) =
            when {
                isHundred(i) -> 1 to i + 1
                factor in MULTIPLIERS && isHundred(i + 1) -> factor to i + 2
                else -> 0 to i
            }
        val rest = below100(tokens, next, end)
        if (hundreds == 0) return rest
        val isRound = rest == null && next == i + 2
        return Words(hundreds * HUNDRED + (rest?.value ?: 0L), rest?.end ?: next, if (isRound) HUNDRED else 1)
    }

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
            joined != null && (joined.value == 1L || (base == SIXTY && joined.value == ELEVEN)) -> {
                Words(base + joined.value, joined.end)
            }

            added != null && added.value <= (if (base == SIXTY || base == EIGHTY) MAX_TEENS else MAX_UNITS) -> {
                Words(base + added.value, added.end)
            }

            else -> {
                Words(base.toLong(), next)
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
        return if (more != null && more in AFTER_TEN) {
            Words((TEN + more).toLong(), i + 2)
        } else {
            Words(value.toLong(), i + 1)
        }
    }

    /** Mesure (abrégée) ou contenant (au singulier) en [i]. */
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
            token.norm in rules.containers -> token.text.lowercase(Locale.ROOT).removeSuffix("s")
            else -> null
        }
    }

    private fun collective(
        tokens: List<SpokenToken>,
        i: Int,
        end: Int,
    ): Int? = if (i < end) rules.collectives[tokens[i].norm] else null

    private fun isHalf(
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

    /** « et » de « vingt et un » ou de « un kilo et demi » : pas une coupure. */
    fun isInsideNumber(
        tokens: List<SpokenToken>,
        i: Int,
    ): Boolean {
        if (tokens[i].norm != "et" || i == 0 || i + 1 >= tokens.size) return false
        val previous = tokens[i - 1].norm
        val isHalf = isHalf(tokens, i + 1, tokens.size) && !tokens.isGlued(i + 2)
        val isCounted = previous in rules.measures || previous in rules.containers || previous in rules.collectives
        return (previous in rules.tens && tokens[i + 1].norm in AFTER_TENS_AND) ||
            (isHalf && (isCounted || i + 2 >= tokens.size || isPartitive(tokens, i + 2, tokens.size)))
    }

    /** Vrai pour une mesure (« l »), faux pour un contenant (« paquet »). */
    fun isMeasure(unit: String): Boolean = normalizer.normalizeText(unit) !in rules.containers

    /** « 2 paquets », « 1 paquet », « 2 ou 3 kg » : contenant accordé. */
    fun format(quantity: SpokenQuantity): String {
        val number = format(quantity.value) + quantity.other?.let { " ou ${format(it)}" }.orEmpty()
        val unit = quantity.unit ?: return number
        val isPlural = (quantity.other ?: quantity.value) >= 2 * ONE && !isMeasure(unit)
        return "$number $unit" + if (isPlural) "s" else ""
    }

    private fun format(value: Long): String {
        val fraction = (value % ONE).toString().padStart(MAX_FRACTION_DIGITS, '0').trimEnd('0')
        return "${value / ONE}" + if (fraction.isEmpty()) "" else ",$fraction"
    }

    private companion object {
        const val ONE = 1000L
        const val HALF = 500L
        const val QUARTER = 250L
        const val TEN = 10
        const val ELEVEN = 11L
        const val SIXTY = 60
        const val EIGHTY = 80
        const val HUNDRED = 100
        const val THOUSAND = 1000
        const val MAX_UNITS = 9
        const val MAX_TEENS = 19
        const val MAX_INTEGER_DIGITS = 6
        const val MAX_FRACTION_DIGITS = 3

        /** Au-delà, un nombre sans unité est un nom (« 1664 bière »), comme dans [QuickEntryParser]. */
        const val MAX_BARE_VALUE = 999_999L
        val AFTER_TEN = 7..9
        val QUARTER_COUNTS = 1..3
        val MULTIPLIERS = 2..9
        val AFTER_TENS_AND = setOf("un", "une", "onze")
        val HUNDREDS = setOf("cent", "cents")
        val TWENTIES = setOf("vingt", "vingts")
        val PARTITIVES = setOf("de", "d")
        val HALF_SIGNS = setOf("½", "1/2")
        val SHORT_INTEGER = Regex("[0-9]{1,3}")
        val THOUSANDS_GROUP = Regex("[0-9]{3}([.,][0-9]+)?")
        val DIGITS = Regex("([0-9]+)(?:[.,]([0-9]+))?")
    }
}

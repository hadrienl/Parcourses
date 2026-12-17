package fr.parcourses.core.categorizer

/**
 * Découpe une phrase dictée en saisies (#166, lot 1), identique à `shared/reference/spoken_entry.ts` et vérifiée par
 * `shared/test-vectors/spoken-entry/`.
 *
 * « Il me faut du lait, trois yaourts nature et un kilo de pommes » → `lait`, `3 yaourts nature`, `1 kg pommes`.
 * Chaque saisie passe ensuite par [QuickEntryParser], comme au clavier. Règles déterministes, sans IA. Immuable : on
 * le construit une fois et on le partage entre threads.
 */
@Suppress("TooManyFunctions") // une fonction par règle, comme dans la référence
class SpokenEntrySplitter(
    private val classifier: CategoryClassifier,
    private val rules: SpokenEntryRules,
) {
    /** Découpeur sur les règles françaises embarquées. */
    constructor(classifier: CategoryClassifier) : this(classifier, CategoryResources.spokenEntryRules())

    private val normalizer = classifier.normalizer
    private val tokenizer = SpokenEntryTokenizer(normalizer, rules.fillers)
    private val quantities = SpokenQuantityReader(rules)
    private val openers = phrases(rules.openers)
    private val headPhrases = phrases(rules.openers + rules.headWords + rules.closers + rules.connectors)
    private val closers = phrases(rules.closers)
    private val articles = phrases(rules.articles)
    private val cutArticles = phrases(rules.cutArticles)

    private data class Entry(
        val key: String,
        val label: String,
        val quantity: SpokenQuantity?,
    )

    /** Début du nom (ou de la quantité) d'un morceau, et quantité lue. */
    private class Head(
        val start: Int,
        val quantity: SpokenQuantity?,
    )

    /** Morceau de phrase ; [covered] : mots pris dans une expression ou un libellé connu. */
    private class Piece(
        val tokens: List<SpokenToken>,
        val covered: BooleanArray,
    )

    /**
     * Phrase dictée → saisies, dans l'ordre dit. [knownLabels] : libellés des articles de la liste et de ses
     * suggestions, jamais coupés (« crème fraîche et ciboulette »).
     */
    fun split(
        text: String,
        knownLabels: List<String> = emptyList(),
    ): List<String> {
        val known =
            (rules.expressions + knownLabels)
                .map { label -> tokenizer.tokenize(label).flatMap { it.tokens }.map { it.stem } }
                .filter { it.size > 1 }
        val entries = mutableListOf<Entry>()
        for (tokens in joinHesitations(tokenizer.tokenize(text))) {
            val piece = Piece(tokens, cover(tokens, known))
            for (chunk in chunks(piece)) {
                entry(piece, chunk)?.let { merge(entries, it) }
            }
        }
        return entries.map(::render)
    }

    /** « trois, euh, yaourts » : un morceau sans nom se rattache au suivant s'il y a eu une hésitation. */
    private fun joinHesitations(segments: List<SpokenSegment>): List<List<SpokenToken>> {
        val result = mutableListOf<List<SpokenToken>>()
        var pending = emptyList<SpokenToken>()
        var hesitant = false
        for (segment in segments) {
            if (segment.tokens.isEmpty()) {
                hesitant = true
                continue
            }
            val paused = hesitant || segment.startsWithFiller || pending.lastOrNull()?.let(::isOpen) == true
            if (pending.isNotEmpty() && paused && isNameless(pending)) {
                pending = pending + segment.tokens
            } else {
                if (pending.isNotEmpty()) result += pending
                pending = segment.tokens
            }
            hesitant = segment.endsWithFiller
        }
        if (pending.isNotEmpty()) result += pending
        return result
    }

    /** Vrai pour « de » ou un article : la suite manque. */
    private fun isOpen(token: SpokenToken) = token.norm == "de" || listOf(token).phraseLength(articles, 0) > 0

    /** Vrai si le morceau n'a qu'une quantité ou des articles : il manque le nom de l'article. */
    private fun isNameless(tokens: List<SpokenToken>): Boolean {
        val head = head(Piece(tokens, BooleanArray(tokens.size)), 0, tokens.size)
        val next = head.quantity?.end ?: head.start
        return skipPartitive(tokens, next, tokens.size) >= tokens.size
    }

    private fun skipPartitive(
        tokens: List<SpokenToken>,
        i: Int,
        end: Int,
    ): Int = i + if (quantities.isPartitive(tokens, i, end)) 1 else 0

    /** Mots pris dans une expression ou un libellé connu, comparés au singulier. */
    private fun cover(
        tokens: List<SpokenToken>,
        known: List<List<String>>,
    ): BooleanArray {
        val covered = BooleanArray(tokens.size)
        for (words in known) {
            for (i in 0..tokens.size - words.size) {
                if (words.indices.all { tokens[i + it].stem == words[it] }) covered.fill(true, i, i + words.size)
            }
        }
        return covered
    }

    /** Bornes des articles d'un morceau : sur « et », « puis », une nouvelle formule d'appel, ou un article. */
    private fun chunks(piece: Piece): List<IntRange> {
        val (tokens, covered) = piece.tokens to piece.covered
        val result = mutableListOf<IntRange>()
        var start = 0
        var i = 0
        while (i < tokens.size) {
            val opener = openerLength(piece, start, i)
            // Jamais de coupe à l'intérieur d'une expression connue.
            val inside = covered[i] && (i == 0 || covered[i - 1])
            when {
                !covered[i] && tokens[i].norm in rules.connectors -> {
                    if (!isInsideNumber(tokens, i)) {
                        result += start until i
                        start = i + 1
                    }
                }

                !inside && i > start && (opener > 0 || startsItem(piece, start, i)) -> {
                    result += start until i
                    start = i
                }
            }
            i += maxOf(opener, 1)
        }
        return result.apply { add(start until tokens.size) }
    }

    /** Longueur de la formule d'appel en [i]. « Du lait à prendre » : après une préposition, ce n'en est pas une. */
    private fun openerLength(
        piece: Piece,
        start: Int,
        i: Int,
    ): Int {
        val afterPreposition = i > start && piece.tokens[i - 1].norm in rules.prepositions
        return if (piece.covered[i] || afterPreposition) 0 else piece.tokens.phraseLength(openers, i)
    }

    /** « et » de « vingt et un » ou de « un kilo et demi » : pas une coupure. */
    private fun isInsideNumber(
        tokens: List<SpokenToken>,
        i: Int,
    ): Boolean {
        if (tokens[i].norm != "et" || i == 0 || i + 1 >= tokens.size) return false
        val previous = tokens[i - 1].norm
        val isHalf = quantities.isHalf(tokens, i + 1, tokens.size) && !tokens.isGlued(i + 2)
        return (previous in rules.tens && tokens[i + 1].norm in AFTER_TENS_AND) ||
            (isHalf && (isCountable(tokens, i - 1) || skipPartitive(tokens, i + 2, tokens.size) != i + 2)) ||
            (isHalf && i + 2 >= tokens.size)
    }

    /** Vrai pour un nombre, une unité ou un contenant, qui peut être suivi de « et demi ». */
    private fun isCountable(
        tokens: List<SpokenToken>,
        i: Int,
    ): Boolean {
        val norm = tokens[i].norm
        return norm in rules.measures || norm in rules.containers || norm in rules.collectives ||
            quantities.readNumber(tokens, i, i + 1) != null
    }

    /** Fin du marqueur (article, quantité) qui peut ouvrir un article en [i] ; `null` sinon. */
    private fun marker(
        piece: Piece,
        i: Int,
    ): Int? {
        val tokens = piece.tokens
        val pause = i.takeIf { tokens[i].pause }
        if (piece.covered[i]) return pause
        return quantities.readQuantity(tokens, i, tokens.size)?.end
            ?: tokens.phraseLength(cutArticles, i).takeIf { it > 0 }?.let { i + it }
            ?: pause
    }

    /**
     * Sans virgule ni « et » (« du lait du pain des œufs ») : coupe devant un article, une quantité ou après une
     * hésitation, si le dictionnaire reconnaît un produit des deux côtés.
     */
    private fun startsItem(
        piece: Piece,
        start: Int,
        i: Int,
    ): Boolean {
        val tokens = piece.tokens
        val after = marker(piece, i)?.takeUnless { tokens[i - 1].norm in rules.prepositions } ?: return false
        val name = skipPartitive(tokens, after, tokens.size)
        return name < tokens.size &&
            tokens[name].stem !in rules.complements &&
            !isBlend(tokens, i, after, name) &&
            // « frites, euh, surgelées » : après une simple pause, un modificateur seul n'est pas un article.
            !(after == i && classifier.classify(tokens[i].text).match == MatchKind.Override) &&
            // Le côté droit d'abord : il est court, le gauche peut être toute la phrase.
            isProduct(tokens.subList(name, nameEnd(piece, name))) &&
            isProduct(tokens.subList(start, i))
    }

    /** « pizza quatre fromages », « jus trois fruits » : un mélange, pas un second article. */
    private fun isBlend(
        tokens: List<SpokenToken>,
        i: Int,
        after: Int,
        name: Int,
    ): Boolean =
        name == after && tokens[name].stem in rules.blends && quantities.readNumber(tokens, i, tokens.size) != null

    /** Fin du nom qui commence en [name] : mot de liaison ou marqueur suivant. */
    private fun nameEnd(
        piece: Piece,
        name: Int,
    ): Int {
        val tokens = piece.tokens
        return (name + 1 until tokens.size).firstOrNull {
            tokens[it].norm in rules.connectors || marker(piece, it) != null
        } ?: tokens.size
    }

    private fun isProduct(tokens: List<SpokenToken>): Boolean =
        classifier.classify(tokens.joinText()).match.let { it != MatchKind.None && it != MatchKind.Fuzzy }

    /** Retire formules, mots de liaison et articles en tête, et lit la quantité. */
    private fun head(
        piece: Piece,
        from: Int,
        end: Int,
    ): Head {
        val tokens = piece.tokens
        var start = from
        while (start < end && !piece.covered[start]) {
            var skipped = tokens.phraseLength(headPhrases, start, end)
            if (skipped == 0) {
                val quantity = quantities.readQuantity(tokens, start, end)
                if (quantity != null) return Head(start, quantity)
                skipped = tokens.phraseLength(articles, start, end)
            }
            if (skipped == 0) break
            start += skipped
        }
        return Head(start, null)
    }

    private fun entry(
        piece: Piece,
        chunk: IntRange,
    ): Entry? {
        val tokens = piece.tokens
        val end = withoutClosers(piece, chunk)
        val head = head(piece, chunk.first, end)
        val quantity = head.quantity
        val name = if (quantity == null) head.start else skipPartitive(tokens, quantity.end, end)
        return when {
            head.start >= end -> null

            // Une quantité sans nom (« deux kilos ») reste telle quelle : rien n'est perdu.
            name >= end -> named(tokens.subList(head.start, end), null)

            else -> named(tokens.subList(name, end), quantity)
        }
    }

    private fun named(
        tokens: List<SpokenToken>,
        quantity: SpokenQuantity?,
    ) = Entry(tokens.joinToString(" ") { it.stem }, tokens.joinText(), quantity)

    /** Fin du morceau sans ses formules de fin ; chacune doit aller jusqu'au bout. */
    private fun withoutClosers(
        piece: Piece,
        chunk: IntRange,
    ): Int {
        var end = chunk.last + 1
        while (true) {
            end = (chunk.first until end).firstOrNull { isCloser(piece, it, end) } ?: return end
        }
    }

    private fun isCloser(
        piece: Piece,
        i: Int,
        end: Int,
    ): Boolean = !piece.covered[i] && closers.any { i + it.size == end && piece.tokens.matches(it, i, end) }

    /** Même article dit deux fois : une seule saisie. Même unité : les quantités s'ajoutent. */
    private fun merge(
        entries: MutableList<Entry>,
        entry: Entry,
    ) {
        val i = entries.indexOfFirst { it.key == entry.key && canAdd(it.quantity, entry.quantity) }
        if (i < 0) {
            entries += entry
            return
        }
        val existing = entries[i]
        entries[i] =
            when {
                // « du pain et deux pains » : le libellé suit la quantité.
                existing.quantity == null -> existing.copy(label = entry.label, quantity = entry.quantity)

                entry.quantity == null -> existing

                else -> existing.copy(quantity = sum(existing.quantity, entry.quantity))
            }
    }

    /** Faux pour des unités différentes ou « 2 ou 3 » : les deux saisies sont gardées. */
    private fun canAdd(
        a: SpokenQuantity?,
        b: SpokenQuantity?,
    ): Boolean = a == null || b == null || (a.other == null && b.other == null && singular(a.unit) == singular(b.unit))

    private fun sum(
        a: SpokenQuantity,
        b: SpokenQuantity,
    ): SpokenQuantity {
        val unit = a.unit
        val isSingularContainer =
            unit != null && normalizer.normalizeText(unit) in rules.containers && !unit.endsWith("s")
        return a.copy(value = a.value + b.value, unit = if (isSingularContainer) "${unit}s" else unit)
    }

    private fun singular(unit: String?): String =
        unit?.let { normalizer.singularize(normalizer.normalizeText(it)) }.orEmpty()

    /** Saisie telle qu'on la taperait. « 2 ou 3 » suit le libellé : en tête, la saisie rapide lirait « 2 ». */
    private fun render(entry: Entry): String {
        val quantity = entry.quantity ?: return entry.label
        val unit = quantity.unit?.let { " $it" }.orEmpty()
        val number = quantities.format(quantity.value)
        return when (val other = quantity.other) {
            null -> "$number$unit ${entry.label}"
            else -> "${entry.label} $number ou ${quantities.format(other)}$unit"
        }
    }

    private companion object {
        val AFTER_TENS_AND = setOf("un", "une", "onze")

        /** Expressions en mots, de la plus longue à la plus courte. */
        fun phrases(list: List<String>): List<List<String>> = list.map { it.split(' ') }.sortedByDescending { it.size }
    }
}

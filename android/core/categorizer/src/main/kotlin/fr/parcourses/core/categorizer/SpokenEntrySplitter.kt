package fr.parcourses.core.categorizer

/**
 * Découpe une phrase dictée en saisies (#166, lot 1), identique à `shared/reference/spoken_entry.ts` et vérifiée par
 * `shared/test-vectors/spoken-entry/`.
 *
 * « Il me faut du lait, trois yaourts nature et un kilo de pommes » → `lait`, `3 yaourts nature`, `1 kg pommes`.
 * Chaque saisie passe ensuite par [QuickEntryParser], comme au clavier. Règles déterministes, sans IA. Dans le
 * doute, deux articles sont gardés plutôt qu'un de perdu. Immuable : on le construit une fois.
 */
@Suppress("TooManyFunctions") // une fonction par règle, comme dans la référence
class SpokenEntrySplitter(
    private val classifier: CategoryClassifier,
    private val rules: SpokenEntryRules,
) {
    /** Découpeur sur les règles françaises embarquées. */
    constructor(classifier: CategoryClassifier) : this(classifier, CategoryResources.spokenEntryRules())

    private val tokenizer = SpokenEntryTokenizer(classifier.normalizer, rules)
    private val quantities = SpokenQuantityReader(rules, classifier.normalizer)
    private val needs = phrases(rules.needs)
    private val verbs = phrases(rules.verbs)
    private val verbPrefixes = phrases(rules.verbPrefixes)
    private val verbSuffixes = phrases(rules.verbSuffixes)
    private val headPhrases = phrases(rules.headWords + rules.closers)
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
                .map { label -> tokenizer.tokenize(label).flatMap { it.tokens } }
                // Un libellé réduit à une quantité (« deux kilos ») n'est pas un nom d'article.
                .filter { it.size > 1 && !isNameless(it) }
                .map { tokens -> tokens.map { it.stem } }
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
            val open = pending.isNotEmpty() && isArticle(pending, pending.size - 1)
            val paused = open || hesitant || segment.startsWithFiller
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

    private fun isArticle(
        tokens: List<SpokenToken>,
        i: Int,
    ): Boolean = tokens.phraseLength(articles, i, i + 1) > 0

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

    /** Mots pris dans une expression ou un libellé connu, comparés au singulier et sans accent. */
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

    /**
     * Longueur de la formule d'appel en [i] ; 0 sinon. Besoin (« il me faut ») ou verbe, avec ce qui l'entoure (« tu
     * peux m'ajouter », « achète-moi »), l'un après l'autre (« il faut que j'achète »).
     */
    private fun openerLength(
        tokens: List<SpokenToken>,
        i: Int,
        end: Int,
    ): Int {
        var stop = i
        while (true) {
            val need = tokens.phraseLength(needs, stop, end)
            val length = if (need > 0) need else verbLength(tokens, stop, end)
            if (length == 0) return stop - i
            stop += length
        }
    }

    /** « ajoute », « tu peux m'ajouter », « achète-moi » ; 0 sans verbe. */
    private fun verbLength(
        tokens: List<SpokenToken>,
        i: Int,
        end: Int,
    ): Int {
        var next = i
        repeat(MAX_VERB_PREFIXES) { next += tokens.phraseLength(verbPrefixes, next, end) }
        val verb = tokens.phraseLength(verbs, next, end)
        return if (verb == 0) 0 else next + verb + tokens.phraseLength(verbSuffixes, next + verb, end) - i
    }

    /** Bornes des articles d'un morceau : sur « et », « puis », une nouvelle formule d'appel, ou un article. */
    private fun chunks(piece: Piece): List<IntRange> {
        val (tokens, covered) = piece.tokens to piece.covered
        val result = mutableListOf<IntRange>()
        var start = 0
        var i = 0
        while (i < tokens.size) {
            val isConnector = !covered[i] && tokens[i].norm in rules.connectors
            val opener = if (isConnector || covered[i]) 0 else openerLength(tokens, i, tokens.size)
            if (isConnector && !quantities.isInsideNumber(tokens, i)) {
                result += start until i
                start = i + 1
            } else if (!isConnector && i > start && cutsAt(piece, start, i, opener)) {
                result += start until i
                start = i
            }
            // Une formule qui n'ouvre rien reste entière : « du pain que tu mets au four ».
            i += maxOf(opener, 1)
        }
        return result.apply { add(start until tokens.size) }
    }

    /** Vrai si un nouvel article commence en [i], jamais à l'intérieur d'une expression connue. */
    private fun cutsAt(
        piece: Piece,
        start: Int,
        i: Int,
        opener: Int,
    ): Boolean {
        val inside = piece.covered[i] && piece.covered[i - 1]
        return !inside && ((opener > 0 && canOpen(piece.tokens, i)) || startsItem(piece, start, i))
    }

    /**
     * Vrai si la formule en [i], en cours de morceau, est une nouvelle demande. Faux après un article (« du mets
     * chinois ») ou une préposition (« du lait à prendre »), et pour « que… ».
     */
    private fun canOpen(
        tokens: List<SpokenToken>,
        i: Int,
    ): Boolean =
        !isArticle(tokens, i - 1) && tokens[i - 1].norm !in rules.prepositions && tokens[i].norm !in rules.prepositions

    /** Fin de la quantité ou de l'article qui peut ouvrir un article de la liste en [i] ; [i] sinon. */
    private fun marker(
        piece: Piece,
        i: Int,
    ): Int {
        val tokens = piece.tokens
        if (piece.covered[i]) return i
        return quantities.read(tokens, i, tokens.size)?.end ?: (i + tokens.phraseLength(cutArticles, i))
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
        val after = marker(piece, i)
        if ((after == i && !tokens[i].pause) || tokens[i - 1].norm in rules.prepositions) return false
        val name = skipPartitive(tokens, after, tokens.size)
        return name < tokens.size &&
            tokens[name].stem !in rules.complements &&
            !(name == after && isWithPrevious(piece, i, name)) &&
            // « frites, euh, surgelées » : après une simple pause, un modificateur seul n'est pas un article.
            !(after == i && classifier.classify(tokens[i].text).match == MatchKind.Override) &&
            // Le côté droit d'abord : il est court, le gauche peut être toute la phrase.
            isProduct(tokens.subList(name, nameEnd(piece, name))) &&
            isProduct(tokens.subList(start, i))
    }

    /**
     * Quantité en [i] qui va avec ce qui précède : mélange (« pizza quatre fromages », « jus trois fruits »), ou
     * quantité suivie d'un autre article (« du lait deux litres du pain »).
     */
    private fun isWithPrevious(
        piece: Piece,
        i: Int,
        name: Int,
    ): Boolean =
        quantities.read(piece.tokens, i, piece.tokens.size) != null &&
            (piece.tokens[name].stem in rules.blends || marker(piece, name) > name)

    /** Fin du nom qui commence en [name] : mot de liaison, pause ou marqueur suivant. */
    private fun nameEnd(
        piece: Piece,
        name: Int,
    ): Int {
        val tokens = piece.tokens
        return (name + 1 until tokens.size).firstOrNull {
            tokens[it].norm in rules.connectors || tokens[it].pause || marker(piece, it) > it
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
        // Après un article vient un nom : « du mets chinois », « des merci ».
        var afterArticle = false
        while (start < end && !piece.covered[start]) {
            var skipped = if (afterArticle) 0 else headLength(tokens, start, end)
            if (skipped == 0) {
                val quantity = quantities.read(tokens, start, end)
                if (quantity != null) return Head(start, quantity)
                skipped = tokens.phraseLength(articles, start, end)
                afterArticle = true
            }
            if (skipped == 0) break
            start += skipped
        }
        return Head(start, null)
    }

    private fun headLength(
        tokens: List<SpokenToken>,
        i: Int,
        end: Int,
    ): Int {
        val opener = openerLength(tokens, i, end)
        return if (opener > 0) opener else tokens.phraseLength(headPhrases, i, end)
    }

    private fun entry(
        piece: Piece,
        chunk: IntRange,
    ): Entry? {
        val tokens = piece.tokens
        val end = withoutClosers(piece, chunk)
        val head = head(piece, chunk.first, end)
        return when {
            head.start >= end -> null
            head.quantity == null -> withTrailingQuantity(piece, head.start, end)
            else -> withQuantity(tokens, head.start, head.quantity, end)
        }
    }

    private fun withTrailingQuantity(
        piece: Piece,
        start: Int,
        end: Int,
    ): Entry {
        val trailing = trailingQuantity(piece, start, end)
        return named(piece.tokens.subList(start, trailing?.start ?: end), trailing?.quantity)
    }

    private fun withQuantity(
        tokens: List<SpokenToken>,
        start: Int,
        quantity: SpokenQuantity,
        end: Int,
    ): Entry {
        val name = skipPartitive(tokens, quantity.end, end)
        // Une quantité sans nom (« deux kilos ») reste telle quelle : rien n'est perdu.
        return if (name >= end) named(tokens.subList(start, end), null) else named(tokens.subList(name, end), quantity)
    }

    private fun named(
        tokens: List<SpokenToken>,
        quantity: SpokenQuantity?,
    ) = Entry(tokens.joinToString(" ") { it.key }, tokens.joinText(), quantity)

    /** Fin du morceau sans ses formules de fin (« à la liste s'il te plaît merci »). */
    private fun withoutClosers(
        piece: Piece,
        chunk: IntRange,
    ): Int {
        var end = chunk.last + 1
        while (true) {
            end -= closers.firstOrNull { isCloser(piece, it, chunk.first, end) }?.size ?: return end
        }
    }

    private fun isCloser(
        piece: Piece,
        phrase: List<String>,
        from: Int,
        end: Int,
    ): Boolean {
        val i = end - phrase.size
        return i >= from && !piece.covered[i] && piece.tokens.matches(phrase, i, end) &&
            !(i > from && isArticle(piece.tokens, i - 1))
    }

    /** « lait deux litres », « pommes 2 kg » : quantité avec unité, dite après le nom. */
    private fun trailingQuantity(
        piece: Piece,
        start: Int,
        end: Int,
    ): Head? =
        (maxOf(start + 1, end - MAX_TRAILING_WORDS) until end).firstNotNullOfOrNull { i ->
            if (piece.covered[i] || piece.tokens[i - 1].norm in rules.prepositions) {
                null
            } else {
                quantities
                    .read(piece.tokens, i, end)
                    ?.takeIf { it.unit != null && it.end == end }
                    ?.let { Head(i, it) }
            }
        }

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
                entry.quantity == null -> existing

                // « du pain et deux pains » : le libellé suit la quantité.
                existing.quantity == null -> entry

                else -> existing.copy(quantity = existing.quantity.run { copy(value = value + entry.quantity.value) })
            }
    }

    /** Faux pour des unités différentes ou « 2 ou 3 » : les deux saisies sont gardées. */
    private fun canAdd(
        a: SpokenQuantity?,
        b: SpokenQuantity?,
    ): Boolean = a == null || b == null || (a.other == null && b.other == null && a.unit == b.unit)

    /** Saisie telle qu'on la taperait. « 2 ou 3 » suit le libellé : en tête, la saisie rapide lirait « 2 ». */
    private fun render(entry: Entry): String {
        val quantity = entry.quantity ?: return entry.label
        val text = quantities.format(quantity)
        return if (quantity.other == null) "$text ${entry.label}" else "${entry.label} $text"
    }

    private companion object {
        /** Au plus autant de mots avant un verbe (« est-ce que tu peux me… »). */
        const val MAX_VERB_PREFIXES = 8

        /** Au plus autant de mots dans une quantité placée après le nom. */
        const val MAX_TRAILING_WORDS = 8

        /** Expressions en mots, de la plus longue à la plus courte. */
        fun phrases(list: List<String>): List<List<String>> = list.map { it.split(' ') }.sortedByDescending { it.size }
    }
}

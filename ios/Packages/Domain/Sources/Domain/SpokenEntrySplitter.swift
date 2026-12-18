/// Découpe une phrase dictée en saisies (#166, lot 1), identique à `shared/reference/spoken_entry.ts` et vérifiée par
/// `shared/test-vectors/spoken-entry/`.
///
/// « Il me faut du lait, trois yaourts nature et un kilo de pommes » → `lait`, `3 yaourts nature`, `1 kg pommes`.
/// Chaque saisie passe ensuite par `QuickEntryParser`, comme au clavier. Règles déterministes, sans IA. Dans le doute,
/// deux articles sont gardés plutôt qu'un de perdu. Valeur immuable et `Sendable` : on la construit une fois.
public struct SpokenEntrySplitter: Sendable {
  private let classifier: CategoryClassifier
  private let rules: SpokenEntryRules
  private let tokenizer: SpokenEntryTokenizer
  private let quantities: SpokenQuantityReader
  private let needs: [[String]]
  private let verbs: [[String]]
  private let verbPrefixes: [[String]]
  private let verbSuffixes: [[String]]
  private let headPhrases: [[String]]
  private let closers: [[String]]
  private let articles: [[String]]
  private let cutArticles: [[String]]
  /// Adjectifs, en formes au singulier (`stem`).
  private let modifiers: [[String]]

  /// Au plus autant de mots avant un verbe (« est-ce que tu peux me… »).
  private static let maxVerbPrefixes = 8
  /// Au plus autant de mots dans une quantité placée après le nom.
  private static let maxTrailingWords = 8

  /// Découpeur sur des règles fournies.
  public init(classifier: CategoryClassifier, rules: SpokenEntryRules) {
    self.classifier = classifier
    self.rules = rules
    tokenizer = SpokenEntryTokenizer(rules: rules, normalizer: classifier.normalizer)
    quantities = SpokenQuantityReader(rules: rules, normalizer: classifier.normalizer)
    needs = Self.phrases(rules.needs)
    verbs = Self.phrases(rules.verbs)
    verbPrefixes = Self.phrases(rules.verbPrefixes)
    verbSuffixes = Self.phrases(rules.verbSuffixes)
    headPhrases = Self.phrases(rules.headWords + rules.closers)
    closers = Self.phrases(rules.closers)
    articles = Self.phrases(rules.articles)
    cutArticles = Self.phrases(rules.cutArticles)
    modifiers = Self.phrases(rules.modifiers).map { $0.map(classifier.normalizer.singularize) }
  }

  /// Découpeur sur les règles françaises embarquées.
  public init(classifier: CategoryClassifier) throws {
    self.init(classifier: classifier, rules: try CategoryResources.spokenEntryRules())
  }

  /// Phrase dictée → saisies, dans l'ordre dit. `knownLabels` : libellés des articles de la liste et de ses
  /// suggestions, jamais coupés (« crème fraîche et ciboulette »).
  public func split(_ text: String, knownLabels: [String] = []) -> [String] {
    let known = (rules.expressions + knownLabels)
      .map { label in tokenizer.tokenize(label).flatMap(\.tokens) }
      // Un libellé réduit à une quantité (« deux kilos ») n'est pas un nom d'article.
      .filter { $0.count > 1 && !isNameless($0) }
      .map { $0.map(\.stem) }
    var entries: [Entry] = []
    for tokens in joinHesitations(tokenizer.tokenize(text)) {
      let covered = cover(tokens, known)
      for chunk in chunks(tokens, covered) {
        if let entry = entry(tokens, covered, chunk) { merge(&entries, entry) }
      }
    }
    return entries.map(render)
  }

  private struct Entry {
    let key: String
    let label: String
    var quantity: SpokenQuantity?
  }

  /// Expressions en mots, de la plus longue à la plus courte.
  private static func phrases(_ list: [String]) -> [[String]] {
    list.map { $0.split(separator: " ").map(String.init) }.sorted { $0.count > $1.count }
  }

  private func join(_ tokens: ArraySlice<SpokenToken>) -> String {
    tokens.enumerated().map { ($0.offset == 0 ? "" : $0.element.separator) + $0.element.text }.joined()
  }

  private func isArticle(_ tokens: [SpokenToken], _ i: Int) -> Bool {
    tokens.phraseLength(articles, at: i, end: i + 1) > 0
  }

  /// Début du nom après une quantité : « de », et « de la », « de l' » après une unité (« un kilo de la viande »).
  private func skipPartitive(
    _ tokens: [SpokenToken], _ covered: [Bool], _ i: Int, _ end: Int, _ quantity: SpokenQuantity?
  ) -> Int {
    guard quantities.isPartitive(tokens, i, end) else { return i }
    let next = i + 1
    let hasArticle = next < end && !covered[next] && ["la", "l'"].contains(tokens[next].norm)
    return hasArticle && quantity?.unit != nil ? next + 1 : next
  }
}

// MARK: - Découpage

extension SpokenEntrySplitter {
  /// « trois, euh, yaourts » : un morceau sans nom se rattache au suivant s'il y a eu une hésitation.
  private func joinHesitations(_ segments: [SpokenSegment]) -> [[SpokenToken]] {
    var result: [[SpokenToken]] = []
    var pending: [SpokenToken] = []
    var hesitant = false
    for segment in segments {
      if segment.tokens.isEmpty {
        hesitant = true
        continue
      }
      let open = !pending.isEmpty && isArticle(pending, pending.count - 1)
      if !pending.isEmpty && (open || hesitant || segment.startsWithFiller) && isNameless(pending) {
        pending += segment.tokens
      } else {
        if !pending.isEmpty { result.append(pending) }
        pending = segment.tokens
      }
      hesitant = segment.endsWithFiller
    }
    if !pending.isEmpty { result.append(pending) }
    return result
  }

  /// Vrai si le morceau n'a qu'une quantité ou des articles : il manque le nom de l'article.
  private func isNameless(_ tokens: [SpokenToken]) -> Bool {
    let none = [Bool](repeating: false, count: tokens.count)
    let head = head(tokens, none, 0, tokens.count)
    let next = head.quantity?.end ?? head.start
    return skipPartitive(tokens, none, next, tokens.count, head.quantity) >= tokens.count
  }

  /// Mots pris dans une expression ou un libellé connu, comparés au singulier et sans accent.
  private func cover(_ tokens: [SpokenToken], _ known: [[String]]) -> [Bool] {
    var covered = [Bool](repeating: false, count: tokens.count)
    for words in known where words.count <= tokens.count {
      for i in 0...(tokens.count - words.count)
      where words.indices.allSatisfy({ tokens[i + $0].stem == words[$0] }) {
        for k in words.indices { covered[i + k] = true }
      }
    }
    return covered
  }

  /// Longueur de la formule d'appel en `i` ; 0 sinon. Besoin (« il me faut ») ou verbe, avec ce qui l'entoure (« tu
  /// peux m'ajouter », « achète-moi »), l'un après l'autre (« il faut que j'achète »). Suivie de « pas », ce n'est pas
  /// une demande (« faut pas de lait ») ; « faut pas mal de lait » en est une.
  private func openerLength(_ tokens: [SpokenToken], _ i: Int, _ end: Int) -> Int {
    var stop = i
    while true {
      var next = stop + tokens.phraseLength(needs, at: stop, end: end)
      if next == stop {
        for _ in 0..<Self.maxVerbPrefixes {
          let prefix = tokens.phraseLength(verbPrefixes, at: next, end: end)
          if prefix == 0 { break }
          next += prefix
        }
        let verb = tokens.phraseLength(verbs, at: next, end: end)
        if verb == 0 { return isNegation(tokens, stop, end) ? 0 : stop - i }
        next += verb
        next += tokens.phraseLength(verbSuffixes, at: next, end: end)
      }
      stop = next
    }
  }

  /// « pas » en `i`, sauf dans un article (« pas mal de »).
  private func isNegation(_ tokens: [SpokenToken], _ i: Int, _ end: Int) -> Bool {
    i < end && rules.negations.contains(tokens[i].norm) && tokens.phraseLength(articles, at: i, end: end) == 0
  }

  /// Bornes des articles d'un morceau : sur « et », « puis », une nouvelle formule d'appel, ou un article.
  private func chunks(_ tokens: [SpokenToken], _ covered: [Bool]) -> [Range<Int>] {
    var result: [Range<Int>] = []
    var start = 0
    var i = 0
    while i < tokens.count {
      if !covered[i] && rules.connectors.contains(tokens[i].norm) {
        if !quantities.isInsideNumber(tokens, i) {
          result.append(start..<i)
          start = i + 1
        }
        i += 1
        continue
      }
      let opener = covered[i] ? 0 : openerLength(tokens, i, tokens.count)
      let opens = opener > 0 && canOpen(tokens, i)
      // Jamais de coupe à l'intérieur d'une expression connue.
      let inside = covered[i] && i > 0 && covered[i - 1]
      if i > start && !inside && (opens || startsItem(tokens, covered, start, i)) {
        result.append(start..<i)
        start = i
      }
      // Une formule qui n'ouvre rien reste entière : « du pain que tu mets au four ».
      i += max(opener, 1)
    }
    result.append(start..<tokens.count)
    return result
  }

  /// Vrai si la formule en `i`, en cours de morceau, est une nouvelle demande. Faux après un article (« du mets
  /// chinois ») ou une préposition (« du lait à prendre »), et pour « que… ».
  private func canOpen(_ tokens: [SpokenToken], _ i: Int) -> Bool {
    i > 0 && !isArticle(tokens, i - 1) && !rules.prepositions.contains(tokens[i - 1].norm)
      && !rules.prepositions.contains(tokens[i].norm)
  }

  /// Fin de la quantité ou de l'article qui peut ouvrir un article de la liste en `i` ; `i` sinon.
  private func marker(_ tokens: [SpokenToken], _ covered: [Bool], _ i: Int) -> Int {
    if covered[i] { return i }
    return quantities.read(tokens, i, tokens.count)?.end
      ?? i + tokens.phraseLength(cutArticles, at: i, end: tokens.count)
  }

  /// Sans virgule ni « et » (« du lait du pain des œufs ») : coupe devant un article, une quantité ou après une
  /// hésitation, si le dictionnaire reconnaît un produit des deux côtés.
  private func startsItem(_ tokens: [SpokenToken], _ covered: [Bool], _ start: Int, _ i: Int) -> Bool {
    let after = marker(tokens, covered, i)
    if rules.prepositions.contains(tokens[i - 1].norm) { return false }
    if after == i && !tokens[i].pause && !followsQuantity(tokens, covered, start, i) { return false }
    let quantity = quantities.read(tokens, i, tokens.count)
    let name = skipPartitive(tokens, covered, after, tokens.count, quantity)
    if name >= tokens.count || rules.complements.contains(tokens[name].stem) { return false }
    if quantity != nil {
      // « pizza quatre fromages », « jus trois fruits » : un mélange, pas un second article.
      if name == after && rules.blends.contains(tokens[name].stem) { return false }
      // « du lait deux litres du pain », « … de la crème » : la quantité va avec ce qui précède.
      if marker(tokens, covered, after) > after || isAfterName(tokens, covered, start, i) { return false }
    }
    // « frites, euh, surgelées » : après une simple pause, un modificateur seul n'est pas un article.
    if after == i && classifier.classify(tokens[i].text).match == .override { return false }
    // Le côté droit d'abord : il est court, le gauche peut être toute la phrase.
    return isProduct(tokens[name..<nameEnd(tokens, covered, name)]) && isProduct(tokens[start..<i])
  }

  /// Fin des adjectifs qui commencent en `i` (« surgelées », « demi-écrémé bio ») ; `i` sinon.
  private func modifiersEnd(_ tokens: [SpokenToken], _ covered: [Bool], _ i: Int) -> Int {
    var end = i
    while end < tokens.count && !covered[end],
      let words = modifiers.first(where: { tokens.dropFirst(end).lazy.map(\.stem).starts(with: $0) })
    { end += words.count }
    return end
  }

  /// Fin du nom qui commence en `name` : mot de liaison, pause ou marqueur suivant.
  private func nameEnd(_ tokens: [SpokenToken], _ covered: [Bool], _ name: Int) -> Int {
    var end = name + 1
    while end < tokens.count && !rules.connectors.contains(tokens[end].norm) && !tokens[end].pause
      && marker(tokens, covered, end) == end
    { end += 1 }
    return end
  }

  /// « pommes 1 kg poires 2 kg » : vrai si le morceau commence par un nom et si, à partir de la quantité en `i`, chaque
  /// quantité est dite après son nom. « pommes 1 kg poires » : faux, rien ne le montre. Un adjectif juste après la
  /// quantité le montre (« lait 2 l écrémé »).
  private func isAfterName(_ tokens: [SpokenToken], _ covered: [Bool], _ start: Int, _ i: Int) -> Bool {
    if head(tokens, covered, start, i).quantity != nil { return false }
    var at = i
    while at < tokens.count {
      guard !covered[at], let quantity = quantities.read(tokens, at, tokens.count), quantity.unit != nil else {
        return false
      }
      let next = quantity.end
      if next >= tokens.count || rules.connectors.contains(tokens[next].norm)
        || tokens.phraseLength(closers, at: next, end: tokens.count) > 0 || marker(tokens, covered, next) > next
        || modifiersEnd(tokens, covered, next) > next
      {
        return true
      }
      if quantities.isPartitive(tokens, next, tokens.count) { return false }
      at = nameEnd(tokens, covered, next)
    }
    return false
  }

  /// « poires » de « pommes 1 kg poires 2 kg » : vrai juste après une quantité dite après son nom, et après l'adjectif
  /// qui la suit (« pommes 1 kg bio poires »).
  private func followsQuantity(_ tokens: [SpokenToken], _ covered: [Bool], _ start: Int, _ i: Int) -> Bool {
    var k = max(start + 1, i - Self.maxTrailingWords)
    while k < i {
      if let quantity = quantities.read(tokens, k, tokens.count), modifiersEnd(tokens, covered, quantity.end) == i {
        return isAfterName(tokens, covered, start, k)
      }
      k += 1
    }
    return false
  }

  private func isProduct(_ tokens: ArraySlice<SpokenToken>) -> Bool {
    let match = classifier.classify(join(tokens)).match
    return match != .none && match != .fuzzy
  }
}

// MARK: - Saisies

extension SpokenEntrySplitter {
  /// Retire formules, mots de liaison et articles en tête, et lit la quantité.
  private func head(
    _ tokens: [SpokenToken], _ covered: [Bool], _ from: Int, _ end: Int
  ) -> (start: Int, quantity: SpokenQuantity?) {
    var start = from
    // Après un article vient un nom : « du mets chinois », « des merci ».
    var afterArticle = false
    while start < end && !covered[start] {
      if !afterArticle {
        let opener = openerLength(tokens, start, end)
        let phrase = opener > 0 ? opener : tokens.phraseLength(headPhrases, at: start, end: end)
        if phrase > 0 {
          start += phrase
          continue
        }
      }
      if let quantity = quantities.read(tokens, start, end) { return (start, quantity) }
      let article = tokens.phraseLength(articles, at: start, end: end)
      if article == 0 { break }
      start += article
      afterArticle = true
    }
    return (start, nil)
  }

  private func entry(_ tokens: [SpokenToken], _ covered: [Bool], _ chunk: Range<Int>) -> Entry? {
    let end = withoutClosers(tokens, covered, chunk)
    let (start, quantity) = head(tokens, covered, chunk.lowerBound, end)
    if start >= end { return nil }
    let named = { (words: ArraySlice<SpokenToken>, quantity: SpokenQuantity?) in
      Entry(key: words.map(\.key).joined(separator: " "), label: join(words), quantity: quantity)
    }
    guard let quantity else {
      if let trailing = trailingQuantity(tokens, covered, start, end) {
        // « lait 2 l écrémé » : l'adjectif rejoint le nom.
        return named(tokens[start..<trailing.start] + tokens[trailing.quantity.end..<end], trailing.quantity)
      }
      return named(tokens[start..<end], nil)
    }
    let name = skipPartitive(tokens, covered, quantity.end, end, quantity)
    // Une quantité sans nom (« deux kilos ») reste telle quelle : rien n'est perdu.
    return name >= end ? named(tokens[start..<end], nil) : named(tokens[name..<end], quantity)
  }

  /// Fin du morceau sans ses formules de fin (« à la liste s'il te plaît merci »).
  private func withoutClosers(_ tokens: [SpokenToken], _ covered: [Bool], _ chunk: Range<Int>) -> Int {
    var end = chunk.upperBound
    while let closer = closers.first(where: { phrase in
      let i = end - phrase.count
      return i >= chunk.lowerBound && !covered[i] && tokens.matches(phrase, at: i, end: end)
        && !(i > chunk.lowerBound && isArticle(tokens, i - 1))
    }) {
      end -= closer.count
    }
    return end
  }

  /// « lait deux litres », « pommes 2 kg », « riz un paquet », « lait 2 l écrémé » : quantité avec unité, dite après le
  /// nom, seulement suivie d'adjectifs. « sacs poubelle 50 litres » : une contenance, qui reste dans le nom.
  private func trailingQuantity(
    _ tokens: [SpokenToken], _ covered: [Bool], _ start: Int, _ end: Int
  ) -> (start: Int, quantity: SpokenQuantity)? {
    var i = max(start + 1, end - Self.maxTrailingWords)
    while i < end {
      if !covered[i], !rules.prepositions.contains(tokens[i - 1].norm),
        let quantity = quantities.read(tokens, i, end, isTrailing: true), let unit = quantity.unit,
        modifiersEnd(tokens, covered, quantity.end) == end
      {
        let isCapacity =
          quantities.isMeasure(unit) && tokens[start..<i].contains { rules.capacities.contains($0.stem) }
        return isCapacity ? nil : (i, quantity)
      }
      i += 1
    }
    return nil
  }

  /// Même article dit deux fois : une seule saisie. Même unité : les quantités s'ajoutent.
  private func merge(_ entries: inout [Entry], _ entry: Entry) {
    for i in entries.indices where entries[i].key == entry.key {
      guard let b = entry.quantity else { return }
      guard let a = entries[i].quantity else {
        // « du pain et deux pains » : le libellé suit la quantité.
        entries[i] = entry
        return
      }
      // Unités différentes ou « 2 ou 3 » : les deux saisies sont gardées.
      if a.unit != b.unit || a.other != nil || b.other != nil { continue }
      entries[i].quantity?.value += b.value
      return
    }
    entries.append(entry)
  }

  /// Saisie telle qu'on la taperait. « 2 ou 3 » suit le libellé : en tête, la saisie rapide lirait « 2 ».
  private func render(_ entry: Entry) -> String {
    guard let quantity = entry.quantity else { return entry.label }
    let text = quantities.format(quantity)
    return quantity.other == nil ? "\(text) \(entry.label)" : "\(entry.label) \(text)"
  }
}

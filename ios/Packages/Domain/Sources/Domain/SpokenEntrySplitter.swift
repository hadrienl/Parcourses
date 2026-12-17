import Foundation

/// Découpe une phrase dictée en saisies (#166, lot 1), identique à `shared/reference/spoken_entry.ts` et vérifiée par
/// `shared/test-vectors/spoken-entry/`.
///
/// « Il me faut du lait, trois yaourts nature et un kilo de pommes » → `lait`, `3 yaourts nature`, `1 kg pommes`.
/// Chaque saisie passe ensuite par `QuickEntryParser`, comme au clavier. Règles déterministes, sans IA. Valeur
/// immuable et `Sendable` : on la construit une fois et on la partage.
public struct SpokenEntrySplitter: Sendable {
  private let classifier: CategoryClassifier
  private let rules: SpokenEntryRules
  private let openers: [[String]]
  private let headPhrases: [[String]]
  private let closers: [[String]]
  private let articles: [[String]]
  private let cutArticles: [[String]]

  /// Découpeur sur des règles fournies.
  public init(classifier: CategoryClassifier, rules: SpokenEntryRules) {
    self.classifier = classifier
    self.rules = rules
    openers = Self.phrases(rules.openers)
    headPhrases = Self.phrases(rules.openers + rules.headWords + rules.closers + rules.connectors.sorted())
    closers = Self.phrases(rules.closers)
    articles = Self.phrases(rules.articles)
    cutArticles = Self.phrases(rules.cutArticles)
  }

  /// Découpeur sur les règles françaises embarquées.
  public init(classifier: CategoryClassifier) throws {
    self.init(classifier: classifier, rules: try CategoryResources.spokenEntryRules())
  }

  /// Phrase dictée → saisies, dans l'ordre dit. `knownLabels` : libellés des articles de la liste et de ses
  /// suggestions, jamais coupés (« crème fraîche et ciboulette »).
  public func split(_ text: String, knownLabels: [String] = []) -> [String] {
    let known = (rules.expressions + knownLabels)
      .map { label in tokenize(label).flatMap(\.tokens).map(\.stem) }
      .filter { $0.count > 1 }
    var entries: [Entry] = []
    for tokens in joinHesitations(tokenize(text)) {
      let covered = cover(tokens, known)
      for chunk in chunks(tokens, covered) {
        if let entry = entry(tokens, covered, chunk) { merge(&entries, entry) }
      }
    }
    return entries.map(render)
  }
}

// MARK: - Types

extension SpokenEntrySplitter {
  /// Mot de la phrase. `separator` : ce qui le relie au précédent (espace, trait d'union, rien après « l' »).
  private struct Token {
    var separator: String
    let text: String
    let norm: String
    let stem: String
    /// Une hésitation (« euh ») le précède.
    var pause = false
  }

  /// Morceau entre deux signes de ponctuation.
  private struct Segment {
    let tokens: [Token]
    let startsWithFiller: Bool
    let endsWithFiller: Bool
  }

  /// Nombre lu, en millièmes. `article` : « un » ou « une » seul.
  private struct SpokenNumber {
    let value: Int
    let end: Int
    let article: Bool
  }

  /// Quantité lue en tête, en millièmes. `other` : seconde valeur de « deux ou trois ».
  private struct SpokenQuantity {
    var value: Int
    var other: Int?
    var unit: String?
    let end: Int
  }

  private struct Entry {
    let key: String
    var label: String
    var quantity: SpokenQuantity?
  }

  private static let one = 1000
  private static let half = 500
  private static let maxIntegerDigits = 6
  private static let maxFractionDigits = 3
  /// Au-delà, un nombre sans unité est un nom (« 1664 bière »), comme dans `QuickEntryParser`.
  private static let maxBareValue = 999 * one + 999

  private static let separators = Set<Unicode.Scalar>([
    ",", ";", ".", "!", "?", ":", "…", "•", "\n", "\r", "\u{2028}", "\u{2029}",
  ])
  private static let apostrophes = Set<Unicode.Scalar>(["'", "’", "ʼ"])
  private static let hyphens = Set<Unicode.Scalar>(["-", "\u{2010}", "\u{2011}"])
  private static let dashes = Set<Unicode.Scalar>(["-", "\u{2010}", "\u{2011}", "–", "—", "*"])
  private static let elided: Set<String> = ["l", "d", "j", "s", "n", "m", "c", "t", "qu"]
  private static let hundreds: Set<String> = ["cent", "cents"]

  /// Expressions en mots, de la plus longue à la plus courte.
  private static func phrases(_ list: [String]) -> [[String]] {
    list.map { $0.split(separator: " ").map(String.init) }.sorted { $0.count > $1.count }
  }

  private static func isDigit(_ scalar: Unicode.Scalar) -> Bool { ("0"..."9").contains(scalar) }

  /// Blancs de `\s` en JavaScript, la référence.
  private static func isBlank(_ scalar: Unicode.Scalar) -> Bool {
    switch scalar.value {
    case 0x09...0x0D, 0x20, 0xA0, 0x1680, 0x2000...0x200A, 0x2028, 0x2029, 0x202F, 0x205F, 0x3000, 0xFEFF: true
    default: false
    }
  }
}

// MARK: - Mots

extension SpokenEntrySplitter {
  /// Coupe le texte en morceaux sur la ponctuation, puis en mots. « 1,5 » et « 1.5 » restent entiers.
  private func tokenize(_ text: String) -> [Segment] {
    let scalars = Array(text.unicodeScalars)
    var segments: [Segment] = []
    var tokens: [Token] = []
    var word = String.UnicodeScalarView()
    var separator = " "

    func endSegment() {
      if !tokens.isEmpty { segments.append(withoutFillers(tokens)) }
      tokens = []
    }
    func endWord(_ nextSeparator: String) {
      if let first = word.first {
        if word.count == 1 && Self.dashes.contains(first) {
          endSegment()
        } else {
          tokens.append(token(String(word), separator: separator))
        }
      }
      word = String.UnicodeScalarView()
      separator = nextSeparator
    }

    for (i, scalar) in scalars.enumerated() {
      let next = i + 1 < scalars.count ? scalars[i + 1] : nil
      let decimal =
        (scalar == "," || scalar == ".") && i > 0 && Self.isDigit(scalars[i - 1]) && next.map(Self.isDigit) == true
      if Self.separators.contains(scalar) && !decimal {
        endWord(" ")
        endSegment()
      } else if Self.isBlank(scalar) {
        endWord(" ")
      } else if Self.apostrophes.contains(scalar)
        && Self.elided.contains(classifier.normalizer.normalizeText(String(word)))
      {
        word.append(scalar)
        endWord("")
      } else if Self.hyphens.contains(scalar), !word.isEmpty, let next, !Self.isBlank(next) {
        endWord(String(Character(scalar)))
      } else {
        word.append(scalar)
      }
    }
    endWord(" ")
    endSegment()
    return segments
  }

  private func token(_ text: String, separator: String) -> Token {
    let norm = classifier.normalizer.normalizeText(text)
    // Un mot sans lettre ni chiffre (émoji) garde son texte : il ne doit pas se confondre avec un autre.
    let stem = norm.isEmpty ? text : classifier.normalizer.singularize(norm)
    return Token(separator: separator, text: text, norm: norm, stem: stem)
  }

  /// Retire les hésitations ; le mot qui suit garde la trace de la pause.
  private func withoutFillers(_ tokens: [Token]) -> Segment {
    var kept: [Token] = []
    var pause = false
    for var token in tokens {
      if rules.fillers.contains(token.norm) {
        pause = true
        continue
      }
      if pause {
        token.separator = " "
        token.pause = true
      }
      kept.append(token)
      pause = false
    }
    return Segment(
      tokens: kept,
      startsWithFiller: tokens.first.map { rules.fillers.contains($0.norm) } ?? false,
      endsWithFiller: tokens.last.map { rules.fillers.contains($0.norm) } ?? false)
  }

  private func join(_ tokens: ArraySlice<Token>) -> String {
    tokens.enumerated().map { ($0.offset == 0 ? "" : $0.element.separator) + $0.element.text }.joined()
  }

  /// Longueur de la plus longue expression de `list` qui commence en `i` ; 0 sinon.
  private func phraseLength(_ list: [[String]], _ tokens: [Token], at i: Int, end: Int) -> Int {
    list.first { matches($0, tokens, at: i, end: end) }?.count ?? 0
  }

  private func matches(_ phrase: [String], _ tokens: [Token], at i: Int, end: Int) -> Bool {
    i + phrase.count <= end && phrase.indices.allSatisfy { tokens[i + $0].norm == phrase[$0] }
  }

  /// Vrai si le mot en `i` est lié au précédent par un trait d'union.
  private func isGlued(_ tokens: [Token], _ i: Int) -> Bool {
    guard i < tokens.count, let separator = tokens[i].separator.unicodeScalars.first else { return false }
    return Self.hyphens.contains(separator)
  }
}

// MARK: - Nombres et quantités

extension SpokenEntrySplitter {
  /// Nombre de 1 à 19 en lettres, « dix-sept » compris.
  private func below20(_ tokens: [Token], _ i: Int, _ end: Int) -> (value: Int, end: Int)? {
    guard i < end, let value = rules.numbers[tokens[i].norm] else { return nil }
    if value == 10, i + 1 < end, let more = rules.numbers[tokens[i + 1].norm], (7...9).contains(more) {
      return (10 + more, i + 2)
    }
    return (value, i + 1)
  }

  /// Nombre de 1 à 99 en lettres.
  private func below100(_ tokens: [Token], _ i: Int, _ end: Int) -> (value: Int, end: Int)? {
    guard i < end else { return nil }
    var base = rules.tens[tokens[i].norm]
    var next = i + 1
    if tokens[i].norm == "quatre", next < end, ["vingt", "vingts"].contains(tokens[next].norm) {
      base = 80
      next = i + 2
    }
    guard let base else { return below20(tokens, i, end) }
    // « vingt et un », « soixante et onze ».
    if next < end, tokens[next].norm == "et", let joined = below20(tokens, next + 1, end),
      joined.value == 1 || (base == 60 && joined.value == 11)
    {
      return (base + joined.value, joined.end)
    }
    let limit = base == 60 || base == 80 ? 19 : 9
    if let added = below20(tokens, next, end), added.value <= limit { return (base + added.value, added.end) }
    return (base, next)
  }

  /// Nombre en chiffres ou en lettres, jusqu'à 999 en lettres.
  private func readNumber(_ tokens: [Token], _ i: Int, _ end: Int) -> SpokenNumber? {
    guard i < end else { return nil }
    if let digits = Self.digits(tokens[i].text) {
      guard let value = digits.value, !isGlued(tokens, i + 1) else { return nil }
      return SpokenNumber(value: value, end: i + 1, article: false)
    }
    let isHundred = { (k: Int) in k < end && Self.hundreds.contains(tokens[k].norm) }
    let factor = rules.numbers[tokens[i].norm] ?? 0
    var hundreds = 0
    var next = i
    if isHundred(i) {
      hundreds = 1
      next = i + 1
    } else if (2...9).contains(factor) && isHundred(i + 1) {
      hundreds = factor
      next = i + 2
    }
    let rest = below100(tokens, next, end)
    if hundreds == 0 && rest == nil { return nil }
    let stop = rest?.end ?? next
    // « quatre-quarts », « trois-mâts » : un mot composé, pas un nombre.
    if isGlued(tokens, stop) { return nil }
    let value = hundreds * 100 + (rest?.value ?? 0)
    return SpokenNumber(value: value * Self.one, end: stop, article: value == 1 && stop == i + 1)
  }

  /// `2`, `1,5`, `0.5` en millièmes. `nil` : pas un nombre ; `value` `nil` : nombre trop long.
  private static func digits(_ text: String) -> (value: Int?, Void)? {
    let parts = text.unicodeScalars.split(maxSplits: 2, omittingEmptySubsequences: false) { $0 == "," || $0 == "." }
    guard parts.count <= 2, parts.allSatisfy({ !$0.isEmpty && $0.allSatisfy(isDigit) }) else { return nil }
    let integer = String(String.UnicodeScalarView(parts[0]))
    let fraction = parts.count == 2 ? String(String.UnicodeScalarView(parts[1])) : ""
    guard integer.count <= maxIntegerDigits, fraction.count <= maxFractionDigits else { return (nil, ()) }
    let thousandths = fraction + String(repeating: "0", count: maxFractionDigits - fraction.count)
    return ((Int(integer) ?? 0) * one + (Int(thousandths) ?? 0), ())
  }

  /// Unité de mesure (abrégée) ou contenant (tel que dit) en `i`.
  private func unit(_ tokens: [Token], _ i: Int, _ end: Int) -> String? {
    guard i < end, !isGlued(tokens, i + 1), !tokens[i].text.unicodeScalars.contains(where: Self.apostrophes.contains)
    else { return nil }
    if let measure = rules.measures[tokens[i].norm] { return measure }
    return rules.containers.contains(tokens[i].norm)
      ? tokens[i].text.lowercased(with: Locale(identifier: "en_US_POSIX")) : nil
  }

  private func isHalf(_ tokens: [Token], _ i: Int, _ end: Int) -> Bool {
    i < end && (rules.half.contains(tokens[i].norm) || tokens[i].text == "½" || tokens[i].text == "1/2")
  }

  private func isPartitive(_ tokens: [Token], _ i: Int, _ end: Int) -> Bool {
    i < end && (tokens[i].norm == "de" || tokens[i].norm == "d")
  }

  /// « et demi » en `i`.
  private func isAndHalf(_ tokens: [Token], _ i: Int, _ end: Int) -> Bool {
    i + 1 < end && tokens[i].norm == "et" && isHalf(tokens, i + 1, end)
  }

  /// Quantité en tête de morceau. « Un » et « une » n'en sont une que devant une unité, « ou », « douzaine ».
  private func readQuantity(_ tokens: [Token], _ i: Int, _ end: Int) -> SpokenQuantity? {
    let first = readNumber(tokens, i, end)
    // « une demi-douzaine », « un demi-litre », « demi-litre ».
    let h = first.map { $0.article ? $0.end : i } ?? i
    if isHalf(tokens, h, end) {
      if h + 1 < end, let group = rules.collectives[tokens[h + 1].norm] {
        return SpokenQuantity(value: group * Self.half, end: h + 2)
      }
      return unit(tokens, h + 1, end).map { SpokenQuantity(value: Self.half, unit: $0, end: h + 2) }
    }
    guard let first else { return nil }
    if let range = range(tokens, first, end) { return range }

    var value = first.value
    var next = first.end
    if next < end, let group = rules.collectives[tokens[next].norm] {
      value *= group
      next += 1
      return isAndHalf(tokens, next, end)
        ? SpokenQuantity(value: value + group * Self.half, end: next + 2) : SpokenQuantity(value: value, end: next)
    }
    if isAndHalf(tokens, next, end) && unit(tokens, next + 2, end) != nil {
      value += Self.half
      next += 2
    }
    guard let unit = unit(tokens, next, end) else {
      return first.article || value > Self.maxBareValue ? nil : SpokenQuantity(value: value, end: next)
    }
    next += 1
    if isAndHalf(tokens, next, end) {
      value += Self.half
      next += 2
    } else if first.article && rules.containers.contains(tokens[next - 1].norm) && !isPartitive(tokens, next, end) {
      // « une boîte à œufs », « un pack familial » : un nom, pas une quantité.
      return nil
    }
    return SpokenQuantity(value: value, unit: unit, end: next)
  }

  /// « deux ou trois », « deux trois » : les deux valeurs sont gardées.
  private func range(_ tokens: [Token], _ first: SpokenNumber, _ end: Int) -> SpokenQuantity? {
    let or = first.end < end && tokens[first.end].norm == "ou"
    guard let second = readNumber(tokens, first.end + (or ? 1 : 0), end), !second.article,
      or ? second.value > first.value : !first.article && second.value == first.value + Self.one
    else { return nil }
    let unit = unit(tokens, second.end, end)
    return SpokenQuantity(
      value: first.value, other: second.value, unit: unit, end: second.end + (unit == nil ? 0 : 1))
  }

  private func format(_ value: Int) -> String {
    let digits = String(value % Self.one)
    var fraction = String(repeating: "0", count: Self.maxFractionDigits - digits.count) + digits
    while fraction.hasSuffix("0") { fraction.removeLast() }
    return "\(value / Self.one)" + (fraction.isEmpty ? "" : ",\(fraction)")
  }

  /// Saisie telle qu'on la taperait. « 2 ou 3 » suit le libellé : en tête, la saisie rapide lirait « 2 ».
  private func render(_ entry: Entry) -> String {
    guard let quantity = entry.quantity else { return entry.label }
    let unit = quantity.unit.map { " \($0)" } ?? ""
    let number = format(quantity.value)
    guard let other = quantity.other else { return "\(number)\(unit) \(entry.label)" }
    return "\(entry.label) \(number) ou \(format(other))\(unit)"
  }
}

// MARK: - Découpage

extension SpokenEntrySplitter {
  /// « trois, euh, yaourts » : un morceau sans nom se rattache au suivant s'il y a eu une hésitation.
  private func joinHesitations(_ segments: [Segment]) -> [[Token]] {
    var result: [[Token]] = []
    var pending: [Token] = []
    var hesitant = false
    for segment in segments {
      if segment.tokens.isEmpty {
        hesitant = true
        continue
      }
      let open = pending.last.map { $0.norm == "de" || phraseLength(articles, [$0], at: 0, end: 1) > 0 } ?? false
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
  private func isNameless(_ tokens: [Token]) -> Bool {
    let covered = [Bool](repeating: false, count: tokens.count)
    let head = head(tokens, covered, 0, tokens.count)
    let next = head.quantity?.end ?? head.start
    return next + (isPartitive(tokens, next, tokens.count) ? 1 : 0) >= tokens.count
  }

  /// Mots pris dans une expression ou un libellé connu, comparés au singulier.
  private func cover(_ tokens: [Token], _ known: [[String]]) -> [Bool] {
    var covered = [Bool](repeating: false, count: tokens.count)
    for words in known where words.count <= tokens.count {
      for i in 0...(tokens.count - words.count)
      where words.indices.allSatisfy({ tokens[i + $0].stem == words[$0] }) {
        for k in words.indices { covered[i + k] = true }
      }
    }
    return covered
  }

  /// Bornes des articles d'un morceau : sur « et », « puis », une nouvelle formule d'appel, ou un article.
  private func chunks(_ tokens: [Token], _ covered: [Bool]) -> [Range<Int>] {
    var result: [Range<Int>] = []
    var start = 0
    var i = 0
    while i < tokens.count {
      if covered[i] && (i == 0 || covered[i - 1]) {
        i += 1
        continue
      }
      if !covered[i] && rules.connectors.contains(tokens[i].norm) {
        if !isInsideNumber(tokens, i) {
          result.append(start..<i)
          start = i + 1
        }
        i += 1
        continue
      }
      // « du lait à prendre » : après une préposition, ce n'est pas une nouvelle demande.
      let opener =
        covered[i] || (i > start && rules.prepositions.contains(tokens[i - 1].norm))
        ? 0 : phraseLength(openers, tokens, at: i, end: tokens.count)
      if i > start && (opener > 0 || startsItem(tokens, covered, start, i)) {
        result.append(start..<i)
        start = i
      }
      i += max(opener, 1)
    }
    result.append(start..<tokens.count)
    return result
  }

  /// « et » de « vingt et un » ou de « un kilo et demi » : pas une coupure.
  private func isInsideNumber(_ tokens: [Token], _ i: Int) -> Bool {
    guard tokens[i].norm == "et", i > 0, i + 1 < tokens.count else { return false }
    let previous = tokens[i - 1].norm
    if rules.tens[previous] != nil && ["un", "une", "onze"].contains(tokens[i + 1].norm) { return true }
    if !isHalf(tokens, i + 1, tokens.count) || isGlued(tokens, i + 2) { return false }
    return rules.measures[previous] != nil || rules.containers.contains(previous) || rules.collectives[previous] != nil
      || readNumber(tokens, i - 1, i) != nil || i + 2 >= tokens.count || isPartitive(tokens, i + 2, tokens.count)
  }

  /// Fin du marqueur (article, quantité) qui peut ouvrir un article en `i` ; `nil` sinon.
  private func marker(_ tokens: [Token], _ covered: [Bool], _ i: Int) -> Int? {
    if !covered[i] {
      if let quantity = readQuantity(tokens, i, tokens.count) { return quantity.end }
      let article = phraseLength(cutArticles, tokens, at: i, end: tokens.count)
      if article > 0 { return i + article }
    }
    return tokens[i].pause ? i : nil
  }

  /// Sans virgule ni « et » (« du lait du pain des œufs ») : coupe devant un article, une quantité ou après une
  /// hésitation, si le dictionnaire reconnaît un produit des deux côtés.
  private func startsItem(_ tokens: [Token], _ covered: [Bool], _ start: Int, _ i: Int) -> Bool {
    guard let after = marker(tokens, covered, i), !rules.prepositions.contains(tokens[i - 1].norm) else { return false }
    let name = after + (isPartitive(tokens, after, tokens.count) ? 1 : 0)
    if name >= tokens.count || rules.complements.contains(tokens[name].stem) { return false }
    // « pizza quatre fromages », « jus trois fruits » : un mélange, pas un second article.
    if name == after && rules.blends.contains(tokens[name].stem) && readNumber(tokens, i, tokens.count) != nil {
      return false
    }
    var end = name + 1
    while end < tokens.count && !rules.connectors.contains(tokens[end].norm) && marker(tokens, covered, end) == nil {
      end += 1
    }
    // « frites, euh, surgelées » : après une simple pause, un modificateur seul n'est pas un article.
    if after == i && classifier.classify(tokens[i].text).match == .override { return false }
    // Le côté droit d'abord : il est court, le gauche peut être toute la phrase.
    return isProduct(tokens[name..<end]) && isProduct(tokens[start..<i])
  }

  private func isProduct(_ tokens: ArraySlice<Token>) -> Bool {
    let match = classifier.classify(join(tokens)).match
    return match != .none && match != .fuzzy
  }

  /// Retire formules, mots de liaison et articles en tête, et lit la quantité.
  private func head(
    _ tokens: [Token], _ covered: [Bool], _ from: Int, _ end: Int
  ) -> (start: Int, quantity: SpokenQuantity?) {
    var start = from
    while start < end && !covered[start] {
      let phrase = phraseLength(headPhrases, tokens, at: start, end: end)
      if phrase > 0 {
        start += phrase
        continue
      }
      if let quantity = readQuantity(tokens, start, end) { return (start, quantity) }
      let article = phraseLength(articles, tokens, at: start, end: end)
      if article == 0 { break }
      start += article
    }
    return (start, nil)
  }

  private func entry(_ tokens: [Token], _ covered: [Bool], _ chunk: Range<Int>) -> Entry? {
    var end = chunk.upperBound
    // Formules de fin : chacune doit aller jusqu'au bout du morceau.
    while let cut = (chunk.lowerBound..<end).first(where: { i in
      !covered[i] && closers.contains { i + $0.count == end && matches($0, tokens, at: i, end: end) }
    }) {
      end = cut
    }
    let (start, quantity) = head(tokens, covered, chunk.lowerBound, end)
    if start >= end { return nil }
    let named = { (first: Int, quantity: SpokenQuantity?) in
      Entry(
        key: tokens[first..<end].map(\.stem).joined(separator: " "), label: join(tokens[first..<end]),
        quantity: quantity)
    }
    guard let quantity else { return named(start, nil) }
    let name = quantity.end + (isPartitive(tokens, quantity.end, end) ? 1 : 0)
    // Une quantité sans nom (« deux kilos ») reste telle quelle : rien n'est perdu.
    return name >= end ? named(start, nil) : named(name, quantity)
  }

  /// Même article dit deux fois : une seule saisie. Même unité : les quantités s'ajoutent.
  private func merge(_ entries: inout [Entry], _ entry: Entry) {
    for i in entries.indices where entries[i].key == entry.key {
      guard let quantity = sum(entries[i].quantity, entry.quantity) else { continue }
      // « du pain et deux pains » : le libellé suit la quantité.
      if entries[i].quantity == nil { entries[i].label = entry.label }
      entries[i].quantity = quantity.value
      return
    }
    entries.append(entry)
  }

  /// `nil` : unités différentes ou « 2 ou 3 », les deux saisies sont gardées.
  private func sum(_ a: SpokenQuantity?, _ b: SpokenQuantity?) -> (value: SpokenQuantity?, Void)? {
    guard var total = a, let b else { return (a ?? b, ()) }
    guard total.other == nil, b.other == nil, singular(total.unit) == singular(b.unit) else { return nil }
    total.value += b.value
    if let unit = total.unit, rules.containers.contains(classifier.normalizer.normalizeText(unit)),
      !unit.hasSuffix("s")
    {
      total.unit = unit + "s"
    }
    return (total, ())
  }

  private func singular(_ unit: String?) -> String {
    unit.map { classifier.normalizer.singularize(classifier.normalizer.normalizeText($0)) } ?? ""
  }
}

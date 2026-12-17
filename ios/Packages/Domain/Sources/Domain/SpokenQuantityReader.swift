import Foundation

/// Quantité lue dans une phrase dictée, en millièmes. `other` : seconde valeur de « deux ou trois ».
struct SpokenQuantity: Sendable {
  var value: Int
  var other: Int?
  /// Mesure abrégée, ou contenant au singulier.
  var unit: String?
  /// Premier mot non lu.
  let end: Int
}

/// Lit nombres, demis, unités et contenants d'une phrase dictée (#166).
struct SpokenQuantityReader: Sendable {
  let rules: SpokenEntryRules
  let normalizer: LabelNormalizer

  /// Nombre entier en lettres. `scale` : 100 ou 1000 pour « cinq cents », « trois mille ».
  private struct Words {
    var value: Int
    var end: Int
    var scale = 1
  }

  /// Nombre lu, en millièmes. `article` : « un » ou « une » seul.
  private struct Number {
    let value: Int
    let end: Int
    let scale: Int
    let article: Bool
  }

  private static let one = 1000
  private static let half = 500
  private static let quarter = 250
  private static let maxIntegerDigits = 6
  private static let maxFractionDigits = 3
  /// Au-delà, un nombre sans unité est un nom (« 1664 bière »), comme dans `QuickEntryParser`.
  private static let maxBareValue = 999 * one + 999
  private static let hundreds: Set<String> = ["cent", "cents"]
  private static let twenties: Set<String> = ["vingt", "vingts"]

  /// Quantité en `i`. « Un » et « une » n'en sont une que devant une unité, « ou », « douzaine ».
  /// `isTrailing` : elle suit le nom, « un paquet » final compte donc (« du riz un paquet »).
  func read(_ tokens: [SpokenToken], _ i: Int, _ end: Int, isTrailing: Bool = false) -> SpokenQuantity? {
    let first = number(tokens, i, end)
    // « une demi-douzaine », « un demi-litre », « demi-litre ».
    let h = first.map { $0.article ? $0.end : i } ?? i
    if isHalf(tokens, h, end) {
      if let group = collective(tokens, h + 1, end) { return SpokenQuantity(value: group * Self.half, end: h + 2) }
      return unit(tokens, h + 1, end).map { SpokenQuantity(value: Self.half, unit: $0, end: h + 2) }
    }
    if i + 1 < end && rules.quarter.contains(tokens[i + 1].norm) { return quarters(tokens, i, end) }
    guard let first else { return nil }
    return range(tokens, first, end) ?? counted(tokens, first, end, isTrailing: isTrailing)
  }

  /// « trois quarts de litre », « un quart de litre » ; `nil` sans mesure : « un quart de brie ».
  private func quarters(_ tokens: [SpokenToken], _ i: Int, _ end: Int) -> SpokenQuantity? {
    let at = i + 2 + (isPartitive(tokens, i + 2, end) ? 1 : 0)
    guard let count = rules.numbers[tokens[i].norm], (1...3).contains(count), at < end,
      let unit = rules.measures[tokens[at].norm]
    else { return nil }
    return SpokenQuantity(value: count * Self.quarter, unit: unit, end: at + 1)
  }

  /// « deux ou trois », « deux trois », « quatre ou cinq cents » : les deux valeurs sont gardées.
  private func range(_ tokens: [SpokenToken], _ first: Number, _ end: Int) -> SpokenQuantity? {
    let or = first.end < end && tokens[first.end].norm == "ou"
    guard let second = number(tokens, first.end + (or ? 1 : 0), end), !second.article else { return nil }
    // « quatre ou cinq cents » : 400 ou 500.
    let value = first.value < 10 * Self.one ? first.value * second.scale : first.value
    guard or ? second.value > value : !first.article && second.value == value + Self.one * second.scale
    else { return nil }
    let unit = unit(tokens, second.end, end)
    return SpokenQuantity(value: value, other: second.value, unit: unit, end: second.end + (unit == nil ? 0 : 1))
  }

  /// « deux », « deux kilos », « un kilo et demi », « deux douzaines et demie ».
  private func counted(_ tokens: [SpokenToken], _ first: Number, _ end: Int, isTrailing: Bool) -> SpokenQuantity? {
    let i = first.end
    if let group = collective(tokens, i, end) {
      return isAndHalf(tokens, i + 1, end)
        ? SpokenQuantity(value: first.value * group + group * Self.half, end: i + 3)
        : SpokenQuantity(value: first.value * group, end: i + 1)
    }
    guard let unit = unit(tokens, i, end) else {
      return first.article || first.value > Self.maxBareValue ? nil : SpokenQuantity(value: first.value, end: i)
    }
    if isAndHalf(tokens, i + 1, end) { return SpokenQuantity(value: first.value + Self.half, unit: unit, end: i + 3) }
    // « une boîte à œufs », « un pack familial » : un nom, pas une quantité.
    let isName =
      first.article && rules.containers.contains(tokens[i].norm) && !isPartitive(tokens, i + 1, end)
      && !(isTrailing && i + 1 == end)
    return isName ? nil : SpokenQuantity(value: first.value, unit: unit, end: i + 1)
  }

  /// Nombre en chiffres ou en lettres. « quatre-quarts », « trois-mâts » : un mot composé, pas un nombre.
  private func number(_ tokens: [SpokenToken], _ i: Int, _ end: Int) -> Number? {
    guard i < end else { return nil }
    let startsWithDigit = tokens[i].text.unicodeScalars.first.map(Self.isDigit) ?? false
    let read = startsWithDigit ? digits(tokens, i, end) : words(tokens, i, end)
    return read.flatMap { tokens.isGlued($0.end) ? nil : $0 }
  }

  /// `2`, `1,5`, et les milliers séparés par une espace : « 1 000 ».
  private func digits(_ tokens: [SpokenToken], _ i: Int, _ end: Int) -> Number? {
    guard var parts = Self.parts(tokens[i].text) else { return nil }
    var next = i + 1
    while next < end, parts.fraction == nil, parts.integer.count <= 3, tokens[next].separator == " ",
      !tokens[next].pause, let group = Self.parts(tokens[next].text), group.integer.count == 3
    {
      parts = (parts.integer + group.integer, group.fraction)
      next += 1
    }
    let fraction = parts.fraction ?? ""
    guard parts.integer.count <= Self.maxIntegerDigits, fraction.count <= Self.maxFractionDigits else { return nil }
    let thousandths = fraction + String(repeating: "0", count: Self.maxFractionDigits - fraction.count)
    guard let integer = Int(parts.integer), let decimals = Int(thousandths) else { return nil }
    return Number(value: integer * Self.one + decimals, end: next, scale: 1, article: false)
  }

  /// Partie entière et décimales d'un nombre en chiffres ASCII ; `nil` si ce n'en est pas un.
  private static func parts(_ text: String) -> (integer: String, fraction: String?)? {
    let parts = text.unicodeScalars.split(maxSplits: 2, omittingEmptySubsequences: false) { $0 == "," || $0 == "." }
    guard parts.count <= 2, parts.allSatisfy({ !$0.isEmpty && $0.allSatisfy(isDigit) }) else { return nil }
    let strings = parts.map { String(String.UnicodeScalarView($0)) }
    return (strings[0], strings.count == 2 ? strings[1] : nil)
  }

  static func isDigit(_ scalar: Unicode.Scalar) -> Bool { ("0"..."9").contains(scalar) }

  /// Nombre en lettres, jusqu'à 999 999.
  private func words(_ tokens: [SpokenToken], _ i: Int, _ end: Int) -> Number? {
    var read = below1000(tokens, i, end)
    let m = read?.end ?? i
    // « deux mille-feuilles » : deux, pas deux mille.
    if m < end && tokens[m].norm == "mille" && !tokens.isGlued(m + 1) {
      let thousands = read?.value ?? 1
      let rest = below1000(tokens, m + 1, end)
      read = Words(
        value: thousands * 1000 + (rest?.value ?? 0), end: rest?.end ?? m + 1,
        scale: rest == nil && read != nil && thousands < 10 ? 1000 : 1)
    }
    return read.map {
      Number(value: $0.value * Self.one, end: $0.end, scale: $0.scale, article: $0.value == 1 && $0.end == i + 1)
    }
  }

  private func below1000(_ tokens: [SpokenToken], _ i: Int, _ end: Int) -> Words? {
    let isHundred = { (k: Int) in k < end && Self.hundreds.contains(tokens[k].norm) }
    let factor = i < end ? rules.numbers[tokens[i].norm] ?? 0 : 0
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
    if hundreds == 0 { return rest }
    return Words(
      value: hundreds * 100 + (rest?.value ?? 0), end: rest?.end ?? next,
      scale: rest == nil && next == i + 2 ? 100 : 1)
  }

  private func below100(_ tokens: [SpokenToken], _ i: Int, _ end: Int) -> Words? {
    guard i < end else { return nil }
    let isEighty = tokens[i].norm == "quatre" && i + 1 < end && Self.twenties.contains(tokens[i + 1].norm)
    guard let base = isEighty ? 80 : rules.tens[tokens[i].norm] else { return below20(tokens, i, end) }
    let next = i + (isEighty ? 2 : 1)
    // « vingt et un », « soixante et onze ».
    if next < end, tokens[next].norm == "et", let joined = below20(tokens, next + 1, end),
      joined.value == 1 || (base == 60 && joined.value == 11)
    {
      return Words(value: base + joined.value, end: joined.end)
    }
    let limit = base == 60 || base == 80 ? 19 : 9
    if let added = below20(tokens, next, end), added.value <= limit {
      return Words(value: base + added.value, end: added.end)
    }
    return Words(value: base, end: next)
  }

  /// Nombre de 1 à 19 en lettres, « dix-sept » compris.
  private func below20(_ tokens: [SpokenToken], _ i: Int, _ end: Int) -> Words? {
    guard i < end, let value = rules.numbers[tokens[i].norm] else { return nil }
    if value == 10, i + 1 < end, let more = rules.numbers[tokens[i + 1].norm], (7...9).contains(more) {
      return Words(value: 10 + more, end: i + 2)
    }
    return Words(value: value, end: i + 1)
  }

  /// Mesure (abrégée) ou contenant (au singulier) en `i`.
  private func unit(_ tokens: [SpokenToken], _ i: Int, _ end: Int) -> String? {
    guard i < end, !tokens.isGlued(i + 1),
      !tokens[i].text.unicodeScalars.contains(where: SpokenEntryTokenizer.apostrophes.contains)
    else { return nil }
    if let measure = rules.measures[tokens[i].norm] { return measure }
    guard rules.containers.contains(tokens[i].norm) else { return nil }
    let text = tokens[i].text.lowercased(with: Locale(identifier: "en_US_POSIX"))
    return text.hasSuffix("s") ? String(text.dropLast()) : text
  }

  private func collective(_ tokens: [SpokenToken], _ i: Int, _ end: Int) -> Int? {
    i < end ? rules.collectives[tokens[i].norm] : nil
  }

  private func isHalf(_ tokens: [SpokenToken], _ i: Int, _ end: Int) -> Bool {
    i < end && (rules.half.contains(tokens[i].norm) || tokens[i].text == "½" || tokens[i].text == "1/2")
  }

  func isPartitive(_ tokens: [SpokenToken], _ i: Int, _ end: Int) -> Bool {
    i < end && (tokens[i].norm == "de" || tokens[i].norm == "d")
  }

  private func isAndHalf(_ tokens: [SpokenToken], _ i: Int, _ end: Int) -> Bool {
    i + 1 < end && tokens[i].norm == "et" && isHalf(tokens, i + 1, end)
  }

  /// « et » de « vingt et un » ou de « un kilo et demi » : pas une coupure.
  func isInsideNumber(_ tokens: [SpokenToken], _ i: Int) -> Bool {
    guard tokens[i].norm == "et", i > 0, i + 1 < tokens.count else { return false }
    let previous = tokens[i - 1].norm
    if rules.tens[previous] != nil && ["un", "une", "onze"].contains(tokens[i + 1].norm) { return true }
    if !isHalf(tokens, i + 1, tokens.count) || tokens.isGlued(i + 2) { return false }
    return rules.measures[previous] != nil || rules.containers.contains(previous) || rules.collectives[previous] != nil
      || i + 2 >= tokens.count || isPartitive(tokens, i + 2, tokens.count)
  }

  /// Vrai pour une mesure (« l »), faux pour un contenant (« paquet »).
  func isMeasure(_ unit: String) -> Bool { !rules.containers.contains(normalizer.normalizeText(unit)) }

  /// « 2 paquets », « 1 paquet », « 2 ou 3 kg » : contenant accordé.
  func format(_ quantity: SpokenQuantity) -> String {
    let number = format(quantity.value) + (quantity.other.map { " ou \(format($0))" } ?? "")
    guard let unit = quantity.unit else { return number }
    let isPlural = (quantity.other ?? quantity.value) >= 2 * Self.one && !isMeasure(unit)
    return "\(number) \(unit)" + (isPlural ? "s" : "")
  }

  private func format(_ value: Int) -> String {
    let digits = String(value % Self.one)
    var fraction = String(repeating: "0", count: Self.maxFractionDigits - digits.count) + digits
    while fraction.hasSuffix("0") { fraction.removeLast() }
    return "\(value / Self.one)" + (fraction.isEmpty ? "" : ",\(fraction)")
  }
}

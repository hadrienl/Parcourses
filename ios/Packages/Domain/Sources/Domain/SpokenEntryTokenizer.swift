import Foundation

/// Mot d'une phrase dictée.
struct SpokenToken: Sendable {
  /// Ce qui le relie au précédent : espace, trait d'union, rien après « l' ».
  var separator: String
  let text: String
  /// Forme comparée aux listes de mots ; vide pour un nom propre (« La Laitière ») ou « dés ». L'article élidé garde
  /// son apostrophe (`l'`) : « l » seul est l'abréviation de « litre ».
  let norm: String
  /// Au singulier, sans accent : reconnaît les expressions connues.
  let stem: String
  /// Au singulier, avec ses accents : « pâte » et « pâté » sont deux articles.
  let key: String
  /// Une hésitation (« euh ») le précède.
  var pause = false
}

/// Morceau entre deux signes de ponctuation.
struct SpokenSegment {
  let tokens: [SpokenToken]
  let startsWithFiller: Bool
  let endsWithFiller: Bool
}

extension [SpokenToken] {
  /// Vrai si le mot en `i` est lié au précédent par un trait d'union.
  func isGlued(_ i: Int) -> Bool {
    guard i < count, let separator = self[i].separator.unicodeScalars.first else { return false }
    return SpokenEntryTokenizer.hyphens.contains(separator)
  }

  func matches(_ phrase: [String], at i: Int, end: Int) -> Bool {
    i + phrase.count <= end && phrase.indices.allSatisfy { self[i + $0].norm == phrase[$0] }
  }

  /// Longueur de la plus longue expression de `phrases` qui commence en `i` ; 0 sinon.
  func phraseLength(_ phrases: [[String]], at i: Int, end: Int) -> Int {
    phrases.first { matches($0, at: i, end: end) }?.count ?? 0
  }
}

/// Coupe une phrase dictée (#166) en morceaux sur la ponctuation, puis en mots. « 1,5 » et « 1.5 » restent entiers.
struct SpokenEntryTokenizer: Sendable {
  private let normalizer: LabelNormalizer
  private let fillers: Set<String>
  private let titleNames: Set<String>
  private let articles: Set<String>

  init(rules: SpokenEntryRules, normalizer: LabelNormalizer) {
    self.normalizer = normalizer
    fillers = rules.fillers
    titleNames = rules.titleNames
    articles = Set(rules.articles)
  }

  static let hyphens = Set<Unicode.Scalar>(["-", "\u{2010}", "\u{2011}"])
  static let apostrophes = Set<Unicode.Scalar>(["'", "’", "ʼ"])
  private static let dashes = Set<Unicode.Scalar>(["-", "\u{2010}", "\u{2011}", "–", "—", "*"])
  private static let separators = Set<Unicode.Scalar>([
    ",", ";", ".", "!", "?", ":", "…", "•", "\n", "\r", "\u{2028}", "\u{2029}",
  ])
  private static let elided: Set<String> = ["l", "d", "j", "s", "n", "m", "c", "t", "qu"]

  /// Blancs de `\s` en JavaScript, la référence.
  private static func isBlank(_ scalar: Unicode.Scalar) -> Bool {
    switch scalar.value {
    case 0x09...0x0D, 0x20, 0xA0, 0x1680, 0x2000...0x200A, 0x2028, 0x2029, 0x202F, 0x205F, 0x3000, 0xFEFF: true
    default: false
    }
  }

  func tokenize(_ text: String) -> [SpokenSegment] {
    let scalars = Array(text.unicodeScalars)
    var segments: [SpokenSegment] = []
    var tokens: [SpokenToken] = []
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
          tokens.append(token(String(word), separator: separator, isFirst: tokens.isEmpty))
        }
      }
      word = String.UnicodeScalarView()
      separator = nextSeparator
    }

    for (i, scalar) in scalars.enumerated() {
      let next = i + 1 < scalars.count ? scalars[i + 1] : nil
      let decimal =
        (scalar == "," || scalar == ".") && i > 0 && SpokenQuantityReader.isDigit(scalars[i - 1])
        && next.map(SpokenQuantityReader.isDigit) == true
      if Self.separators.contains(scalar) && !decimal {
        endWord(" ")
        endSegment()
      } else if Self.isBlank(scalar) {
        endWord(" ")
      } else if Self.apostrophes.contains(scalar) && Self.elided.contains(normalizer.normalizeText(String(word))) {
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

  private func token(_ text: String, separator: String, isFirst: Bool) -> SpokenToken {
    let plain = normalizer.normalizeText(text)
    let isElided = plain == "l" && text.unicodeScalars.contains(where: Self.apostrophes.contains)
    let norm = isElided ? "l'" : plain
    let letters = normalizer.accentedLetters(text)
    // « dés » n'est pas « des » ; « La Laitière » ou « Merci », en cours de phrase, sont des noms.
    let isName =
      (!isFirst && titleNames.contains(norm) && isTitleCase(text)) || (articles.contains(norm) && isAccented(letters))
    return SpokenToken(
      separator: separator, text: text, norm: isName ? "" : norm,
      stem: plain.isEmpty ? text : normalizer.singularize(plain),
      // Un mot sans lettre ni chiffre (émoji) garde son texte : il ne doit pas se confondre avec un autre.
      key: letters.isEmpty ? text : normalizer.singularize(letters))
  }

  private func isAccented(_ letters: String) -> Bool { letters.unicodeScalars.contains { !$0.isASCII } }

  /// « La », « Merci » : une majuscule puis rien d'autre en majuscule.
  private func isTitleCase(_ text: String) -> Bool {
    let lower = { (s: String) in s.lowercased(with: Locale(identifier: "en_US_POSIX")) }
    let head = String(text.unicodeScalars.prefix(1))
    let tail = String(text.unicodeScalars.dropFirst())
    return head != lower(head) && tail == lower(tail)
  }

  /// Retire les hésitations ; le mot qui suit garde la trace de la pause.
  private func withoutFillers(_ tokens: [SpokenToken]) -> SpokenSegment {
    var kept: [SpokenToken] = []
    var pause = false
    for var token in tokens {
      if fillers.contains(token.norm) {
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
    return SpokenSegment(
      tokens: kept,
      startsWithFiller: tokens.first.map { fillers.contains($0.norm) } ?? false,
      endsWithFiller: tokens.last.map { fillers.contains($0.norm) } ?? false)
  }
}

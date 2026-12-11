import Foundation

/// Photo standard du catalogue (`shared/catalog/photos.fr.json`, #182) : une forme d'achat d'un produit.
public struct StandardPhoto: Sendable, Hashable, Decodable {
  /// Clé stable en anglais, nom du fichier (`<key>.webp`).
  public let key: String
  /// Nom français du produit.
  public let name: String
  /// Rayon du produit.
  public let category: String
  /// Expressions reconnues, en plus de `name`.
  public let match: [String]
}

/// Fichier `photos.fr.json` : règles d'association et liste des photos.
public struct StandardPhotoFile: Sendable, Decodable {
  public struct Matching: Sendable, Decodable {
    /// Formes d'achat (« surgelé », « en conserve »…) qui distinguent deux photos d'un même produit.
    public let formModifiers: [String]
  }

  public let version: Int
  public let matching: Matching
  public let photos: [StandardPhoto]
}

/// Association libellé → photo standard (#182), identique à `shared/reference/photos.ts`.
///
/// Libellé normalisé (`LabelNormalizer.normalize`), expression la plus longue puis la plus à gauche ; une forme
/// d'achat écrite dans le libellé mais absente des expressions trouvées annule la photo (pas de photo plutôt qu'une
/// photo trompeuse). Les formes se lisent sur `normalizeText`, car `normalize` retire « boîte ». Une expression qui
/// commence par un mot vide est ignorée : sans accents, « Dés de jambon » se réduirait à « jambon ». Valeur
/// immuable et `Sendable` : on la construit une fois et on la partage.
public struct StandardPhotoCatalog: Sendable {
  private struct Expression: Sendable {
    let key: String
    var forms: Set<String>
  }

  /// Toutes les photos, dans l'ordre du fichier.
  public let photos: [StandardPhoto]
  private let normalizer: LabelNormalizer
  /// Expression normalisée → clé de photo et formes écrites dans ses expressions d'origine.
  private let expressions: [String: Expression]
  /// Formes d'achat, mot à mot sous leur forme texte.
  private let forms: [(id: String, words: [String])]
  private let maxWords: Int

  /// Catalogue sur un fichier et des règles fournis (tests).
  public init(file: StandardPhotoFile, rules: NormalizationRules) {
    let normalizer = LabelNormalizer(rules: rules)
    self.normalizer = normalizer
    photos = file.photos
    let forms = file.matching.formModifiers.map { form in
      (id: form, words: normalizer.normalizeText(form).split(separator: " ").map(String.init))
    }
    self.forms = forms
    var expressions: [String: Expression] = [:]
    var maxWords = 1
    for photo in file.photos {
      for raw in [photo.name] + photo.match {
        let normalized = normalizer.normalize(raw)
        let first = normalizer.normalizeText(raw).split(separator: " ").first.map(String.init) ?? ""
        if normalized.isEmpty || rules.stopwords.contains(first) { continue }
        // Première photo gagnante : une expression partagée par deux photos reste à la première du fichier.
        var entry = expressions[normalized] ?? Expression(key: photo.key, forms: [])
        if entry.key != photo.key { continue }
        entry.forms.formUnion(Self.forms(in: raw, forms: forms, normalizer: normalizer))
        expressions[normalized] = entry
        maxWords = max(maxWords, normalized.split(separator: " ").count)
      }
    }
    self.expressions = expressions
    self.maxWords = maxWords
  }

  /// Catalogue français embarqué.
  public init() throws {
    self.init(file: try CategoryResources.standardPhotos(), rules: try CategoryResources.normalizationRules())
  }

  /// Clé de la photo standard d'un libellé, ou `nil`.
  public func match(_ label: String) -> String? {
    let tokens = normalizer.normalize(label).split(separator: " ").map(String.init)
    guard !tokens.isEmpty else { return nil }
    var n = min(maxWords, tokens.count)
    while n >= 1 {
      for start in 0...(tokens.count - n) {
        guard let found = expressions[tokens[start..<(start + n)].joined(separator: " ")] else { continue }
        // La forme du libellé doit être celle de l'expression : sinon, pas de photo.
        return Self.forms(in: label, forms: forms, normalizer: normalizer).isSubset(of: found.forms)
          ? found.key : nil
      }
      n -= 1
    }
    return nil
  }

  /// Formes d'achat écrites dans un texte, mot à mot, au pluriel ou au féminin près (« hachées » → « haché »).
  private static func forms(
    in raw: String, forms: [(id: String, words: [String])], normalizer: LabelNormalizer
  ) -> Set<String> {
    let words = normalizer.normalizeText(raw).split(separator: " ").map(String.init)
    func same(_ word: String, _ form: String) -> Bool {
      word == form || word == form + "s" || word == form + "e" || word == form + "es"
        || normalizer.singularize(word) == form
    }
    var found: Set<String> = []
    for form in forms where form.words.count <= words.count {
      for start in 0...(words.count - form.words.count)
      where form.words.indices.allSatisfy({ same(words[start + $0], form.words[$0]) }) {
        found.insert(form.id)
        break
      }
    }
    return found
  }
}

/// Clé de la photo standard du libellé (catalogue français embarqué), ou `nil` si le catalogue est illisible.
public func matchStandardPhoto(_ label: String) -> String? {
  StandardPhotoCatalog.shared?.match(label)
}

extension StandardPhotoCatalog {
  /// Catalogue embarqué, construit une seule fois.
  public static let shared: StandardPhotoCatalog? = try? StandardPhotoCatalog()
}

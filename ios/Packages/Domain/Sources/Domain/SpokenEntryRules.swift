import Foundation

/// Listes de mots du découpage d'une phrase dictée (`spoken-entry.fr.json`, #166), déjà normalisées.
public struct SpokenEntryRules: Sendable, Decodable {
  /// Hésitations (« euh »), retirées.
  public let fillers: Set<String>
  /// Mots qui séparent deux articles (« et », « puis »).
  public let connectors: Set<String>
  /// Formules qui ouvrent une demande (« il me faut »), retirées en tête.
  public let openers: [String]
  /// Autres mots retirés en tête (« aussi », « avec »).
  public let headWords: [String]
  /// Formules retirées en queue (« à la liste »).
  public let closers: [String]
  /// Articles retirés en tête.
  public let articles: [String]
  /// Articles qui ouvrent un nouvel article de la liste, sans virgule ni « et ».
  public let cutArticles: [String]
  /// Mots après lesquels on ne coupe jamais.
  public let prepositions: Set<String>
  /// Noms qui complètent le précédent (« de la marque… »).
  public let complements: Set<String>
  /// Noms de mélanges (« quatre fromages »), au singulier.
  public let blends: Set<String>
  /// Expressions jamais coupées.
  public let expressions: [String]
  public let half: Set<String>
  public let numbers: [String: Int]
  public let tens: [String: Int]
  public let collectives: [String: Int]
  /// Unité de mesure → abréviation.
  public let measures: [String: String]
  /// Contenants gardés tels que dits dans la quantité.
  public let containers: Set<String>

  enum CodingKeys: String, CodingKey {
    case fillers, connectors, openers, closers, articles, prepositions, complements, blends, expressions, half
    case numbers, tens, collectives, measures, containers
    case headWords = "head_words"
    case cutArticles = "cut_articles"
  }
}

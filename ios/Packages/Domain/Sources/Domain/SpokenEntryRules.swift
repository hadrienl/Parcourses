import Foundation

/// Listes de mots du découpage d'une phrase dictée (`spoken-entry.fr.json`, #166), déjà normalisées.
public struct SpokenEntryRules: Sendable, Decodable {
  /// Hésitations (« euh »), retirées.
  public let fillers: Set<String>
  /// Mots qui séparent deux articles (« et », « puis »).
  public let connectors: Set<String>
  /// Besoins qui ouvrent une demande (« il me faut »), retirés en tête.
  public let needs: [String]
  /// Verbes qui ouvrent une demande (« ajoute »), retirés en tête.
  public let verbs: [String]
  /// Mots placés avant un verbe (« tu », « peux »), retirés avec lui.
  public let verbPrefixes: [String]
  /// Mots placés après un verbe (« achète-moi »), retirés avec lui.
  public let verbSuffixes: [String]
  /// Autres mots retirés en tête (« avec », « alors »).
  public let headWords: [String]
  /// Formules retirées en queue (« à la liste »).
  public let closers: [String]
  /// Articles retirés en tête.
  public let articles: [String]
  /// Articles qui ouvrent un nouvel article de la liste, sans virgule ni « et ».
  public let cutArticles: [String]
  /// Mots qui, avec une majuscule en cours de phrase, font partie d'un nom (« La Laitière », « Merci »).
  public let titleNames: Set<String>
  /// Mots après lesquels on ne coupe jamais.
  public let prepositions: Set<String>
  /// Noms qui complètent le précédent (« de la marque… »).
  public let complements: Set<String>
  /// Noms de mélanges (« quatre fromages »), au singulier.
  public let blends: Set<String>
  /// Objets dont la mesure est une contenance (« sacs poubelle 50 litres »), au singulier.
  public let capacities: Set<String>
  /// Adjectifs qui, juste après une quantité, vont avec le nom qui précède (« lait 2 l écrémé »).
  public let modifiers: [String]
  /// Mots qui, juste après une demande, en font une négation (« faut pas de lait »).
  public let negations: Set<String>
  /// Expressions jamais coupées.
  public let expressions: [String]
  public let half: Set<String>
  public let quarter: Set<String>
  public let numbers: [String: Int]
  public let tens: [String: Int]
  public let collectives: [String: Int]
  /// Unité de mesure → abréviation.
  public let measures: [String: String]
  /// Contenants gardés tels que dits dans la quantité.
  public let containers: Set<String>

  enum CodingKeys: String, CodingKey {
    case fillers, connectors, needs, verbs, closers, articles, prepositions, complements, blends, capacities
    case modifiers, negations, expressions, half
    case quarter, numbers, tens, collectives, measures, containers
    case verbPrefixes = "verb_prefixes"
    case verbSuffixes = "verb_suffixes"
    case headWords = "head_words"
    case titleNames = "title_names"
    case cutArticles = "cut_articles"
  }
}

import Foundation

/// Minuteur montré par le widget (#308).
nonisolated struct RecipeTimerSummary: Codable, Equatable, Identifiable, Sendable {
  let id: UUID
  let recipe: String
  /// À partir de 1.
  let stepNumber: Int
  let step: String
  let startedAt: Date
  let endsAt: Date
  /// `RecipeDestination` en JSON, relue par l'app quand le widget est touché.
  let destination: String

  func isFinished(at date: Date) -> Bool { endsAt <= date }
}

/// Résumé des minuteurs écrit par l'app dans l'App Group ; le widget ne lit que lui, sans réseau.
nonisolated struct RecipeTimersSnapshot: Codable, Equatable, Sendable {
  /// Un minuteur fini reste affiché jusqu'à son arrêt, et au plus ce temps-là.
  static let finishedFor: TimeInterval = 10 * 60
  static let widgetKind = "RecipeTimersWidget"

  var timers: [RecipeTimerSummary] = []
  /// Minuteurs finis puis arrêtés : plus affichés.
  var stopped: Set<UUID> = []

  /// À montrer à `date`, la fin la plus proche d'abord.
  func visible(at date: Date) -> [RecipeTimerSummary] {
    timers
      .filter {
        $0.endsAt > date || (!stopped.contains($0.id) && $0.endsAt.addingTimeInterval(Self.finishedFor) > date)
      }
      .sorted { ($0.endsAt, $0.id.uuidString) < ($1.endsAt, $1.id.uuidString) }
  }

  /// Instants où l'affichage change sans l'app : chaque fin, puis son retrait.
  func changes(after date: Date) -> [Date] {
    let dates = timers.flatMap { [$0.endsAt, $0.endsAt.addingTimeInterval(Self.finishedFor)] }
    return Set(dates.filter { $0 > date }).sorted()
  }
}

/// Choix fait par « Suivant ». Il vaut jusqu'à la prochaine fin : le minuteur qui se termine repasse devant.
nonisolated struct RecipeTimerSelection: Codable, Equatable, Sendable {
  let id: UUID
  let at: Date

  /// Position à montrer dans `timers`, déjà triés.
  func index(in timers: [RecipeTimerSummary], at date: Date) -> Int {
    if timers.contains(where: { $0.endsAt > at && $0.endsAt <= date }) { return 0 }
    return timers.firstIndex { $0.id == id } ?? 0
  }
}

/// Fichiers du résumé, dans l'App Group : `timers.json`, écrit par l'app, et `selection.json`, écrit par « Suivant ».
/// Des fichiers plutôt que `UserDefaults` : l'extension n'a ainsi aucune API à raison obligatoire à déclarer.
nonisolated struct RecipeTimersFile: Sendable {
  let folder: URL?

  static var shared: RecipeTimersFile {
    RecipeTimersFile(
      folder: FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: AppGroup.identifier))
  }

  func read() -> RecipeTimersSnapshot { decode("timers.json") ?? RecipeTimersSnapshot() }
  func write(_ snapshot: RecipeTimersSnapshot) { encode(snapshot, "timers.json") }

  /// Minuteur choisi par « Suivant ».
  func selection() -> RecipeTimerSelection? { decode("selection.json") }
  func select(_ id: UUID, at date: Date = .now) { encode(RecipeTimerSelection(id: id, at: date), "selection.json") }

  private func decode<Value: Decodable>(_ name: String) -> Value? {
    guard let folder, let data = try? Data(contentsOf: folder.appending(path: name)) else { return nil }
    return try? JSONDecoder().decode(Value.self, from: data)
  }

  private func encode(_ value: some Encodable, _ name: String) {
    guard let folder, let data = try? JSONEncoder().encode(value) else { return }
    // Lisible téléphone verrouillé : le widget se met à jour sur l'écran verrouillé aussi.
    try? data.write(
      to: folder.appending(path: name), options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
  }
}

/// Liens du widget vers l'app. Un lien venu d'ailleurs n'ouvre qu'un minuteur déjà connu de l'appareil.
nonisolated enum RecipeTimersLink: Equatable {
  case timer(UUID)
  case menus

  private static let scheme = "parcourses"
  private static let host = "recipe-timers"

  var url: URL? {
    switch self {
    case .timer(let id): URL(string: "\(Self.scheme)://\(Self.host)/\(id.uuidString)")
    case .menus: URL(string: "\(Self.scheme)://\(Self.host)")
    }
  }

  init?(url: URL) {
    guard url.scheme == Self.scheme, url.host() == Self.host else { return nil }
    let path = url.path().trimmingPrefix("/")
    if path.isEmpty {
      self = .menus
    } else if let id = UUID(uuidString: String(path)) {
      self = .timer(id)
    } else {
      return nil
    }
  }
}

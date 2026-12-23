import Foundation
import Observation
import SwiftUI
import UserNotifications

/// Destination d'une notification locale de recette (#235), contrat commun avec #243 et #230
/// (`docs/design/235-recettes-favorites.md`) : sous `destination` dans `userInfo`, `kind` « recipe », le compte, le
/// calendrier et le plat (ou le favori), la révision, la source et, facultative, l'étape (base zéro).
nonisolated struct RecipeDestination: Equatable, Sendable {
  let accountId: UUID
  var calendarId: UUID? = nil
  var entryId: UUID? = nil
  var favoriteId: UUID? = nil
  var revision: Int? = nil
  /// `favorite_reminder` (#235), `step_timer` (#243), `start_reminder` (#230).
  let source: String
  /// Étape à montrer, seulement si la révision n'a pas changé.
  var stepIndex: Int? = nil

  static let key = "destination"
  /// `source` des minuteurs d'étape (#243).
  static let stepTimer = "step_timer"

  var userInfo: [String: Any] {
    var values: [String: Any] = ["kind": "recipe", "accountId": accountId.uuidString, "source": source]
    if let calendarId { values["calendarId"] = calendarId.uuidString }
    if let entryId { values["entryId"] = entryId.uuidString }
    if let favoriteId { values["favoriteId"] = favoriteId.uuidString }
    if let revision { values["revision"] = revision }
    if let stepIndex { values["stepIndex"] = stepIndex }
    return [Self.key: values]
  }

  init(
    accountId: UUID, calendarId: UUID? = nil, entryId: UUID? = nil, favoriteId: UUID? = nil, revision: Int? = nil,
    source: String, stepIndex: Int? = nil
  ) {
    self.accountId = accountId
    self.calendarId = calendarId
    self.entryId = entryId
    self.favoriteId = favoriteId
    self.revision = revision
    self.source = source
    self.stepIndex = stepIndex
  }

  /// Lu depuis une notification ; `nil` si elle ne désigne pas une recette lisible.
  init?(userInfo: [AnyHashable: Any]) {
    guard let values = userInfo[Self.key] as? [String: Any], values["kind"] as? String == "recipe",
      let account = (values["accountId"] as? String).flatMap(UUID.init(uuidString:)),
      let source = values["source"] as? String
    else { return nil }
    let uuid = { (key: String) in (values[key] as? String).flatMap(UUID.init(uuidString:)) }
    accountId = account
    calendarId = uuid("calendarId")
    entryId = uuid("entryId")
    favoriteId = uuid("favoriteId")
    revision = values["revision"] as? Int
    self.source = source
    stepIndex = (values["stepIndex"] as? Int).flatMap { $0 >= 0 ? $0 : nil }
    guard entryId != nil || favoriteId != nil else { return nil }
  }
}

/// Étape à montrer dans la recette ouverte depuis une notification (#243), une seule fois : `RecipeDetail` l'efface.
nonisolated struct RecipeStepTarget: Equatable, Sendable {
  /// Plat ou copie favorite.
  let recipeId: UUID
  let revision: Int
  let stepIndex: Int

  /// `nil` : la notification ne vise pas d'étape, ou ne dit pas pour quelle révision elle vaut.
  init?(_ destination: RecipeDestination, recipeId: UUID) {
    guard let revision = destination.revision, let stepIndex = destination.stepIndex else { return nil }
    self.recipeId = recipeId
    self.revision = revision
    self.stepIndex = stepIndex
  }

  /// L'étape dans la recette actuelle ; `nil` si elle a changé depuis : son numéro ne désigne plus la même étape.
  func step(in entry: MenuEntry) -> Int? {
    guard entry.id == recipeId, entry.currentRevision == revision,
      entry.recipe.recipeInstructions.indices.contains(stepIndex)
    else { return nil }
    return stepIndex
  }
}

/// Notification de recette touchée, en attente d'être ouverte : une seule fois, une fois les menus relus (lancement
/// à froid compris). Posée par le délégué des notifications, consommée par `RootView`.
@MainActor @Observable final class RecipeNotificationRouter {
  static let shared = RecipeNotificationRouter()
  private(set) var pending: RecipeDestination?

  func receive(_ destination: RecipeDestination) { pending = destination }

  #if DEBUG
    /// Retours au premier plan depuis le lancement, comptés pour les tests UI.
    private(set) static var uiTestReturns = 0

    /// Tests UI : `PARCOURSES_TEST_NOTIFIED_ENTRY` simule l'appui sur le rappel d'un plat à chaque retour au premier
    /// plan, comme le système le livre, sans dépendre des bannières ni de l'autorisation du simulateur. Plusieurs plats
    /// séparés par une virgule : un par retour, le dernier se répète. `PARCOURSES_TEST_NOTIFIED_STEP` en fait l'alerte
    /// d'un minuteur (#243), pour cette étape (base zéro) et la révision `PARCOURSES_TEST_NOTIFIED_REVISION`.
    func receiveUITestNotification() {
      Self.uiTestReturns += 1
      let environment = ProcessInfo.processInfo.environment
      let entries = (environment["PARCOURSES_TEST_NOTIFIED_ENTRY"] ?? "")
        .split(separator: ",").compactMap { UUID(uuidString: String($0)) }
      guard let last = entries.last else { return }
      let entry = entries.count >= Self.uiTestReturns ? entries[Self.uiTestReturns - 1] : last
      let step = environment["PARCOURSES_TEST_NOTIFIED_STEP"].flatMap { Int($0) }
      receive(
        RecipeDestination(
          accountId: UITestSharingGateway.hadrien, entryId: entry,
          revision: environment["PARCOURSES_TEST_NOTIFIED_REVISION"].flatMap { Int($0) },
          source: step == nil ? "favorite_reminder" : RecipeDestination.stepTimer, stepIndex: step))
    }
  #endif

  /// Attente maximale du serveur avant d'ouvrir la recette gardée sur l'appareil.
  static let readLimit = Duration.seconds(3)

  /// Relit les menus (`read`), puis attend la fin d'un blocage (alerte, feuille à garder). L'attente a pu durer, ou finir
  /// sur une connexion : les menus sont alors relus. Rend la fraîcheur de la dernière lecture.
  static func readAndWait(
    isBlocked: () -> Bool, read: () async -> Bool, pause: Duration = .milliseconds(300)
  ) async -> Bool {
    var isFresh = await read()
    // Une saisie peut reprendre pendant la relecture : l'attente recommence alors.
    while isBlocked() {
      while isBlocked() { try? await Task.sleep(for: pause) }
      isFresh = await read()
    }
    return isFresh
  }

  /// La destination, puis plus rien : une notification n'ouvre qu'une fois.
  func consume() -> RecipeDestination? {
    defer { pending = nil }
    return pending
  }
}

/// Ce que fait l'app d'une notification de recette touchée, décidé sur l'instantané des menus.
nonisolated enum RecipeDestinationOutcome: Equatable, Sendable {
  case openEntry(UUID)
  case openFavorite(UUID)
  /// Autre compte, plat retiré ou accès perdu : retour aux menus, avec un message.
  case unavailable
  /// Pas sur l'appareil, et le serveur n'a pas répondu : rien ne dit que la recette a disparu.
  case notLoaded

  /// `isFresh` : l'instantané vient d'être relu sur le serveur. Sinon, une absence ne prouve rien. `sessionLost` : plus
  /// de compte e-mail connecté, les menus gardés sur l'appareil ne s'ouvrent pas (#243).
  static func resolve(
    _ destination: RecipeDestination, accountId: UUID?, snapshot: MenuSnapshot, isFresh: Bool = true,
    sessionLost: Bool = false
  ) -> Self {
    guard !sessionLost else { return .unavailable }
    let missing = isFresh ? Self.unavailable : .notLoaded
    // Compte de l'appareil connu : la recette d'un autre compte n'y sera jamais, réseau ou non.
    guard destination.accountId == accountId else { return accountId == nil ? missing : .unavailable }
    if let entryId = destination.entryId, snapshot.entries.contains(where: { $0.id == entryId }) {
      return .openEntry(entryId)
    }
    if let favoriteId = destination.favoriteId, snapshot.favorite(favoriteId) != nil {
      return .openFavorite(favoriteId)
    }
    return missing
  }

  var alertTitle: String { self == .notLoaded ? "Recette pas encore chargée" : "Recette indisponible" }

  var alertMessage: String {
    self == .notLoaded
      ? "La connexion est absente ou trop lente, et cette recette n’est pas encore sur cet appareil. Retrouvez-la dans Menus une fois la connexion revenue."
      : "Cette recette n’est plus au menu, ou elle appartient à un autre compte."
  }
}

nonisolated protocol RecipeReminderCenter: RecipeStepCenter {
  func pendingIDs() async -> [String]
  func deliveredIDs() async -> [String]
}

extension UNUserNotificationCenter: RecipeReminderCenter {
  nonisolated func pendingIDs() async -> [String] {
    await pendingNotificationRequests().map(\.identifier)
  }

  nonisolated func deliveredIDs() async -> [String] {
    await deliveredNotifications().map(\.request.identifier)
  }
}

/// Rappel après une recette (#235) : une heure après la dernière étape cochée sur cet appareil, une notification
/// propose d'ajouter le plat aux favoris. Un seul par plat ; aucun si le plat est déjà en favori ou si le réglage est
/// coupé. Retiré dès l'ajout aux favoris, la reprise de la préparation, la coupure du réglage ou la sortie du compte.
@MainActor enum RecipeFavoriteReminders {
  /// Réglage de l'appareil, actif par défaut (Compte → Réglages → « Rappel après une recette »).
  static let enabledKey = "recipeFavoriteReminder.enabled"
  nonisolated static let idPrefix = "recipe-favorite."
  nonisolated static let delay: TimeInterval = 3600
  /// Plats dont le rappel est en cours de programmation, avec le jeton de la demande : une annulation pendant l'attente
  /// du centre l'emporte, et une demande qui finit n'efface pas la suivante. Avec son centre aussi : tout annuler dans un
  /// centre ne touche pas aux demandes d'un autre. L'app n'en a qu'un ; les tests, qui tournent ensemble, un chacun.
  private static var scheduling: [UUID: (token: UUID, center: ObjectIdentifier)] = [:]
  /// Retraits, dans l'ordre demandé et jamais sur le fil principal : ces appels attendent la réponse du système. Quand il
  /// tardait, l'app entière restait figée au toucher du cœur (plus de deux minutes, run 50970598586).
  nonisolated private static let removals = DispatchQueue(
    label: "app.parcourses.recipe-favorite-reminders", qos: .userInitiated)

  static func isEnabled(_ defaults: UserDefaults = .standard) -> Bool {
    defaults.object(forKey: enabledKey) as? Bool ?? enabledByDefault
  }

  /// Actif par défaut. Pendant les tests UI (Debug, `PARCOURSES_TEST_STORE`), coupé sauf avec
  /// `PARCOURSES_TEST_FAVORITE_REMINDER` : sa demande d'autorisation, posée à la fin d'une recette, était acceptée
  /// d'office par XCTest, et l'autorisation restait aux tests suivants (minuteurs « notifications désactivées »).
  nonisolated static var enabledByDefault: Bool {
    #if DEBUG
      let environment = ProcessInfo.processInfo.environment
      if environment["PARCOURSES_TEST_STORE"] != nil { return environment["PARCOURSES_TEST_FAVORITE_REMINDER"] != nil }
    #endif
    return true
  }

  static func setEnabled(
    _ enabled: Bool, defaults: UserDefaults = .standard,
    center: any RecipeReminderCenter = UNUserNotificationCenter.current()
  ) async {
    defaults.set(enabled, forKey: enabledKey)
    if !enabled { await cancelAll(center: center) }
  }

  nonisolated static func id(_ entryId: UUID) -> String { idPrefix + entryId.uuidString }

  /// Contenu et déclencheur du rappel d'un plat terminé.
  nonisolated static func request(entry: MenuEntry, accountId: UUID) -> UNNotificationRequest {
    let content = UNMutableNotificationContent()
    content.title = "C’était bon ?"
    content.body = "Ajoutez « \(entry.recipe.name) » à vos favoris si elle vous a plu."
    // Sans son : le rappel tombe souvent en soirée, une heure après le repas.
    content.threadIdentifier = "recipe-favorite"
    content.userInfo =
      RecipeDestination(
        accountId: accountId, calendarId: entry.calendarId, entryId: entry.id, revision: entry.currentRevision,
        source: "favorite_reminder"
      ).userInfo
    return UNNotificationRequest(
      identifier: id(entry.id), content: content,
      trigger: UNTimeIntervalNotificationTrigger(timeInterval: delay, repeats: false))
  }

  /// Plat terminé : rappel dans une heure. La demande du système n'est faite qu'ici, en contexte, et une seule fois :
  /// après un refus, rien n'est redemandé.
  static func schedule(
    entry: MenuEntry, accountId: UUID, defaults: UserDefaults = .standard,
    center: any RecipeStepCenter = UNUserNotificationCenter.current()
  ) async {
    guard isEnabled(defaults), entry.favoriteId == nil, entry.calendarId != MenuFavorite.noCalendar else { return }
    let token = UUID()
    scheduling[entry.id] = (token, ObjectIdentifier(center as AnyObject))
    defer { if scheduling[entry.id]?.token == token { scheduling[entry.id] = nil } }
    switch await center.authorizationStatus() {
    case .notDetermined:
      guard (try? await center.requestAuthorization(options: [.alert, .sound])) == true else { return }
    case .authorized, .provisional, .ephemeral:
      break
    default:
      return
    }
    // Même identifiant qu'un rappel qui vient d'être annulé : son retrait passe d'abord, il emporterait le nouveau.
    await removalsDone()
    guard scheduling[entry.id]?.token == token else { return }
    try? await center.add(request(entry: entry, accountId: accountId))
    // Annulé pendant l'ajout : le rappel tout juste posé est retiré.
    if scheduling[entry.id] == nil { remove(pending: [id(entry.id)], center: center) }
  }

  static func cancel(
    entryId: UUID, center: any RecipeStepCenter = UNUserNotificationCenter.current()
  ) {
    cancel(entryIds: [entryId], center: center)
  }

  static func cancel(
    entryIds: [UUID], center: any RecipeStepCenter = UNUserNotificationCenter.current()
  ) {
    guard !entryIds.isEmpty else { return }
    for entryId in entryIds { scheduling[entryId] = nil }
    let keys = entryIds.map(id)
    // Rappel déjà affiché : il n'a plus lieu d'être non plus.
    remove(pending: keys, delivered: keys, center: center)
  }

  private static func remove(pending: [String], delivered: [String] = [], center: any RecipeStepCenter) {
    removals.async {
      if !pending.isEmpty { center.removePendingNotificationRequests(withIdentifiers: pending) }
      if !delivered.isEmpty { center.removeDeliveredNotifications(withIdentifiers: delivered) }
    }
    // L'activité déclarée laisse au retrait le temps de finir si l'app passe aussitôt en arrière-plan.
    ProcessInfo.processInfo.performExpiringActivity(withReason: "Retrait d'un rappel de recette") { expired in
      if !expired { removals.sync {} }
    }
  }

  /// Rend la main une fois passés les retraits déjà demandés.
  private static func removalsDone() async {
    await withCheckedContinuation { done in removals.async { done.resume() } }
  }

  /// Réglage coupé, déconnexion ou suppression du compte : plus aucun rappel, ni en attente ni affiché.
  static func cancelAll(center: any RecipeReminderCenter = UNUserNotificationCenter.current()) async {
    let key = ObjectIdentifier(center as AnyObject)
    scheduling = scheduling.filter { $0.value.center != key }
    let pending = await center.pendingIDs()
    remove(pending: pending.filter { $0.hasPrefix(idPrefix) }, center: center)
    let delivered = await center.deliveredIDs()
    remove(pending: [], delivered: delivered.filter { $0.hasPrefix(idPrefix) }, center: center)
    await removalsDone()
  }
}

/// Réglage « Rappel après une recette », dans Compte → Réglages. L'explication en pied de section, hors de
/// l'interrupteur : en très grand texte, le libellé d'un `Toggle` n'a pas toute la largeur.
struct RecipeFavoriteReminderSetting: View {
  @State private var enabled = RecipeFavoriteReminders.isEnabled()

  var body: some View {
    Section {
      Toggle(isOn: $enabled) {
        Text("Rappel après une recette").foregroundStyle(Kitchen.ink)
      }
      .tint(Kitchen.accent)
      .onChange(of: enabled) { _, value in Task { await RecipeFavoriteReminders.setEnabled(value) } }
      .accessibilityHint("Une heure après la dernière étape, propose d’ajouter le plat à vos favoris")
      .accessibilityIdentifier("settings.recipeFavoriteReminder")
    } header: {
      Text("Réglages")
    } footer: {
      Text("Une heure après la dernière étape, propose d’ajouter le plat à vos favoris. Sur cet appareil.")
        .fixedSize(horizontal: false, vertical: true)
    }
  }
}

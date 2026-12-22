import SwiftUI

/// Approbation d'une connexion d'agent dans l'app (#158, lot 2) : lien du QR ou code court, puis choix des calendriers.
/// Mêmes noms et mêmes textes sur Android (`PairingScreen.kt`).
nonisolated struct PairingSecret: Equatable, Sendable {
  /// Secret du lien ; absent quand le code a été saisi à la main.
  let claimSecret: String?
  let code: String

  var displayCode: String { "\(code.prefix(4))-\(code.suffix(4))" }
}

nonisolated struct PairingGrant: Decodable, Equatable, Sendable {
  let calendarId: UUID
  let writable: Bool
  enum CodingKeys: String, CodingKey {
    case calendarId = "calendar_id"
    case writable
  }
}

nonisolated struct PairingRequestInfo: Decodable, Equatable, Sendable {
  let attemptId: String
  let clientName: String?
  let redirectHost: String
  let scope: String
  let alreadyConsented: Bool
  let grants: [PairingGrant]
  enum CodingKeys: String, CodingKey {
    case attemptId = "attempt_id"
    case clientName = "client_name"
    case redirectHost = "redirect_host"
    case alreadyConsented = "already_consented"
    case scope, grants
  }
}

/// Lien ouvert dans l'app, retenu au niveau de l'app : il survit à une connexion ou à un changement de compte.
@MainActor @Observable final class PairingCenter {
  private(set) var secret: PairingSecret?
  var isPresented = false

  func open(url: URL) -> Bool {
    guard let secret = AgentConnection.pairingLink(url: url.absoluteString) else { return false }
    present(secret)
    return true
  }

  func open(userActivity: NSUserActivity) -> Bool {
    guard userActivity.activityType == NSUserActivityTypeBrowsingWeb, let url = userActivity.webpageURL else {
      return false
    }
    return open(url: url)
  }

  func present(_ secret: PairingSecret) {
    self.secret = secret
    isPresented = true
  }

  /// Changement de compte : la demande est gardée, sa feuille revient une fois le compte relu.
  func keep(_ secret: PairingSecret) {
    self.secret = secret
    isPresented = false
  }

  func accountChanged() {
    if secret != nil { isPresented = true }
  }

  func clear() {
    secret = nil
    isPresented = false
  }
}

@MainActor @Observable final class PairingModel {
  enum Phase: Equatable {
    case loading, needsAccount, ready, approved, denied
    case failed(String)
  }

  let secret: PairingSecret
  private(set) var phase = Phase.loading
  private(set) var info: PairingRequestInfo?
  private(set) var busy = false
  private(set) var message: String?
  /// Calendrier → écriture permise. Absent : non partagé.
  var rights: [UUID: Bool] = [:]
  var confirmed = false
  /// Lecture des recettes favorites (#235), jamais accordée d'office.
  var readFavorites = false
  private(set) var favorites = FavoritesAccess.unchanged

  /// Accès aux favoris, enregistré après l'approbation. Son échec ne défait pas la connexion.
  enum FavoritesAccess: Equatable { case unchanged, saving, saved, failed }

  private let send: (Data) async throws -> Data

  static let gone = "Cette demande n’est plus valable. Relancez la connexion depuis votre agent."

  private let grantFavorites: (String) async -> Bool
  private let reportMissedFailure: () -> Void
  /// Écran affiché : fermé pendant l'enregistrement des favoris, il ne pourrait plus en montrer l'échec.
  var isShown = true

  /// `grantFavorites` : ouvre les favoris à l'agent dont l'identifiant est donné ; vrai si le serveur l'a enregistré.
  /// `reportMissedFailure` : prévient ailleurs si l'écran est déjà fermé.
  init(
    secret: PairingSecret, send: @escaping (Data) async throws -> Data,
    grantFavorites: @escaping (String) async -> Bool = { _ in false },
    reportMissedFailure: @escaping () -> Void = {}
  ) {
    self.secret = secret
    self.send = send
    self.grantFavorites = grantFavorites
    self.reportMissedFailure = reportMissedFailure
  }

  /// Décision, accès en cours d'enregistrement ou échec à lire : la feuille ne se ferme pas pour une notification.
  var needsAttention: Bool {
    phase == .loading || phase == .ready || favorites == .saving || favorites == .failed
  }

  func claim(calendars: [MenuCalendar]) async {
    phase = .loading
    message = nil
    var body: [String: Any] = ["action": "claim"]
    if let claimSecret = secret.claimSecret {
      body["claim_secret"] = claimSecret
    } else {
      body["code"] = secret.code
    }
    do {
      let data = try await call(body)
      let info = try JSONDecoder().decode(PairingRequestInfo.self, from: data)
      self.info = info
      rights = Self.initialRights(grants: info.grants, calendars: calendars)
      phase = .ready
    } catch let refusal as Refusal {
      phase = refusal.code == "account_required" ? .needsAccount : .failed(Self.text(refusal.code))
    } catch RemoteError.unauthorized {
      // Aucune session sur cet appareil : même issue qu'un compte sans e-mail.
      phase = .needsAccount
    } catch {
      phase = .failed(Self.text(""))
    }
  }

  /// Droits déjà accordés à ce client, sinon le calendrier unique en lecture seule ; l'écriture se choisit toujours.
  static func initialRights(grants: [PairingGrant], calendars: [MenuCalendar]) -> [UUID: Bool] {
    let known = Set(calendars.map(\.id))
    // Rôle réduit à la lecture depuis : l'ancien droit d'écriture ne se propose plus.
    let editable = Set(calendars.filter { $0.role == "owner" || $0.role == "editor" }.map(\.id))
    let existing = grants.filter { known.contains($0.calendarId) }
    if !existing.isEmpty {
      return Dictionary(existing.map { ($0.calendarId, $0.writable && editable.contains($0.calendarId)) }) { first, _ in
        first
      }
    }
    return calendars.count == 1 ? [calendars[0].id: false] : [:]
  }

  func decide(approve: Bool) async {
    guard !busy, let info, phase == .ready else { return }
    busy = true
    message = nil
    defer { busy = false }
    var body: [String: Any] = [
      "action": "decide", "attempt_id": info.attemptId, "decision": approve ? "approve" : "deny",
    ]
    if approve { body["calendars"] = rights.map { ["id": $0.key.uuidString.lowercased(), "writable": $0.value] } }
    do {
      // La décision rendue par le serveur, pas celle demandée : après une réponse perdue, la première l'emporte.
      let decision = try JSONDecoder().decode(Decision.self, from: await call(body))
      switch decision.state {
      case "approved":
        phase = .approved
        if approve, readFavorites { await saveFavorites(clientId: decision.clientId) }
      case "denied": phase = .denied
      default: message = Self.text("")
      }
    } catch let refusal as Refusal {
      switch refusal.code {
      case "calendar_access_denied", "in_progress", "rate_limited": message = Self.text(refusal.code)
      default: phase = .failed("La connexion n’a pas abouti. Relancez-la depuis votre agent.")
      }
    } catch {
      // Réponse perdue : la même décision peut être renvoyée, le serveur ne la rejoue pas auprès d'Auth.
      message = Self.text("")
    }
  }

  /// Sans identifiant (réponse rejouée, serveur plus ancien), aucun agent n'est deviné : l'accès est à régler ensuite.
  private func saveFavorites(clientId: String?) async {
    favorites = .saving
    guard let clientId, await grantFavorites(clientId) else {
      favorites = .failed
      if !isShown { reportMissedFailure() }
      return
    }
    favorites = .saved
  }

  /// Feuille fermée sans décision : la demande redevient disponible.
  func release() async {
    guard let info, phase == .ready, !busy else { return }
    _ = try? await call(["action": "release", "attempt_id": info.attemptId])
  }

  private struct Refusal: Error { let code: String }
  private nonisolated struct Decision: Decodable {
    let state: String
    let clientId: String?
    enum CodingKeys: String, CodingKey {
      case state
      case clientId = "client_id"
    }
  }

  private func call(_ body: [String: Any]) async throws -> Data {
    let data = try await send(JSONSerialization.data(withJSONObject: body))
    if let object = try JSONSerialization.jsonObject(with: data) as? [String: Any],
      let code = object["error"] as? String
    {
      throw Refusal(code: code)
    }
    return data
  }

  static func text(_ code: String) -> String {
    switch code {
    case "not_found", "conflict": gone
    case "rate_limited": "Trop de tentatives. Patientez quelques minutes, puis réessayez."
    case "calendar_access_denied": "Vous n’avez plus le droit de partager l’un de ces calendriers."
    case "in_progress": "La décision est en cours. Patientez un instant, puis réessayez."
    default: "Le service Parcourses est indisponible. Vérifiez la connexion, puis réessayez."
    }
  }
}

/// Contenu commun de la feuille ouverte par un lien et de la page ouverte depuis « Agents autorisés ».
struct PairingView: View {
  let menus: MenusModel
  let switchAccount: () -> Void
  let close: () -> Void
  @State private var model: PairingModel
  @State private var signIn: AccountLink?
  @Environment(AccountSession.self) private var account: AccountSession?

  init(secret: PairingSecret, menus: MenusModel, switchAccount: @escaping () -> Void, close: @escaping () -> Void) {
    self.menus = menus
    self.switchAccount = switchAccount
    self.close = close
    _model = State(
      initialValue: PairingModel(
        secret: secret, send: { [menus] body in try await menus.pairingRequest(body) },
        grantFavorites: { [menus] client in
          await menus.perform(
            "agent_favorites_set", ["client_id": client, "read_favorites": true], reportsError: false) != nil
        },
        // Le bandeau de l'onglet Menus prend le relais.
        reportMissedFailure: { [menus] in menus.error = AgentFavoritesText.pairingFailed }))
  }

  var body: some View {
    Form {
      switch model.phase {
      case .loading:
        ProgressView("Lecture de la demande…")
      case .needsAccount:
        Section {
          Text("Connectez-vous avec votre compte e-mail pour approuver cette connexion.")
          if let account {
            Button("Se connecter") { signIn = account.makeLink() }.accessibilityIdentifier("pairingSignIn")
          }
        }
      case .ready:
        ready
      case .approved:
        result("Connexion approuvée. Revenez à l’agent sur l’écran qui a lancé la connexion.")
        favoritesResult
      case .denied:
        result("Connexion refusée.")
      case .failed(let text):
        result(text)
      }
    }
    .navigationTitle("Approuver une connexion")
    .navigationBarTitleDisplayMode(.inline)
    .holdsSheet(when: model.needsAttention)
    .task { await load() }
    .onAppear { model.isShown = true }
    .onDisappear {
      model.isShown = false
      Task { await model.release() }
    }
    .sheet(item: $signIn) { link in
      AccountSignInView(link: link) {
        Task {
          await account?.linkDidFinish()
          await load()
        }
      }
    }
  }

  private func load() async {
    // Relus à chaque prise en charge : le compte a pu changer.
    await menus.load()
    await model.claim(calendars: menus.snapshot.calendars)
  }

  @ViewBuilder private var ready: some View {
    if let info = model.info {
      Section {
        Text("\(info.clientName ?? "Cet agent") demande un accès").font(.headline)
          .accessibilityIdentifier("pairingClient")
        if info.alreadyConsented { Text("Agent déjà autorisé. Confirmez son retour.") }
        Text("Retour vers \(info.redirectHost).")
        Text("Code : \(model.secret.displayCode)").font(.body.monospaced())
        Text("Si quelqu’un vous a envoyé ce lien ou ce code, refusez.").bold()
        Text("Informations d’identité transmises : \(info.scope.isEmpty ? "aucune" : info.scope).")
          .font(.subheadline).foregroundStyle(.secondary)
      }
      Section("Compte") {
        if let email = account?.email {
          // Nommée, comme dans l'écran Compte : l'audit juge illisible une adresse lue seule.
          VStack(alignment: .leading, spacing: 2) {
            Text("Adresse e-mail").font(.footnote).foregroundStyle(.secondary)
            Text(email).fixedSize(horizontal: false, vertical: true)
          }
          .accessibilityElement(children: .combine)
        }
        Button("Changer de compte") {
          Task {
            await model.release()
            switchAccount()
          }
        }
      }
      Section("Calendriers") {
        if menus.snapshot.calendars.isEmpty { Text("Créez d’abord un calendrier.") }
        ForEach(menus.snapshot.calendars) { calendar in
          Toggle(
            calendar.name,
            isOn: Binding(
              get: { model.rights[calendar.id] != nil }, set: { model.rights[calendar.id] = $0 ? false : nil }))
          if model.rights[calendar.id] != nil, calendar.role == "owner" || calendar.role == "editor" {
            Toggle(
              "Autoriser l’écriture",
              isOn: Binding(get: { model.rights[calendar.id] == true }, set: { model.rights[calendar.id] = $0 }))
          }
        }
      }
      Section {
        Toggle("Lire mes recettes favorites", isOn: $model.readFavorites)
          .accessibilityIdentifier("pairingFavorites")
      } header: {
        Text("Recettes favorites")
      } footer: {
        Text(
          info.alreadyConsented || !info.grants.isEmpty
            ? AgentFavoritesText.footer + AgentFavoritesText.knownAgent : AgentFavoritesText.footer)
      }
      Section {
        Toggle("J’ai lancé moi-même cette connexion", isOn: $model.confirmed)
          .accessibilityIdentifier("pairingConfirm")
        Button("Autoriser") { Task { await model.decide(approve: true) } }
          .bold()
          .disabled(model.busy || !model.confirmed || model.rights.isEmpty)
          .accessibilityIdentifier("pairingApprove")
        Button("Refuser", role: .destructive) { Task { await model.decide(approve: false) } }
          .disabled(model.busy)
          .accessibilityIdentifier("pairingDeny")
      }
      if let message = model.message { Section { Text(message).foregroundStyle(.secondary) } }
    }
  }

  @ViewBuilder private var favoritesResult: some View {
    switch model.favorites {
    case .unchanged: EmptyView()
    case .saving: Section { ProgressView("Enregistrement de l’accès aux favoris…") }
    case .saved: Section { Text("Cet agent peut lire vos recettes favorites.") }
    case .failed:
      Section {
        Text(AgentFavoritesText.pairingFailed).accessibilityIdentifier("pairingFavoritesFailed")
          .onAppear { AccessibilityNotification.Announcement(AgentFavoritesText.pairingFailed).post() }
      }
    }
  }

  private func result(_ text: String) -> some View {
    Section {
      Text(text).accessibilityIdentifier("pairingResult")
      Button("Fermer", action: close)
    }
  }
}

/// Saisie du code court affiché par la page de connexion.
struct PairingCodeEntry: View {
  let menus: MenusModel
  let switchAccount: (PairingSecret) -> Void
  let close: () -> Void
  @State private var text = ""
  @State private var submitted: PairingSecret?

  var body: some View {
    Form {
      Section {
        TextField("Code à 8 caractères", text: $text)
          .textInputAutocapitalization(.characters)
          .autocorrectionDisabled()
          .font(.title3.monospaced())
          .accessibilityIdentifier("pairingCodeField")
        Button("Continuer") {
          submitted = AgentConnection.pairingCode(text: text).map { PairingSecret(claimSecret: nil, code: $0) }
        }
        .disabled(AgentConnection.pairingCode(text: text) == nil)
        .accessibilityIdentifier("pairingCodeSubmit")
      } footer: {
        Text("Le code est affiché par la page de connexion ouverte par votre agent.")
      }
    }
    .navigationTitle("Saisir un code")
    .holdsSheet(when: !text.isEmpty && submitted == nil)
    .navigationDestination(item: $submitted) { secret in
      PairingView(secret: secret, menus: menus, switchAccount: { switchAccount(secret) }, close: close)
    }
  }
}

extension PairingSecret: Hashable, Identifiable {
  var id: String { claimSecret ?? code }
}

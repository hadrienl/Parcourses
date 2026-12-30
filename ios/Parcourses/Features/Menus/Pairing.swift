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
  /// Secondes restantes avant l'échéance de la demande.
  var expiresIn: Int?
  enum CodingKeys: String, CodingKey {
    case attemptId = "attempt_id"
    case clientName = "client_name"
    case redirectHost = "redirect_host"
    case alreadyConsented = "already_consented"
    case expiresIn = "expires_in"
    case scope, grants
  }
}

/// Lien ouvert dans l'app, retenu au niveau de l'app : il survit à une connexion ou à un changement de compte.
@MainActor @Observable final class PairingCenter {
  private(set) var secret: PairingSecret?
  var isPresented = false
  /// Navigateur intégré ouvert sur la page de l'agent (#335) : l'approbation se présente par-dessus lui. Présentée par
  /// la racine, elle le fermerait, et la page ne viendrait jamais chercher son retour.
  private(set) var isBrowserOpen = false
  /// Demande affichée par-dessus ce navigateur : elle se ferme avec lui.
  private var isShownOverBrowser = false

  /// « Voir mes menus » demandé (#385) ; la racine y répond.
  private(set) var menusRequests = 0

  func showMenus() { menusRequests += 1 }

  func browserOpened() { isBrowserOpen = true }

  func shownOverBrowser() { isShownOverBrowser = true }

  /// Un lien arrivé pendant la fermeture, encore jamais affiché, revient à la racine.
  func browserClosed() {
    isBrowserOpen = false
    if isShownOverBrowser { clear() }
  }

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
    isShownOverBrowser = false
  }
}

@MainActor @Observable final class PairingModel {
  enum Phase: Equatable {
    case loading, needsAccount, ready, approved, denied
    case failed(String)
  }

  /// Connexion de l'agent, une fois l'accord donné (#335) : « connecté » ne se dit qu'à `delivered`.
  enum Delivery: Equatable {
    case waiting, delivered
    /// Échéance passée sans `delivered`. Ce n'est pas forcément un échec : l'agent peut se connecter plus tard.
    case unconfirmed
  }

  let secret: PairingSecret
  private(set) var phase = Phase.loading
  private(set) var delivery = Delivery.waiting
  private var isFollowing = false
  private(set) var info: PairingRequestInfo?
  private(set) var busy = false
  private(set) var message: String?
  /// Pourquoi le compte n'a pas changé, sous « Changer de compte » (#340).
  private(set) var switchMessage: String?
  /// Décision partie sans réponse claire (#340) ; vrai si un accord a pu être enregistré, `nil` sans doute.
  private var unanswered: Bool?
  /// L'accord envoyé donne l'écriture sur un calendrier au moins (#385). `nil` : sans accord, ou deux envois différents
  /// dont on ne sait pas lequel le serveur a gardé.
  private(set) var grantsWriting: Bool?
  /// Changement de compte ou création du premier calendrier en cours, et écran fermé pendant ce temps.
  private var isLeaving = false
  private var isCreating = false
  private var isClosed = false
  /// Calendrier → écriture permise. Absent : non partagé.
  var rights: [UUID: Bool] = [:]
  var confirmed = false

  private let send: (Data) async throws -> Data
  /// Échéance de la demande, 285 s au plus (serveur).
  private var deadline = ContinuousClock.now

  nonisolated static let gone = "Cette demande n’est plus valable. Relancez la connexion depuis votre agent."
  static let notCompleted = "La connexion n’a pas abouti. Relancez-la depuis votre agent."
  static let unknownDecision =
    "Votre réponse a peut-être déjà été enregistrée avec ce compte. Vérifiez la connexion, puis réessayez."

  init(secret: PairingSecret, send: @escaping (Data) async throws -> Data) {
    self.secret = secret
    self.send = send
  }

  /// Décision à prendre, ou connexion en cours de suivi : la feuille ne se ferme pas pour une notification.
  var needsAttention: Bool { phase == .loading || phase == .ready || isFollowing }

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
      unanswered = nil
      deadline = .now + .seconds(info.expiresIn ?? 285)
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

  /// « Autoriser » : crée d'abord le premier calendrier s'il n'y en a aucun (#396), puis approuve. Créé, il reste coché :
  /// un nouvel essai après un échec n'envoie plus que l'accord.
  func approve(with first: FirstCalendar) async {
    guard !busy, let info, phase == .ready else { return }
    if first.isNeeded {
      guard first.problem == nil else { return }
      busy = true
      isCreating = true
      isClosed = false
      message = nil
      switchMessage = nil
      let created = await first.create()
      isCreating = false
      busy = false
      // Écran fermé pendant la création : rien n'est approuvé, la demande est rendue.
      if isClosed {
        await sendRelease(info)
        return
      }
      guard let created else {
        rights = Self.initialRights(grants: info.grants, calendars: first.calendars)
        message = first.message
        return
      }
      rights = created
    }
    await decide(approve: true)
  }

  /// Calendriers relus après une lecture en échec : même choix de départ qu'à l'ouverture.
  func calendarsRead(_ first: FirstCalendar) {
    message = nil
    guard let info, rights.isEmpty else { return }
    rights = first.foundRights ?? Self.initialRights(grants: info.grants, calendars: first.calendars)
  }

  func canApprove(with first: FirstCalendar) -> Bool {
    !busy && confirmed && (first.isNeeded ? first.problem == nil : !rights.isEmpty)
  }

  func decide(approve: Bool) async {
    guard !busy, let info, phase == .ready else { return }
    busy = true
    message = nil
    switchMessage = nil
    defer { busy = false }
    let before = unanswered
    unanswered = approve || before == true
    if approve {
      let writes = rights.values.contains(true)
      grantsWriting = before != true || grantsWriting == writes ? writes : nil
    }
    var body: [String: Any] = [
      "action": "decide", "attempt_id": info.attemptId, "decision": approve ? "approve" : "deny",
    ]
    if approve { body["calendars"] = rights.map { ["id": $0.key.uuidString.lowercased(), "writable": $0.value] } }
    do {
      // La décision rendue par le serveur, pas celle demandée : après une réponse perdue, la première l'emporte.
      let decision = try JSONDecoder().decode(Decision.self, from: await call(body))
      switch decision.state {
      case "approved": phase = .approved
      case "denied": phase = .denied
      default: message = Self.text("")
      }
    } catch let refusal as Refusal {
      switch refusal.code {
      case "calendar_access_denied", "in_progress", "rate_limited":
        // Décision jamais prise en compte : seul un envoi précédent peut encore laisser un doute.
        if refusal.code != "in_progress" { unanswered = before }
        message = Self.text(refusal.code)
      default: phase = .failed(Self.notCompleted)
      }
    } catch {
      // Réponse perdue : la même décision peut être renvoyée, le serveur ne la rejoue pas auprès d'Auth.
      message = Self.text("")
    }
  }

  /// Suit la connexion de l'agent après un accord, jusqu'à l'échéance de la demande.
  func followDelivery(every interval: Duration = .seconds(2)) async {
    guard phase == .approved, delivery == .waiting, let info else { return }
    isFollowing = true
    defer { isFollowing = false }
    while !Task.isCancelled {
      do {
        let data = try await call(["action": "status", "attempt_id": info.attemptId])
        if try JSONDecoder().decode(Decision.self, from: data).state == "delivered" {
          delivery = .delivered
          return
        }
      } catch let refusal as Refusal {
        switch refusal.code {
        // Serveur d'avant cette lecture : l'accord est enregistré, l'app n'en sait pas plus.
        case "invalid_request": return
        case "not_found", "account_required":
          delivery = .unconfirmed
          return
        default: break
        }
      } catch {
        // Réseau coupé ou service en panne : nouvel essai, sans rien affirmer.
      }
      if ContinuousClock.now >= deadline {
        delivery = .unconfirmed
        return
      }
      try? await Task.sleep(for: interval)
    }
  }

  /// Texte d'une connexion approuvée, selon l'état de la connexion. Mêmes textes sur Android.
  var approvedText: String {
    switch delivery {
    case .waiting: "Accord enregistré. Revenez à l’agent sur l’écran qui a lancé la connexion : il la termine."
    case .delivered: "\(info?.clientName ?? "Cet agent") est connecté."
    case .unconfirmed:
      "Accord enregistré, mais Parcourses n’a pas pu confirmer la connexion. Vérifiez dans \(agentName) que Parcourses est connecté ; sinon, recommencez."
    }
  }

  /// Sous « Autoriser l’écriture » (#385).
  static let writingNote = "Nécessaire pour que l’agent ajoute des plats."

  /// Connexion confirmée sans aucun droit d'écriture ; `nil` sinon.
  var readOnlyText: String? {
    guard delivery == .delivered, grantsWriting == false else { return nil }
    return "\(info?.clientName ?? "Votre agent") peut lire vos menus, sans les modifier."
  }

  /// Nom du client dans une phrase.
  private var agentName: String { info?.clientName ?? "votre agent" }

  /// « Changer de compte » (#340) : rend la demande, boutons désactivés, et dit si le compte peut changer. Une décision
  /// partie sans réponse est d'abord relue : enregistrée, elle s'affiche et le compte reste. Le compte change : les
  /// boutons restent désactivés jusqu'à la disparition de l'écran, ou jusqu'à `reset()`.
  func leaveAccount() async -> Bool {
    guard let info, phase == .ready, !busy else { return false }
    busy = true
    isLeaving = true
    isClosed = false
    switchMessage = nil
    var leaves = true
    if unanswered != nil { leaves = await isStillUndecided(info) }
    // Écran fermé pendant la relecture : la demande est quand même rendue.
    if leaves || isClosed { await sendRelease(info) }
    leaves = leaves && !isClosed
    isLeaving = false
    busy = leaves
    return leaves
  }

  /// Relit la décision enregistrée par le serveur ; vrai s'il n'en a aucune. Sinon, montre ce qu'il en est.
  private func isStillUndecided(_ info: PairingRequestInfo) async -> Bool {
    var state: String?
    do {
      let data = try await call(["action": "status", "attempt_id": info.attemptId])
      state = try JSONDecoder().decode(Decision.self, from: data).state
    } catch let refusal as Refusal {
      state = refusal.code
    } catch {
      // Pas de réponse : le doute reste.
    }
    switch state {
    case "claimed":
      unanswered = nil
      return true
    case "approved", "delivered": phase = .approved
    case "denied": phase = .denied
    case "deciding": switchMessage = Self.text("in_progress")
    case "failed": phase = .failed(Self.notCompleted)
    // Annulée depuis la page de l'agent : seulement possible avant toute décision.
    case "cancelled": phase = .failed(Self.gone)
    case "not_found": phase = .failed(unanswered == true ? approvalMayBeRecorded : Self.gone)
    default: switchMessage = Self.unknownDecision
    }
    return false
  }

  private var approvalMayBeRecorded: String {
    "Cette demande n’est plus valable, mais votre accord a peut-être été enregistré avec ce compte. Vérifiez dans \(agentName) que Parcourses est connecté ; sinon, recommencez."
  }

  /// Changement de compte sur place, une fois la demande rendue : elle se relira avec le nouveau compte.
  func reset() {
    grantsWriting = nil
    phase = .loading
    info = nil
    confirmed = false
    busy = false
  }

  /// Feuille fermée sans décision : la demande redevient disponible. Pendant un changement de compte, `leaveAccount()`
  /// la rend lui-même, et le compte ne change plus ; pendant une création de calendrier, `approve(with:)` la rend.
  func release() async {
    if isLeaving || isCreating { isClosed = true }
    guard let info, phase == .ready, !busy else { return }
    await sendRelease(info)
  }

  private func sendRelease(_ info: PairingRequestInfo) async {
    _ = try? await call(["action": "release", "attempt_id": info.attemptId])
  }

  private struct Refusal: Error { let code: String }
  private nonisolated struct Decision: Decodable { let state: String }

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

/// Contenu de la feuille d'une demande, ouverte par un lien ou par le code saisi dans « Connexion agents ».
struct PairingView: View {
  let menus: MenusModel
  /// Sans action : le compte se change sur place, sans quitter l'écran qui a lancé la connexion.
  let switchAccount: (() -> Void)?
  let showMenus: () -> Void
  let close: () -> Void
  @State private var model: PairingModel
  /// Premier calendrier, à nommer ici s'il n'y en a aucun (#396).
  @State private var first: FirstCalendar
  @State private var signIn: AccountLink?
  /// Changement de compte sur place, pas encore abouti.
  @State private var isSwitching = false
  @Environment(AccountSession.self) private var account: AccountSession?

  init(
    secret: PairingSecret, menus: MenusModel, switchAccount: (() -> Void)?, showMenus: @escaping () -> Void,
    close: @escaping () -> Void
  ) {
    self.menus = menus
    self.switchAccount = switchAccount
    self.showMenus = showMenus
    self.close = close
    _model = State(
      initialValue: PairingModel(
        secret: secret, send: { [menus] body in try await menus.pairingRequest(body) }))
    _first = State(initialValue: FirstCalendar(menus: menus))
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
        approved
      case .denied:
        result("Connexion refusée.")
      case .failed(let text):
        result(text)
      }
    }
    .accessibilityIdentifier("pairingForm")
    .navigationTitle("Approuver une connexion")
    .navigationBarTitleDisplayMode(.inline)
    .holdsSheet(when: model.needsAttention)
    .task { await load() }
    .task(id: model.phase) { await model.followDelivery() }
    .onChange(of: model.delivery) { AccessibilityNotification.Announcement(model.approvedText).post() }
    .onChange(of: model.switchMessage) { _, message in
      if let message { AccessibilityNotification.Announcement(message).post() }
    }
    .onChange(of: model.message) { _, message in
      if let message { AccessibilityNotification.Announcement(message).post() }
    }
    .onDisappear { Task { await model.release() } }
    .sheet(item: $signIn, onDismiss: resumeAfterSwitch) { link in
      AccountSignInView(link: link) {
        isSwitching = false
        Task {
          await account?.linkDidFinish()
          await load()
        }
      }
    }
  }

  private func load() async {
    // Relus à chaque prise en charge : le compte a pu changer.
    await first.read()
    await model.claim(calendars: first.calendars)
  }

  private func changeAccount() async {
    guard await model.leaveAccount() else { return }
    if let switchAccount {
      switchAccount()
      return
    }
    model.reset()
    first.reset()
    isSwitching = true
    signIn = account?.makeLink()
    if signIn == nil { resumeAfterSwitch() }
  }

  /// Connexion abandonnée : la demande se relit avec le compte en place.
  private func resumeAfterSwitch() {
    guard isSwitching else { return }
    isSwitching = false
    Task { await load() }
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
          // Nommée, comme dans Connexion utilisateur : l'audit juge illisible une adresse lue seule.
          VStack(alignment: .leading, spacing: 2) {
            Text("Adresse e-mail").font(.footnote).foregroundStyle(.secondary)
            Text(email).fixedSize(horizontal: false, vertical: true)
          }
          .accessibilityElement(children: .combine)
        }
        Button("Changer de compte") { Task { await changeAccount() } }
          .disabled(model.busy)
          .accessibilityIdentifier("pairingSwitchAccount")
        if let message = model.switchMessage {
          Text(message).foregroundStyle(.secondary).accessibilityIdentifier("pairingSwitchMessage")
        }
      }
      Section {
        FirstCalendarFields(first: first, writingNote: PairingModel.writingNote) {
          await first.read()
          model.calendarsRead(first)
        }
        ForEach(first.isCreating ? [] : first.calendars) { calendar in
          Toggle(
            calendar.name,
            isOn: Binding(
              get: { model.rights[calendar.id] != nil }, set: { model.rights[calendar.id] = $0 ? false : nil }))
          if model.rights[calendar.id] != nil, calendar.role == "owner" || calendar.role == "editor" {
            Toggle(
              isOn: Binding(get: { model.rights[calendar.id] == true }, set: { model.rights[calendar.id] = $0 })
            ) {
              Text("Autoriser l’écriture")
              Text(PairingModel.writingNote)
            }
          }
        }
      } header: {
        Text("Calendriers")
      } footer: {
        Text(AgentFavoritesText.note).accessibilityIdentifier("agentsFavoritesNote")
      }
      Section {
        Toggle("J’ai lancé moi-même cette connexion", isOn: $model.confirmed)
          .accessibilityIdentifier("pairingConfirm")
        Button("Autoriser") { Task { await model.approve(with: first) } }
          .bold()
          .disabled(!model.canApprove(with: first))
          .accessibilityIdentifier("pairingApprove")
        Button("Refuser", role: .destructive) { Task { await model.decide(approve: false) } }
          .disabled(model.busy)
          .accessibilityIdentifier("pairingDeny")
      }
      if let message = model.message { Section { Text(message).foregroundStyle(.secondary) } }
    }
  }

  /// Connexion confirmée (#385) : la demande à faire et le chemin des menus, ou ce que la lecture seule permet.
  @ViewBuilder private var approved: some View {
    if let readOnly = model.readOnlyText {
      Section {
        Text(model.approvedText).accessibilityIdentifier("pairingResult")
        Text(readOnly).foregroundStyle(.secondary).accessibilityIdentifier("pairingReadOnly")
        closeButton
      }
    } else if model.delivery == .delivered, model.grantsWriting == true {
      Section {
        Text(model.approvedText).font(.headline).accessibilityIdentifier("pairingResult")
        VStack(alignment: .leading, spacing: Space.s) {
          Text("Demandez-lui maintenant :")
          AgentRequestCopy(title: "Copier la demande", kind: .primary, identifier: "pairingCopyRequest")
          Button(action: showMenus) {
            Text("Voir mes menus").frame(maxWidth: .infinity)
          }
          .kitchenButton(.tonal)
          .accessibilityIdentifier("pairingShowMenus")
        }
        .padding(.vertical, Space.xs)
        closeButton
      }
    } else {
      result(model.approvedText)
    }
  }

  private var closeButton: some View {
    Button("Fermer", action: close).accessibilityIdentifier("pairingClose")
  }

  private func result(_ text: String) -> some View {
    Section {
      Text(text).accessibilityIdentifier("pairingResult")
      closeButton
    }
  }
}

/// Feuille d'une demande ouverte par un lien, présentée par la racine ou par-dessus le navigateur intégré.
struct PairingSheet: View {
  let secret: PairingSecret
  let menus: MenusModel
  let switchAccount: (() -> Void)?
  let showMenus: () -> Void
  let close: () -> Void

  var body: some View {
    NavigationStack {
      PairingView(
        secret: secret, menus: menus, switchAccount: switchAccount, showMenus: showMenus, close: close
      )
      .id(secret)
      // L'accent n'est qu'à 4,4:1 sur le verre de la barre, en sombre. Contraste non audité sur iOS 27 : l'audit y
      // mesure la capsule de verre, pas le texte (`ParcoursesAccessibilityUITests`, exception 1 bis).
      .toolbar { Button("Fermer", action: close).tint(.primary).accessibilityIdentifier("closePairing") }
    }
  }
}

/// Saisie du code court affiché par la page de connexion. La demande s'ouvre ensuite par-dessus « Connexion agents ».
struct PairingCodeEntry: View {
  let onSubmit: (PairingSecret) -> Void
  @State private var text = ""

  var body: some View {
    Form {
      Section {
        TextField("Code à 8 caractères", text: $text)
          .textInputAutocapitalization(.characters)
          .autocorrectionDisabled()
          .font(.title3.monospaced())
          .accessibilityIdentifier("pairingCodeField")
        Button("Continuer") {
          guard let code = AgentConnection.pairingCode(text: text) else { return }
          onSubmit(PairingSecret(claimSecret: nil, code: code))
        }
        .disabled(AgentConnection.pairingCode(text: text) == nil)
        .accessibilityIdentifier("pairingCodeSubmit")
      } footer: {
        Text("Le code est affiché par la page de connexion ouverte par votre agent.")
      }
    }
    .navigationTitle("Saisir un code")
    .navigationBarTitleDisplayMode(.inline)
    .holdsSheet(when: !text.isEmpty)
  }
}

extension PairingSecret: Hashable, Identifiable {
  var id: String { claimSecret ?? code }
}

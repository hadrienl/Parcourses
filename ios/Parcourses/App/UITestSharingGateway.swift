#if DEBUG
  import Foundation

  /// Signalement reçu par la passerelle de test (#173).
  nonisolated struct ContentReportRecord: Sendable, Equatable {
    let kind: ContentReportKind
    let targetId: UUID
    let block: Bool
  }

  /// Tests UI et captures du partage (#87, lot 87.4), Debug seulement : un serveur en mémoire, servi par la vraie
  /// synchro. `PARCOURSES_TEST_SHARING` choisit le scénario de la maquette (personnages : Hadrien propriétaire, Léa et
  /// Tom membres, c.martin@exemple.fr invitée) :
  /// - `owner` : Hadrien, sa liste « Courses de la semaine » partagée avec Léa (peut modifier) et Tom (lecture seule) ;
  /// - `viewer` : Tom, lecteur de cette liste ;
  /// - `invitation` : Léa, une invitation d'Hadrien en attente ;
  /// - `anonymous` : compte anonyme, une liste à soi (« Partager » passe par la connexion) ;
  /// - `demo` : captures App Store (#145). Hadrien, comme `owner`, avec en plus la liste « Courses de samedi », son
  ///   catalogue, trois magasins proches et l'instantané appris du Supermarché des Halles (`UITestDemoData`).
  ///
  /// `PARCOURSES_TEST_PENDING_SWITCH=1` : changement de compte interrompu (drapeau `account.switch` posé), rejoué au
  /// lancement vers le compte du scénario (#129).
  ///
  /// `PARCOURSES_TEST_PENDING_DELETION` : suppression du compte interrompue, reprise au lancement (#248). `offline`,
  /// abandonnée faute de réseau ; `doubt`, issue impossible à confirmer ; `done`, compte déjà supprimé du serveur.
  actor UITestSharingGateway: RemoteGateway {
    static let variable = "PARCOURSES_TEST_SHARING"
    static let pendingSwitchVariable = "PARCOURSES_TEST_PENDING_SWITCH"
    static let pendingDeletionVariable = "PARCOURSES_TEST_PENDING_DELETION"

    nonisolated enum Scenario: String {
      case owner, viewer, invitation, anonymous, demo
    }

    static let hadrien = UUID(uuidString: "11111111-1111-4111-8111-111111111111") ?? UUID()
    static let lea = UUID(uuidString: "22222222-2222-4222-8222-222222222222") ?? UUID()
    static let tom = UUID(uuidString: "33333333-3333-4333-8333-333333333333") ?? UUID()
    static let listId = UUID(uuidString: "44444444-4444-4444-8444-444444444444") ?? UUID()
    static let invitationId = UUID(uuidString: "55555555-5555-4555-8555-555555555555") ?? UUID()
    /// Produit du catalogue proposé en suggestion, signalable (#173).
    static let catalogProductId = UUID(uuidString: "99999999-9999-4999-8999-999999999999") ?? UUID()
    /// `PARCOURSES_TEST_REPORT_ERROR` : erreur renvoyée par `report-content` et `block_user` (`report_limit`…, ou
    /// `offline` pour une absence de réponse).
    static let reportErrorVariable = "PARCOURSES_TEST_REPORT_ERROR"
    /// Jeton du lien de test (`https://<hôte>/i/#…`, ou `parcourses://invitation#…` sans hôte).
    static let token = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_AbCde"
    /// Lien de la même invitation, envoyé à l'adresse du compte : la carte s'ouvre signalable (#173).
    static let matchingToken = "MaTcHiNgToKeNmAtChInGtOkEn0123456789-_AbCde"
    /// `PARCOURSES_TEST_SECOND_LIST=1` (scénario `viewer`) : Hadrien partage aussi « Apéro » avec Tom (#173 §6.3).
    static let secondListVariable = "PARCOURSES_TEST_SECOND_LIST"
    static let secondListId = UUID(uuidString: "77777777-7777-4777-8777-777777777777") ?? UUID()

    private let scenario: Scenario
    private let me: UUID
    private let start = Date.now.addingTimeInterval(-3600)
    private var lists: [ListRow] = []
    private var items: [UUID: ListItemRow] = [:]
    private var members: [ListMemberRow] = []
    private var invitations: [PendingInvitation] = []
    private var invitationPending: Bool
    private var signedOut = false
    private var agentTokenCreated = false
    /// Calendriers créés pendant le test (`PARCOURSES_TEST_MENUS=empty`, #396).
    private var createdCalendars: [[String: String]] = []
    private var pairingFailed = false
    /// `PARCOURSES_TEST_MENU_AGENTS` (#385) : calendrier sans plat, et ses agents. `none`, `ask`, `readOnly`, `token` ;
    /// `grant-error`, écriture refusée ; `unknown`, serveur sans le champ `agents`.
    private var menuAgents = ProcessInfo.processInfo.environment["PARCOURSES_TEST_MENU_AGENTS"]
    /// `PARCOURSES_TEST_FAVORITES_FAILURE` (#235) : `limit`, ajout refusé, 200 favoris ; `network`, ajout sans réseau ;
    /// `reread`, écriture réussie puis plus aucune relecture.
    static let favoritesFailureVariable = "PARCOURSES_TEST_FAVORITES_FAILURE"
    private let favoritesFailure = ProcessInfo.processInfo.environment[favoritesFailureVariable]
    private var rereadFails = false
    /// `PARCOURSES_TEST_SLOW_MENUS` (#235) : relecture des menus sans réponse avant 60 s, `always` dès la première,
    /// `reread` après la première.
    static let slowMenusVariable = "PARCOURSES_TEST_SLOW_MENUS"
    private var snapshotsServed = 0
    /// Premier partage lent de `two-calendars` déjà demandé (#368).
    private var slowSharingServed = false
    /// Spaghetti bolognaise en favori (#235) : la copie, tant que le cœur reste plein. `PARCOURSES_TEST_FAVORITES`
    /// la pose d'emblée (audit de la grille des favoris).
    private var favoriteRecipe: [String: Any]? =
      ProcessInfo.processInfo.environment["PARCOURSES_TEST_FAVORITES"] == nil
      ? nil : UITestSharingGateway.spaghetti(timed: false, changed: false)
    static let menusFavoriteId = "99999999-9999-4999-8999-999999999999"
    /// Prénom modifié depuis Connexion utilisateur : relu à chaque retour sur l'onglet, comme sur le vrai serveur.
    private var editedName: String?
    /// Adresse liée pendant le test.
    private var linkedEmail: String?
    /// Signalements reçus (#173), et comptes bloqués par moi.
    private(set) var reports: [ContentReportRecord] = []
    private var blocked: Set<UUID> = []
    /// Erreur imposée à `report-content` et `block_user` (`PARCOURSES_TEST_REPORT_ERROR`, ou tests unitaires).
    private let reportError: String?
    /// `menusSharingVariable`.
    private let menusSharingMode: String?

    /// `nil` hors scénario de partage.
    static func fromEnvironment() -> UITestSharingGateway? {
      guard let raw = ProcessInfo.processInfo.environment[variable], let scenario = Scenario(rawValue: raw) else {
        return nil
      }
      // Rien d'un lancement précédent : curseurs et nature du compte repartent de zéro.
      UserDefaultsSyncCursors().removeAll()
      ReportedProducts().removeAll()
      UserDefaultsAccountKindStore().clear()
      if scenario != .anonymous { UserDefaultsAccountKindStore().save(.email) }
      // Ni déconnexion ni changement de compte laissés en plan par un test interrompu (#129).
      UserDefaultsAccountSignOutFlagStore().clear()
      let switchFlags = UserDefaultsAccountSwitchFlagStore()
      if ProcessInfo.processInfo.environment[pendingSwitchVariable] == "1" {
        switchFlags.save()
      } else {
        switchFlags.clear()
      }
      // Recettes de liste (#181) : jamais celles d'un lancement précédent.
      if ProcessInfo.processInfo.environment[listRecipesVariable] != nil {
        let defaults = UserDefaults.standard
        for key in defaults.dictionaryRepresentation().keys where key.hasPrefix(ListRecipesStore.prefix) {
          defaults.removeObject(forKey: key)
        }
      }
      let cleared = ["fresh", "empty", "timers", "timers-short", "two-calendars", "illustrated-week", "same-day"]
      if cleared.contains(ProcessInfo.processInfo.environment[menusVariable] ?? "") {
        let defaults = UserDefaults.standard
        for key in defaults.dictionaryRepresentation().keys where key.hasPrefix("menus.") {
          defaults.removeObject(forKey: key)
        }
      }
      let gateway = UITestSharingGateway(scenario: scenario)
      let deletionFlags = UserDefaultsAccountDeletionFlagStore()
      if let deletion = ProcessInfo.processInfo.environment[pendingDeletionVariable] {
        deletionFlags.save(
          AccountDeletionFlag(
            accountId: gateway.me, phase: deletion == "done" ? .serverDeleted : .requested,
            rpcAttempted: deletion == "doubt", accountKind: .email))
      } else {
        deletionFlags.clear()
      }
      return gateway
    }

    init(
      scenario: Scenario, reportError: String? = ProcessInfo.processInfo.environment[reportErrorVariable],
      secondList: Bool = ProcessInfo.processInfo.environment[secondListVariable] == "1",
      menusSharing: String? = ProcessInfo.processInfo.environment[menusSharingVariable]
    ) {
      self.scenario = scenario
      self.reportError = reportError
      menusSharingMode = menusSharing
      switch scenario {
      case .owner, .anonymous, .demo: me = Self.hadrien
      case .viewer: me = Self.tom
      case .invitation: me = Self.lea
      }
      invitationPending = scenario == .invitation
      let created = start
      if scenario != .invitation {
        lists = [
          ListRow(
            id: Self.listId, ownerId: Self.hadrien, name: "Courses de la semaine", createdAt: created,
            updatedAt: created)
        ]
        let labels: [(String, String?, UUID, Bool)] = [
          ("Tomates", "6", Self.hadrien, false), ("Basilic", "1", Self.hadrien, false),
          ("Lait entier", "2", Self.hadrien, false), ("Beurre doux", "1", Self.lea, false),
          ("Comté", "200 g", Self.lea, true), ("Pâtes", "1", Self.hadrien, false),
        ]
        for (index, entry) in labels.enumerated() {
          let id = UUID(uuidString: String(format: "66666666-6666-4666-8666-%012d", index)) ?? UUID()
          let at = Date.now.addingTimeInterval(scenario == .anonymous ? -600 : -120 - Double(10 * (6 - index)))
          items[id] = ListItemRow(
            id: id, listId: Self.listId, productId: nil, label: entry.0, quantity: entry.1,
            checkedAt: entry.3 ? at : nil, createdAt: created,
            updatedAt: entry.2 == Self.lea ? .now.addingTimeInterval(-120) : at,
            updatedBy: scenario == .anonymous ? Self.hadrien : entry.2)
        }
      }
      if scenario == .demo {
        let (list, rows) = Self.demoList(start: start)
        lists.append(list)
        for row in rows { items[row.id] = row }
      }
      if scenario == .owner || scenario == .viewer || scenario == .demo {
        members = [
          ListMemberRow(
            listId: Self.listId, userId: Self.lea, role: "editor", addedBy: Self.hadrien,
            createdAt: created.addingTimeInterval(60), updatedAt: created),
          ListMemberRow(
            listId: Self.listId, userId: Self.tom, role: "viewer", addedBy: Self.hadrien,
            createdAt: created.addingTimeInterval(120), updatedAt: created),
        ]
        invitations = [
          PendingInvitation(
            id: Self.invitationId, email: "c.martin@exemple.fr", role: .editor, createdAt: created,
            expiresAt: .now.addingTimeInterval(7 * 86_400 - 60), sentCount: 1, expired: false)
        ]
      }
      if scenario == .viewer && secondList {
        lists.append(
          ListRow(id: Self.secondListId, ownerId: Self.hadrien, name: "Apéro", createdAt: created, updatedAt: created))
        members.append(
          ListMemberRow(
            listId: Self.secondListId, userId: Self.tom, role: "viewer", addedBy: Self.hadrien,
            createdAt: created.addingTimeInterval(120), updatedAt: created))
      }
    }

    /// Scénario `demo` : la liste à soi des captures, saisie dans le désordre il y a une heure.
    private static func demoList(start: Date) -> (ListRow, [ListItemRow]) {
      let created = start.addingTimeInterval(-600)
      let list = ListRow(
        id: UITestDemoData.listId, ownerId: hadrien, name: UITestDemoData.listName, createdAt: created,
        updatedAt: created)
      let rows = UITestDemoData.articles.enumerated().map { offset, article in
        let at = created.addingTimeInterval(Double(10 * offset))
        return ListItemRow(
          id: article.itemId, listId: UITestDemoData.listId, productId: article.productId, label: article.label,
          quantity: article.quantity, checkedAt: nil, createdAt: at, updatedAt: at, updatedBy: hadrien)
      }
      return (list, rows)
    }

    private func names() -> [UUID: String] {
      var names = [Self.hadrien: "Hadrien", Self.lea: "Léa", Self.tom: "Tom"]
      if let editedName { names[me] = editedName }
      return names
    }

    // MARK: - Session

    func ensureSession(captchaToken: String?) async throws -> UUID { me }
    func currentAccountId() async throws -> UUID {
      if ProcessInfo.processInfo.environment[Self.menusVariable] == "timers-offline" { throw RemoteError.network }
      return me
    }

    // MARK: - Menus (#184)

    /// `PARCOURSES_TEST_MENUS` : un calendrier avec « Spaghetti bolognaise » (3 ingrédients, 3 étapes, 35 min) servi
    /// aujourd'hui, et « Gratin de courgettes » (prêt, 20 + 30 min) demain (#202, lot 3). `fresh` efface d'abord les
    /// menus et les coches gardés sur l'appareil ; `keep` les garde (relance) ; `empty` : aucun calendrier.
    /// `same-day` (#392) : les deux plats aujourd'hui, coches effacées comme `fresh`.
    /// `illustrated-week` (#371) : cinq plats du lundi au vendredi de la semaine prochaine, la recette
    /// illustrée d'abord, pour des captures identiques quel que soit le jour.
    static let menusVariable = "PARCOURSES_TEST_MENUS"
    static let menusCalendarId = UUID(uuidString: "66666666-6666-4666-8666-666666666666") ?? UUID()
    /// `two-calendars` (#368) : second calendrier, dont le partage répond aussitôt ; celui du premier prend 30 s
    /// la première fois, le temps de changer de calendrier sur une CI lente.
    static let secondCalendarId = UUID(uuidString: "66666666-6666-4666-8666-666666666667") ?? UUID()
    static let menusEntryId = UUID(uuidString: "77777777-7777-4777-8777-777777777777") ?? UUID()
    static let menusTomorrowEntryId = UUID(uuidString: "77777777-7777-4777-8777-777777777778") ?? UUID()

    /// `PARCOURSES_TEST_MENUS_SHARING` (#312) : les membres se lisent une fois (Léa), puis plus ; inviter et retirer
    /// l'accès échouent toujours. Signalement et blocage (#173) : `members`, mon calendrier partagé avec Léa, où inviter
    /// réussit, en 12 s pour `slowInvitee`, le temps d'ouvrir une alerte sur une CI lente (#375) ; `shared`,
    /// celui d'Hadrien, partagé avec moi ; `invitation`, une invitation d'Hadrien en attente dans les menus.
    static let menusSharingVariable = "PARCOURSES_TEST_MENUS_SHARING"
    static let menusInvitationId = UUID(uuidString: "55555555-5555-4555-8555-555555555556") ?? UUID()
    static let slowInvitee = "lent@exemple.fr"
    private var menusSharingReads = 0

    private func menusSharing(_ action: String) throws -> Data? {
      guard let menusSharingMode, ["sharing", "invite", "member_remove"].contains(action) else { return nil }
      if menusSharingMode != "1" {
        guard action == "sharing" else { throw RemoteError.network }
        let isMember = !blocked.contains(Self.lea)
        return try JSONSerialization.data(withJSONObject: [
          "members": isMember ? [["user_id": Self.lea.uuidString, "name": "Léa", "role": "editor"]] : [],
          "owner_id": Self.hadrien.uuidString, "owner_name": "Hadrien",
        ])
      }
      if action == "sharing" { menusSharingReads += 1 }
      guard action == "sharing", menusSharingReads == 1 else { throw RemoteError.network }
      return try JSONSerialization.data(withJSONObject: [
        "members": [["user_id": Self.lea.uuidString, "name": "Léa", "role": "editor"]]
      ])
    }

    /// Adresse factice : « Connecter un agent » (#158, lot 1) n'apparaît qu'avec une adresse MCP.
    func menusEndpoint() async -> URL? {
      ProcessInfo.processInfo.environment[Self.menusVariable] == nil
        ? nil : URL(string: "https://parcourses.test/functions/v1/menus-mcp")
    }

    /// Approbation d'une connexion (#158, lot 2) : une demande fictive, acceptée.
    func pairingRequest(_ body: Data) async throws -> Data {
      let request = try JSONSerialization.jsonObject(with: body) as? [String: Any]
      switch request?["action"] as? String {
      case "claim":
        // Prise en charge refusée avec ce code (#335) : `account_required`, `not_found`.
        if let code = ProcessInfo.processInfo.environment["PARCOURSES_TEST_PAIRING_REFUSAL"] {
          return try JSONSerialization.data(withJSONObject: ["error": code])
        }
        return try JSONSerialization.data(withJSONObject: [
          "attempt_id": "11111111-1111-4111-8111-111111111111", "client_name": "Claude",
          "redirect_host": "claude.ai", "scope": "email", "already_consented": false, "grants": [],
        ])
      case "decide":
        // Décision enregistrée, réponse perdue (#340).
        if ProcessInfo.processInfo.environment["PARCOURSES_TEST_PAIRING_ANSWER_LOST"] != nil {
          throw RemoteError.network
        }
        // Premier accord jamais arrivé (#396) : le second passe.
        if ProcessInfo.processInfo.environment["PARCOURSES_TEST_PAIRING_FAILS_ONCE"] != nil, !pairingFailed {
          pairingFailed = true
          throw RemoteError.network
        }
        // Calendrier créé pendant l'approbation (#396) : lui seul est partagé.
        if let created = createdCalendars.first?["id"], request?["decision"] as? String == "approve" {
          let shared = (request?["calendars"] as? [[String: Any]])?.compactMap { $0["id"] as? String }
          guard createdCalendars.count == 1, shared == [created.lowercased()] else {
            return try JSONSerialization.data(withJSONObject: ["error": "calendar_access_denied"])
          }
        }
        let state = request?["decision"] as? String == "deny" ? "denied" : "approved"
        return try JSONSerialization.data(withJSONObject: ["state": state, "client_id": "test-agent"])
      case "status":
        // Connexion jamais confirmée si `PARCOURSES_TEST_PAIRING_LOST` est posée (#335).
        let isLost = ProcessInfo.processInfo.environment["PARCOURSES_TEST_PAIRING_LOST"] != nil
        return try JSONSerialization.data(withJSONObject: isLost ? ["error": "not_found"] : ["state": "delivered"])
      default:
        return try JSONSerialization.data(withJSONObject: ["ok": true])
      }
    }

    func menuImageData(path: String, account: UUID) async throws -> Data {
      let isWeek = ProcessInfo.processInfo.environment[Self.menusVariable] == "illustrated-week"
      guard account == me, IllustratedDemoSwitch.isActive || isWeek else {
        throw RemoteError.forbidden
      }
      let files = [
        "c020622f8a3aeb8a33af67e782c9fd806658f16429e64548088f275de5a48bd2": "demo-plat",
        "3638d6aed5a6376939b05b1bb7e0189c2a7696bc6a211976601040d286eba556": "demo-cuisson",
      ]
      let hash = path.split(separator: "/").dropFirst().first.map(String.init) ?? ""
      if hash == "130e5cdd4c6b0cdf8d84012588b805c67bb5a9884211b67e3311d50f998a96c7",
        let url = Bundle.main.url(forResource: "cherry-tomato", withExtension: "webp", subdirectory: "256")
      {
        return try Data(contentsOf: url)
      }
      guard let name = files[hash], let url = Bundle.main.url(forResource: name, withExtension: "webp") else {
        throw RemoteError.forbidden
      }
      return try Data(contentsOf: url)
    }

    func menusRequest(action: String, arguments: Data) async throws -> Data {
      // Démonstration mémorisée (#182) : lancée depuis l'icône, sans variable d'environnement.
      let variant =
        IllustratedDemoSwitch.isActive
        ? "illustrated"
        : ProcessInfo.processInfo.environment[Self.menusVariable] ?? (menusSharingMode == nil ? nil : "fresh")
      if rereadFails, action == "snapshot" || action == "agent_grants" { throw RemoteError.network }
      // Aucun agent connecté : la page « Connexion agents » l'affiche.
      if variant != nil, action == "agent_grants" {
        // Claude déjà connecté, ou agents illisibles, au retour du navigateur (#407).
        switch ProcessInfo.processInfo.environment["PARCOURSES_TEST_CLAUDE_GRANT"] {
        case "connected":
          let claude = ["client_id": "test-claude", "client_name": "Claude", "kind": "oauth"]
          return try JSONSerialization.data(withJSONObject: ["grants": [claude]])
        case "unreadable": throw RemoteError.network
        default: break
        }
        let grants =
          agentTokenCreated
          ? [
            [
              "client_id": "pat:test", "client_name": "Codex", "kind": "token", "hint": "pcs_aaaa…",
              "expires_at": "2027-03-18T10:00:00Z",
            ]
          ] : []
        return try JSONSerialization.data(withJSONObject: ["grants": grants])
      }
      if variant == "token", action == "agent_revoke" {
        agentTokenCreated = false
        return try JSONSerialization.data(withJSONObject: ["ok": true])
      }
      if variant == "empty", action == "calendar_create" {
        let args = try JSONSerialization.jsonObject(with: arguments) as? [String: Any]
        guard let name = args?["name"] as? String, !name.isEmpty else { throw RemoteError.unexpected }
        let id = UUID().uuidString
        createdCalendars.append(["id": id, "name": name, "role": "owner"])
        return try JSONSerialization.data(withJSONObject: ["calendar_id": id])
      }
      if variant == "token" || variant == "empty", action == "token_create" {
        let args = try JSONSerialization.jsonObject(with: arguments) as? [String: Any]
        guard args?["days"] as? Int == 90, args?["read_favorites"] == nil,
          let calendars = args?["calendars"] as? [[String: Any]], calendars.count == 1,
          // Écriture cochée d'avance pour le premier calendrier, éteinte pour un calendrier existant (#396).
          calendars[0]["writable"] as? Bool == (variant == "empty")
        else { throw RemoteError.unexpected }
        agentTokenCreated = true
        return try JSONSerialization.data(withJSONObject: ["token": "pcs_" + String(repeating: "a", count: 43)])
      }
      // Favoris (#235) : le cœur de la recette ajoute la copie au carnet, puis la retire.
      if variant != nil, action == "favorite_add" || action == "favorite_remove" {
        let args = try JSONSerialization.jsonObject(with: arguments) as? [String: Any]
        if action == "favorite_add" {
          guard args?["entry_id"] as? String == Self.menusEntryId.uuidString, args?["expected_revision"] is Int
          else { throw RemoteError.unexpected }
          if favoritesFailure == "limit" { throw RemoteError.constraint(code: MenuFavorite.limitCode) }
          if favoritesFailure == "network" { throw RemoteError.network }
          rereadFails = favoritesFailure == "reread"
          favoriteRecipe = Self.spaghetti(timed: false, changed: false)
        } else {
          guard args?["favorite_id"] as? String == Self.menusFavoriteId else { throw RemoteError.unexpected }
          favoriteRecipe = nil
        }
        return try JSONSerialization.data(withJSONObject: ["favorite_id": Self.menusFavoriteId])
      }
      if menuAgents != nil, action == "agent_grant" {
        let args = try JSONSerialization.jsonObject(with: arguments) as? [String: Any]
        let calendars = args?["calendars"] as? [[String: Any]]
        guard menuAgents == "readOnly", args?["client_id"] as? String == "test-agent", calendars?.count == 1,
          calendars?.first?["writable"] as? Bool == true
        else { throw RemoteError.network }
        menuAgents = "ask"
        return Data("{}".utf8)
      }
      if variant == "generate", action == "shopping_generate" {
        let id = UUID()
        lists.append(ListRow(id: id, ownerId: me, name: "Courses générées", createdAt: .now, updatedAt: .now))
        return try JSONSerialization.data(withJSONObject: ["list_id": id.uuidString])
      }
      if variant != nil, menusSharingMode == "members", action == "invite" {
        let args = try JSONSerialization.jsonObject(with: arguments) as? [String: Any]
        if args?["email"] as? String == Self.slowInvitee { try await Task.sleep(for: .seconds(12)) }
        return try JSONSerialization.data(withJSONObject: [
          "calendar_id": Self.menusCalendarId.uuidString, "sent": true,
        ])
      }
      if variant != nil, let answer = try menusSharing(action) { return answer }
      if variant == "generate-error", action == "shopping_generate" { throw RemoteError.network }
      if variant == "two-calendars", action == "sharing" || action == "member_remove" {
        let args = try JSONSerialization.jsonObject(with: arguments) as? [String: Any]
        let isSecond = args?["calendar_id"] as? String == Self.secondCalendarId.uuidString
        if action == "member_remove" {
          guard isSecond, args?["user_id"] as? String == "bob" else { throw RemoteError.unexpected }
          return try JSONSerialization.data(withJSONObject: ["calendar_id": Self.secondCalendarId.uuidString])
        }
        if !isSecond, !slowSharingServed {
          slowSharingServed = true
          try await Task.sleep(for: .seconds(30))
        }
        let member =
          isSecond
          ? ["user_id": "bob", "name": "Bob", "role": "viewer"]
          : ["user_id": "alice", "name": "Alice", "role": "editor"]
        return try JSONSerialization.data(withJSONObject: ["members": [member]])
      }
      guard variant != nil, action == "snapshot" else {
        throw RemoteError.unexpected
      }
      if variant == "timers-offline" { throw RemoteError.network }
      snapshotsServed += 1
      let slow = ProcessInfo.processInfo.environment[Self.slowMenusVariable]
      if slow == "always" || (slow == "reread" && snapshotsServed > 1) { try await Task.sleep(for: .seconds(60)) }
      guard variant != "empty" else {
        return try JSONSerialization.data(withJSONObject: [
          "calendars": createdCalendars, "entries": [], "batches": [], "invitations": [],
        ])
      }
      // `timers-changed` : un proche a changé les parts et la deuxième étape pendant la cuisson (#229).
      let changed = variant == "timers-changed"
      let timed = variant == "timers" || changed
      // `timers-short` : 15 et 40 secondes, pour voir sonner une alarme (#308).
      let short = variant == "timers-short"
      let day = Date.ISO8601FormatStyle(timeZone: .current).year().month().day()
      let tomorrow = Calendar.current.date(byAdding: .day, value: 1, to: .now) ?? .now
      var snapshot: [String: Any] = [
        "calendars": [["id": Self.menusCalendarId.uuidString, "name": "Menus du foyer", "role": "owner"]],
        "entries": [
          [
            "id": Self.menusEntryId.uuidString, "calendar_id": Self.menusCalendarId.uuidString,
            "date": Date.now.formatted(day), "position": 0,
            "servings": changed ? 4 : 2, "ready": false,
            "shopping_outdated": false, "revision": changed ? 2 : 1,
            "recipe": Self.spaghetti(timed: timed, changed: changed, short: short),
          ].merging(favoriteRecipe == nil ? [:] : ["favorite_id": Self.menusFavoriteId]) { $1 },
          [
            "id": Self.menusTomorrowEntryId.uuidString, "calendar_id": Self.menusCalendarId.uuidString,
            "date": (variant == "same-day" ? Date.now : tomorrow).formatted(day),
            "position": variant == "same-day" ? 1 : 0,
            "servings": 4, "ready": true,
            "shopping_outdated": false, "revision": 1,
            "recipe": [
              "name": "Gratin de courgettes", "prepTime": "PT20M", "cookTime": "PT30M",
              "recipeIngredient": [
                ["name": "Courgettes", "value": 250, "unitCode": "GRM"],
                ["name": "Emmental râpé", "value": 30, "unitCode": "GRM"],
                ["name": "Œufs", "value": 1, "unitCode": "C62"],
              ],
              "recipeInstructions": [
                ["text": "Couper les courgettes en rondelles."],
                ["text": "Battre les œufs, ajouter l'emmental."],
                ["text": "Enfourner 30 minutes à 180 °C."],
              ],
            ],
          ],
        ],
        // Liste « Courses de la semaine » rattachée à un lot quand ses recettes sont servies (#181).
        "batches": ProcessInfo.processInfo.environment[Self.listRecipesVariable] == nil
          ? []
          : [
            [
              "id": "88888888-8888-4888-8888-888888888888", "calendar_id": Self.menusCalendarId.uuidString,
              "list_id": Self.listId.uuidString, "start_date": Self.day(0), "end_date": Self.day(6),
            ]
          ],
        "invitations": [],
        "favorites": favoriteRecipe.map { recipe in
          [
            ["id": Self.menusFavoriteId, "recipe": recipe, "servings": 2, "created_at": "2026-12-20T10:00:00+00:00"]
          ]
        } ?? [],
      ]
      if let menuAgents {
        snapshot["entries"] = []
        let agent: [String: Any] = [
          "client_id": menuAgents == "token" ? "pat:test" : "test-agent", "name": "Claude",
          "kind": menuAgents == "token" ? "token" : "oauth",
          "calendars": [["id": Self.menusCalendarId.uuidString.lowercased(), "writable": menuAgents == "ask"]],
        ]
        if menuAgents != "unknown" { snapshot["agents"] = menuAgents == "none" ? [] : [agent] }
      }
      if variant == "two-calendars" {
        snapshot["calendars"] = [
          ["id": Self.menusCalendarId.uuidString, "name": "Menus du foyer", "role": "owner"],
          ["id": Self.secondCalendarId.uuidString, "name": "Vacances", "role": "owner"],
        ]
      }
      if variant == "illustrated" || variant == "illustrated-week",
        var entries = snapshot["entries"] as? [[String: Any]]
      {
        entries[0]["recipe"] = [
          "name": "Spaghetti aux tomates cerises et au basilic", "prepTime": "PT5M", "cookTime": "PT20M",
          "image": [
            "identifier": "sha256:c020622f8a3aeb8a33af67e782c9fd806658f16429e64548088f275de5a48bd2", "width": 960,
            "height": 640,
            "creditText": "Exemple généré pour Parcourses", "caption": "Spaghetti aux tomates cerises et au basilic",
          ],
          "recipeIngredient": [
            ["name": "Spaghetti", "value": 100, "unitCode": "GRM"],
            [
              "name": "Tomates cerises", "value": 150, "unitCode": "GRM",
              "image": [
                "identifier": "sha256:130e5cdd4c6b0cdf8d84012588b805c67bb5a9884211b67e3311d50f998a96c7", "width": 256,
                "height": 256, "creditText": "Exemple généré pour Parcourses", "caption": "Tomates cerises",
              ],
            ],
            ["name": "Ail", "value": 1, "unitCode": "C62"],
            ["name": "Huile d’olive", "value": 10, "unitCode": "MLT"],
            ["name": "Basilic", "value": 5, "unitCode": "GRM"],
          ],
          "recipeInstructions": [
            [
              // Durée écrite pour les captures : c'est le texte qui lance le minuteur, jamais `timeRequired`.
              "text": "Faites revenir l’ail dans l’huile. Ajoutez les tomates coupées en deux et laissez cuire"
                + (variant == "illustrated-week" ? " 15 min." : "."),
              "timeRequired": "PT15M", "ingredientRefs": [1, 2, 3],
              "image": [
                "identifier": "sha256:3638d6aed5a6376939b05b1bb7e0189c2a7696bc6a211976601040d286eba556", "width": 960,
                "height": 640,
                "creditText": "Exemple généré pour Parcourses", "caption": "Tomates cerises fondantes dans la poêle",
              ],
            ],
            [
              "text": "Faites cuire les spaghetti puis mélangez-les aux tomates.", "timeRequired": "PT10M",
              "ingredientRefs": [0],
            ],
            ["text": "Ajoutez les feuilles de basilic et servez.", "ingredientRefs": [4]],
          ],
        ]
        if variant == "illustrated-week" {
          let monday = Self.daysToNextMonday
          for index in entries.indices { entries[index]["date"] = Self.day(monday + index) }
          entries += Self.weekDishes(from: monday + entries.count)
        }
        snapshot["entries"] = entries
      }
      moderateMenus(&snapshot)
      return try JSONSerialization.data(withJSONObject: snapshot)
    }

    /// Jours jusqu'au lundi de la semaine prochaine : 7 un lundi, 1 un dimanche.
    private static var daysToNextMonday: Int {
      let days = (9 - Calendar.current.component(.weekday, from: .now)) % 7
      return days == 0 ? 7 : days
    }

    /// Plats de trois jours de suite, pour la semaine des captures (#371).
    private static func weekDishes(from offset: Int) -> [[String: Any]] {
      let dishes = [
        ("Soupe de potiron", ["Potiron", "Oignons", "Crème fraîche"]),
        ("Curry de pois chiches", ["Lait de coco", "Riz"]),
        ("Salade de tomates", ["Tomates", "Basilic"]),
      ]
      return dishes.enumerated().map { index, dish in
        [
          "id": String(format: "77777777-7777-4777-8777-%012d", index), "calendar_id": menusCalendarId.uuidString,
          "date": day(offset + index), "position": 0, "servings": 4, "ready": false,
          "shopping_outdated": false, "revision": 1,
          "recipe": [
            "name": dish.0, "prepTime": "PT15M", "cookTime": "PT20M",
            "recipeIngredient": dish.1.map { ["name": $0, "value": 200, "unitCode": "GRM"] as [String: Any] },
            "recipeInstructions": [["text": "Préparer, cuire et servir."]],
          ] as [String: Any],
        ]
      }
    }

    /// Calendrier ou invitation d'Hadrien (#173), jusqu'à son blocage.
    private func moderateMenus(_ snapshot: inout [String: Any]) {
      let isBlocked = blocked.contains(Self.hadrien)
      switch menusSharingMode {
      case "shared" where isBlocked:
        for key in ["calendars", "entries", "batches"] { snapshot[key] = [] as [Any] }
      case "shared":
        snapshot["calendars"] = [
          [
            "id": Self.menusCalendarId.uuidString, "name": "Menus du foyer", "role": "editor",
            "owner_id": Self.hadrien.uuidString,
          ]
        ]
      case "invitation" where !isBlocked:
        snapshot["invitations"] = [
          [
            "id": Self.menusInvitationId.uuidString, "name": "Repas de famille", "role": "editor",
            "owner_id": Self.hadrien.uuidString, "owner_name": "Hadrien",
          ]
        ]
      default: break
      }
    }

    private func isPending(_ invitation: UUID) -> Bool {
      if invitation == Self.menusInvitationId {
        return menusSharingMode == "invitation" && !blocked.contains(Self.hadrien)
      }
      return invitationPending && invitation == Self.invitationId
    }

    /// « Spaghetti bolognaise » : 3 ingrédients, 3 étapes, 35 min ; minutées avec `timers`, changées avec
    /// `timers-changed` (#229).
    private static func spaghetti(timed: Bool, changed: Bool, short: Bool = false) -> [String: Any] {
      [
        "name": "Spaghetti bolognaise", "prepTime": "PT15M", "cookTime": "PT20M",
        "recipeIngredient": [
          ["name": "Bœuf haché", "value": 250, "unitCode": "GRM"],
          ["name": "Tomates concassées", "value": 400, "unitCode": "GRM"],
          ["name": "Spaghetti", "value": 200, "unitCode": "GRM"],
        ],
        "recipeInstructions": [
          [
            "text": short
              ? "Faire dorer 15 s." : timed ? "Faire dorer le bœuf haché 45 min." : "Faire dorer le bœuf haché."
          ],
          [
            "text": short
              ? "Laisser mijoter 40 s."
              : timed ? "Laisser mijoter \(changed ? 12 : 10) min." : "Ajouter les tomates et laisser mijoter."
          ],
          ["text": "Cuire les spaghetti et servir."],
        ],
      ]
    }

    // MARK: - Recettes de la liste (#181)

    /// `PARCOURSES_TEST_LIST_RECIPES` : `served`, les recettes des articles de « Courses de la semaine » (tomates dans la
    /// ratatouille et la salade niçoise, basilic dans la ratatouille, comté coché dans le gratin) ; `offline`, aucune
    /// réponse (hors connexion).
    static let listRecipesVariable = "PARCOURSES_TEST_LIST_RECIPES"

    private static func day(_ offset: Int) -> String {
      Date.now.addingTimeInterval(Double(offset) * 86_400)
        .formatted(Date.ISO8601FormatStyle(timeZone: .current).year().month().day())
    }

    private static func itemId(_ index: Int) -> String {
      String(format: "66666666-6666-4666-8666-%012d", index)
    }

    func listRecipes(listId: UUID) async throws -> Data {
      guard ProcessInfo.processInfo.environment[Self.listRecipesVariable] == "served", listId == Self.listId else {
        throw RemoteError.network
      }
      let ratatouille = "99999999-9999-4999-8999-000000000001"
      let salad = "99999999-9999-4999-8999-000000000002"
      let gratin = "99999999-9999-4999-8999-000000000003"
      let pieces = { (name: String, value: Double) -> [String: Any] in
        ["name": name, "value": value, "unitCode": "C62"]
      }
      let grams = { (name: String, value: Double) -> [String: Any] in
        ["name": name, "value": value, "unitCode": "GRM"]
      }
      let response: [String: Any] = [
        "list_id": Self.listId.uuidString.lowercased(),
        "recipes": [
          [
            "entry_id": ratatouille, "date": Self.day(1), "position": 0, "servings": 4, "revision": 2,
            "recipe": [
              "name": "Ratatouille",
              "recipeIngredient": [
                grams("Courgettes", 150), pieces("Tomates", 1), pieces("Basilic", 0.25), grams("Poivron", 50),
              ],
              "recipeInstructions": [
                ["text": "Couper les tomates en dés de 2 cm, garder le jus."],
                ["text": "Faire revenir l’oignon et l’ail dans l’huile d’olive."],
                ["text": "Ajouter courgettes et poivron, puis les tomates ; mijoter à couvert 40 min."],
              ],
            ],
          ],
          [
            "entry_id": salad, "date": Self.day(3), "position": 0, "servings": 2, "revision": 1,
            "recipe": [
              "name": "Salade niçoise",
              "recipeIngredient": [pieces("Tomates", 1), grams("Thon", 70), pieces("Œufs", 1)],
              "recipeInstructions": [["text": "Couper les tomates en quartiers."], ["text": "Dresser."]],
            ],
          ],
          [
            "entry_id": gratin, "date": Self.day(4), "position": 1, "servings": 2, "revision": 1,
            "recipe": [
              "name": "Gratin dauphinois",
              "recipeIngredient": [grams("Pommes de terre", 400), grams("Comté", 100)],
              "recipeInstructions": [["text": "Trancher, couvrir de crème et de comté, cuire 1 h."]],
            ],
          ],
        ],
        "uses": [
          [
            "item_id": Self.itemId(0), "entry_id": ratatouille, "ingredient_indexes": [1], "amount": 4,
            "unit": "pièce(s)", "quantity": "4 pièce(s)",
          ],
          [
            "item_id": Self.itemId(1), "entry_id": ratatouille, "ingredient_indexes": [2], "amount": 1,
            "unit": "pièce(s)", "quantity": "1 pièce(s)",
          ],
          [
            "item_id": Self.itemId(0), "entry_id": salad, "ingredient_indexes": [0], "amount": 2,
            "unit": "pièce(s)", "quantity": "2 pièce(s)",
          ],
          [
            "item_id": Self.itemId(4), "entry_id": gratin, "ingredient_indexes": [1], "amount": 200, "unit": "g",
            "quantity": "200 g",
          ],
        ],
      ]
      return try JSONSerialization.data(withJSONObject: response)
    }
    func verifySession() async throws {}
    func sessionAccountId() async throws -> UUID { me }
    func acknowledgeAccount(_ id: UUID) async throws {}
    func serverDate() async throws -> Date? { .now }
    func deleteAccount() async throws { throw RemoteError.notSent }
    func signOutLocally() async throws {}
    /// `PARCOURSES_TEST_SESSION` (#336) : `lost`, compte e-mail sans session enregistrée ; `suspended`, compte suspendu ;
    /// `accepts`, sans compte, toute adresse et tout code ouvrent le compte ; `refuses`, tout code est refusé.
    static let sessionVariable = "PARCOURSES_TEST_SESSION"
    private let sessionState = ProcessInfo.processInfo.environment[sessionVariable]
    func localSessionAccountId() async throws -> UUID? { sessionState == "lost" && !signedOut ? nil : me }
    func isAccountSuspended() async -> Bool { sessionState == "suspended" && !signedOut }
    func confirmAccountDeleted() async throws -> Bool {
      if ProcessInfo.processInfo.environment[Self.pendingDeletionVariable] == "doubt" { throw RemoteError.network }
      return false
    }

    // MARK: - Listes et articles

    func saveList(_ list: ListUpsert) async throws {
      if let index = lists.firstIndex(where: { $0.id == list.id }) {
        let row = lists[index]
        lists[index] = ListRow(
          id: row.id, ownerId: row.ownerId, name: list.name, createdAt: row.createdAt, updatedAt: .now, updatedBy: me)
      } else {
        lists.append(
          ListRow(id: list.id, ownerId: me, name: list.name, createdAt: .now, updatedAt: .now, updatedBy: me))
      }
    }

    func deleteList(id: UUID) async throws {
      lists.removeAll { $0.id == id }
      items = items.filter { $0.value.listId != id }
    }

    func insertItem(_ item: ListItemUpsert) async throws -> Bool {
      guard items[item.id] == nil else { return false }
      guard canWrite(item.listId) else { throw RemoteError.forbidden }
      items[item.id] = ListItemRow(
        id: item.id, listId: item.listId, productId: item.productId, label: item.label, quantity: item.quantity,
        checkedAt: item.checkedAt, createdAt: .now, updatedAt: .now, updatedBy: me)
      return true
    }

    func updateItem(id: UUID, fields: ListItemFields) async throws -> Bool {
      guard let row = items[id], canWrite(row.listId) else { return false }
      let columns = Set(fields.columns)
      let values = fields.values
      items[id] = ListItemRow(
        id: id, listId: row.listId,
        productId: columns.contains(ListItemFields.productId) ? values.productId : row.productId,
        label: columns.contains(ListItemFields.label) ? values.label : row.label,
        quantity: columns.contains(ListItemFields.quantity) ? values.quantity : row.quantity,
        checkedAt: columns.contains(ListItemFields.checkedAt) ? values.checkedAt : row.checkedAt,
        createdAt: row.createdAt, updatedAt: .now, updatedBy: me)
      return true
    }

    func deleteItem(id: UUID) async throws -> Bool {
      guard let row = items[id], canWrite(row.listId) else { return false }
      items[id] = nil
      return true
    }

    private func canWrite(_ listId: UUID) -> Bool {
      lists.contains { $0.id == listId && $0.ownerId == me }
        || members.contains { $0.listId == listId && $0.userId == me && $0.role == "editor" }
    }

    private func readable() -> [ListRow] {
      lists.filter { list in list.ownerId == me || members.contains { $0.listId == list.id && $0.userId == me } }
    }

    func createVisit(_ visit: VisitInsert) async throws {}
    func insertChecks(_ checks: [CheckUpload]) async throws {}
    func closeVisit(id: UUID, endedAt: Date) async throws {}
    func visitAccess(id: UUID) async throws -> VisitAccess { .open }

    func fetchLists(updatedAfter: Date?) async throws -> [ListRow] { readable() }
    func fetchItems(updatedAfter: Date?) async throws -> [ListItemRow] {
      let ids = Set(readable().map(\.id))
      return items.values.filter { ids.contains($0.listId) }.sorted { $0.updatedAt < $1.updatedAt }
    }
    func fetchItems(listId: UUID) async throws -> [ListItemRow] {
      try await fetchItems(updatedAfter: nil).filter { $0.listId == listId }
    }
    func fetchItemIds(listId: UUID) async throws -> [UUID] {
      try await fetchItems(listId: listId).map(\.id)
    }
    func accessibleListIds() async throws -> [UUID] { readable().map(\.id) }
    func fetchTombstones(after: Date?) async throws -> [TombstoneRow] { [] }
    func fetchTombstones(ids: [UUID]) async throws -> [TombstoneRow] { [] }
    func fetchCategories() async throws -> [CategoryRow] { [] }
    func fetchProducts() async throws -> [RemoteProduct] {
      // Hors captures : un seul produit du catalogue commun, « Yakitori », à signaler depuis ses suggestions (#173).
      guard scenario == .demo else {
        return [
          RemoteProduct(
            id: Self.catalogProductId, name: "Yakitori", normalizedName: "yakitori", categorySlug: "deli",
            offCode: nil, createdAt: start)
        ]
      }
      return UITestDemoData.articles.map {
        RemoteProduct(
          id: $0.productId, name: $0.label, normalizedName: $0.normalizedName, categorySlug: $0.categorySlug,
          offCode: nil, createdAt: start)
      }
    }
    func resolveProducts(_ items: [ProductResolutionRequest]) async throws -> [ResolvedProductRow] {
      items.map { ResolvedProductRow(normalizedName: $0.name.lowercased(), id: nil, name: nil, categorySlug: nil) }
    }
    func nearbyStores(lat: Double, lng: Double, radiusM: Int, maxResults: Int) async throws -> [NearbyStoreRow] {
      guard scenario == .demo else { return [] }
      return UITestDemoData.stores.map {
        NearbyStoreRow(id: $0.id, name: $0.name, chain: nil, address: $0.address, distanceM: $0.distanceM)
      }
    }
    func searchStores(query: String, limit: Int) async throws -> [StoreSearchRow] { [] }
    func storeOrganicAisle(id: UUID) async throws -> Bool? { nil }
    func graphSnapshot(storeId: UUID, knownVersion: Int64?) async throws -> GraphSnapshotResponse {
      guard scenario == .demo, let store = UITestDemoData.stores.first(where: { $0.id == storeId }),
        let payload = UITestDemoData.snapshotPayload(for: store)
      else { return .none }
      return .payload(payload)
    }

    // MARK: - Comptes

    func accountEmail() async throws -> String? {
      // Après « Se déconnecter » (#108) : la session repart anonyme.
      if signedOut { return nil }
      if let linkedEmail { return linkedEmail }
      return switch scenario {
      case .anonymous: nil
      case .owner, .demo: "hadrien@exemple.fr"
      case .viewer: "tom@exemple.fr"
      case .invitation: "lea@exemple.fr"
      }
    }
    func linkEmail(_ email: String) async throws {
      guard sessionState == "accepts" || sessionState == "refuses" else { throw RemoteError.network }
    }
    func signInWithEmail(_ email: String) async throws { throw RemoteError.network }
    func verifyCode(email: String, code: String, purpose: EmailCodePurpose) async throws -> VerifiedCode {
      guard sessionState == "accepts" || sessionState == "refuses" else { throw RemoteError.network }
      // Le temps de voir le blocage de la page.
      try await Task.sleep(for: .seconds(8))
      if sessionState == "refuses" { throw AuthRequestError(status: 403, code: "otp_expired") }
      linkedEmail = email
      return VerifiedCode(accountId: me, previousAnonymousToken: nil)
    }
    func displayName() async throws -> String? {
      (scenario == .anonymous && linkedEmail == nil) || signedOut ? nil : names()[me]
    }
    func setDisplayName(_ name: String) async throws { editedName = name }
    /// `PARCOURSES_TEST_SLOW_SIGN_OUT` : réponse après 12 s, le temps de voir le blocage des onglets,
    /// sous les 15 s d'`AccountLink.timeout`.
    func signOut() async throws {
      if ProcessInfo.processInfo.environment["PARCOURSES_TEST_SLOW_SIGN_OUT"] != nil {
        try await Task.sleep(for: .seconds(12))
      }
      signedOut = true
    }
    func deleteAccount(accessToken: String) async throws {}

    // MARK: - Preuve d'appareil (#137)

    // Le simulateur n'a pas App Attest : `DeviceAttestation` s'arrête sur `unsupported` sans appeler ces deux-là.
    func attestationAccount() async throws -> AttestationAccount {
      AttestationAccount(id: me, isAnonymous: (scenario == .anonymous && linkedEmail == nil) || signedOut)
    }
    func attestationChallenge() async throws -> AttestationReply {
      AttestationReply(httpStatus: 200, status: "not_configured")
    }
    func verifyAttestation(challenge: String, keyId: String, attestation: String) async throws -> AttestationReply {
      AttestationReply(httpStatus: 200, status: "not_configured")
    }

    // MARK: - Partage

    func sendInvitation(listId: UUID, email: String, role: ListRole) async throws -> SentInvitation {
      if email == "lea@exemple.fr" { throw SharingRequestError(error: "already_member") }
      if email == "hadrien@exemple.fr" { throw SharingRequestError(error: "self_invitation") }
      let id = invitations.first { $0.email == email }?.id ?? UUID()
      invitations.removeAll { $0.id == id }
      invitations.insert(
        PendingInvitation(
          id: id, email: email, role: role, createdAt: .now, expiresAt: .now.addingTimeInterval(7 * 86_400),
          sentCount: 1, expired: false), at: 0)
      // Une adresse « sans-mail » simule un e-mail qui n'est pas parti.
      return SentInvitation(
        invitationId: id, link: InvitationLinks().link(token: Self.token), sent: !email.hasPrefix("sans-mail"),
        expiresAt: .now.addingTimeInterval(7 * 86_400))
    }

    func invitationLink(listId: UUID, email: String, role: ListRole) async throws -> String {
      // Comme `SupabaseGateway` : le lien de la configuration de build (`https://<hôte>/i/#…` depuis le lot 87.7).
      InvitationLinks().link(token: Self.token)
    }

    func revokeInvitation(id: UUID) async throws {
      invitations.removeAll { $0.id == id }
    }

    func listSharing(listId: UUID) async throws -> ListSharing {
      guard let list = readable().first(where: { $0.id == listId }) else { throw RemoteError.forbidden }
      let names = names()
      let rows = members.filter { $0.listId == listId }
      let role: ListRole =
        list.ownerId == me ? .owner : ListRole(rawValue: rows.first { $0.userId == me }?.role ?? "") ?? .viewer
      return ListSharing(
        listId: listId, role: role,
        owner: ListParticipant(
          userId: list.ownerId, displayName: names[list.ownerId], role: .owner, isMe: list.ownerId == me, joinedAt: nil),
        members: rows.map {
          ListParticipant(
            userId: $0.userId, displayName: names[$0.userId], role: ListRole(rawValue: $0.role) ?? .viewer,
            isMe: $0.userId == me, joinedAt: $0.createdAt)
        },
        invitations: role == .owner ? invitations : [])
    }

    func myInvitations() async throws -> [ReceivedInvitation] {
      guard scenario == .invitation, invitationPending else { return [] }
      return [
        ReceivedInvitation(
          id: Self.invitationId, listId: Self.listId, listName: "Courses de la semaine", inviterName: "Hadrien",
          // Pas d'`inviter_id` : `my_invitations` ne le renvoie pas ; « Bloquer » passe par `invitation_sender` (#176).
          role: .editor, expiresAt: .now.addingTimeInterval(6 * 86_400))
      ]
    }

    func previewInvitation(token: String) async throws -> InvitationPreview {
      if token == Self.matchingToken {
        return InvitationPreview(
          status: invitationPending ? "pending" : "member", invitationId: Self.invitationId, listId: nil,
          listName: "Courses de la semaine", inviterName: "Hadrien", role: .editor, emailMatches: true,
          invitedEmailMasked: nil, expiresAt: .now.addingTimeInterval(6 * 86_400))
      }
      guard token == Self.token else {
        return InvitationPreview(
          status: "invalid", invitationId: nil, listId: nil, listName: nil, inviterName: nil, role: nil,
          emailMatches: false, invitedEmailMasked: nil, expiresAt: nil)
      }
      // Le lien de test vise une autre adresse que celle du compte : l'avertissement de la maquette.
      return InvitationPreview(
        status: invitationPending ? "pending" : "member", invitationId: Self.invitationId, listId: nil, listName: nil,
        inviterName: "Hadrien", role: .editor, emailMatches: false, invitedEmailMasked: "c•••@exemple.fr",
        expiresAt: .now.addingTimeInterval(6 * 86_400))
    }

    func acceptInvitation(token: String) async throws -> InvitationAcceptance { join() }
    func acceptInvitation(id: UUID) async throws -> InvitationAcceptance { join() }

    private func join() -> InvitationAcceptance {
      guard invitationPending else { return InvitationAcceptance(status: "used", listId: nil, role: nil) }
      invitationPending = false
      let created = start
      lists = [
        ListRow(
          id: Self.listId, ownerId: Self.hadrien, name: "Courses de la semaine", createdAt: created, updatedAt: created)
      ]
      members = [
        ListMemberRow(
          listId: Self.listId, userId: me, role: "editor", addedBy: Self.hadrien, createdAt: .now, updatedAt: .now)
      ]
      for (index, label) in ["Tomates", "Lait entier", "Pâtes"].enumerated() {
        let id = UUID(uuidString: String(format: "77777777-7777-4777-8777-%012d", index)) ?? UUID()
        items[id] = ListItemRow(
          id: id, listId: Self.listId, productId: nil, label: label, quantity: nil, checkedAt: nil, createdAt: created,
          updatedAt: created, updatedBy: Self.hadrien)
      }
      return InvitationAcceptance(status: "accepted", listId: Self.listId, role: .editor)
    }

    func declineInvitation(id: UUID) async throws {
      invitationPending = false
    }

    func setMemberRole(listId: UUID, userId: UUID, role: ListRole) async throws {
      guard let index = members.firstIndex(where: { $0.listId == listId && $0.userId == userId }) else { return }
      let row = members[index]
      members[index] = ListMemberRow(
        listId: listId, userId: userId, role: role.rawValue, addedBy: row.addedBy, createdAt: row.createdAt,
        updatedAt: .now)
    }

    func removeMember(listId: UUID, userId: UUID) async throws {
      members.removeAll { $0.listId == listId && $0.userId == userId }
    }

    // MARK: - Signalement et blocage (#173 §6)

    func reportContent(kind: ContentReportKind, targetId: UUID, block: Bool) async throws -> ContentReportResult {
      try failIfAsked()
      let reported: UUID? =
        switch kind {
        case .list: lists.first { $0.id == targetId }?.ownerId
        case .invitation: Self.hadrien
        case .member: targetId
        case .calendar: menusSharingMode == "shared" ? Self.hadrien : nil
        case .product: nil
        }
      guard !block || kind != .product else { throw SharingRequestError(error: "invalid_block") }
      // Invitation refusée, acceptée ou bloquée entre-temps : le serveur ne la voit plus.
      if kind == .invitation && !isPending(targetId) { throw SharingRequestError(error: "not_found") }
      reports.append(ContentReportRecord(kind: kind, targetId: targetId, block: block))
      if block, let reported { applyBlock(reported) }
      return ContentReportResult(reportId: UUID(), notified: true)
    }

    var blockedUsers: Set<UUID> { blocked }

    func invitationSender(invitationId: UUID) async throws -> UUID {
      try failIfAsked()
      guard isPending(invitationId) else { throw SharingRequestError(error: "not_found") }
      return Self.hadrien
    }

    func blockUser(userId: UUID) async throws {
      try failIfAsked()
      guard userId != me else { throw SharingRequestError(error: "invalid_block") }
      applyBlock(userId)
    }

    /// §6 : invitation en attente refusée, je quitte ses listes, il quitte les miennes.
    private func applyBlock(_ userId: UUID) {
      blocked.insert(userId)
      if userId == Self.hadrien { invitationPending = false }
      let theirs = Set(lists.filter { $0.ownerId == userId }.map(\.id))
      let mine = Set(lists.filter { $0.ownerId == me }.map(\.id))
      members.removeAll { row in
        (theirs.contains(row.listId) && row.userId == me) || (mine.contains(row.listId) && row.userId == userId)
      }
    }

    private func failIfAsked() throws {
      guard let error = reportError else { return }
      throw SharingRequestError(error: error == "offline" ? nil : error)
    }

    func fetchListMembers() async throws -> [ListMemberRow] {
      let ids = Set(readable().map(\.id))
      return members.filter { ids.contains($0.listId) }
    }

    func fetchProfiles() async throws -> [ProfileRow] {
      names().map { ProfileRow(userId: $0.key, displayName: $0.value, createdAt: start, updatedAt: start) }
    }
  }
#endif

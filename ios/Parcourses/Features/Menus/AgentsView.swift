import SafariServices
import SwiftUI
import UIKit
import UniformTypeIdentifiers

/// « Connexion agents » (#158, #336) : connecter un agent (Claude, Grok, ChatGPT, autre), approuver une connexion lancée
/// sur un autre appareil (#333), puis les agents connectés, révocables. Sans compte, leur liste ne peut pas se lire :
/// elle est absente. Page de la vue Compte. Android : `AgentsScreen`.
struct AgentsView: View {
  let model: MenusModel
  let prompts: AccountPrompts
  @Environment(AccountSession.self) private var account: AccountSession?
  @Environment(PairingCenter.self) private var pairing: PairingCenter?
  @Environment(RootChrome.self) private var chrome
  @Environment(\.dynamicTypeSize) private var typeSize
  /// Agents connectés ; `nil` tant qu'ils n'ont pas été lus.
  @State private var grants: [[String: Any]]?
  @State private var grantsFailed = false
  @State private var isRetrying = false
  /// Révocation refusée : dite ici, et non dans Menus.
  @State private var failure: String?

  private var isConnected: Bool { account?.kind == .email && account?.needsSignIn == false }

  var body: some View {
    List {
      if let account, account.kind == .email {
        SessionLostSection(account: account, prompts: prompts)
      } else {
        signIn
      }
      if model.endpoint != nil {
        Section {
          ForEach(AgentClient.allCases) { client in
            NavigationLink(value: AccountRoute.agentSteps(client)) {
              VStack(alignment: .leading, spacing: 2) {
                Text(client.title).foregroundStyle(Kitchen.ink)
                Text(client.subtitle).font(.subheadline).foregroundStyle(Kitchen.inkMuted)
              }
              .padding(.vertical, Space.xs)
              .touchTarget()
            }
            .accessibilityIdentifier(client.testTag)
          }
        } header: {
          Text("Connecter un agent")
        } footer: {
          Text(AgentsTexts.guides)
            .foregroundStyle(Kitchen.inkMuted)
            .fixedSize(horizontal: false, vertical: true)
            .accessibilityIdentifier("agentsGuidesNote")
        }.kitchenRow()
      }
      Section {
        NavigationLink(value: AccountRoute.agentCode) {
          Text("Approuver une connexion").foregroundStyle(Kitchen.ink).padding(.vertical, Space.xs).touchTarget()
        }
        .accessibilityIdentifier("agentsApprove")
      } footer: {
        Text(AgentsTexts.approveNote)
          .foregroundStyle(Kitchen.inkMuted)
          .fixedSize(horizontal: false, vertical: true)
          .accessibilityIdentifier("agentsApproveNote")
      }.kitchenRow()
      if isConnected { connectedAgents }
    }
    .redrawnWithMonth()
    .accessibilityIdentifier("agentsContent")
    .ticketBackground()
    .navigationTitle("Connexion agents")
    .navigationBarTitleDisplayMode(.inline)
    .task { await model.loadEndpoint() }
    // Relus au retour d'une page, et après une demande affichée par-dessus : elle a pu ajouter un agent.
    .task(id: isConnected && pairing?.isPresented != true) {
      if isConnected, pairing?.isPresented != true { await refreshGrants() }
    }
  }

  private var signIn: some View {
    Section {
      Text(AgentsTexts.needsAccount)
        .foregroundStyle(Kitchen.ink)
        .fixedSize(horizontal: false, vertical: true)
        .padding(.vertical, Space.xs)
      Button {
        chrome.signIn = account?.makeLink()
      } label: {
        Text("Se connecter").frame(maxWidth: .infinity, alignment: .leading).touchTarget()
      }
      .foregroundStyle(Kitchen.accent)
      .disabled(account?.isSignOutPending == true)
      .accessibilityIdentifier("agentsSignIn")
    }.kitchenRow()
  }

  // MARK: - Agents connectés

  @ViewBuilder private var connectedAgents: some View {
    if grants != nil || grantsFailed || isRetrying {
      Section("Agents connectés") {
        if let failure { note(failure) }
        if isRetrying {
          ProgressView("Chargement…").frame(minHeight: TicketMetrics.touchMin)
        } else if grantsFailed {
          note(AgentsTexts.unreadable)
          Button {
            Task {
              isRetrying = true
              await refreshGrants()
              isRetrying = false
            }
          } label: {
            Text("Réessayer").frame(maxWidth: .infinity, alignment: .leading).touchTarget()
          }
          .foregroundStyle(Kitchen.accent)
          .accessibilityIdentifier("agentsRetry")
        } else if grants?.isEmpty == true {
          note("Aucun agent connecté pour l’instant.")
        }
        ForEach(Array((grants ?? []).enumerated()), id: \.offset) { _, grant in
          if let client = grant["client_id"] as? String { row(grant, client: client) }
        }
      }.kitchenRow()
    }
  }

  private func note(_ text: String) -> some View {
    Text(text)
      .foregroundStyle(Kitchen.ink)
      .fixedSize(horizontal: false, vertical: true)
      .padding(.vertical, Space.xs)
  }

  /// « Révoquer » passe sous le texte aux tailles d'accessibilité.
  private func row(_ grant: [String: Any], client: String) -> some View {
    let name = grant["client_name"] as? String ?? "Agent"
    let layout =
      typeSize.isAccessibilitySize
      ? AnyLayout(VStackLayout(alignment: .leading, spacing: 0)) : AnyLayout(HStackLayout(spacing: Space.s))
    return layout {
      VStack(alignment: .leading, spacing: 2) {
        Text(name).foregroundStyle(Kitchen.ink)
        if grant["kind"] as? String == "token" {
          Group {
            Text("Jeton \(grant["hint"] as? String ?? "")")
            Text(grant["expired"] as? Bool == true ? "Expiré" : "Expire le \(agentDate(grant["expires_at"]))")
            Text(
              grant["last_used_at"] is String
                ? "Dernière utilisation le \(agentDate(grant["last_used_at"]))" : "Jamais utilisé")
          }
          .font(.subheadline)
          .foregroundStyle(Kitchen.inkMuted)
        }
      }
      .fixedSize(horizontal: false, vertical: true)
      .frame(maxWidth: .infinity, alignment: .leading)
      Button(role: .destructive) {
        Task { await revoke(client) }
      } label: {
        Text("Révoquer").touchTarget()
      }
      // Seul le bouton agit, pas toute la ligne.
      .buttonStyle(.borderless)
      .disabled(model.busy)
      .accessibilityLabel("Révoquer \(name)")
      .accessibilityIdentifier("agentsRevoke")
    }
    .padding(.vertical, Space.xs)
  }

  private func revoke(_ client: String) async {
    failure = nil
    if await model.perform("agent_revoke", ["client_id": client]) != nil {
      grants?.removeAll { $0["client_id"] as? String == client }
      await refreshGrants()
    } else {
      failure = model.error
      model.error = nil
      if let failure { AccessibilityNotification.Announcement(failure).post() }
    }
  }

  private func refreshGrants() async {
    let rows = await model.loadGrants()
    // Page quittée pendant la lecture : ce n'est pas un échec.
    guard !Task.isCancelled else { return }
    grantsFailed = rows == nil
    guard let rows else {
      grants = nil
      AccessibilityNotification.Announcement(AgentsTexts.unreadable).post()
      return
    }
    var seen = Set<String>()
    grants = rows.filter { row in
      guard let id = row["client_id"] as? String else { return false }
      return seen.insert(id).inserted
    }
  }
}

/// Textes de « Connexion agents », les mêmes que sur Android.
nonisolated enum AgentsTexts {
  /// À quoi sert « Approuver une connexion » (#333).
  static let approveNote =
    "Vous connectez un agent sur un autre appareil ? Saisissez ici le code affiché sur sa page de connexion."
  static let guides = "Claude, Grok et ChatGPT ont chacun leur pas à pas."
  static let needsAccount = "Connectez-vous avec votre compte e-mail pour autoriser un agent."
  static let unreadable = "Impossible de lire les agents connectés. Vérifiez la connexion."
}

/// Marche à suivre pour un agent : lien ou adresse, avec de quoi les copier ou les envoyer.
struct AgentConnectDetail: View {
  let client: AgentClient
  let endpoint: String
  let model: MenusModel
  @Environment(AccountSession.self) private var account: AccountSession?
  @Environment(PairingCenter.self) private var pairing: PairingCenter?
  @Environment(\.dynamicTypeSize) private var typeSize
  @State private var showsClaudeBrowser = false
  /// Navigateur ouvert, sans demande d'approbation depuis (#407) : une demande, même refusée, prouve que Claude a
  /// accepté le connecteur.
  @State private var awaitsClaude = false
  /// Revenu du navigateur sans que Claude soit connecté.
  @State private var isUnconnected = false
  /// Confirmation affichée sous le bouton de copie (et annoncée à VoiceOver).
  @State private var copied: String?

  private static let unconnectedId = "agentsUnconnected"

  private var guide: AgentGuide { AgentGuide.guide(for: client) }

  var body: some View {
    ScrollViewReader { proxy in
      List {
        Group {
          switch client {
          case .claude: claude
          case .grok: grok
          case .chatgpt: chatGPT
          case .other: other
          }
          if !guide.steps.isEmpty { AgentSteps(steps: guide.steps) }
        }
        .listRowBackground(Kitchen.card)
      }
      .accessibilityIdentifier("agentsGuideContent")
      // L'aide s'insère au-dessus du bouton : en grand texte, hors de l'écran, sans que rien ne le montre (#418). Le
      // défilement ne fait que le nécessaire ; en très grand texte, l'aide peut dépasser l'écran et se lit par son début.
      .onChange(of: isUnconnected) { _, isUnconnected in
        if isUnconnected { proxy.scrollTo(Self.unconnectedId, anchor: typeSize.isAccessibilitySize ? .top : nil) }
      }
    }
    .ticketBackground()
    .navigationTitle(client.title)
    .navigationBarTitleDisplayMode(.inline)
    .onChange(of: pairing?.isPresented) { _, isPresented in
      if isPresented == true { forgetClaude() }
    }
    .onDisappear { forgetClaude() }
  }

  private func forgetClaude() {
    awaitsClaude = false
    isUnconnected = false
  }

  /// Retour du navigateur. Dans le doute (sans compte, lecture en échec), rien n'est dit.
  private func checkClaude() async {
    guard awaitsClaude, account?.kind == .email, account?.needsSignIn == false,
      let grants = await model.loadGrants(), awaitsClaude, !showsClaudeBrowser
    else { return }
    awaitsClaude = false
    let names = grants.compactMap { $0["client_name"] as? String }
    guard !AgentConnection.includesClaude(names: names), let help = guide.unconnected else { return }
    isUnconnected = true
    AccessibilityNotification.Announcement("\(help.title). \(help.text)").post()
  }

  /// Bloc coloré, pour ne pas passer inaperçu comme une note sous les boutons.
  private func notice(_ notice: AgentGuide.Notice, id: String) -> some View {
    Section {
      VStack(alignment: .leading, spacing: Space.xs) {
        Text(notice.title).font(.headline).accessibilityAddTraits(.isHeader)
        Text(notice.text).accessibilityIdentifier(id)
      }
      .fixedSize(horizontal: false, vertical: true)
      .foregroundStyle(Kitchen.onAccentContainer)
      .padding(.vertical, Space.xs)
      .id(id)
      .listRowBackground(Kitchen.accentContainer)
    }
  }

  @ViewBuilder private var claude: some View {
    Section {
      Text(guide.intro)
    }
    if let account = guide.account { notice(account, id: "agentsAccountNotice") }
    if isUnconnected, let help = guide.unconnected { notice(help, id: Self.unconnectedId) }
    if let url = AgentConnection.claudeURL(endpoint: endpoint) {
      Section {
        Button("Ajouter à Claude") {
          isUnconnected = false
          awaitsClaude = true
          showsClaudeBrowser = true
        }
        .bold().accessibilityIdentifier("agentsClaudeOpen")
        .sheet(isPresented: $showsClaudeBrowser, onDismiss: { Task { await checkClaude() } }) {
          AgentBrowserSheet(url: AgentBrowserSheet.address(url), menus: model)
        }
        ShareLink(item: url) { shareLabel("Envoyer le lien vers mon ordinateur") }
        tokenLink("Utiliser un jeton à la place")
      } footer: {
        Text("Claude gratuit : un seul connecteur personnalisé à la fois.")
          .foregroundStyle(Kitchen.inkMuted)
          .fixedSize(horizontal: false, vertical: true)
      }
    }
  }

  @ViewBuilder private var grok: some View {
    Section {
      Text(guide.intro)
    }
    address
    Section {
      Text("Grok Business ou Enterprise : un administrateur de l’équipe doit d’abord ajouter le connecteur.")
        .font(.subheadline).foregroundStyle(.secondary)
    }
  }

  @ViewBuilder private var chatGPT: some View {
    Section {
      Text(guide.intro)
    }
    address
    Section {
      Text(
        "ChatGPT Business : seuls les administrateurs ajoutent le serveur, puis le partagent aux membres. ChatGPT Pro : lecture seule, l’agent pourra consulter les menus sans les modifier. ChatGPT Free, Go et Plus ne permettent pas encore d’ajouter Parcourses."
      ).font(.subheadline).foregroundStyle(.secondary)
    }
  }

  @ViewBuilder private var other: some View {
    Section {
      Text(guide.intro)
    }
    address
    Section { tokenLink("Créer un jeton") }
  }

  private func tokenLink(_ label: String) -> some View {
    NavigationLink(label, value: AccountRoute.agentToken(client))
      .accessibilityIdentifier("agentsCreateToken")
  }

  @ViewBuilder private var address: some View {
    Section("Adresse MCP") {
      Text(endpoint).font(.callout.monospaced()).textSelection(.enabled).accessibilityIdentifier("menusAgentsEndpoint")
      copyButton("Copier l’adresse", endpoint, done: "Adresse copiée", id: "agentsEndpointCopy")
      ShareLink(item: endpoint) { shareLabel("Partager l’adresse") }
    }
  }

  /// Libellé d'un bouton de partage, entier à toutes les tailles de texte.
  private func shareLabel(_ title: String) -> some View {
    Label(title, systemImage: "square.and.arrow.up").fixedSize(horizontal: false, vertical: true)
  }

  /// Copie dans le presse-papiers universel, pour coller sur l'ordinateur : ni lien ni adresse ne portent de secret.
  @ViewBuilder private func copyButton(_ title: String, _ text: String, done: String, id: String) -> some View {
    Button(title) {
      UIPasteboard.general.string = text
      copied = done
      AccessibilityNotification.Announcement(done).post()
    }
    .accessibilityIdentifier(id)
    if copied == done {
      Label(done, systemImage: "checkmark").foregroundStyle(.secondary).accessibilityIdentifier("agentsCopied")
    }
  }
}

/// Navigateur intégré, avec l'approbation de la connexion par-dessus (#335) : la page de l'agent reste ouverte dessous,
/// vient chercher son retour et termine seule. Ne dépend pas de l'écran qui l'ouvre.
struct AgentBrowserSheet: View {
  let url: URL
  let menus: MenusModel
  @Environment(PairingCenter.self) private var pairing: PairingCenter?
  @Environment(\.dismiss) private var dismiss

  var body: some View {
    AgentBrowser(url: url).ignoresSafeArea()
      .onAppear { pairing?.browserOpened() }
      .onDisappear { pairing?.browserClosed() }
      .sheet(isPresented: isPairing) {
        if let pairing, let secret = pairing.secret {
          PairingSheet(
            secret: secret, menus: menus, switchAccount: nil,
            showMenus: {
              // Le navigateur se ferme avec l'approbation, puis la racine montre les menus.
              pairing.clear()
              dismiss()
              pairing.showMenus()
            }, close: { pairing.clear() }
          )
          .onAppear { pairing.shownOverBrowser() }
        }
      }
  }

  private var isPairing: Binding<Bool> {
    Binding(
      get: { pairing?.isPresented == true && pairing?.isBrowserOpen == true },
      set: { if !$0, pairing?.isPresented == true { pairing?.clear() } })
  }

  /// Tests UI : page locale à la place de claude.ai (Debug seulement).
  static func address(_ url: URL) -> URL {
    #if DEBUG
      if let page = ProcessInfo.processInfo.environment["PARCOURSES_TEST_AGENT_PAGE"].flatMap(URL.init) { return page }
    #endif
    return url
  }
}

/// Garde le lien de configuration dans le navigateur, même si Claude est installé.
private struct AgentBrowser: UIViewControllerRepresentable {
  let url: URL

  func makeUIViewController(context: Context) -> SFSafariViewController {
    SFSafariViewController(url: url)
  }

  func updateUIViewController(_ controller: SFSafariViewController, context: Context) {}
}

private func agentDate(_ value: Any?) -> String {
  guard let value = value as? String else { return "—" }
  let calendarDate = MenusModel.date(String(value.prefix(10)))
  return calendarDate.formatted(.dateTime.day().month(.wide).year().locale(Locale(identifier: "fr_FR")))
}

/// Le secret reste uniquement dans l'état de cette page, détruit en revenant en arrière. Un passage par un autre onglet
/// le garde : il n'est montré qu'une fois.
struct AgentTokenDetail: View {
  let client: AgentClient
  let endpoint: String
  let model: MenusModel
  @State private var name: String
  @State private var days = 90
  @State private var rights: [UUID: Bool]
  @State private var token: String?
  @State private var message: String?
  @State private var copiedLabel: String?
  @State private var completed = false
  /// Envoi en cours, tenu par l'onglet : la page ne se quitte pas avant sa fin, sinon le jeton ne serait jamais montré.
  @Binding private var creating: Bool
  /// Premier calendrier, à nommer ici s'il n'y en a aucun (#396).
  @State private var first: FirstCalendar

  init(client: AgentClient, endpoint: String, model: MenusModel, creating: Binding<Bool>) {
    self.client = client
    self.endpoint = endpoint
    self.model = model
    _creating = creating
    _name = State(initialValue: client.title)
    let calendars = model.snapshot.calendars
    _rights = State(initialValue: calendars.count == 1 ? [calendars[0].id: false] : [:])
    _first = State(initialValue: FirstCalendar(menus: model))
  }

  var body: some View {
    Form {
      if let token {
        Section("Jeton créé") {
          Text(
            "Ce jeton donne accès à vos menus comme vous l’avez choisi. Ne le partagez pas ; il ne sera plus affiché.")
          secret(token, label: "Copier le jeton")
        }
        Section("Adresse MCP") {
          Text(endpoint).textSelection(.enabled)
          ShareLink("Partager l’adresse", item: endpoint)
          if client == .claude {
            Text("Dans Claude, choisissez « API key », collez le jeton et sélectionnez « Authorization: Bearer ».")
            if let url = AgentConnection.claudeURL(endpoint: endpoint) {
              ShareLink("Envoyer le lien vers mon ordinateur", item: url)
            }
          } else {
            secret("Authorization: Bearer " + token, label: "Copier l’en-tête")
          }
        }
      } else if !completed {
        Section("Nom") { TextField("Nom du jeton", text: $name).accessibilityIdentifier("agentsTokenName") }
        if client == .claude {
          Section {
            Text("Déconseillé sur Claude Team ou Enterprise : la clé serait partagée par toute l’organisation.")
          }
        }
        Section {
          FirstCalendarFields(first: first) { await readCalendars() }
          ForEach(first.isCreating ? [] : first.calendars) { calendar in
            Toggle(
              calendar.name,
              isOn: Binding(
                get: { rights[calendar.id] != nil },
                set: {
                  rights[calendar.id] = $0 ? false : nil
                }))
            if rights[calendar.id] != nil, calendar.role == "owner" || calendar.role == "editor" {
              Toggle(
                "Autoriser l’écriture",
                isOn: Binding(
                  get: { rights[calendar.id] == true },
                  set: {
                    rights[calendar.id] = $0
                  }))
            }
          }
        } header: {
          Text("Calendriers")
        } footer: {
          Text(AgentFavoritesText.note).accessibilityIdentifier("agentsFavoritesNote")
        }
        Section("Durée") {
          Picker("Expiration", selection: $days) {
            Text("30 jours").tag(30)
            Text("90 jours").tag(90)
            Text("1 an").tag(365)
          }
          .accessibilityIdentifier("agentsTokenDuration")
        }
        Section {
          Button("Créer le jeton") { Task { await create() } }
            .disabled(
              creating || model.busy || name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || name.count > 60
                || (first.isNeeded ? first.problem != nil : rights.isEmpty)
            )
            .accessibilityIdentifier("agentsTokenSubmit")
        }
      }
      if let message { Section { Text(message).foregroundStyle(.secondary) } }
    }
    .ticketBackground()
    .navigationTitle(completed ? "Jeton créé" : "Créer un jeton")
    .navigationBarTitleDisplayMode(.inline)
    // Le jeton n'est montré qu'une fois : une notification touchée (#235) attend que la page soit quittée.
    .holdsSheet(when: creating || token != nil)
    .navigationBarBackButtonHidden(creating)
    .task { if !creating, !completed { await readCalendars() } }
  }

  /// La liste se relit à chaque ouverture. Un calendrier unique, inconnu jusque-là, est proposé en lecture seule.
  private func readCalendars() async {
    let unknown = first.calendars.isEmpty
    message = nil
    await first.read()
    if unknown, !creating { selectSingleCalendar() }
  }

  private func selectSingleCalendar() {
    if rights.isEmpty, first.calendars.count == 1 {
      rights = first.foundRights ?? [first.calendars[0].id: false]
    }
  }

  private func create() async {
    guard !creating else { return }
    message = nil
    creating = true
    defer { creating = false }
    if first.isNeeded {
      guard let created = await first.create() else {
        selectSingleCalendar()
        message = first.message
        return
      }
      rights = created
    }
    let calendars = rights.map { ["id": $0.key.uuidString, "writable": $0.value] as [String: Any] }
    guard let result = await model.perform("token_create", ["name": name, "days": days, "calendars": calendars])
    else {
      message = "Impossible de créer le jeton. Vérifiez la connexion et les droits, puis réessayez."
      return
    }
    completed = true
    token = result["token"] as? String
    if token == nil { message = "Le jeton a été créé mais n’a pas pu s’afficher : révoquez-le et recommencez." }
  }

  private func secret(_ text: String, label: String) -> some View {
    VStack(alignment: .leading) {
      Text(text).font(.callout.monospaced()).privacySensitive()
      Button(label) {
        UIPasteboard.general.setItems(
          [[UTType.plainText.identifier: text]], options: [.expirationDate: Date().addingTimeInterval(600)])
        copiedLabel = label
        AccessibilityNotification.Announcement("Copié pour 10 minutes").post()
      }
      ShareLink("Partager", item: text)
      if copiedLabel == label { Text("Copié pour 10 minutes").font(.caption) }
    }
    .buttonStyle(.borderless)
  }
}

/// Lecture des favoris par tout agent connecté (#320) : annoncée à la création d'un jeton et à l'approbation d'une
/// connexion, sans choix à part.
enum AgentFavoritesText {
  static let note = "Dans tous les cas, l’agent pourra lire toutes vos recettes favorites, sans les modifier."
}

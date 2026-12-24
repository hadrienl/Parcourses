import SafariServices
import SwiftUI
import UIKit
import UniformTypeIdentifiers

/// « Agents autorisés » (#158, lot 1) : connecter un agent (Claude, Grok, ChatGPT, autre), puis les agents connectés,
/// révocables. Même structure sur Android (`MenuAgents`).
struct AgentsSheet: View {
  let model: MenusModel
  let close: () -> Void
  /// Agents connectés ; `nil` tant qu'ils n'ont pas été lus.
  @State private var grants: [[String: Any]]?
  /// « Changer de compte » pendant une approbation : la demande est gardée.
  var switchAccount: (PairingSecret) -> Void = { _ in
    // Sans changement de compte.
  }

  var body: some View {
    let endpoint = model.endpoint?.absoluteString
    NavigationStack {
      List {
        if let endpoint {
          Section("Connecter un agent") {
            ForEach(AgentClient.allCases) { client in
              NavigationLink(value: client) {
                VStack(alignment: .leading, spacing: 2) {
                  Text(client.title)
                  Text(client.subtitle).font(.subheadline).foregroundStyle(.secondary)
                }
              }
              .accessibilityIdentifier(client.testTag)
            }
          }
        }
        Section {
          NavigationLink("Approuver une connexion") {
            PairingCodeEntry(menus: model, switchAccount: switchAccount, close: close)
          }
          .accessibilityIdentifier("agentsApprove")
        }
        Section("Agents connectés") {
          if grants?.isEmpty == true {
            Text("Aucun agent connecté pour l’instant.").foregroundStyle(.secondary)
          }
          ForEach(Array((grants ?? []).enumerated()), id: \.offset) { _, grant in
            if let client = grant["client_id"] as? String {
              Text(grant["client_name"] as? String ?? "Agent")
              if grant["kind"] as? String == "token" {
                Text("Jeton \(grant["hint"] as? String ?? "")").font(.subheadline)
                Text(grant["expired"] as? Bool == true ? "Expiré" : "Expire le \(agentDate(grant["expires_at"]))")
                Text(
                  grant["last_used_at"] is String
                    ? "Dernière utilisation le \(agentDate(grant["last_used_at"]))" : "Jamais utilisé"
                )
                .font(.subheadline).foregroundStyle(.secondary)
              }
              Button("Révoquer", role: .destructive) {
                Task {
                  _ = await model.perform("agent_revoke", ["client_id": client])
                  close()
                }
              }
            }
          }
        }
      }
      // Hors de la `List` : une destination déclarée dans un conteneur paresseux serait ignorée.
      .navigationDestination(for: AgentClient.self) { client in
        if let endpoint {
          AgentConnectDetail(client: client, endpoint: endpoint, model: model, refreshGrants: refreshGrants)
        }
      }
      .navigationTitle("Agents autorisés").toolbar { Button("Fermer", action: close) }
      .task { await refreshGrants() }
    }
  }

  private func refreshGrants() async {
    if let rows = await model.loadGrants() {
      var seen = Set<String>()
      grants = rows.filter { row in
        guard let id = row["client_id"] as? String else { return false }
        return seen.insert(id).inserted
      }
    }
  }
}

/// Marche à suivre pour un agent : lien ou adresse, avec de quoi les copier ou les envoyer.
struct AgentConnectDetail: View {
  let client: AgentClient
  let endpoint: String
  let model: MenusModel
  let refreshGrants: () async -> Void
  @State private var showsClaudeBrowser = false
  /// Confirmation affichée sous le bouton de copie (et annoncée à VoiceOver).
  @State private var copied: String?

  var body: some View {
    List {
      switch client {
      case .claude: claude
      case .grok: grok
      case .chatgpt: chatGPT
      case .other: other
      }
    }
    .navigationTitle(client.title)
  }

  @ViewBuilder private var claude: some View {
    Section {
      Text(
        "Ouvre claude.ai avec Parcourses déjà rempli. Confirmez « Ajouter », puis « Connecter » et choisissez vos calendriers."
      )
    }
    if let url = AgentConnection.claudeURL(endpoint: endpoint) {
      Section {
        Button("Ajouter à Claude") { showsClaudeBrowser = true }.bold().accessibilityIdentifier("agentsClaudeOpen")
          .sheet(isPresented: $showsClaudeBrowser) {
            AgentBrowserSheet(url: AgentBrowserSheet.address(url), menus: model)
          }
        ShareLink("Envoyer le lien vers mon ordinateur", item: url)
        tokenLink("Utiliser un jeton à la place")
      } footer: {
        Text(
          "Claude Team ou Enterprise : demandez à un propriétaire de l’organisation d’ajouter le connecteur, puis connectez-vous."
        )
      }
    }
  }

  @ViewBuilder private var grok: some View {
    Section {
      Text(
        "Sur grok.com/connectors : « New Connector », puis « Custom ». Collez l’adresse ci-dessous, puis connectez-vous à Parcourses et choisissez vos calendriers."
      )
    }
    address
    Section {
      Text("Grok Business ou Enterprise : un administrateur de l’équipe doit d’abord ajouter le connecteur.")
        .font(.subheadline).foregroundStyle(.secondary)
    }
  }

  @ViewBuilder private var chatGPT: some View {
    Section {
      Text(
        "Sur chatgpt.com, avec ChatGPT Business, Enterprise ou Edu : Plugins, « + », puis « Add custom MCP server ». Collez l’adresse ci-dessous et choisissez l’authentification OAuth."
      )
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
      Text("Ajoutez cette adresse comme serveur MCP distant, avec une connexion OAuth.")
    }
    address
    Section { tokenLink("Créer un jeton") }
  }

  private func tokenLink(_ label: String) -> some View {
    NavigationLink {
      AgentTokenDetail(client: client, endpoint: endpoint, model: model, refreshGrants: refreshGrants)
    } label: {
      Text(label)
    }
    .accessibilityIdentifier("agentsCreateToken")
  }

  @ViewBuilder private var address: some View {
    Section("Adresse MCP") {
      Text(endpoint).font(.callout.monospaced()).textSelection(.enabled).accessibilityIdentifier("menusAgentsEndpoint")
      copyButton("Copier l’adresse", endpoint, done: "Adresse copiée", id: "agentsEndpointCopy")
      ShareLink("Partager l’adresse", item: endpoint)
    }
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

  var body: some View {
    AgentBrowser(url: url).ignoresSafeArea()
      .onAppear { pairing?.browserOpened() }
      .onDisappear { pairing?.browserClosed() }
      .sheet(isPresented: isPairing) {
        if let pairing, let secret = pairing.secret {
          PairingSheet(secret: secret, menus: menus, switchAccount: nil, close: { pairing.clear() })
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

/// Le secret reste uniquement dans l'état de cette page, détruit en revenant en arrière.
private struct AgentTokenDetail: View {
  let client: AgentClient
  let endpoint: String
  let model: MenusModel
  let refreshGrants: () async -> Void
  @State private var name: String
  @State private var days = 90
  @State private var rights: [UUID: Bool]
  @State private var token: String?
  @State private var message: String?
  @State private var copiedLabel: String?
  @State private var completed = false
  @State private var creating = false

  init(client: AgentClient, endpoint: String, model: MenusModel, refreshGrants: @escaping () async -> Void) {
    self.client = client
    self.endpoint = endpoint
    self.model = model
    self.refreshGrants = refreshGrants
    _name = State(initialValue: client.title)
    let calendars = model.snapshot.calendars
    _rights = State(initialValue: calendars.count == 1 ? [calendars[0].id: false] : [:])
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
          if model.snapshot.calendars.isEmpty { Text("Créez d’abord un calendrier.") }
          ForEach(model.snapshot.calendars) { calendar in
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
              model.busy || name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || name.count > 60
                || rights.isEmpty
            )
            .accessibilityIdentifier("agentsTokenSubmit")
        }
      }
      if let message { Section { Text(message).foregroundStyle(.secondary) } }
    }
    .navigationTitle(completed ? "Jeton créé" : "Créer un jeton")
    // Le jeton n'est montré qu'une fois : une notification touchée (#235) attend que la page soit quittée.
    .holdsSheet(when: creating || token != nil)
    .onDisappear { token = nil }
  }

  private func create() async {
    message = nil
    creating = true
    defer { creating = false }
    let calendars = rights.map { ["id": $0.key.uuidString, "writable": $0.value] as [String: Any] }
    guard let result = await model.perform("token_create", ["name": name, "days": days, "calendars": calendars])
    else {
      message = "Impossible de créer le jeton. Vérifiez la connexion et les droits, puis réessayez."
      return
    }
    completed = true
    token = result["token"] as? String
    if token == nil { message = "Le jeton a été créé mais n’a pas pu s’afficher : révoquez-le et recommencez." }
    await refreshGrants()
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

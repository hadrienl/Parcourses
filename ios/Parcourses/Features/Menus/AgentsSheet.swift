import SafariServices
import SwiftUI
import UIKit
import UniformTypeIdentifiers

/// « Agents autorisés » (#158, lot 1) : connecter un agent (Claude, Codex, ChatGPT, autre), puis les agents connectés,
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
  /// Lecture des favoris choisie, affichée tout de suite, en attendant la réponse du serveur (#235).
  @State private var favoriteChoices: [String: Bool] = [:]
  @State private var favoritesFailed = false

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
              // Un jeton expiré n'a plus de calendrier : rien à ouvrir.
              if grant["calendar_id"] is String {
                Toggle(
                  "Lire mes recettes favorites",
                  isOn: Binding(
                    get: { favoriteChoices[client] ?? (grant["read_favorites"] as? Bool == true) },
                    set: { value in Task { await setFavorites(client, value) } })
                )
                .disabled(model.busy || favoriteChoices[client] != nil)
                .accessibilityLabel("Lire mes recettes favorites, \(grant["client_name"] as? String ?? "Agent")")
                .accessibilityIdentifier("agentsFavorites.\(client)")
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
      .alert("Accès aux favoris non modifié", isPresented: $favoritesFailed) {
        Button("OK", role: .cancel) {}
      } message: {
        Text("Vérifiez la connexion, puis réessayez.")
      }
      .task { await refreshGrants() }
    }
  }

  /// Ouvre ou retire la seule lecture des favoris (#235), sans toucher aux calendriers de l'agent.
  private func setFavorites(_ client: String, _ value: Bool) async {
    favoriteChoices[client] = value
    let done =
      await model.perform(
        "agent_favorites_set", ["client_id": client, "read_favorites": value], reportsError: false) != nil
    // Accordé ou retiré par le serveur : retenu tout de suite, pour rester juste si la relecture échoue.
    if done, let index = grants?.firstIndex(where: { $0["client_id"] as? String == client }) {
      grants?[index]["read_favorites"] = value
    }
    await refreshGrants()
    // Échec : l'interrupteur revient à l'état lu sur le serveur.
    favoriteChoices[client] = nil
    if !done { favoritesFailed = true }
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

/// Marche à suivre pour un agent : lien, commande ou adresse, avec de quoi les copier ou les envoyer.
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
      case .codex: codex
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
            AgentBrowser(url: url).ignoresSafeArea()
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

  @ViewBuilder private var codex: some View {
    let command = AgentConnection.codexCommand(endpoint: endpoint)
    Section("Avec un jeton (recommandé)") {
      tokenLink("Créer un jeton")
    }
    Section("Avec le navigateur") {
      Text("Dans un terminal, sur la machine où tourne Codex (CLI, app ou extension) :")
      Text(command).font(.callout.monospaced()).textSelection(.enabled).accessibilityIdentifier("agentsCodexCommand")
    }
    Section {
      copyButton("Copier la commande", command, done: "Commande copiée", id: "agentsCodexCopy")
      ShareLink("Partager la commande", item: command)
    } footer: {
      Text(
        "Votre navigateur s’ouvre : choisissez vos calendriers dans les 5 minutes. Si le navigateur est sur une autre machine, lancez ensuite « codex mcp login parcourses --no-browser »."
      )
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

  /// Copie dans le presse-papiers universel, pour coller sur l'ordinateur : ni lien ni commande ne portent de secret.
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
  /// Lecture des recettes favorites (#235), jamais accordée d'office.
  @State private var readFavorites = false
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
        if client == .codex {
          Section("Terminal (CLI)") {
            Text("Ajoutez la variable à votre ~/.zshrc pour la conserver.")
            secret(AgentConnection.codexTokenCommand(endpoint: endpoint, token: token), label: "Copier la commande")
          }
          Section("App Codex ou extension") {
            Text("Dans ~/.codex/config.toml :")
            secret(AgentConnection.codexTokenConfig(endpoint: endpoint, token: token), label: "Copier la configuration")
          }
        } else {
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
        }
      } else if !completed {
        Section("Nom") { TextField("Nom du jeton", text: $name).accessibilityIdentifier("agentsTokenName") }
        if client == .claude {
          Section {
            Text("Déconseillé sur Claude Team ou Enterprise : la clé serait partagée par toute l’organisation.")
          }
        }
        Section("Calendriers") {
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
        }
        Section {
          Toggle("Lire mes recettes favorites", isOn: $readFavorites)
            .accessibilityIdentifier("agentsTokenFavorites")
        } header: {
          Text("Recettes favorites")
        } footer: {
          Text(AgentFavoritesText.footer)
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
    guard
      let result = await model.perform(
        "token_create", ["name": name, "days": days, "calendars": calendars, "read_favorites": readFavorites])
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

/// Texte de la lecture des favoris par un agent (#235), commun à la création d'un jeton et à l'approbation d'une connexion.
enum AgentFavoritesText {
  static let footer =
    "L’agent pourra lire vos recettes favorites privées pour vous les proposer, tant qu’il garde l’accès à au moins "
    + "un calendrier. Il ne pourra ni les modifier ni les retirer."
  /// Approbation d'un agent déjà connu : le serveur garde l'accès donné auparavant.
  static let knownAgent =
    " Si cet agent les lit déjà, laisser cette case décochée ne lui retire pas l’accès : faites-le dans « Agents "
    + "autorisés »."
  static let pairingFailed =
    "La connexion est valable, mais l’accès à vos recettes favorites n’a pas pu être enregistré. Réglez-le dans "
    + "« Agents autorisés »."
}

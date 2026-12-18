import SafariServices
import SwiftUI
import UIKit

/// « Agents autorisés » (#158, lot 1) : connecter un agent (Claude, Codex, ChatGPT, autre), puis les agents connectés,
/// révocables. Même structure sur Android (`MenuAgents`).
struct AgentsSheet: View {
  let model: MenusModel
  let close: () -> Void
  /// Agents connectés ; `nil` tant qu'ils n'ont pas été lus.
  @State private var grants: [[String: String]]?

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
        Section("Agents connectés") {
          if grants?.isEmpty == true {
            Text("Aucun agent connecté pour l’instant.").foregroundStyle(.secondary)
          }
          ForEach(Array((grants ?? []).enumerated()), id: \.offset) { _, grant in
            if let client = grant["client_id"] {
              Text(grant["name"] ?? client)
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
        if let endpoint { AgentConnectDetail(client: client, endpoint: endpoint) }
      }
      .navigationTitle("Agents autorisés").toolbar { Button("Fermer", action: close) }
      .task {
        // Le résultat contient aussi des booléens ; ne lire que l'identité à afficher.
        if let result = await model.perform("agent_grants"), let rows = result["grants"] as? [[String: Any]] {
          grants = rows.compactMap { row in
            (row["client_id"] as? String).map { ["client_id": $0, "name": row["client_name"] as? String ?? "Agent"] }
          }
        }
      }
    }
  }
}

/// Marche à suivre pour un agent : lien, commande ou adresse, avec de quoi les copier ou les envoyer.
struct AgentConnectDetail: View {
  let client: AgentClient
  let endpoint: String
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
      } footer: {
        Text(
          "Claude Team ou Enterprise : demandez à un propriétaire de l’organisation d’ajouter le connecteur, puis connectez-vous."
        )
      }
    }
  }

  @ViewBuilder private var codex: some View {
    let command = AgentConnection.codexCommand(endpoint: endpoint)
    Section {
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

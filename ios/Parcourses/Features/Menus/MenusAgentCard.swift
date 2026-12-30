import Foundation
import SwiftUI

/// Agent connecté du compte, tel que `snapshot` le donne (#385).
nonisolated struct MenuAgent: Codable, Equatable, Sendable {
  struct Rights: Codable, Equatable, Sendable {
    let id: UUID
    let writable: Bool
  }

  /// Autre valeur : `agents` entier devient inconnu, donc aucune carte.
  enum Kind: String, Codable, Sendable {
    case oauth, token
  }

  let clientId: String
  let name: String?
  let kind: Kind
  let calendars: [Rights]

  enum CodingKeys: String, CodingKey {
    case clientId = "client_id"
    case name, kind, calendars
  }

  func rights(on calendar: UUID) -> Rights? { calendars.first { $0.id == calendar } }

  /// Nom dans une phrase.
  var displayName: String {
    let name = name?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
    return name.isEmpty ? "Votre agent" : name
  }
}

/// Carte « agent » d'un calendrier vide (#385). Règles et textes communs avec Android :
/// `shared/test-vectors/menus-agent-card/` (référence `shared/reference/menus_agent_card.ts`).
struct MenusAgentCard: Equatable {
  enum State: String {
    case connect, ask, readOnly
  }

  let state: State
  let title: String
  let text: String
  let button: String
  /// Agent auquel le bouton donne l'écriture ; `nil` : le bouton n'en donne pas.
  var grantClientId: String?

  /// Les droits d'un jeton sont fixés à sa création.
  private static let tokenText = "Les droits d’un jeton ne changent pas. Créez-en un autre, avec l’écriture."

  /// `agents` à `nil` : état inconnu (serveur ou cache d'avant #385), donc aucune carte.
  static func card(agents: [MenuAgent]?, calendar: MenuCalendar?, entries: [MenuEntry]) -> MenusAgentCard? {
    guard let agents, let calendar, calendar.role == "owner" || calendar.role == "editor",
      !entries.contains(where: { $0.calendarId == calendar.id })
    else { return nil }
    guard let agent = agents.first else {
      return MenusAgentCard(
        state: .connect, title: "Vos menus, préparés par votre agent IA",
        text:
          "Demandez vos repas à Claude, Grok ou ChatGPT. L’agent choisit les recettes et les pose ici, jour par jour.",
        button: "Connecter un agent")
    }
    let writers = agents.filter { $0.rights(on: calendar.id)?.writable == true }
    if let writer = writers.first {
      let isOne = writers.count == 1
      return MenusAgentCard(
        state: .ask,
        title: isOne
          ? "\(writer.displayName) peut remplir ce calendrier" : "Vos agents peuvent remplir ce calendrier",
        text: isOne
          ? "Demandez-lui vos repas, ils arriveront ici." : "Demandez vos repas à l’un d’eux, ils arriveront ici.",
        button: "Copier la demande")
    }
    if agents.count > 1 {
      return MenusAgentCard(
        state: .readOnly, title: "Vos agents ne peuvent pas encore ajouter de plats",
        text: agents.allSatisfy { $0.kind == .token }
          ? tokenText : "Donnez l’écriture à l’un de vos agents en le connectant de nouveau.",
        button: "Voir mes agents")
    }
    let title = "\(agent.displayName) ne peut pas encore ajouter de plats"
    if agent.kind == .token {
      return MenusAgentCard(
        state: .readOnly, title: title,
        text: tokenText, button: "Voir mes agents")
    }
    return MenusAgentCard(
      state: .readOnly, title: title,
      text: agent.rights(on: calendar.id) == nil
        ? "Il n’a pas accès à ce calendrier. Vous pouvez le lui donner ici."
        : "Il lit ce calendrier, sans pouvoir le modifier. Vous pouvez lui en donner le droit ici.",
      button: "Autoriser l’écriture", grantClientId: agent.clientId)
  }

  /// Droits à envoyer avec `agent_grant`, qui remplace tous ceux de l'agent : les siens, plus l'écriture ici.
  static func grantCalendars(agent: MenuAgent, calendarId: UUID) -> [MenuAgent.Rights] {
    agent.calendars.filter { $0.id != calendarId } + [MenuAgent.Rights(id: calendarId, writable: true)]
  }

  /// Premiers plats reçus : lundi de la semaine à montrer, ou `nil` pour ne pas bouger. Seulement si le calendrier était
  /// connu et vide, si la semaine en cours est affichée et si elle reste vide. Jours au format des menus.
  static func firstMealWeek(wasEmpty: Bool, dates: [String], shownWeek: String, today: String) -> String? {
    guard wasEmpty, shownWeek == monday(today), !dates.contains(where: { monday($0) == shownWeek }) else { return nil }
    return dates.filter { $0 > today }.min().flatMap(monday)
  }

  private static func monday(_ day: String) -> String? {
    MenuWeek.date(day).map { HomeSummary.dayString(MenuWeek.start(of: $0)) }
  }
}

/// Plats du calendrier affiché, pour voir arriver les premiers (#385).
nonisolated struct CalendarMeals: Equatable {
  let calendarId: UUID?
  let dates: [String]

  init(_ snapshot: MenuSnapshot, calendarId: UUID?) {
    self.calendarId = snapshot.calendars.contains { $0.id == calendarId } ? calendarId : nil
    dates = snapshot.entries.filter { $0.calendarId == calendarId }.map(\.date)
  }

  /// Même calendrier, connu et vide avant.
  func areFirst(after old: CalendarMeals) -> Bool {
    calendarId != nil && old.calendarId == calendarId && old.dates.isEmpty
  }
}

struct MenusAgentCardView: View {
  let card: MenusAgentCard
  let isBusy: Bool
  let action: () -> Void

  var body: some View {
    VStack(spacing: Space.s) {
      Image("kitchen.emptyCalendar")
        .resizable()
        .scaledToFit()
        .frame(maxWidth: 160)
        .frame(maxWidth: .infinity)
        .padding(Space.s)
        .background(Kitchen.band, in: RoundedRectangle(cornerRadius: Kitchen.Radius.photo, style: .continuous))
        .accessibilityHidden(true)
      Text(card.title)
        .font(Kitchen.Font.tonightTitle)
        .foregroundStyle(Kitchen.ink)
        .accessibilityAddTraits(.isHeader)
      Text(card.text)
        .font(Kitchen.Font.meta)
        .foregroundStyle(Kitchen.inkMuted)
      if card.state == .ask {
        AgentRequestCopy(title: card.button, kind: .tonal, identifier: "menusAgentCardAction")
      } else {
        Button(action: action) {
          Text(card.button).frame(maxWidth: .infinity)
        }
        .kitchenButton(.primary)
        .disabled(isBusy)
        .accessibilityIdentifier("menusAgentCardAction")
      }
    }
    .multilineTextAlignment(.center)
    .fixedSize(horizontal: false, vertical: true)
    .padding(.vertical, Space.m)
    .kitchenCard()
    .accessibilityElement(children: .contain)
    .accessibilityIdentifier("menusAgentCard")
  }
}

/// La demande à faire à l'agent, et de quoi la copier.
struct AgentRequestCopy: View {
  let title: String
  let kind: KitchenButtonKind
  let identifier: String
  @State private var isCopied = false

  static let copied = "Demande copiée"

  var body: some View {
    VStack(spacing: Space.s) {
      Text("« \(AgentGuide.request) »")
        .font(.callout.weight(.semibold))
        .foregroundStyle(Kitchen.ink)
        .multilineTextAlignment(.leading)
        .fixedSize(horizontal: false, vertical: true)
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(Space.s)
        .background(Kitchen.band, in: RoundedRectangle(cornerRadius: Kitchen.Radius.photo, style: .continuous))
      Button {
        UIPasteboard.general.string = AgentGuide.request
        isCopied = true
        AccessibilityNotification.Announcement(Self.copied).post()
      } label: {
        Text(title).frame(maxWidth: .infinity)
      }
      .kitchenButton(kind)
      .accessibilityIdentifier(identifier)
      if isCopied {
        Label(Self.copied, systemImage: "checkmark")
          .font(Kitchen.Font.meta)
          .foregroundStyle(Kitchen.inkMuted)
          .accessibilityIdentifier("agentsRequestCopied")
      }
    }
  }
}

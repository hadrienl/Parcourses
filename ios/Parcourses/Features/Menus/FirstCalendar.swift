import SwiftUI

/// Premier calendrier, créé là où un agent en demande un (#396) : approbation d'une connexion et jeton personnel. Le nom
/// n'est demandé que si la liste a été lue et qu'elle est vide. Mêmes noms et mêmes textes sur Android
/// (`FirstCalendar.kt`).
@MainActor @Observable final class FirstCalendar {
  enum Reading { case loading, done, failed }

  /// Limite du serveur (`menus.calendars.name`), en points de code comme `char_length`.
  static let nameLimit = 100
  static let prompt = "Donnez un nom à votre premier calendrier."
  static let nameNeeded = "Donnez un nom au calendrier pour continuer."
  static let nameTooLong = "Ce nom est trop long : 100 caractères au plus."
  static let unread = "Calendriers indisponibles. Vérifiez la connexion et utilisez un compte e-mail."
  static let failure = "Le calendrier n’a pas pu être créé. Vérifiez la connexion, puis réessayez."
  static let unsure = "Le calendrier a peut-être été créé. Relisez vos calendriers avant de recommencer."
  static let changed = "Vos calendriers ont changé. Vérifiez ceux que vous partagez, puis réessayez."

  var name = MenusModel.defaultCalendarName
  /// Écriture permise à l'agent sur le calendrier à créer ; cochée d'avance, contrairement à un calendrier existant.
  var writable = true
  /// Nom envoyé, tant que le calendrier créé n'est ni trouvé ni coché.
  private var sent: String?
  private(set) var reading = Reading.loading
  private(set) var isCreating = false
  /// Pourquoi la dernière création n'a pas abouti.
  private(set) var message: String?
  /// Calendrier créé ici : montré même si la relecture qui suit a échoué, pour ne jamais en créer un second.
  private var created: MenuCalendar?
  private let menus: MenusModel

  init(menus: MenusModel) { self.menus = menus }

  var calendars: [MenuCalendar] {
    let known = menus.snapshot.calendars
    guard let created, !known.contains(where: { $0.id == created.id }) else { return known }
    return known + [created]
  }

  /// Aucun calendrier, le serveur vient de le dire : ni pendant une lecture, ni après une lecture en échec.
  var isNeeded: Bool { reading == .done && calendars.isEmpty }

  private var cleanName: String { name.trimmingCharacters(in: .whitespacesAndNewlines) }

  /// Ce qui empêche de créer, écrit sous le champ.
  var problem: String? {
    if cleanName.isEmpty { return Self.nameNeeded }
    return cleanName.unicodeScalars.count > Self.nameLimit ? Self.nameTooLong : nil
  }

  func read() async {
    reading = .loading
    message = nil
    reading = await menus.readAgain() ? .done : .failed
  }

  /// Calendrier créé ici, retrouvé par une relecture : le droit choisi lui revient. Jamais à un calendrier existant.
  var foundRights: [UUID: Bool]? {
    guard writable, calendars.count == 1, let found = calendars.first, found.role == "owner", found.name == sent
    else { return nil }
    return [found.id: true]
  }

  /// Crée le calendrier et rend le droit choisi. `nil` si rien n'est sûr : `message` dit pourquoi.
  func create() async -> [UUID: Bool]? {
    guard isNeeded, !isCreating, problem == nil else { return nil }
    isCreating = true
    defer { isCreating = false }
    message = nil
    let sent = cleanName
    self.sent = sent
    if let id = await menus.createFirstCalendar(named: sent) {
      created = MenuCalendar(id: id, name: sent, role: "owner", suggestedStart: nil)
      self.sent = nil
      return [id: writable]
    }
    // Réponse perdue : le calendrier existe peut-être. La liste relue tranche, sinon un autre nom ferait un doublon.
    await read()
    guard let found = calendars.first else {
      message = reading == .done ? Self.failure : Self.unsure
      return nil
    }
    if calendars.count == 1, found.role == "owner", found.name == sent {
      self.sent = nil
      return [found.id: writable]
    }
    message = Self.changed
    return nil
  }

  /// Autre compte : rien de l'ancien ne reste.
  func reset() {
    created = nil
    name = MenusModel.defaultCalendarName
    writable = true
    sent = nil
    message = nil
    reading = .loading
  }
}

/// À la place de la liste des calendriers quand elle est vide : le nom du premier, ou l'état de la lecture.
struct FirstCalendarFields: View {
  @Bindable var first: FirstCalendar
  var writingNote: String?
  let retry: () async -> Void

  var body: some View {
    if first.isCreating || first.isNeeded {
      Group {
        Text(FirstCalendar.prompt).accessibilityIdentifier("firstCalendarPrompt")
        VStack(alignment: .leading, spacing: Space.xs) {
          Text("Nom du calendrier").font(.footnote).foregroundStyle(.secondary).accessibilityHidden(true)
          TextField(
            "Nom du calendrier", text: $first.name, prompt: Text("Exemple : \(MenusModel.defaultCalendarName)")
          )
          .submitLabel(.done)
          .accessibilityHint(first.problem ?? "")
          .accessibilityIdentifier("firstCalendarName")
          if let problem = first.problem {
            Text(problem).font(.footnote).fixedSize(horizontal: false, vertical: true)
              .accessibilityIdentifier("firstCalendarProblem")
          }
        }
        Toggle(isOn: $first.writable) {
          Text("Autoriser l’écriture")
          if let writingNote { Text(writingNote) }
        }
        .accessibilityIdentifier("firstCalendarWrite")
      }
      .disabled(first.isCreating)
      .onChange(of: first.problem) { _, problem in
        if let problem { AccessibilityNotification.Announcement(problem).post() }
      }
    } else if first.calendars.isEmpty {
      if first.reading == .loading {
        Text("Chargement…").foregroundStyle(.secondary)
      } else {
        Text(FirstCalendar.unread).foregroundStyle(.secondary).accessibilityIdentifier("firstCalendarUnread")
        Button("Réessayer") { Task { await retry() } }.accessibilityIdentifier("firstCalendarRetry")
      }
    }
  }
}

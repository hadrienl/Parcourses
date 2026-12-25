import SwiftUI

/// Bandeau des plats à lancer le jour affiché (#225), sur l'accueil et en tête de la vue jour : « Pour demain : Bœuf
/// mariné, à lancer ce soir » aujourd'hui, « Pour vendredi : Bœuf mariné » un jour à venir. Un appui ouvre la recette.
struct RecipeStartBanner: View {
  let banner: RecipeStart.Banner?
  let open: (String) -> Void

  init(
    day: String, today: String = RecipeStart.localDay(.now), entries: [MenuEntry],
    open: @escaping (MenuEntry) -> Void
  ) {
    banner = RecipeStart.banner(day: day, today: today, entries: entries.map(RecipeStart.Entry.init))
    self.open = { id in
      if let entry = entries.first(where: { $0.id.uuidString == id }) { open(entry) }
    }
  }

  var body: some View {
    if let banner {
      VStack(alignment: .leading, spacing: Space.xs) {
        Label(banner.title, systemImage: "moon.stars")
          .font(Kitchen.Font.kicker)
          .foregroundStyle(Kitchen.onSaffronContainer)
          .accessibilityAddTraits(.isHeader)
        ForEach(banner.lines, id: \.entryId) { line in
          Button {
            open(line.entryId)
          } label: {
            HStack(alignment: .firstTextBaseline, spacing: Space.xs) {
              Text(line.text)
                .font(.body.weight(.semibold))
                .multilineTextAlignment(.leading)
                .fixedSize(horizontal: false, vertical: true)
              Spacer(minLength: 0)
              Image(systemName: "chevron.right").font(.footnote.weight(.semibold)).accessibilityHidden(true)
            }
            .foregroundStyle(Kitchen.onSaffronContainer)
            .frame(minHeight: 44)
            .contentShape(Rectangle())
          }
          .buttonStyle(.plain)
          .accessibilityHint("Ouvre la recette")
          .accessibilityIdentifier("recipeStart.\(line.entryId)")
        }
      }
      .padding(Space.m)
      .frame(maxWidth: .infinity, alignment: .leading)
      .background(Kitchen.saffronContainer, in: RoundedRectangle(cornerRadius: Kitchen.Radius.card))
      .accessibilityElement(children: .contain)
      .accessibilityIdentifier("recipeStart.banner")
    }
  }
}

extension View {
  /// Explication puis demande d'autorisation des notifications (#225), une fois par installation, la première fois
  /// qu'un plat à lancer d'avance est à venir. « Pas maintenant » comme un refus ne changent rien d'autre.
  /// `accountId` et `readAt` : compte de ces plats, et quand ils ont été demandés au serveur.
  func recipeStartPermissionPrompt(entries: [MenuEntry]?, accountId: UUID?, readAt: Date?) -> some View {
    modifier(RecipeStartPermissionPrompt(entries: entries, accountId: accountId, readAt: readAt))
  }
}

private struct RecipeStartPermissionPrompt: ViewModifier {
  let entries: [MenuEntry]?
  let accountId: UUID?
  let readAt: Date?
  @Environment(\.scenePhase) private var scenePhase
  @State private var asking = false
  @State private var answered = false

  private struct ScheduleInput: Equatable {
    let entries: [RecipeStart.Entry]?
    let accountId: UUID?
    let scenePhase: ScenePhase
    let answered: Bool
  }

  func body(content: Content) -> some View {
    content
      .task(
        id: ScheduleInput(
          entries: entries?.map(RecipeStart.Entry.init), accountId: accountId, scenePhase: scenePhase,
          answered: answered)
      ) {
        guard scenePhase == .active else { return }
        guard let entries, let accountId else {
          asking = false
          return
        }
        // Date inconnue : menus gardés par une version antérieure, plus anciens que toute relecture.
        await RecipeStartReminders.schedule(entries: entries, accountId: accountId, readAt: readAt ?? .distantPast)
        let shouldAsk = await RecipeStartReminders.shouldAsk(entries: entries)
        if !Task.isCancelled { asking = shouldAsk }
      }
      .alert("Être prévenu la veille ?", isPresented: $asking) {
        Button("Autoriser") {
          Task {
            await RecipeStartReminders.answer(allow: true)
            answered = true
          }
        }
        Button("Pas maintenant", role: .cancel) {
          Task { await RecipeStartReminders.answer(allow: false) }
        }
      } message: {
        Text(
          "Certains plats se lancent la veille : marinade, pâte qui lève, repos au frais. Parcourses peut vous le rappeler à 18 h, le jour où il faut les lancer."
        )
      }
  }
}

import SwiftUI

/// Vue d'un jour (#202, lot 3), poussée dans la feuille Menus : grand numéro du jour, puis une grande carte par plat
/// (bandeau composé, pastilles, durées, « Cuisiner ») ou « Soirée libre ». Jour précédent et suivant dans la barre.
struct MenuDayView: View {
  let model: MenusModel
  let cooked: Set<UUID>
  let onCook: (MenuEntry) -> Void
  /// Jour demandé, et numéro de sa dernière ouverture (`AppNavigation.menusDayOpening`).
  private let requestedDay: String
  private let opening: Int
  /// Jour affiché : Jour précédent et suivant le changent.
  @State private var day: String
  @Environment(\.dynamicTypeSize) private var typeSize
  @ScaledMetric(relativeTo: .largeTitle) private var numberSize = Kitchen.Metrics.dayNumber

  init(
    model: MenusModel, day: String, opening: Int, cooked: Set<UUID>, onCook: @escaping (MenuEntry) -> Void
  ) {
    self.model = model
    requestedDay = day
    self.opening = opening
    self.cooked = cooked
    self.onCook = onCook
    _day = State(initialValue: day)
  }

  var body: some View {
    let date = MenuWeek.date(day) ?? .now
    let menuDay = MenuWeek.menuDay(date, snapshot: model.snapshot, calendarId: model.selected, today: model.today)
    ScrollView {
      VStack(alignment: .leading, spacing: Space.s) {
        header(menuDay)
        RecipeStartBanner(
          day: day, entries: model.snapshot.entries.filter { $0.calendarId == model.selected }, open: onCook)
        if menuDay.entries.isEmpty {
          FreeEveningCard(detail: menuDay.isToday ? "Rien de prévu aujourd'hui." : "Rien de prévu ce jour-là.")
        }
        ForEach(menuDay.entries) { entry in
          DayDishCard(entry: entry, cooked: cooked.contains(entry.id)) { onCook(entry) }
        }
      }
      .padding(.horizontal, Space.m)
      .padding(.bottom, Space.m)
    }
    // Rouvert depuis l'accueil ou une notification (#391) : retour au jour demandé, sans refaire la page.
    .onChange(of: opening) { day = requestedDay }
    .background(Kitchen.canvas)
    .accessibilityIdentifier("menuDay")
    .navigationTitle(MenuWeek.dayTitle(date))
    .navigationBarTitleDisplayMode(.inline)
    .toolbar {
      ToolbarItemGroup(placement: .topBarTrailing) {
        Button("Jour précédent", systemImage: "chevron.left") { move(by: -1) }
          .accessibilityIdentifier("menuDayPrevious")
        Button("Jour suivant", systemImage: "chevron.right") { move(by: 1) }
          .accessibilityIdentifier("menuDayNext")
      }
    }
  }

  /// Grand numéro, « Jeudi · décembre », « 2 plats · courses faites » ; illustration masquée dès AX1.
  private func header(_ menuDay: MenuDay) -> some View {
    let calendar = MenuWeek.calendar()
    return HStack(alignment: .top, spacing: Space.s) {
      VStack(alignment: .leading, spacing: 2) {
        Text("\(calendar.component(.day, from: menuDay.date))")
          .font(.system(size: numberSize, weight: .heavy, design: .rounded))
          .tracking(-1)
          .foregroundStyle(Kitchen.ink)
        Text(MenuWeek.daySubtitle(menuDay.date))
          .font(Kitchen.Font.tonightTitle)
          .foregroundStyle(Kitchen.ink)
        Text(MenuWeek.dayMeta(menuDay.entries))
          .font(Kitchen.Font.meta)
          .foregroundStyle(Kitchen.inkMuted)
      }
      .frame(maxWidth: .infinity, alignment: .leading)
      if !typeSize.isAccessibilitySize {
        KitchenBasket(width: 84)
      }
    }
    .padding(Space.m)
    .background(Kitchen.band, in: RoundedRectangle(cornerRadius: Kitchen.Radius.card, style: .continuous))
    .padding(.top, Space.xs)
    .accessibilityElement(children: .ignore)
    .accessibilityLabel(
      "\(MenuWeek.fullName(menuDay.date))\(menuDay.isToday ? ", aujourd'hui" : ""), \(MenuWeek.dayMeta(menuDay.entries))"
    )
    .accessibilityAddTraits(.isHeader)
    .accessibilityIdentifier("menuDayHeader")
  }

  private func move(by days: Int) {
    day = MenuWeek.day(day, offset: days)
    let date = MenuWeek.date(day) ?? .now
    let entries = HomeSummary.tonight(in: model.snapshot, calendarId: model.selected, day: day)
    AccessibilityNotification.Announcement("\(MenuWeek.fullName(date)), \(MenuWeek.dayMeta(entries))").post()
  }
}

/// Grande carte d'un plat de la vue jour : bandeau composé (`kitchen.photo.dayCard`), pastilles, nom, durées et
/// parts, « Cuisiner ». En clair, la vignette se fond dans un bandeau `photoBackdrop` ; en sombre, elle est posée en
/// carreau sur un bandeau `band`, qui reste sombre.
struct DayDishCard: View {
  let entry: MenuEntry
  let cooked: Bool
  let onCook: () -> Void
  @Environment(\.colorScheme) private var colorScheme

  var body: some View {
    let dark = colorScheme == .dark
    VStack(alignment: .leading, spacing: 0) {
      ZStack {
        Rectangle().fill(dark ? Kitchen.band : Kitchen.photoBackdrop)
        DishThumbnail(recipe: entry.recipe, size: Kitchen.Metrics.dayBand - (dark ? Space.s : 0))
      }
      .frame(maxWidth: .infinity)
      .frame(height: Kitchen.Metrics.dayBand)
      VStack(alignment: .leading, spacing: Space.xs) {
        VStack(alignment: .leading, spacing: 6) {
          DishChips(kinds: KitchenChip.Kind.of(entry, cooked: cooked))
          Text(entry.recipe.name)
            .font(Kitchen.Font.sectionTitle)
            .foregroundStyle(Kitchen.ink)
          Text(DishMeta.detailed(entry))
            .font(Kitchen.Font.meta)
            .foregroundStyle(Kitchen.inkMuted)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(DishSpeech.label(entry, cooked: cooked, detailed: true))
        .accessibilityIdentifier("dayDish.\(entry.id)")
        Button(action: onCook) {
          KitchenButtonLabel(title: "Cuisiner", systemImage: "frying.pan")
        }
        .kitchenButton(.primary)
        .accessibilityHint("Ouvre la recette de \(entry.recipe.name)")
        .accessibilityIdentifier("dayCook.\(entry.id)")
      }
      .padding(Space.m)
    }
    .background(Kitchen.card)
    .clipShape(RoundedRectangle(cornerRadius: Kitchen.Radius.card, style: .continuous))
  }
}

/// Écran Menus sans calendrier : illustration, promesse, « Créer un calendrier », « Connecter mon agent » et les trois
/// étapes. L'illustration reste aux grandes tailles de texte (`kitchen.illustration.largeText`).
struct MenusEmptyState: View {
  let onCreate: () -> Void
  let onAgents: () -> Void
  @Environment(\.dynamicTypeSize) private var typeSize

  private static let steps = [
    "Un calendrier, partagé ou non", "L'agent propose les plats", "La liste de courses suit",
  ]

  var body: some View {
    VStack(spacing: Space.m) {
      Image("kitchen.emptyCalendar")
        .resizable()
        .scaledToFit()
        .frame(maxWidth: Kitchen.Metrics.emptyCalendar)
        .accessibilityHidden(true)
      VStack(spacing: Space.xs) {
        Text("Votre semaine en un coup d'œil")
          .font(Kitchen.Font.screenTitle)
          .foregroundStyle(Kitchen.ink)
          .accessibilityAddTraits(.isHeader)
        Text(
          "Créez un calendrier, puis laissez votre agent y proposer des recettes. Les courses se préparent toutes seules."
        )
        .font(Kitchen.Font.meta)
        .foregroundStyle(Kitchen.inkMuted)
      }
      .multilineTextAlignment(.center)
      .fixedSize(horizontal: false, vertical: true)
      VStack(spacing: Space.xs) {
        Button(action: onCreate) {
          Text("Créer un calendrier").frame(maxWidth: .infinity)
        }
        .kitchenButton(.primary)
        .accessibilityIdentifier("menusCreateCalendar")
        Button(action: onAgents) {
          Text("Connecter mon agent").frame(maxWidth: .infinity)
        }
        .kitchenButton(.tonal)
        .accessibilityIdentifier("menusConnectAgent")
      }
      // En colonne dès xxLarge : trois cartes côte à côte n'ont qu'environ 90 pt de texte, et « calendrier, » s'y
      // coupe en plein mot.
      let layout =
        typeSize >= .xxLarge
        ? AnyLayout(VStackLayout(alignment: .leading, spacing: Space.xs))
        : AnyLayout(HStackLayout(alignment: .top, spacing: Space.xs))
      layout {
        ForEach(Array(Self.steps.enumerated()), id: \.offset) { index, text in
          VStack(alignment: .leading, spacing: 4) {
            Text("\(index + 1)")
              .font(.headline.weight(.heavy))
              .foregroundStyle(Kitchen.accent)
            Text(text)
              .font(.footnote)
              .foregroundStyle(Kitchen.inkMuted)
              .fixedSize(horizontal: false, vertical: true)
          }
          .padding(Space.s)
          .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
          .background(Kitchen.card, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
          .accessibilityElement(children: .combine)
          .accessibilityLabel("Étape \(index + 1) : \(text)")
        }
      }
    }
    .padding(.top, Space.l)
    .frame(maxWidth: .infinity)
    // Conteneur : sans `.contain`, l'identifiant se recopierait sur chaque enfant et masquerait ceux des boutons.
    .accessibilityElement(children: .contain)
    .accessibilityIdentifier("menusEmpty")
  }
}

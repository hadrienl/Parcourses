import SwiftUI

// Composants de l'accueil, direction « Marché » (#202, lot 2). Noms repris de `kitchen.components`, communs à
// iOS et Android.

/// En-tête : salutation, date du jour en titre, illustration décorative (masquée aux tailles d'accessibilité).
struct HomeHeader: View {
  let date: Date
  /// Heure de la salutation : `date` ne change qu'avec le jour.
  let hour: Int
  @Environment(\.dynamicTypeSize) private var typeSize

  var body: some View {
    HStack(alignment: .top, spacing: Space.s) {
      VStack(alignment: .leading, spacing: 2) {
        Text(HomeSummary.greeting(hour: hour))
          .font(Kitchen.Font.greeting)
          .foregroundStyle(Kitchen.inkMuted)
        Text(HomeSummary.dateTitle(date))
          .font(Kitchen.Font.dateTitle)
          .foregroundStyle(Kitchen.ink)
          .accessibilityAddTraits(.isHeader)
          .accessibilityIdentifier("homeDate")
      }
      .frame(maxWidth: .infinity, alignment: .leading)
      // `kitchen.illustration.largeText` : masquée dès AX1.
      if !typeSize.isAccessibilitySize {
        KitchenBasket(width: Kitchen.Metrics.homeIllustration)
      }
    }
    .fixedSize(horizontal: false, vertical: true)
  }
}

/// Pastille d'état d'un plat (`kitchen.color.status`) : la couleur double toujours un libellé.
struct KitchenChip: View {
  enum Kind: Hashable {
    case ready
    case outdated
    /// Toutes les étapes cochées sur ce téléphone (#184) : `inkMuted` et coche, sans fond.
    case cooked
    case startAhead(Int)

    var title: String {
      switch self {
      case .ready: "Prêt à cuisiner"
      case .outdated: "Modifié depuis les courses"
      case .cooked: "Cuisiné"
      case .startAhead(let days): RecipeStart.startLabel(days)
      }
    }
  }

  let kind: Kind

  var body: some View {
    HStack(spacing: 4) {
      if case .startAhead = kind {
        Image(systemName: "moon.stars").accessibilityHidden(true)
      } else if kind != .outdated {
        Image(systemName: "checkmark").accessibilityHidden(true)
      }
      Text(kind.title)
    }
    .font(Kitchen.Font.chip)
    .foregroundStyle(foreground)
    .padding(.horizontal, kind == .cooked ? 0 : 10)
    .padding(.vertical, 4)
    .background(background, in: Capsule())
  }

  private var foreground: Color {
    switch kind {
    case .ready: Kitchen.onHerbContainer
    case .outdated: Kitchen.onAccentContainer
    case .cooked: Kitchen.inkMuted
    case .startAhead: Kitchen.onSaffronContainer
    }
  }

  private var background: Color {
    switch kind {
    case .ready: Kitchen.herbContainer
    case .outdated: Kitchen.accentContainer
    case .cooked: .clear
    case .startAhead: Kitchen.saffronContainer
    }
  }
}

/// Carte « Aujourd'hui » : le plat du jour du calendrier choisi, « Cuisiner » et « Demain » ; ou « Rien de prévu
/// aujourd'hui ».
struct TonightCard: View {
  let dishes: [MenuEntry]
  let onCook: (MenuEntry) -> Void
  let onMenus: () -> Void
  /// Ouvre la vue jour de demain (#202, lot 3).
  let onTomorrow: () -> Void
  @Environment(\.dynamicTypeSize) private var typeSize

  var body: some View {
    VStack(alignment: .leading, spacing: Space.s) {
      if let dish = dishes.first {
        // Grand texte : la carte s'empile et la vignette, décorative, laisse la place au texte.
        HStack(alignment: .center, spacing: Space.s) {
          if !typeSize.isAccessibilitySize {
            DishThumbnail(recipe: dish.recipe, size: Kitchen.Metrics.tonight)
          }
          details(dish)
        }
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("tonightDish")
        buttons {
          Button {
            onCook(dish)
          } label: {
            KitchenButtonLabel(title: "Cuisiner", systemImage: "frying.pan")
          }
          .kitchenButton(.primary)
          .accessibilityHint("Ouvre la recette de \(dish.recipe.name)")
          .accessibilityIdentifier("tonightCook")
          tomorrowButton
        }
      } else {
        VStack(alignment: .leading, spacing: 4) {
          KitchenKicker(text: "Aujourd'hui")
          Text("Rien de prévu aujourd'hui")
            .font(Kitchen.Font.tonightTitle)
            .foregroundStyle(Kitchen.ink)
          Text("Une soirée libre. Ajoutez un plat depuis vos menus.")
            .font(Kitchen.Font.meta)
            .foregroundStyle(Kitchen.inkMuted)
        }
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("tonightFree")
        buttons {
          Button("Voir les menus", action: onMenus)
            .kitchenButton(.tonal)
          tomorrowButton
        }
      }
    }
    .padding(.vertical, Space.s)
  }

  /// Deux boutons côte à côte ; l'un sous l'autre aux tailles d'accessibilité.
  private func buttons<Content: View>(@ViewBuilder _ content: () -> Content) -> some View {
    let layout =
      typeSize.isAccessibilitySize
      ? AnyLayout(VStackLayout(alignment: .leading, spacing: Space.xs))
      : AnyLayout(HStackLayout(spacing: Space.xs))
    return layout { content() }
  }

  private var tomorrowButton: some View {
    Button("Demain", action: onTomorrow)
      .kitchenButton(.tonal)
      .accessibilityLabel("Demain")
      .accessibilityHint("Ouvre les plats de demain")
      .accessibilityIdentifier("tonightTomorrow")
  }

  private func details(_ dish: MenuEntry) -> some View {
    VStack(alignment: .leading, spacing: 4) {
      KitchenKicker(text: "Aujourd'hui")
      Text(dish.recipe.name)
        .font(Kitchen.Font.tonightTitle)
        .foregroundStyle(Kitchen.ink)
      Text(DishMeta.compact(dish))
        .font(Kitchen.Font.meta)
        .foregroundStyle(Kitchen.inkMuted)
      if dishes.count > 1 {
        Text("Et aussi : \(dishes.dropFirst().map(\.recipe.name).joined(separator: ", "))")
          .font(Kitchen.Font.meta)
          .foregroundStyle(Kitchen.inkMuted)
      }
      DishChips(kinds: KitchenChip.Kind.of(dish, cooked: false))
        .padding(.top, 2)
    }
    .frame(maxWidth: .infinity, alignment: .leading)
  }
}

/// Bande des sept jours de la semaine en cours. Aujourd'hui en accent ; un jour avec un plat porte la vignette ronde
/// de son premier plat, un jour vide un cercle en pointillé. Un appui ouvre la vue du jour (#202, lot 3). Une seule
/// mise en page à toutes les tailles (l'audit Dynamic Type rejette les vues remplacées quand le texte grandit) : un
/// défilement horizontal où chaque jour prend un septième de la largeur, et davantage quand son texte grandit ; la
/// bande défile alors.
struct WeekStrip: View {
  let days: [WeekDay]
  let onDay: (String) -> Void
  @ScaledMetric(relativeTo: .headline) private var minCellWidth = Kitchen.Metrics.weekDayMinWidth
  private static let spacing: CGFloat = 4

  var body: some View {
    ScrollView(.horizontal) {
      HStack(spacing: Self.spacing) { cells }
    }
    .scrollIndicators(.hidden)
    .scrollBounceBehavior(.basedOnSize, axes: .horizontal)
    .padding(.vertical, Space.xs)
    .accessibilityIdentifier("weekStrip")
  }

  private var cells: some View {
    ForEach(days) { day in
      Button {
        onDay(day.id)
      } label: {
        VStack(spacing: 4) {
          Text(day.letter)
            .font(.footnote.weight(.semibold))
            .foregroundStyle(day.isToday ? Kitchen.onAccent : Kitchen.inkMuted)
          Text("\(day.number)")
            .font(.headline)
            .foregroundStyle(day.isToday ? Kitchen.onAccent : Kitchen.ink)
          mark(day)
        }
        .padding(.vertical, 6)
        .padding(.horizontal, 2)
        .frame(minHeight: Kitchen.Metrics.weekDayMinHeight)
        .containerRelativeFrame(.horizontal) { length, _ in
          max(minCellWidth, (length - 6 * Self.spacing) / 7)
        }
        .background(
          day.isToday ? Kitchen.accent : Color.clear, in: RoundedRectangle(cornerRadius: 16, style: .continuous)
        )
        .contentShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
      }
      .buttonStyle(.plain)
      .accessibilityElement(children: .ignore)
      .accessibilityLabel(label(day))
      .accessibilityHint("Ouvre la journée")
      .accessibilityAddTraits(.isButton)
      .accessibilityIdentifier("weekDay.\(day.id)")
    }
  }

  @ViewBuilder private func mark(_ day: WeekDay) -> some View {
    let size = Kitchen.Metrics.weekStrip
    if let recipe = day.firstRecipe {
      DishThumbnail(recipe: recipe, size: size, shape: .circle)
        .overlay(Circle().strokeBorder(day.isToday ? Kitchen.onAccent : Color.clear, lineWidth: 1.5))
    } else {
      Circle()
        .strokeBorder(
          day.isToday ? Kitchen.onAccent : Kitchen.outline, style: StrokeStyle(lineWidth: 1.5, dash: [3, 3])
        )
        .frame(width: size, height: size)
    }
  }

  private func label(_ day: WeekDay) -> String {
    var parts = [day.fullName]
    if day.isToday { parts.append("aujourd'hui") }
    parts.append(day.dishes.isEmpty ? "aucun plat" : day.dishes.joined(separator: ", "))
    return parts.joined(separator: ", ")
  }
}

/// Courses en cours : progression et prochains articles à prendre (en texte, en attendant les photos de #182).
struct ShoppingCard: View {
  let list: ListSummary

  var body: some View {
    VStack(alignment: .leading, spacing: Space.s) {
      HStack(alignment: .center, spacing: Space.s) {
        Image(systemName: "cart.fill")
          .font(.title2)
          .foregroundStyle(Kitchen.herb)
          .accessibilityHidden(true)
        VStack(alignment: .leading, spacing: 4) {
          // Hauteur de chaque texte imposée par son contenu : dans la cellule de `List` qui porte la carte (balayage,
          // #213), le texte sur plusieurs lignes était rogné aux grandes tailles (audit « Text clipped »).
          Text(list.name)
            .font(Kitchen.Font.dishName)
            .foregroundStyle(Kitchen.ink)
            .fixedSize(horizontal: false, vertical: true)
          Text(progressText)
            .font(Kitchen.Font.meta)
            .foregroundStyle(Kitchen.inkMuted)
            .fixedSize(horizontal: false, vertical: true)
          KitchenProgressBar(fraction: list.total == 0 ? 0 : Double(list.checked) / Double(list.total))
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        Image(systemName: "chevron.right")
          .foregroundStyle(Kitchen.inkMuted)
          .accessibilityHidden(true)
      }
      if !list.upcoming.isEmpty {
        Text("À prendre\u{00A0}: \(Text(upcomingText).foregroundStyle(Kitchen.ink))")
          .font(Kitchen.Font.meta)
          .foregroundStyle(Kitchen.inkMuted)
          .fixedSize(horizontal: false, vertical: true)
      }
    }
    .padding(.vertical, Space.s)
    .contentShape(Rectangle())
    .accessibilityElement(children: .combine)
    .accessibilityLabel(accessibilityText)
  }

  private var progressText: String {
    let base = "\(list.checked) sur \(list.total) article\(list.total > 1 ? "s" : "")"
    return list.access.isShared ? "\(base) · liste partagée" : base
  }

  private var upcomingText: String {
    let more = list.remaining - list.upcoming.count
    let names = list.upcoming.joined(separator: ", ")
    return more > 0 ? "\(names) +\(more)" : names
  }

  private var accessibilityText: String {
    var parts = ["Courses en cours", list.name, "\(list.checked) sur \(list.total) articles cochés"]
    if list.access.isShared { parts.append("liste partagée") }
    if !list.upcoming.isEmpty {
      let more = list.remaining - list.upcoming.count
      parts.append(
        "à prendre : \(list.upcoming.joined(separator: ", "))" + (more > 0 ? " et \(more) autres" : ""))
    }
    return parts.joined(separator: ", ")
  }
}

/// Barre de progression : `herb` sur `divider`. Décorative, le texte porte le compte. Sans `GeometryReader` : sa
/// largeur proposée fausse la mise en page à chaud des textes voisins (audit Dynamic Type).
struct KitchenProgressBar: View {
  let fraction: Double

  var body: some View {
    Rectangle()
      .fill(Kitchen.herb)
      .scaleEffect(x: min(max(fraction, 0), 1), y: 1, anchor: .leading)
      .frame(maxWidth: .infinity)
      .frame(height: Kitchen.Metrics.progressHeight)
      .background(Kitchen.divider)
      .clipShape(Capsule())
      .accessibilityHidden(true)
  }
}

/// Titre de section de l'accueil, avec une action à droite (« Menus »).
struct HomeSectionTitle<Trailing: View>: View {
  let title: String
  @ViewBuilder var trailing: Trailing

  var body: some View {
    HStack(alignment: .firstTextBaseline) {
      Text(title)
        .font(Kitchen.Font.sectionTitle)
        .foregroundStyle(Kitchen.ink)
        .accessibilityAddTraits(.isHeader)
      Spacer(minLength: Space.s)
      trailing
    }
    .textCase(nil)
  }
}

extension HomeSectionTitle where Trailing == EmptyView {
  init(title: String) {
    self.init(title: title) { EmptyView() }
  }
}

/// Libellé d'un bouton pleine largeur : titre et icône ; titre seul aux tailles d'accessibilité, où l'icône coupait le
/// titre en plein mot (« Cuisi-ner », AX5).
struct KitchenButtonLabel: View {
  let title: String
  let systemImage: String
  @Environment(\.dynamicTypeSize) private var typeSize

  var body: some View {
    // Une seule vue, dont seule l'icône disparaît : l'audit Dynamic Type rejette les vues remplacées à chaud.
    Label {
      Text(title)
    } icon: {
      if !typeSize.isAccessibilitySize { Image(systemName: systemImage) }
    }
    .frame(maxWidth: .infinity)
  }
}

/// Boutons de la cuisine (`kitchen.radius.button` : capsule). `primary` : accent plein ; `tonal` : `accentContainer`.
enum KitchenButtonKind {
  case primary
  case tonal
}

private struct KitchenButtonStyle: ButtonStyle {
  let kind: KitchenButtonKind
  @Environment(\.isEnabled) private var isEnabled
  @Environment(\.colorSchemeContrast) private var contrast

  func makeBody(configuration: Configuration) -> some View {
    let fill = kind == .primary ? Kitchen.accent : Kitchen.accentContainer
    let text = kind == .primary ? Kitchen.onAccent : Kitchen.onAccentContainer
    configuration.label
      .font(.body.weight(.bold))
      // Désactivé : texte secondaire sur le filet ; l'encre en Contraste augmenté, où le filet fonce.
      .foregroundStyle(isEnabled ? text : (contrast == .increased ? Kitchen.ink : Kitchen.inkMuted))
      .padding(.horizontal, Space.l)
      .padding(.vertical, Space.xs / 2)
      .frame(minHeight: kind == .primary ? TicketMetrics.touchMin + 4 : TicketMetrics.touchMin)
      .background(isEnabled ? fill : Kitchen.band, in: Capsule())
      .opacity(configuration.isPressed ? 0.8 : 1)
      .contentShape(Capsule())
  }
}

extension View {
  func kitchenButton(_ kind: KitchenButtonKind) -> some View {
    buttonStyle(KitchenButtonStyle(kind: kind))
  }

  /// Carte de l'accueil : fond `card`, rayon `kitchen.radius.marche.card`.
  func kitchenCard() -> some View {
    padding(.horizontal, Space.m)
      .frame(maxWidth: .infinity, alignment: .leading)
      .background(Kitchen.card, in: RoundedRectangle(cornerRadius: Kitchen.Radius.card, style: .continuous))
  }

  /// Ligne d'une carte de l'accueil : fond `card`, filets `divider`.
  func kitchenRow() -> some View {
    listRowInsets(EdgeInsets(top: 0, leading: Space.m, bottom: 0, trailing: Space.m))
      .listRowBackground(Kitchen.card)
      .listRowSeparatorTint(Kitchen.divider)
  }

  /// À poser sur une `List` : elle garde la teinte des filets déjà affichés quand le mois ou le réglage change (#285).
  /// Elle est alors refaite, et l'état tenu par ses lignes repart à neuf : le garder dans la page qui la contient.
  func redrawnWithMonth() -> some View { id(MonthlyTheme.shared.look.palette) }
}

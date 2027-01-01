import SwiftUI

// Composants « Marché » de la recette en cuisine (#202, lot 3, PR B) : en-tête, cases, numéros d'étape, anneaux de
// progression, fin de recette. Noms repris de `kitchen.components`, communs à iOS et Android.

/// En-tête de recette (`RecipeHeader`) : bandeau photo, titre, puces de durée et de parts. Tant qu'il n'existe pas de
/// photo du plat, la vignette est composée des ingrédients, et la légende le dit, sur le bandeau, jamais sur la photo.
/// En clair, la vignette se fond dans un bandeau `photoBackdrop` ; en sombre, elle est posée en carreau sur `band`.
/// Tailles d'accessibilité : ni bandeau ni légende, la liste des ingrédients remonte sous le titre.
struct RecipeHeader: View {
  let entry: MenuEntry
  @Environment(\.colorScheme) private var colorScheme
  @Environment(\.dynamicTypeSize) private var typeSize

  var body: some View {
    VStack(alignment: .leading, spacing: Space.s) {
      if entry.calendarId == MenuFavorite.noCalendar, let photo = RecipePhotoStore.image(entry.id) {
        Image(uiImage: photo).resizable().scaledToFit().accessibilityLabel(entry.recipe.name)
      } else if entry.recipe.image != nil {
        MenuImageView(photo: entry.recipe.image, variant: .full, label: entry.recipe.name) {
          if !typeSize.isAccessibilitySize { band }
        }
      } else if !typeSize.isAccessibilitySize {
        band
      }
      Text(entry.recipe.name)
        .font(Kitchen.Font.recipeTitle)
        .foregroundStyle(Kitchen.ink)
        .accessibilityAddTraits(.isHeader)
      chips
    }
    .accessibilityElement(children: .contain)
    .accessibilityIdentifier("recipeHeader")
  }

  private var band: some View {
    VStack(spacing: Space.xs) {
      DishThumbnail(recipe: entry.recipe, size: Kitchen.Metrics.recipeHeader, announces: true)
      if !DishPhotos.photos(for: entry.recipe).isEmpty {
        Text("Ingrédients principaux")
          .font(.caption)
          .foregroundStyle(Kitchen.inkMuted)
          .fixedSize(horizontal: false, vertical: true)
          .accessibilityIdentifier("recipe.photoCaption")
      }
    }
    .padding(Space.s)
    .frame(maxWidth: .infinity)
    .background(
      colorScheme == .dark ? Kitchen.band : Kitchen.photoBackdrop,
      in: RoundedRectangle(cornerRadius: Kitchen.Radius.card, style: .continuous))
  }

  /// Puces de temps et de parts : à la suite, repliées à la ligne quand la largeur manque ; une par ligne aux tailles
  /// d'accessibilité (#225).
  private var chips: some View {
    let layout =
      typeSize.isAccessibilitySize
      ? AnyLayout(VStackLayout(alignment: .leading, spacing: Space.xs)) : AnyLayout(ChipFlowLayout(spacing: Space.xs))
    return layout {
      ForEach(entry.recipe.times.chips, id: \.systemImage) { time in
        chip(time.text, systemImage: time.systemImage, spoken: time.spoken, emphasized: time.emphasized)
      }
      servings
    }
  }

  private var servings: some View {
    chip(
      entry.servings == nil ? "Quantités pour une personne · parts à préciser" : DishMeta.servings(entry.servings),
      systemImage: "person.2", spoken: nil)
  }

  /// Puce à contour : icône décorative, texte `ink` sur `card`. Un seul élément d'accessibilité, la capsule entière,
  /// lu en toutes lettres (« Préparation 15 minutes ») : avec le texte seul pour élément, l'audit signalait la puce
  /// comme un texte affiché hors de l'accessibilité (« Potentially inaccessible text », sur chaque audit « recette »,
  /// iOS 18.6 et 27.2, runs 48983678678 et 49009128081 ; essai local : plus aucun constat sans les puces, ou avec
  /// l'en-tête lu d'un bloc).
  private func chip(_ text: String, systemImage: String, spoken: String?, emphasized: Bool = false) -> some View {
    HStack(spacing: 4) {
      Image(systemName: systemImage)
      Text(text)
        .fixedSize(horizontal: false, vertical: true)
    }
    .font(Kitchen.Font.chip)
    .foregroundStyle(emphasized ? Kitchen.onSaffronContainer : Kitchen.ink)
    .padding(.horizontal, 10)
    .padding(.vertical, 6)
    .background(emphasized ? Kitchen.saffronContainer : Kitchen.card, in: Capsule())
    .overlay(Capsule().strokeBorder(Kitchen.outline, lineWidth: 1))
    .accessibilityElement(children: .ignore)
    .accessibilityLabel(spoken ?? text)
    .accessibilityAddTraits(.isStaticText)
  }
}

/// Puces à la suite, repliées à la ligne quand la largeur manque. Une puce plus large que la ligne passe sur plusieurs
/// lignes de texte.
struct ChipFlowLayout: Layout {
  let spacing: CGFloat

  func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
    let frames = frames(width: proposal.width ?? .infinity, subviews: subviews)
    return CGSize(width: frames.map(\.maxX).max() ?? 0, height: frames.map(\.maxY).max() ?? 0)
  }

  func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
    for (subview, frame) in zip(subviews, frames(width: bounds.width, subviews: subviews)) {
      subview.place(
        at: CGPoint(x: bounds.minX + frame.minX, y: bounds.minY + frame.minY), proposal: ProposedViewSize(frame.size))
    }
  }

  private func frames(width: CGFloat, subviews: Subviews) -> [CGRect] {
    var origin = CGPoint.zero
    var lineHeight: CGFloat = 0
    return subviews.map { subview in
      var size = subview.sizeThatFits(.unspecified)
      if size.width > width { size = subview.sizeThatFits(ProposedViewSize(width: width, height: nil)) }
      if origin.x > 0, origin.x + size.width > width {
        origin = CGPoint(x: 0, y: origin.y + lineHeight + spacing)
        lineHeight = 0
      }
      defer {
        origin.x += size.width + spacing
        lineHeight = max(lineHeight, size.height)
      }
      return CGRect(origin: origin, size: size)
    }
  }
}

/// Case ronde d'un ingrédient : `herb` pleine et cochée, ou contour `outline`.
struct KitchenCheck: View {
  let checked: Bool
  @ScaledMetric(relativeTo: .body) private var size = Kitchen.Metrics.checkBox

  var body: some View {
    let side = min(size, Kitchen.Metrics.checkBoxMax)
    ZStack {
      if checked {
        Circle().fill(Kitchen.herb)
        Image(systemName: "checkmark")
          .font(.system(size: side * 0.45, weight: .bold))
          .foregroundStyle(Kitchen.onHerb)
      } else {
        Circle().strokeBorder(Kitchen.outline, lineWidth: 2)
      }
    }
    .frame(width: side, height: side)
    .accessibilityHidden(true)
  }
}

/// Numéro d'une étape (`kitchen.color.status`) : faite, coche `herb` ; en cours, numéro `onAccent` sur `accent` ; à
/// venir, numéro `ink` dans un contour.
struct StepNumber: View {
  enum Phase {
    case done
    case current
    case upcoming
  }

  let number: Int
  let state: Phase
  @ScaledMetric(relativeTo: .body) private var size = Kitchen.Metrics.stepNumber

  var body: some View {
    let side = min(size, Kitchen.Metrics.checkBoxMax)
    ZStack {
      switch state {
      case .done:
        Circle().fill(Kitchen.herb)
        Image(systemName: "checkmark")
          .font(.system(size: side * 0.42, weight: .bold))
          .foregroundStyle(Kitchen.onHerb)
      case .current:
        Circle().fill(Kitchen.accent)
        Text("\(number)")
          .font(.system(size: side * 0.48, weight: .heavy, design: .rounded))
          .foregroundStyle(Kitchen.onAccent)
      case .upcoming:
        Circle().strokeBorder(Kitchen.outline, lineWidth: 2)
        Text("\(number)")
          .font(.system(size: side * 0.48, weight: .heavy, design: .rounded))
          .foregroundStyle(Kitchen.ink)
      }
    }
    .frame(width: side, height: side)
    .accessibilityHidden(true)
  }
}

/// Anneau de progression d'un en-tête de section (`kitchen.size.progressRing`), décoratif : le texte porte le compte.
struct ProgressRing: View {
  let done: Int
  let total: Int

  var body: some View {
    let fraction = total == 0 ? 0 : min(max(Double(done) / Double(total), 0), 1)
    ZStack {
      Circle().stroke(Kitchen.divider, lineWidth: 3)
      Circle()
        .trim(from: 0, to: fraction)
        .stroke(Kitchen.herb, style: StrokeStyle(lineWidth: 3, lineCap: .round))
        .rotationEffect(.degrees(-90))
    }
    .frame(width: Kitchen.Metrics.progressRing, height: Kitchen.Metrics.progressRing)
    .accessibilityHidden(true)
  }
}

/// Fin de recette (`RecipeDoneView`), qui récompense : illustration, « Recette terminée », « Bon appétit ! », bilan
/// (ingrédients, étapes, minutes). Arrivée en ressort de 700 ms ; avec Réduire les animations, fondu de 150 ms
/// (`kitchen.motion.recipeDone`).
struct RecipeDoneView: View {
  let ingredients: (done: Int, total: Int)
  let steps: Int
  let minutes: Int?
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @Environment(\.dynamicTypeSize) private var typeSize
  @State private var shown = false

  var body: some View {
    VStack(spacing: Space.s) {
      // Seule l'illustration est animée : un texte en cours d'agrandissement ou de fondu est mesuré trop petit ou
      // trop pâle par l'audit, qui recrée la cellule quand il change la taille du texte (run 48983678678).
      Image("kitchen.recipeDone")
        .resizable()
        .scaledToFit()
        .frame(maxWidth: Kitchen.Metrics.recipeDone)
        .scaleEffect(shown || reduceMotion ? 1 : 0.6)
        .opacity(shown ? 1 : 0)
        .accessibilityHidden(true)
      Text("Recette terminée")
        .font(Kitchen.Font.screenTitle)
        .fixedSize(horizontal: false, vertical: true)
        .foregroundStyle(Kitchen.ink)
        .accessibilityAddTraits(.isHeader)
        .accessibilityIdentifier("recipe.done.title")
      Text("Bon appétit !")
        .font(.headline)
        .fixedSize(horizontal: false, vertical: true)
        .foregroundStyle(Kitchen.accent)
        .accessibilityIdentifier("recipe.done.greeting")
      let layout =
        typeSize.isAccessibilitySize
        ? AnyLayout(VStackLayout(spacing: Space.xs)) : AnyLayout(HStackLayout(alignment: .top, spacing: Space.xs))
      layout {
        // Libellés lus en toutes lettres : « 7/7 » se lirait comme une fraction.
        tile(
          "\(ingredients.done)/\(ingredients.total)", ingredients.total > 1 ? "ingrédients" : "ingrédient",
          spoken: "\(ingredients.done) ingrédients cochés sur \(ingredients.total)")
        tile("\(steps)/\(steps)", steps > 1 ? "étapes" : "étape", spoken: "\(steps) étapes faites sur \(steps)")
        if let minutes {
          tile(
            minutes >= 60 ? RecipeDuration.text(minutes) : "\(minutes)",
            minutes >= 60 ? "de cuisine" : minutes > 1 ? "minutes" : "minute",
            spoken: "\(RecipeDuration.spoken(minutes)) de cuisine")
        }
      }
      Text("Les coches restent jusqu'à « Recommencer ».")
        .font(.footnote)
        .fixedSize(horizontal: false, vertical: true)
        .foregroundStyle(Kitchen.inkMuted)
    }
    .multilineTextAlignment(.center)
    .fixedSize(horizontal: false, vertical: true)
    .frame(maxWidth: .infinity)
    .onAppear {
      withAnimation(reduceMotion ? .easeOut(duration: 0.15) : .spring(response: 0.6, dampingFraction: 0.7)) {
        shown = true
      }
    }
  }

  private func tile(_ value: String, _ caption: String, spoken: String) -> some View {
    VStack(spacing: 2) {
      Text(value)
        .font(.system(.title3, design: .rounded).weight(.heavy))
        .fixedSize(horizontal: false, vertical: true)
      Text(caption)
        .font(.footnote.weight(.semibold))
        .fixedSize(horizontal: false, vertical: true)
    }
    .foregroundStyle(Kitchen.onHerbContainer)
    .padding(.vertical, Space.xs)
    .padding(.horizontal, 4)
    .frame(maxWidth: .infinity)
    .background(Kitchen.herbContainer, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
    .accessibilityElement(children: .ignore)
    .accessibilityLabel(spoken)
  }
}

/// Plat suivant du calendrier, en bas de la fin de recette : « Demain soir · Gratin de courgettes ».
struct UpNextCard: View {
  let title: String
  let entry: MenuEntry
  @Environment(\.dynamicTypeSize) private var typeSize

  var body: some View {
    HStack(spacing: Space.s) {
      // Grand texte : la vignette laisse toute la largeur au nom du plat.
      if !typeSize.isAccessibilitySize {
        DishThumbnail(recipe: entry.recipe, size: 44)
      }
      VStack(alignment: .leading, spacing: 2) {
        Text(title)
          .font(Kitchen.Font.meta)
          .fixedSize(horizontal: false, vertical: true)
          .foregroundStyle(Kitchen.inkMuted)
        Text(entry.recipe.name)
          .font(Kitchen.Font.dishName)
          .fixedSize(horizontal: false, vertical: true)
          .foregroundStyle(Kitchen.ink)
      }
      .frame(maxWidth: .infinity, alignment: .leading)
      Image(systemName: "chevron.right")
        .foregroundStyle(Kitchen.inkMuted)
        .accessibilityHidden(true)
    }
    .padding(Space.s)
    .frame(minHeight: TicketMetrics.rowMin)
    .background(Kitchen.card, in: RoundedRectangle(cornerRadius: Kitchen.Radius.card, style: .continuous))
    .contentShape(RoundedRectangle(cornerRadius: Kitchen.Radius.card, style: .continuous))
  }
}

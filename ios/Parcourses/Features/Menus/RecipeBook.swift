import SwiftUI

/// Carnet de recettes (#202, lot 3, PR C) : les recettes des menus du calendrier choisi, réunies par nom, et les
/// recettes favorites du compte (#235), choisies d'office. Recherche par recette ou par ingrédient, filtres
/// « Favoris · n », « Cette semaine · n », « Prêtes », « Déjà cuisinées », « Toutes », grille de
/// cartes (une seule colonne aux tailles d'accessibilité). Un appui ouvre la recette en cuisine sur son dernier jour
/// prévu. Sans `NavigationStack` propre : poussée dans la feuille Menus (ou placée dans un
/// onglet), elle hérite de la pile de son hôte, qui présente la recette (`onOpen`).
struct RecipeBook: View {
  let model: MenusModel
  /// Plats cuisinés sur ce téléphone, calculés par l'hôte (`RecipeProgressStore.cookedEntryIds`).
  let cooked: Set<UUID>
  let onOpen: (MenuEntry) -> Void
  /// Copie d'une recette favorite (#235), ouverte en cuisine par l'hôte.
  var onOpenFavorite: (MenuFavorite) -> Void = { _ in }
  @State private var query = ""
  @State private var filter: RecipeBookFilter?
  @Environment(AccountSession.self) private var account: AccountSession?
  @Environment(\.dynamicTypeSize) private var typeSize

  var body: some View {
    let today = HomeSummary.dayString(model.today)
    let weekStart = MenuWeek.start(of: model.today)
    let weekEnd = MenuWeek.calendar().date(byAdding: .day, value: 6, to: weekStart) ?? weekStart
    let range = (HomeSummary.dayString(weekStart), HomeSummary.dayString(weekEnd))
    let entries = model.snapshot.entries.filter { $0.calendarId == model.calendar?.id }
    let all = RecipeBookIndex.items(entries, cooked: cooked, today: today)
    let thisWeek = RecipeBookIndex.filter(all, .thisWeek, weekStart: range.0, weekEnd: range.1)
    let favorites = model.snapshot.favorites
    // Sans choix : « Favoris » (#235), même vide : l'état vide mène à « Toutes ».
    let current = filter ?? .favorites
    // Une recherche porte sur tout le carnet : une recette prévue dans trois semaines doit se trouver même si le
    // filtre choisi est « Cette semaine ».
    let searching = !RecipeBookIndex.key(query).isEmpty
    let shown =
      searching
      ? RecipeBookIndex.search(all, query)
      : current == .favorites ? [] : RecipeBookIndex.filter(all, current, weekStart: range.0, weekEnd: range.1)
    let shownFavorites =
      searching ? RecipeFavoriteText.search(favorites, query) : current == .favorites ? favorites : []
    ScrollView {
      VStack(alignment: .leading, spacing: Space.s) {
        // Sans compte à adresse e-mail, rien ne peut être enregistré : inutile de faire lire une photo.
        if account?.kind == .email, account?.needsSignIn != true {
          RecipePhotoImportButton(model: model) {
            query = ""
            filter = .favorites
          }
        }
        if let name = model.calendar?.name, model.snapshot.calendars.count > 1, searching || current != .favorites {
          Text("Calendrier « \(name) »")
            .font(Kitchen.Font.meta)
            .foregroundStyle(Kitchen.inkMuted)
        }
        if searching {
          Text("Recherche dans toutes les recettes")
            .font(Kitchen.Font.meta)
            .foregroundStyle(Kitchen.inkMuted)
        } else {
          Text("Par recette ou ingrédient")
            .font(Kitchen.Font.meta)
            .foregroundStyle(Kitchen.inkMuted)
            .fixedSize(horizontal: false, vertical: true)
          filters(current: current, weekCount: thisWeek.count, favoriteCount: favorites.count)
        }
        if searching {
          if shown.isEmpty && shownFavorites.isEmpty {
            emptyState(all: false)
          } else {
            if !shownFavorites.isEmpty {
              groupTitle("Favoris")
              favoriteGrid(shownFavorites)
            }
            if !shown.isEmpty {
              if !shownFavorites.isEmpty { groupTitle("Recettes des menus") }
              grid(shown, today: today)
            }
          }
        } else if current == .favorites {
          if favorites.isEmpty { favoritesEmptyState } else { favoriteGrid(favorites) }
        } else if shown.isEmpty {
          emptyState(all: all.isEmpty)
        } else {
          grid(shown, today: today)
        }
      }
      .padding(.horizontal, Space.m)
      .padding(.bottom, Space.m)
    }
    .background(Kitchen.canvas)
    .navigationTitle("Recettes")
    .navigationBarTitleDisplayMode(.large)
    // Toujours visible : repliée sous la barre de navigation (iOS 18), la recherche se perdait au défilement.
    .searchable(
      text: $query, placement: .navigationBarDrawer(displayMode: .always), prompt: "Chercher"
    )
    .accessibilityIdentifier("recipeBook")
  }

  // MARK: - Filtres

  /// Puces de filtre sur trois rangées fixes, sans défilement horizontal qui cacherait la dernière : « Favoris · n »
  /// et « Toutes », « Cette semaine · n » et « Prêtes », puis « Déjà cuisinées ». Tailles d'accessibilité : une puce
  /// par ligne.
  @ViewBuilder
  private func filters(current: RecipeBookFilter, weekCount: Int, favoriteCount: Int) -> some View {
    let chip = { (option: RecipeBookFilter) in
      filterChip(
        option, selected: option == current,
        count: option == .thisWeek ? weekCount : option == .favorites ? favoriteCount : nil)
    }
    if typeSize.isAccessibilitySize {
      VStack(alignment: .leading, spacing: Space.xs) {
        ForEach(RecipeBookFilter.allCases, id: \.self) { chip($0) }
      }
    } else {
      VStack(alignment: .leading, spacing: 6) {
        HStack(spacing: 6) {
          chip(.favorites)
          chip(.all)
        }
        HStack(spacing: 6) {
          chip(.thisWeek)
          chip(.ready)
        }
        chip(.cooked)
      }
    }
  }

  /// Capsule sur une ligne de 44 pt ; reste arrondie sans s'étirer quand le libellé passe à la ligne.
  private static let chipShape = RoundedRectangle(cornerRadius: 22, style: .continuous)

  /// Puce de filtre : `ink` pleine et texte `canvas` quand elle est choisie, contour `outline` sinon.
  private func filterChip(_ option: RecipeBookFilter, selected: Bool, count: Int?) -> some View {
    // Espaces insécables : le compte ne passe pas seul à la ligne.
    let title = count.map { "\(option.title)\u{00A0}·\u{00A0}\($0)" } ?? option.title
    return Button {
      filter = option
    } label: {
      Text(title)
        .font(.subheadline.weight(.semibold))
        .foregroundStyle(selected ? Kitchen.canvas : Kitchen.ink)
        .fixedSize(horizontal: false, vertical: true)
        .padding(.horizontal, 14)
        .frame(minHeight: TicketMetrics.touchMin)
        .background(selected ? Kitchen.ink : Color.clear, in: Self.chipShape)
        .overlay(Self.chipShape.strokeBorder(selected ? Color.clear : Kitchen.outline, lineWidth: 1))
        .contentShape(Self.chipShape)
    }
    .buttonStyle(.plain)
    .accessibilityLabel(count.map { "\(option.title), \($0) recettes" } ?? option.title)
    .accessibilityAddTraits(selected ? .isSelected : [])
    .accessibilityIdentifier("recipeBookFilter.\(option)")
  }

  // MARK: - Cartes

  private func grid(_ items: [RecipeBookItem], today: String) -> some View {
    let columns =
      typeSize.isAccessibilitySize
      ? [GridItem(.flexible())]
      : [GridItem(.flexible(), spacing: Space.xs), GridItem(.flexible(), spacing: Space.xs)]
    return LazyVGrid(columns: columns, alignment: .leading, spacing: Space.xs) {
      ForEach(items) { item in
        let tag = RecipeBookIndex.tag(item, today: today)
        Button {
          onOpen(item.entry)
        } label: {
          RecipeCard(item: item, tag: tag)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(RecipeBookIndex.spoken(item, tag: tag))
        .accessibilityHint("Ouvre la recette")
        .accessibilityIdentifier("recipeCard.\(item.entry.recipe.name)")
      }
    }
  }

  /// Titre d'un groupe de résultats de recherche : « Favoris », « Recettes des menus ».
  private func groupTitle(_ title: String) -> some View {
    Text(title)
      .font(Kitchen.Font.sectionTitle)
      .foregroundStyle(Kitchen.ink)
      .accessibilityAddTraits(.isHeader)
      .padding(.top, Space.xs)
  }

  /// Une carte par favori, même pour deux variantes de même nom.
  private func favoriteGrid(_ favorites: [MenuFavorite]) -> some View {
    let columns =
      typeSize.isAccessibilitySize
      ? [GridItem(.flexible())]
      : [GridItem(.flexible(), spacing: Space.xs), GridItem(.flexible(), spacing: Space.xs)]
    return LazyVGrid(columns: columns, alignment: .leading, spacing: Space.xs) {
      ForEach(favorites) { favorite in
        Button {
          onOpenFavorite(favorite)
        } label: {
          RecipeFavoriteCard(favorite: favorite)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(RecipeFavoriteText.spoken(favorite))
        .accessibilityHint("Ouvre la recette enregistrée")
        .accessibilityIdentifier("favoriteCard.\(favorite.recipe.name)")
      }
    }
  }

  /// Aucun favori : comment en ajouter, et l'accès à toutes les recettes.
  private var favoritesEmptyState: some View {
    VStack(spacing: Space.s) {
      Image(systemName: "heart")
        .font(.system(size: 44, weight: .regular))
        .foregroundStyle(Kitchen.accent)
        .accessibilityHidden(true)
      Text("Pas encore de favori")
        .font(Kitchen.Font.sectionTitle)
        .foregroundStyle(Kitchen.ink)
        .accessibilityAddTraits(.isHeader)
      Text("Touchez le cœur d’une recette pour la garder ici, même quand elle n’est plus au menu.")
        .font(Kitchen.Font.meta)
        .foregroundStyle(Kitchen.inkMuted)
      Button {
        filter = .all
      } label: {
        Text("Voir toutes les recettes").frame(maxWidth: .infinity)
      }
      .kitchenButton(.tonal)
      .accessibilityIdentifier("recipeBookFavoritesEmpty.all")
    }
    .multilineTextAlignment(.center)
    .fixedSize(horizontal: false, vertical: true)
    .frame(maxWidth: .infinity)
    .padding(.top, Space.l)
    .accessibilityElement(children: .contain)
    .accessibilityIdentifier("recipeBookFavoritesEmpty")
  }

  private func emptyState(all: Bool) -> some View {
    VStack(spacing: Space.s) {
      Image("kitchen.noPhoto")
        .resizable()
        .scaledToFit()
        .frame(maxWidth: Kitchen.Metrics.freeEvening * 3)
        .accessibilityHidden(true)
      Text(all ? "Pas encore de recette" : "Aucune recette trouvée")
        .font(Kitchen.Font.sectionTitle)
        .foregroundStyle(Kitchen.ink)
        .accessibilityAddTraits(.isHeader)
      Text(
        all
          ? "Les recettes des menus de ce calendrier s'ajoutent ici d'elles-mêmes."
          : "Essayez un autre filtre ou un autre mot."
      )
      .font(Kitchen.Font.meta)
      .foregroundStyle(Kitchen.inkMuted)
    }
    .multilineTextAlignment(.center)
    .fixedSize(horizontal: false, vertical: true)
    .frame(maxWidth: .infinity)
    .padding(.top, Space.l)
    .accessibilityElement(children: .contain)
    .accessibilityIdentifier("recipeBookEmpty")
  }
}

/// Carte d'une recette du carnet (`RecipeCard`) : vignette carrée, nom, durée et parts, pastille de jour, « Cuisiné ».
/// Tailles d'accessibilité : vignette compacte, puis nom sur toute la largeur.
struct RecipeCard: View {
  let item: RecipeBookItem
  let tag: RecipeBookTag?
  @Environment(\.dynamicTypeSize) private var typeSize

  var body: some View {
    VStack(alignment: .leading, spacing: 4) {
      if typeSize.isAccessibilitySize {
        DishThumbnail(recipe: item.entry.recipe, size: Kitchen.Metrics.dishCardMax)
          .padding(.bottom, 4)
      } else {
        Color.clear
          .aspectRatio(1, contentMode: .fit)
          .overlay {
            GeometryReader { geometry in
              DishThumbnail(recipe: item.entry.recipe, size: geometry.size.width)
            }
          }
          .padding(.bottom, 4)
      }
      Text(item.entry.recipe.name)
        .font(Kitchen.Font.dishName)
        .foregroundStyle(Kitchen.ink)
        .fixedSize(horizontal: false, vertical: true)
      Text(DishMeta.compact(item.entry))
        .font(Kitchen.Font.meta)
        .foregroundStyle(Kitchen.inkMuted)
        .fixedSize(horizontal: false, vertical: true)
      if tag != nil || item.cooked {
        HStack(spacing: 6) {
          if let tag { RecipeBookTagView(tag: tag) }
          if item.cooked { KitchenChip(kind: .cooked) }
        }
        .padding(.top, 2)
      }
    }
    .padding(Space.xs)
    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
    .kitchenCard()
    .contentShape(RoundedRectangle(cornerRadius: Kitchen.Radius.card, style: .continuous))
  }
}

/// Pastille de jour d'une carte : `herbContainer` si les courses sont faites, `saffronContainer` sinon, texte
/// `inkMuted` sans fond pour une recette qui n'est plus prévue.
struct RecipeBookTagView: View {
  let tag: RecipeBookTag

  var body: some View {
    Text(tag.text)
      .font(Kitchen.Font.chip)
      .foregroundStyle(foreground)
      .fixedSize(horizontal: false, vertical: true)
      .padding(.horizontal, tag.kind == .past ? 0 : 10)
      .padding(.vertical, 4)
      .background(background, in: Capsule())
  }

  private var foreground: Color {
    switch tag.kind {
    case .ready: Kitchen.onHerbContainer
    case .toBuy: Kitchen.onSaffronContainer
    case .past: Kitchen.inkMuted
    }
  }

  private var background: Color {
    switch tag.kind {
    case .ready: Kitchen.herbContainer
    case .toBuy: Kitchen.saffronContainer
    case .past: Color.clear
    }
  }
}

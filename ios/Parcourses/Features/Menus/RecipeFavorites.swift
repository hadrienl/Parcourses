import SwiftUI

// Recettes favorites (#235) : cœur de la fiche et de la fin de recette, cartes du filtre « Favoris » du carnet.
// Un favori est une copie privée de la recette, conservée par le serveur, qui survit au repas et au calendrier.

/// Issue d'un appui sur le cœur. La limite vient de la réponse du serveur, jamais du nombre de favoris affichés : à 200
/// favoris, une panne de réseau reste une panne de réseau.
nonisolated enum RecipeFavoriteOutcome: Equatable, Sendable {
  case done, limitReached, addFailed, removeFailed

  var alertTitle: String { self == .removeFailed ? "Favori non retiré" : "Favori non enregistré" }

  var alertMessage: String {
    self == .limitReached
      ? "Vous avez atteint \(MenuFavorite.limit) favoris. Retirez-en un pour en ajouter un autre."
      : "Vérifiez la connexion, puis réessayez."
  }
}

/// Issue de l'enregistrement d'une recette lue sur une photo (#423).
nonisolated enum RecipeImportOutcome: Equatable, Sendable {
  case saved(UUID)
  /// `failed` : pas de connexion. `refused` : le serveur a répondu, mais n'a pas enregistré la recette.
  case limitReached, failed, refused

  var alertMessage: String {
    switch self {
    case .limitReached: RecipeFavoriteOutcome.limitReached.alertMessage
    case .refused: "Le service Parcourses n’a pas pu l’enregistrer. Réessayez plus tard."
    case .saved, .failed: RecipeFavoriteOutcome.addFailed.alertMessage
    }
  }
}

/// Ce que la recette en cuisine sait du favori : état confirmé par le serveur, action, et s'il s'agit de la copie
/// elle-même (ouverte depuis « Favoris » : la retirer la supprime, après confirmation).
struct RecipeFavoriteControl {
  let isFavorite: Bool
  /// Recette ouverte depuis « Favoris » : c'est la copie.
  var isCopy = false
  /// Compte des menus, pour le rappel après la recette ; `nil` tant qu'il n'est pas connu.
  var accountId: UUID? = nil
  let toggle: () async -> RecipeFavoriteOutcome
}

/// Cœur de la barre de la recette : vide ou plein, état annoncé par VoiceOver.
struct RecipeFavoriteButton: View {
  let isFavorite: Bool
  let busy: Bool
  let action: () -> Void

  var body: some View {
    Button(action: action) {
      Image(systemName: isFavorite ? "heart.fill" : "heart")
        .foregroundStyle(isFavorite ? Kitchen.accent : Kitchen.ink)
        .contentTransition(.symbolEffect(.replace))
    }
    .disabled(busy)
    .accessibilityLabel("Favori")
    .accessibilityValue(isFavorite ? "Dans les favoris" : "Pas dans les favoris")
    .accessibilityHint(isFavorite ? "Retire la recette des favoris" : "Ajoute la recette aux favoris")
    .accessibilityAddTraits(isFavorite ? .isSelected : [])
    .accessibilityIdentifier("recipe.favorite")
    .sensoryFeedback(.selection, trigger: isFavorite)
  }
}

/// Textes des favoris, communs aux cartes et à VoiceOver.
enum RecipeFavoriteText {
  /// Aperçu des ingrédients, pour distinguer deux variantes de même nom : « pommes de terre, raclette, jambon… ».
  static func ingredients(_ recipe: MenuRecipe, limit: Int = 3) -> String {
    let names = recipe.recipeIngredient.map(\.name)
    let shown = names.prefix(limit).joined(separator: ", ")
    return names.count > limit ? shown + "…" : shown
  }

  /// « 35 min · 4 parts ».
  static func meta(_ favorite: MenuFavorite) -> String {
    ([favorite.recipe.totalMinutes.map(RecipeDuration.text)] + [DishMeta.servings(favorite.servings)])
      .compactMap { $0 }.joined(separator: " · ")
  }

  /// « Raclette, 35 min · 4 parts, avec pommes de terre, raclette, jambon… ».
  static func spoken(_ favorite: MenuFavorite) -> String {
    let ingredients = ingredients(favorite.recipe)
    return [favorite.recipe.name, meta(favorite), ingredients.isEmpty ? nil : "avec \(ingredients)"]
      .compactMap { $0 }.joined(separator: ", ")
  }

  /// Favoris dont le nom ou un ingrédient contient la recherche (sans casse ni accents), dans l'ordre reçu.
  static func search(_ favorites: [MenuFavorite], _ query: String) -> [MenuFavorite] {
    let key = RecipeBookIndex.key(query)
    guard !key.isEmpty else { return favorites }
    return favorites.filter { favorite in
      RecipeBookIndex.key(favorite.recipe.name).contains(key)
        || favorite.recipe.recipeIngredient.contains { RecipeBookIndex.key($0.name).contains(key) }
    }
  }
}

/// Carte d'un favori dans le carnet : vignette, nom, durée et parts, aperçu des ingrédients, cœur plein.
struct RecipeFavoriteCard: View {
  let favorite: MenuFavorite
  @Environment(\.dynamicTypeSize) private var typeSize

  var body: some View {
    VStack(alignment: .leading, spacing: 4) {
      if typeSize.isAccessibilitySize {
        DishThumbnail(recipe: favorite.recipe, size: Kitchen.Metrics.dishCardMax)
          .padding(.bottom, 4)
      } else {
        Color.clear
          .aspectRatio(1, contentMode: .fit)
          .overlay {
            GeometryReader { geometry in
              DishThumbnail(recipe: favorite.recipe, size: geometry.size.width)
            }
          }
          .overlay(alignment: .topTrailing) {
            Image(systemName: "heart.fill")
              .font(.footnote.weight(.semibold))
              .foregroundStyle(Kitchen.accent)
              .padding(6)
              .background(Kitchen.card, in: Circle())
              .padding(6)
          }
          .padding(.bottom, 4)
      }
      Text(favorite.recipe.name)
        .font(Kitchen.Font.dishName)
        .foregroundStyle(Kitchen.ink)
        .fixedSize(horizontal: false, vertical: true)
      Text(RecipeFavoriteText.meta(favorite))
        .font(Kitchen.Font.meta)
        .foregroundStyle(Kitchen.inkMuted)
        .fixedSize(horizontal: false, vertical: true)
      let ingredients = RecipeFavoriteText.ingredients(favorite.recipe)
      if !ingredients.isEmpty {
        Text(ingredients)
          .font(Kitchen.Font.meta)
          .foregroundStyle(Kitchen.inkMuted)
          .fixedSize(horizontal: false, vertical: true)
      }
    }
    .padding(Space.xs)
    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
    .kitchenCard()
    .contentShape(RoundedRectangle(cornerRadius: Kitchen.Radius.card, style: .continuous))
  }
}

extension MenusModel {
  /// Cœur d'un plat du calendrier, ou de la copie ouverte depuis « Favoris » (`isCopy`).
  func favoriteControl(for entry: MenuEntry, isCopy: Bool = false) -> RecipeFavoriteControl {
    RecipeFavoriteControl(
      isFavorite: entry.favoriteId != nil, isCopy: isCopy, accountId: accountId
    ) { [self] in
      await toggleFavorite(entry)
    }
  }
}

extension View {
  /// Recette favorite ouverte en cuisine (#235), résolue sur l'instantané courant : retirée des favoris, la feuille
  /// se ferme.
  func favoriteSheet<Content: View>(
    _ model: MenusModel, _ id: Binding<UUID?>, onDismiss: @escaping () -> Void = {},
    @ViewBuilder content: @escaping (MenuFavorite) -> Content
  ) -> some View {
    let favorite = { id.wrappedValue.flatMap { model.snapshot.favorite($0) } }
    return sheet(
      isPresented: Binding(get: { favorite() != nil }, set: { if !$0 { id.wrappedValue = nil } }),
      onDismiss: onDismiss
    ) {
      if let favorite = favorite() {
        content(favorite).id(favorite.id).stoppedTimersBanner(model)
      }
    }
  }
}

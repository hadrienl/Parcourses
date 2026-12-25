import Domain
import Foundation
import Observation

/// Un article tel qu'affiché : une valeur, jamais l'objet SwiftData, pour survivre à sa suppression.
struct ItemRow: Identifiable, Equatable {
  let id: UUID
  let label: String
  let quantity: String?
  let categoryId: String
  let normalizedName: String
  let isChecked: Bool
  /// Initiale de l'auteur de la dernière modification, s'il est un autre membre (vecteur `008`).
  var authorMark: String?
  /// Son prénom, lu par VoiceOver.
  var authorName: String?

  /// « Tomates, 2 », suivi par VoiceOver de `accessibilityState` (#9 §11), et de l'auteur sur une liste partagée.
  var accessibilityLabel: String {
    let author = authorName.map { "dernière modification par \($0)" }
    return [label, quantity, author].compactMap(\.self).joined(separator: ", ")
  }

  var accessibilityState: String {
    isChecked ? "coché" : "non coché"
  }
}

/// Articles d'un même rayon.
struct ItemSection: Identifiable, Equatable {
  let categoryId: String
  let title: String
  let items: [ItemRow]

  var id: String { categoryId }
}

/// Effet d'une saisie : un article ajouté, ou la quantité d'un article existant mise à jour (#110).
enum EntryOutcome: Equatable {
  case added(UUID)
  case updated(UUID)
}

/// Modèle de l'écran Liste.
@Observable
final class ListDetailModel {
  private(set) var name = ""
  private(set) var sections: [ItemSection] = []
  private(set) var isEmpty = true
  /// Faux jusqu'au premier `load()` : évite d'afficher « Liste vide » avant la lecture.
  private(set) var isLoaded = false
  /// Liste inconnue ou supprimée.
  private(set) var isMissing = false
  /// Mon rôle et les participants (#87, lot 87.4).
  private(set) var access = ListAccess()
  /// Liste partagée avec moi, puis retirée de l'appareil par un autre (retrait, suppression par le propriétaire).
  private(set) var wasRemoved = false
  /// Liste quittée ici (« Quitter la liste ») : l'écran revient à Mes listes, sans message.
  private(set) var didLeave = false
  /// Dernière modification d'un autre membre : « Modifiée par Léa · il y a 2 min ».
  private(set) var lastChange: (name: String, date: Date)?
  var input = "" {
    // La pastille « Ranger… » part dès qu'on tape la suite.
    didSet { if !input.isEmpty { aisleOffer = nil } }
  }
  /// Dernier article ajouté dont personne ne connaît le rayon (#186) : la pastille propose de le ranger.
  private(set) var aisleOffer: AisleTarget?
  var errorMessage: String?

  private(set) var listId: UUID
  private var remapObserver: IdentifierRemapObserver?
  private let lists: any ListRepository
  private let products: any ProductRepository
  private let analyzer: EntryAnalyzer
  private let now: () -> Date
  private let categoryRepository: any CategoryRepository
  private var categories: [(id: String, label: String)] = []
  private var index = ItemSuggestionIndex(history: [], products: [], normalizeFallback: { $0 })
  private var pendingNames: Set<String> = []
  private let accountId: () -> UUID?
  /// Listes quittées volontairement ici (« Quitter la liste »).
  private let departures: ListDepartures?
  /// Recettes des articles (#181) : relues à chaque ouverture, pour le mode courses hors connexion.
  private let recipes: ListRecipesStore?

  init(
    listId: UUID, lists: any ListRepository, products: any ProductRepository, categories: any CategoryRepository,
    analyzer: EntryAnalyzer, now: @escaping () -> Date = { .now }, accountId: @escaping () -> UUID? = { nil },
    departures: ListDepartures? = nil, recipes: ListRecipesStore? = nil
  ) {
    self.recipes = recipes
    self.accountId = accountId
    self.departures = departures
    self.listId = listId
    self.lists = lists
    self.products = products
    self.analyzer = analyzer
    self.now = now
    categoryRepository = categories
    // La vue garde ce modèle : il suit la liste, sans perdre la saisie en cours.
    remapObserver = IdentifierRemapObserver { [weak self] remap in
      guard let self else { return }
      self.listId = remap[self.listId]
      self.reloadItems()
    }
  }

  /// Propositions pour la saisie en cours, quantité ignorée (« 2 lai » cherche « lai »).
  var suggestions: [ItemSuggestion] {
    index.suggestions(forms: analyzer.searchForms(analyzer.analyze(input).label), excluding: pendingNames)
  }

  /// Recettes de la liste (#181), gardées sur l'appareil. Rien n'attend leur issue.
  func refreshRecipes() async {
    guard let recipes, !isMissing else { return }
    await recipes.refresh(listId: listId)
  }

  /// Lecture complète, appelée par la vue : l'initialisation ne fait aucune E/S.
  func load() {
    perform {
      categories = try categoryRepository.categories().map { ($0.id, $0.label) }
      let list = try lists.list(id: listId)
      // Une liste partagée avec moi qui disparaît a été retirée : la maquette l'annonce en plein écran. Quittée par moi,
      // l'écran revient simplement à Mes listes.
      // Le départ est consommé ici : la même liste, réinvitée puis retirée par le propriétaire, s'annonce comme un retrait.
      if list == nil, isLoaded, access.role != .owner, !didLeave {
        if departures?.consume(listId) == true { didLeave = true } else { wasRemoved = true }
      }
      if list != nil { departures?.forget(listId) }
      name = list?.name ?? name
      isMissing = list == nil
      if let list { access = ListAccess(list: list, me: accountId()) }
    }
    reloadItems()
    rebuildIndex()
    isLoaded = true
  }

  /// Articles affichés. Ne relit pas l'historique : une coche ne change pas les propositions possibles.
  private func reloadItems() {
    perform {
      let items = try lists.items(listId: listId)
      let access = access
      let rows = items.map {
        ItemRow(
          id: $0.id, label: $0.label, quantity: $0.quantity, categoryId: $0.categoryId,
          normalizedName: $0.normalizedName, isChecked: $0.checkedAt != nil,
          authorMark: access.authorMark(updatedBy: $0.updatedBy), authorName: access.otherName($0.updatedBy))
      }
      // La plus récente modification, si elle vient d'un autre membre ; masquée si c'est la mienne.
      let latest = items.max { $0.updatedAt < $1.updatedAt }
      lastChange = latest.flatMap { item in access.otherName(item.updatedBy).map { ($0, item.updatedAt) } }
      isEmpty = rows.isEmpty
      sections = Self.group(rows, categories: categories)
      pendingNames = Set(rows.filter { !$0.isChecked }.map(\.normalizedName))
      // Article de la pastille coché, renommé, rangé ou supprimé, ici ou ailleurs, ou liste passée en lecture seule.
      if let offer = aisleOffer,
        !access.capabilities.canEditItems
          || !rows.contains(where: {
            $0.id == offer.id && !$0.isChecked && $0.label == offer.label && $0.categoryId == offer.categoryId
          })
      {
        aisleOffer = nil
      }
    }
  }

  /// Index d'autocomplétion, à refaire seulement quand l'ensemble des articles change.
  private func rebuildIndex() {
    perform {
      index = ItemSuggestionIndex(
        history: try lists.itemHistory(), products: try products.products(),
        normalizeFallback: { [analyzer] in analyzer.analyze($0).normalizedName })
    }
  }

  /// Ajoute la saisie en cours. Sans effet si elle est vide. La saisie n'est effacée qu'en cas de succès. Une saisie
  /// avec quantité sur un article non coché de même nom et de même unité, ou sans quantité, met à jour sa quantité au
  /// lieu d'ajouter un doublon (#110, #166, vecteur `quantity/005`).
  @discardableResult func submit() -> EntryOutcome? {
    let entry = analyzer.analyze(input)
    guard !entry.label.isEmpty else { return nil }
    if let target = mergeTarget(label: entry.label, quantity: entry.quantity) {
      guard access.capabilities.canEditItems else { return nil }
      let succeeded = perform {
        try lists.updateItem(
          itemId: target.id, label: target.label, normalizedName: target.normalizedName,
          categoryId: target.categoryId, quantity: entry.quantity, at: now())
      }
      reloadItems()
      guard succeeded else { return nil }
      input = ""
      aisleOffer = nil
      return .updated(target.id)
    }
    return add(
      label: entry.label, normalizedName: entry.normalizedName, quantity: entry.quantity, productId: nil,
      categoryId: entry.categoryId)
  }

  /// Articles dictés et relus (#166, §6.2) : chacun suit la règle d'une saisie au clavier, mais les saisies d'une même
  /// phrase ne fusionnent jamais entre elles, et un article présent avant la phrase ne sert de cible qu'une fois
  /// (`ItemQuantity.entryMergeTargets`, vecteurs `quantity/006`). La saisie en cours au clavier n'est pas touchée.
  /// Rend l'effet de chaque saisie écrite, dans l'ordre.
  @discardableResult func submit(entries: [AnalyzedEntry]) -> [EntryOutcome] {
    guard access.capabilities.canEditItems, !entries.isEmpty,
      let items = attempt({ try lists.items(listId: listId) })
    else { return [] }
    let targets = ItemQuantity.entryMergeTargets(
      entries: entries.map { ($0.label, $0.quantity) }, items: items.map(\.mergeCandidate),
      normalizer: analyzer.normalizer)
    var outcomes: [EntryOutcome] = []
    // La relecture montre déjà le rayon de chaque article : pas de pastille après une dictée.
    aisleOffer = nil
    let date = now()
    for (entry, targetId) in zip(entries, targets) {
      if let targetId, let target = items.first(where: { $0.id == targetId }) {
        let written: Void? = attempt {
          try lists.updateItem(
            itemId: target.id, label: target.label, normalizedName: target.normalizedName,
            categoryId: target.categoryId, chosenCategoryId: entry.chosenCategoryId, quantity: entry.quantity,
            at: date)
        }
        if written != nil { outcomes.append(.updated(target.id)) }
      } else {
        let added = attempt {
          try lists.addItem(
            listId: listId, label: entry.label, normalizedName: entry.normalizedName, quantity: entry.quantity,
            productId: nil, categoryId: entry.categoryId, chosenCategoryId: entry.chosenCategoryId, at: date
          ).id
        }
        if let added { outcomes.append(.added(added)) }
      }
    }
    reloadItems()
    rebuildIndex()
    return outcomes
  }

  /// Analyseur de saisie, pour la dictée (#166).
  var entryAnalyzer: EntryAnalyzer { analyzer }

  /// Saisie avec le rayon qu'elle aura une fois ajoutée (#186).
  func resolving(_ entry: AnalyzedEntry) -> AnalyzedEntry { lists.resolving(entry) }

  /// Libellés que la dictée ne coupe jamais sur « et » (#166, §6.1 règle 2) : articles de la liste et historique des
  /// listes, qui nourrit les suggestions.
  var knownLabels: [String] {
    let current = (try? lists.items(listId: listId)) ?? []
    let history = (try? lists.itemHistory()) ?? []
    var seen = Set<String>()
    return (current + history).map(\.label).filter { seen.insert($0).inserted }
  }

  /// Ajoute une proposition en gardant la quantité déjà tapée.
  @discardableResult func add(_ suggestion: ItemSuggestion) -> EntryOutcome? {
    let entry = analyzer.analyze(input)
    let categoryId = suggestion.categoryId ?? analyzer.analyze(suggestion.label).categoryId
    return add(
      label: suggestion.label, normalizedName: suggestion.normalizedName, quantity: entry.quantity,
      productId: suggestion.productId, categoryId: categoryId)
  }

  /// Article de la liste à mettre à jour plutôt qu'ajouter, dans l'ordre de la liste (`position`).
  private func mergeTarget(label: String, quantity: String?) -> ListItem? {
    guard let items = try? lists.items(listId: listId) else { return nil }
    let id = ItemQuantity.entryMergeTarget(
      label: label, quantity: quantity, items: items.map(\.mergeCandidate), normalizer: analyzer.normalizer)
    return items.first { $0.id == id }
  }

  /// Panneau de l'article (#110) : ouvert par un appui long, sauf pour un lecteur.
  func editTarget(for row: ItemRow) -> ItemEditTarget? {
    guard access.capabilities.canEditItems else { return nil }
    return lists.editTarget(itemId: row.id)
  }

  /// Enregistre le panneau : libellé et quantité, reclassement compris (le rayon peut changer).
  func save(_ edit: ItemEdit, for itemId: UUID) {
    guard access.capabilities.canEditItems else { return }
    let date = now()
    perform { try lists.apply(edit, to: itemId, analyzer: analyzer, at: date) }
    reloadItems()
    rebuildIndex()
  }

  /// Article à ranger depuis sa ligne (action VoiceOver, #186), sauf pour un lecteur.
  func aisleTarget(for row: ItemRow) -> AisleTarget? {
    guard access.capabilities.canEditItems else { return nil }
    return AisleTarget(id: row.id, label: row.label, categoryId: row.categoryId)
  }

  /// Range un article (#186) : le rayon choisi est écrit aussitôt et suit l'article. Faux si rien n'a été écrit.
  @discardableResult func chooseAisle(_ categoryId: String, for itemId: UUID) -> Bool {
    guard access.capabilities.canEditItems else { return false }
    let date = now()
    let succeeded = perform {
      guard let item = try lists.item(id: itemId) else { throw RepositoryError.notFound(itemId) }
      try lists.updateItem(
        itemId: itemId, label: item.label, normalizedName: item.normalizedName, categoryId: item.categoryId,
        chosenCategoryId: categoryId, quantity: item.quantity, at: date)
    }
    if succeeded { aisleOffer = nil }
    reloadItems()
    rebuildIndex()
    return succeeded
  }

  func toggle(_ row: ItemRow) {
    // Lecteur : la liste ne se modifie pas ici (Q5).
    guard access.capabilities.canEditItems else { return }
    let date = now()
    aisleOffer = nil
    perform { try lists.setChecked(itemId: row.id, checkedAt: row.isChecked ? nil : date, at: date) }
    reloadItems()
  }

  /// Écran quitté : la pastille ne revient pas.
  func dismissAisleOffer() { aisleOffer = nil }

  func delete(_ row: ItemRow) {
    guard access.capabilities.canEditItems else { return }
    aisleOffer = nil
    perform { try lists.deleteItem(id: row.id) }
    reloadItems()
    rebuildIndex()
  }

  /// Regroupe par rayon, dans l'ordre générique (`rank`). Un identifiant inconnu rejoint `other`.
  static func group(_ rows: [ItemRow], categories: [(id: String, label: String)]) -> [ItemSection] {
    let known = Set(categories.map(\.id))
    let other = CategoryClassifier.otherCategoryId
    let byCategory = Dictionary(grouping: rows) { known.contains($0.categoryId) ? $0.categoryId : other }
    var ordered = categories
    if !known.contains(other) { ordered.append((other, "Autres")) }
    return ordered.compactMap { category in
      byCategory[category.id].map { ItemSection(categoryId: category.id, title: category.label, items: $0) }
    }
  }

  private func add(
    label: String, normalizedName: String, quantity: String?, productId: UUID?, categoryId: String
  ) -> EntryOutcome? {
    guard access.capabilities.canEditItems else { return nil }
    var added: UUID?
    var offer: AisleTarget?
    let succeeded = perform {
      let item = try lists.addItem(
        listId: listId, label: label, normalizedName: normalizedName, quantity: quantity, productId: productId,
        categoryId: categoryId, at: now())
      added = item.id
      // Le rayon enregistré tient déjà compte du catalogue : « Autres » dit qu'il n'a rien donné.
      if ChosenCategory.offersCategoryChoice(
        match: analyzer.analyze(label: label).match, remembered: item.chosenCategoryId, product: item.categoryId,
        known: Set(AisleOption.all.map(\.id)))
      {
        offer = AisleTarget(id: item.id, label: item.label, categoryId: item.categoryId)
      }
    }
    if succeeded {
      input = ""
      aisleOffer = offer
    }
    reloadItems()
    rebuildIndex()
    return added.map(EntryOutcome.added)
  }

  @discardableResult private func perform(_ work: () throws -> Void) -> Bool {
    attempt(work) != nil
  }

  /// Variante qui rend la valeur produite ; `nil` après une erreur, affichée.
  private func attempt<T>(_ work: () throws -> T) -> T? {
    do {
      return try work()
    } catch {
      errorMessage = "L'opération a échoué : \(error.localizedDescription)"
      return nil
    }
  }
}

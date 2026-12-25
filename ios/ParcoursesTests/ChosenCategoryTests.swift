import Domain
import Foundation
import SwiftData
import Testing

@testable import Parcourses

private let t0 = Date(timeIntervalSince1970: 1_800_000_000)

/// Rayon choisi à la main pour un article (#186). Les règles elles-mêmes sont dans les vecteurs `chosen-category`.
@MainActor
@Suite struct ChosenCategoryTests {
  private struct Harness {
    let context: ModelContext
    let environment: AppEnvironment
    let lists: SwiftDataListRepository
    let listId: UUID

    init() throws {
      let container = try PersistenceStack.makeContainer(storage: .inMemory)
      context = container.mainContext
      environment = try AppEnvironment(container: container)
      lists = SwiftDataListRepository(context: context)
      listId = try lists.createList(name: "L", at: t0).id
    }

    func detail(_ id: UUID? = nil) -> ListDetailModel {
      let model = environment.makeListDetailModel(listId: id ?? listId)
      model.load()
      return model
    }

    @discardableResult
    func add(_ label: String, chosen: String? = nil, to list: UUID? = nil, at date: Date = t0) throws -> ListItem {
      let entry = try EntryAnalyzer().analyze(label)
      return try lists.addItem(
        listId: list ?? listId, label: entry.label, normalizedName: entry.normalizedName, quantity: entry.quantity,
        productId: nil, categoryId: entry.categoryId, chosenCategoryId: chosen, at: date)
    }

    func rename(_ item: ListItem, to label: String, chosen: String? = nil, at date: Date) throws {
      let entry = try EntryAnalyzer().analyze(label: label)
      try lists.updateItem(
        itemId: item.id, label: entry.label, normalizedName: entry.normalizedName, categoryId: entry.categoryId,
        chosenCategoryId: chosen, quantity: item.quantity, at: date)
    }

    func entry(_ id: UUID) throws -> OutboxEntry? {
      try context.fetch(FetchDescriptor<OutboxEntry>(predicate: #Predicate { $0.entityId == id })).last
    }

    /// Article parti au serveur, sans entrée en attente.
    func markSent(_ item: ListItem) throws {
      try context.fetch(FetchDescriptor<OutboxEntry>()).forEach(context.delete)
      item.isOnServer = true
      try context.save()
    }
  }

  // MARK: - Dépôt

  @Test func aChoiceIsKeptWithItsDateAndSent() throws {
    let h = try Harness()
    let item = try h.add("goupillon")
    #expect(item.categoryId == "other" && item.chosenCategoryId == nil)
    try h.markSent(item)

    try h.lists.updateItem(
      itemId: item.id, label: item.label, normalizedName: item.normalizedName, categoryId: item.categoryId,
      chosenCategoryId: "baby", quantity: nil, at: t0 + 5)
    #expect(item.categoryId == "baby" && item.chosenCategoryId == "baby" && item.chosenCategoryAt == t0 + 5)
    let entry = try #require(try h.entry(item.id))
    #expect(entry.changedFields == [ListItemFields.chosenCategoryAt, ListItemFields.chosenCategorySlug])
    let row = try OutboxCoding.decode(ListItemUpsert.self, from: entry.payload)
    #expect(row.chosenCategorySlug == "baby" && row.chosenCategoryAt == t0 + 5)
  }

  /// Le même mot, dans une autre liste : le choix est recopié avec sa date, et part avec l'article.
  @Test func theSameWordIsFiledInEveryList() throws {
    let h = try Harness()
    try h.add("goupillon", chosen: "baby", at: t0 + 5)
    let other = try h.lists.createList(name: "Autre", at: t0).id
    let again = try h.add("2 Goupillons", to: other, at: t0 + 60)
    #expect(again.categoryId == "baby" && again.chosenCategoryId == "baby")
    #expect(again.chosenCategoryAt == t0 + 5)
    let entry = try #require(try h.entry(again.id))
    #expect(try OutboxCoding.decode(ListItemUpsert.self, from: entry.payload).chosenCategorySlug == "baby")
  }

  /// Le choix le plus récent gagne ; une coche ne le rajeunit pas ; une liste supprimée ne compte plus.
  @Test func theLatestChoiceWinsAndLeavesWithItsList() throws {
    let h = try Harness()
    let old = try h.add("goupillon", chosen: "baby", at: t0 + 5)
    let other = try h.lists.createList(name: "Autre", at: t0).id
    try h.add("goupillon", chosen: "household", to: other, at: t0 + 10)
    try h.lists.setChecked(itemId: old.id, checkedAt: t0 + 20, at: t0 + 20)
    #expect(try h.lists.rememberedChoice(normalizedName: "goupillon")?.categoryId == "household")
    try h.lists.deleteList(id: other, at: t0 + 30)
    #expect(try h.lists.rememberedChoice(normalizedName: "goupillon")?.categoryId == "baby")
    try h.lists.deleteItem(id: old.id)
    #expect(try h.lists.rememberedChoice(normalizedName: "goupillon") == nil)
  }

  @Test func theCatalogFilesAWordTheClassifierIgnores() throws {
    let h = try Harness()
    h.context.insert(Product(id: UUID(), name: "Goupillons", normalizedName: "goupillons", categoryId: "household"))
    h.context.insert(Product(id: UUID(), name: "Nigelle", normalizedName: "nigelle", categoryId: "other"))
    try h.context.save()
    let brush = try h.add("goupillons")
    #expect(brush.categoryId == "household" && brush.chosenCategoryId == nil)
    // « Autres » au catalogue ne dit rien.
    #expect(try h.add("nigelle").categoryId == "other")
  }

  @Test func renamingFollowsTheWord() throws {
    let h = try Harness()
    try h.add("nigelle", chosen: "world-food", at: t0 + 1)
    let item = try h.add("goupillon", chosen: "baby", at: t0 + 2)
    try h.markSent(item)

    // Même mot : le choix reste, seul le libellé part.
    try h.rename(item, to: "Goupillons", at: t0 + 10)
    #expect(item.categoryId == "baby" && item.chosenCategoryAt == t0 + 2)
    #expect(try h.entry(item.id)?.changedFields == [ListItemFields.label])
    // Autre mot, déjà rangé : son choix, avec sa date.
    try h.rename(item, to: "nigelle", at: t0 + 20)
    #expect(item.categoryId == "world-food" && item.chosenCategoryAt == t0 + 1)
    // Autre mot, reconnu : plus de choix, et la colonne vidée part.
    try h.rename(item, to: "lait", at: t0 + 30)
    #expect(item.categoryId == "dairy" && item.chosenCategoryId == nil && item.chosenCategoryAt == nil)
    let entry = try #require(try h.entry(item.id))
    #expect(entry.changedFields?.contains(ListItemFields.chosenCategorySlug) == true)
    #expect(try OutboxCoding.decode(ListItemUpsert.self, from: entry.payload).chosenCategorySlug == nil)
    // Libellé et rayon changés ensemble : le rayon choisi vaut pour le nouveau mot.
    try h.rename(item, to: "terreau", chosen: "household", at: t0 + 40)
    #expect(item.categoryId == "household" && item.chosenCategoryAt == t0 + 40)
  }

  /// Entrée de file écrite avant 87.3, sans champs : le choix fait ensuite part quand même, et une entrée restée telle
  /// quelle n'efface pas celui d'un autre membre.
  @Test func anEntryWithoutFieldsStillSendsANewChoice() throws {
    let h = try Harness()
    let item = try h.add("goupillon")
    try #require(try h.entry(item.id)).changedFields = nil
    try h.context.save()
    try h.lists.setChecked(itemId: item.id, checkedAt: t0, at: t0)
    #expect(try h.entry(item.id)?.changedFields == nil)
    #expect(!ListItemFields.legacy.contains(ListItemFields.chosenCategorySlug))
    try h.lists.updateItem(
      itemId: item.id, label: item.label, normalizedName: item.normalizedName, categoryId: item.categoryId,
      chosenCategoryId: "baby", quantity: nil, at: t0 + 5)
    #expect(try h.entry(item.id)?.changedFields == ListItemFields.all)
  }

  /// Article en attente sans entrée de file, juste après la mise à jour : sans rayon choisi ici, celui qu'un autre membre a
  /// pu choisir n'est pas effacé ; choisi ici, il part.
  @Test func aRequeuedItemOnlySendsAChoiceItKnows() throws {
    let h = try Harness()
    for (label, chosen, fields) in [
      ("goupillon", nil, ListItemFields.legacy), ("terreau", "household", ListItemFields.all),
    ] as [(String, String?, [String])] {
      let item = try h.add(label, chosen: chosen)
      h.context.delete(try #require(try h.entry(item.id)))
      try h.context.save()
      try OutboxReconciliation.run(in: h.context, now: t0)
      #expect(try h.entry(item.id)?.changedFields == fields)
    }
  }

  // MARK: - Pastille de l'écran Liste

  @Test func theOfferFollowsTheLastUnknownItem() throws {
    let h = try Harness()
    let model = h.detail()
    model.input = "lait"
    model.submit()
    #expect(model.aisleOffer == nil)
    model.input = "goupillon"
    model.submit()
    let offer = try #require(model.aisleOffer)
    #expect(offer.label == "goupillon" && offer.categoryId == "other")

    #expect(model.chooseAisle("baby", for: offer.id))
    #expect(model.aisleOffer == nil)
    #expect(model.sections.first { $0.categoryId == "baby" }?.items.map(\.label) == ["goupillon"])
    // Le mot est connu : plus de pastille.
    model.input = "goupillon"
    model.submit()
    #expect(model.aisleOffer == nil)
    #expect(model.sections.first { $0.categoryId == "baby" }?.items.count == 2)
  }

  @Test func theOfferLeavesOnTheNextGesture() throws {
    let h = try Harness()
    let model = h.detail()
    let offer = {
      model.input = "terreau"
      model.submit()
      return model.aisleOffer
    }
    #expect(offer() != nil)
    model.input = "l"
    #expect(model.aisleOffer == nil)

    #expect(offer() != nil)
    model.toggle(try #require(model.sections.flatMap(\.items).first))
    #expect(model.aisleOffer == nil)

    #expect(offer() != nil)
    model.delete(try #require(model.sections.flatMap(\.items).last))
    #expect(model.aisleOffer == nil)

    // Écran quitté.
    #expect(offer() != nil)
    model.dismissAisleOffer()
    #expect(model.aisleOffer == nil)
  }

  /// « Autres » choisi exprès est un choix : on ne le redemande pas.
  @Test func otherCanBeChosenOnPurpose() throws {
    let h = try Harness()
    let model = h.detail()
    model.input = "goupillon"
    model.submit()
    #expect(model.chooseAisle("other", for: try #require(model.aisleOffer).id))
    model.input = "goupillon"
    model.submit()
    #expect(model.aisleOffer == nil)
  }

  @Test func aViewerCannotChoose() throws {
    let h = try Harness()
    let item = try h.add("goupillon")
    try #require(try h.lists.list(id: h.listId)).role = .viewer
    try h.context.save()
    let model = h.detail()
    let row = try #require(model.sections.first?.items.first)
    #expect(model.aisleTarget(for: row) == nil)
    #expect(!model.chooseAisle("baby", for: item.id))
    #expect(item.chosenCategoryId == nil)
  }

  // MARK: - Panneau et dictée

  @Test func theSheetWritesOnlyANewChoice() throws {
    let target = ItemEditTarget(
      id: UUID(), label: "goupillon", quantity: nil, categoryId: "baby", chosenCategoryId: "baby")
    let edit = { (label: String, picked: String?) in
      ItemEdit(target: target, label: label, quantityText: "", pickedCategoryId: picked)
    }
    #expect(edit("goupillon", nil)?.isEmpty == true)
    #expect(edit("goupillon", "baby")?.isEmpty == true)
    #expect(edit("goupillon", "household")?.chosenCategoryId == "household")
    // Même rayon, autre mot : il vaut pour le nouveau.
    #expect(edit("terreau", "baby")?.chosenCategoryId == "baby")
  }

  @Test func theAislesFollowTheSharedOrderWithoutBio() throws {
    let ids = AisleOption.all.map(\.id)
    #expect(ids == (try CategoryResources.categories()).map(\.id).filter { $0 != "bio" })
    #expect(ids.last == "other")
    #expect(AisleOption.label("inconnu") == AisleOption.label("other"))
  }

  /// Une quantité dictée sur un article présent garde son rayon, sauf rayon choisi à la relecture.
  @Test func aDictatedChoiceReachesTheItem() throws {
    let h = try Harness()
    let item = try h.add("goupillon")
    let model = h.detail()
    let analyzer = try EntryAnalyzer()
    var entry = analyzer.analyze("3 goupillon")
    #expect(model.submit(entries: [entry]) == [.updated(item.id)])
    #expect(item.categoryId == "other" && item.chosenCategoryId == nil)
    entry = analyzer.analyze("4 goupillon")
    entry.chosenCategoryId = "baby"
    #expect(model.submit(entries: [entry]) == [.updated(item.id)])
    #expect(item.categoryId == "baby" && item.quantity == "4")
    #expect(model.resolving(analyzer.analyze("goupillons")).categoryId == "baby")
    #expect(model.aisleOffer == nil)
  }
}

@MainActor
@Suite(.serialized) struct ChosenCategorySyncTests {
  private func row(
    _ label: String, listId: UUID, id: UUID = UUID(), chosen: String? = nil, at: Date? = nil, updatedAt: Date = t0
  ) -> ListItemRow {
    ListItemRow(
      id: id, listId: listId, productId: nil, label: label, quantity: nil, checkedAt: nil, createdAt: t0,
      updatedAt: updatedAt, chosenCategorySlug: chosen, chosenCategoryAt: at)
  }

  /// Le choix d'un mot, sur une ligne suivante du même lot, range aussi l'article reçu avant ; rien ne repart.
  @Test func aReceivedChoiceFilesTheWholeBatch() async throws {
    let harness = try SyncHarness()
    let listId = UUID()
    let list = ListRow(id: listId, ownerId: UUID(), name: "Serveur", createdAt: t0, updatedAt: t0)
    let plain = UUID()
    await harness.gateway.setPull(
      lists: [list],
      items: [
        row("goupillon", listId: listId, id: plain), row("goupillon", listId: listId, chosen: "baby", at: t0),
        row("nigelle", listId: listId, chosen: "rayon-futur", at: t0),
      ])
    await harness.engine.drain(pull: true)
    let items = try harness.lists.items(listId: listId)
    let first = try #require(items.first { $0.id == plain })
    #expect(first.categoryId == "baby" && first.chosenCategoryId == nil)
    // Rayon inconnu de cette version : ignoré à l'affichage, gardé.
    let future = try #require(items.first { $0.label == "nigelle" })
    #expect(future.categoryId == "other" && future.chosenCategoryId == "rayon-futur")
    #expect(try harness.context.fetchCount(FetchDescriptor<OutboxEntry>()) == 0)
  }

  /// Choix changé par un autre membre, libellé inchangé : l'article change de rayon.
  @Test func aChoiceChangedElsewhereMovesTheItem() async throws {
    let harness = try SyncHarness()
    let (listId, id) = (UUID(), UUID())
    let list = ListRow(id: listId, ownerId: UUID(), name: "Serveur", createdAt: t0, updatedAt: t0)
    await harness.gateway.setPull(lists: [list], items: [row("goupillon", listId: listId, id: id)])
    await harness.engine.drain(pull: true)
    #expect(try harness.lists.item(id: id)?.categoryId == "other")
    await harness.gateway.setPull(
      lists: [list],
      items: [row("goupillon", listId: listId, id: id, chosen: "household", at: t0 + 9, updatedAt: t0 + 10)])
    await harness.engine.drain(pull: true)
    let item = try #require(try harness.fresh(ListItem.self).first)
    #expect(item.categoryId == "household" && item.chosenCategoryAt == t0 + 9)
  }

  /// Mise à jour de l'app : l'ancien curseur des articles est ignoré, tout est relu une fois.
  @Test func theOldItemsCursorIsForgottenOnce() throws {
    let suite = "chosen-category-\(UUID().uuidString)"
    let defaults = try #require(UserDefaults(suiteName: suite))
    defer { defaults.removePersistentDomain(forName: suite) }
    defaults.set(t0, forKey: "sync.cursor.items")
    let cursors = UserDefaultsSyncCursors(defaults: defaults)
    #expect(cursors.items == nil)
    cursors.items = t0 + 1
    #expect(UserDefaultsSyncCursors(defaults: defaults).items == t0 + 1)
    cursors.removeAll()
    #expect(cursors.items == nil && defaults.object(forKey: "sync.cursor.items") == nil)
  }
}

import Foundation
import SwiftData

/// Rayon choisi à la main (#186) : `ListItem.chosenCategoryId` et `ListItem.chosenCategoryAt`. Les autres modèles sont
/// repris tels quels. Limité aux API iOS 18 ; migration légère depuis V5 (colonnes facultatives).
nonisolated enum SchemaV6: VersionedSchema {
  static let versionIdentifier = Schema.Version(6, 0, 0)

  static var models: [any PersistentModel.Type] {
    [
      SchemaV5.ShoppingList.self, ListItem.self, SchemaV1.Visit.self, SchemaV1.Check.self, SchemaV2.Store.self,
      SchemaV1.GraphSnapshot.self, SchemaV1.Product.self, SchemaV1.Category.self, SchemaV1.CategorySeedState.self,
      SchemaV4.OutboxEntry.self,
    ]
  }

  /// Article d'une liste (`list_items`). `categoryId`, `notFoundAt` et `position` restent locaux.
  @Model
  nonisolated final class ListItem {
    #Unique<ListItem>([\.id])
    #Index<ListItem>([\.listId])

    var id: UUID
    var listId: UUID
    var label: String
    var normalizedName: String
    /// Texte libre, comme la colonne `quantity` du serveur.
    var quantity: String?
    var productId: UUID?
    /// Rayon affiché et trié : calculé puis enregistré (`ChosenCategory.resolvedCategory`).
    var categoryId: String
    /// Rayon choisi à la main (#186), `nil` : automatique. Une valeur inconnue de cette version est gardée telle quelle.
    var chosenCategoryId: String?
    /// Heure du choix, selon l'appareil qui l'a fait.
    var chosenCategoryAt: Date?
    var checkedAt: Date?
    var notFoundAt: Date?
    var position: Int
    var updatedAt: Date
    /// Stocké en texte : un `#Predicate` sur un enum échoue sur iOS 18 (`unsupportedPredicate`).
    var syncStateRaw: String
    /// Vrai dès qu'un envoi est accusé ou que la ligne est descendue : l'envoi suivant ne porte que les champs
    /// modifiés (vecteur `001`).
    var isOnServer: Bool = false
    /// Dernier compte à avoir écrit la ligne, posé par le serveur.
    var updatedBy: UUID?

    @Transient var syncState: SyncState {
      get { SyncState(rawValue: syncStateRaw) ?? .pending }
      set { syncStateRaw = newValue.rawValue }
    }

    init(
      id: UUID = UUID(), listId: UUID, label: String, normalizedName: String, quantity: String? = nil,
      productId: UUID? = nil, categoryId: String, checkedAt: Date? = nil, notFoundAt: Date? = nil, position: Int,
      updatedAt: Date = .now, syncState: SyncState = .pending, isOnServer: Bool = false, updatedBy: UUID? = nil,
      chosenCategoryId: String? = nil, chosenCategoryAt: Date? = nil
    ) {
      self.id = id
      self.listId = listId
      self.label = label
      self.normalizedName = normalizedName
      self.quantity = quantity
      self.productId = productId
      self.categoryId = categoryId
      self.chosenCategoryId = chosenCategoryId
      self.chosenCategoryAt = chosenCategoryAt
      self.checkedAt = checkedAt
      self.notFoundAt = notFoundAt
      self.position = position
      self.updatedAt = updatedAt
      self.syncStateRaw = syncState.rawValue
      self.isOnServer = isOnServer
      self.updatedBy = updatedBy
    }
  }
}

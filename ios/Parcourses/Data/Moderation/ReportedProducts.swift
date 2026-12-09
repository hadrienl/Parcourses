import Foundation

/// Produits du catalogue signalés depuis cet appareil (#173 §4, `reportedProductIds`) : retirés des suggestions tout de
/// suite et après un redémarrage. Rien côté serveur ; l'équipe dépublie le produit si besoin. Effacé avec les données
/// de l'appareil.
nonisolated final class ReportedProducts: @unchecked Sendable {
  static let key = "moderation.reportedProductIds"

  private let defaults: UserDefaults
  private let lock = NSLock()

  init(defaults: UserDefaults = .standard) {
    self.defaults = defaults
  }

  var reportedProductIds: Set<UUID> {
    lock.withLock {
      Set((defaults.stringArray(forKey: Self.key) ?? []).compactMap(UUID.init(uuidString:)))
    }
  }

  func insert(_ productId: UUID) {
    lock.withLock {
      var ids = defaults.stringArray(forKey: Self.key) ?? []
      let raw = productId.uuidString.lowercased()
      guard !ids.contains(raw) else { return }
      ids.append(raw)
      defaults.set(ids, forKey: Self.key)
    }
  }

  func removeAll() {
    lock.withLock { defaults.removeObject(forKey: Self.key) }
  }
}

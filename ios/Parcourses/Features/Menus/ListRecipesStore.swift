import Foundation

/// Cache des recettes d'une liste (#181), par compte et par liste, pour l'appui long hors connexion en magasin.
///
/// La réponse brute du serveur est gardée telle quelle dans les préférences, sous `menus.list-recipes.<compte>.<liste>` :
/// le préfixe `menus.` la fait purger avec le cache des menus (déconnexion, suppression du compte, `LocalDataPurge`).
/// Seul le cache du compte courant est gardé : un changement de compte ou d'identifiants (`syncDidRekeyData`) laisse
/// des clés orphelines, effacées à l'écriture suivante.
final class ListRecipesStore {
  /// Issue d'un rafraîchissement.
  enum Outcome: Equatable {
    /// Réponse reçue et gardée (tableaux vides pour une liste faite à la main).
    case updated
    /// `42501 list_access_denied` : la liste n'est plus lisible, son cache est effacé.
    case denied
    /// Hors connexion, serveur indisponible, pas de compte : le cache reste tel quel.
    case failed
  }

  nonisolated static let prefix = "menus.list-recipes."

  private let gateway: (any RemoteGateway)?
  private let accountId: () -> UUID?
  private let defaults: UserDefaults

  init(gateway: (any RemoteGateway)?, accountId: @escaping () -> UUID?, defaults: UserDefaults = .standard) {
    self.gateway = gateway
    self.accountId = accountId
    self.defaults = defaults
  }

  private func key(_ listId: UUID) -> String? {
    accountId().map { "\(Self.prefix)\($0.uuidString.lowercased()).\(listId.uuidString.lowercased())" }
  }

  /// Recettes gardées pour cette liste, `nil` si elle n'a jamais été chargée ici (ou cache illisible).
  func load(listId: UUID) -> ListRecipes? {
    guard let key = key(listId), let data = defaults.data(forKey: key) else { return nil }
    return try? JSONDecoder().decode(ListRecipes.self, from: data)
  }

  /// Le cache des menus du compte rattache cette liste à un lot (`batches[].list_id`) : elle vient des menus.
  func listFromBatch(listId: UUID) -> Bool {
    guard let account = accountId(), let data = defaults.data(forKey: "menus.cache.\(account)"),
      let snapshot = try? JSONDecoder().decode(MenuSnapshot.self, from: data)
    else { return false }
    return snapshot.batches.contains { $0.listId == listId }
  }

  /// Relit les recettes de la liste sur le serveur et les garde.
  @discardableResult
  func refresh(listId: UUID) async -> Outcome {
    // Compte lu une fois : une réponse arrivée après une déconnexion ou un changement de compte n'est pas écrite (elle
    // atterrirait chez le compte suivant, après la purge).
    guard let gateway, let account = accountId(), let key = key(listId) else { return .failed }
    do {
      let data = try await gateway.listRecipes(listId: listId)
      // Réponse illisible : rien n'est remplacé, l'ancien cache sert encore.
      guard let recipes = try? JSONDecoder().decode(ListRecipes.self, from: data), accountId() == account else {
        return .failed
      }
      dropOtherAccounts()
      defaults.set(data, forKey: key)
      MenuImageCache.shared.activate(account: account, gateway: gateway)
      MenuImageCache.shared.reconcile(account: account, defaults: defaults)
      MenuImageCache.shared.prefetchRecipes(recipes.recipes.map(\.recipe))
      return .updated
    } catch RemoteError.forbidden {
      purge(listId: listId)
      return .denied
    } catch {
      return .failed
    }
  }

  /// Efface le cache d'une liste (liste supprimée ou quittée, accès refusé).
  func purge(listId: UUID) {
    let suffix = ".\(listId.uuidString.lowercased())"
    for key in defaults.dictionaryRepresentation().keys where key.hasPrefix(Self.prefix) && key.hasSuffix(suffix) {
      defaults.removeObject(forKey: key)
    }
    if let account = accountId() { MenuImageCache.shared.reconcile(account: account, defaults: defaults) }
  }

  /// Garde seulement le cache des listes encore sur l'appareil.
  func prune(keeping listIds: Set<UUID>) {
    let kept = Set(listIds.map { $0.uuidString.lowercased() })
    for key in defaults.dictionaryRepresentation().keys where key.hasPrefix(Self.prefix) {
      guard let list = key.split(separator: ".").last.map(String.init), !kept.contains(list) else { continue }
      defaults.removeObject(forKey: key)
    }
    if let account = accountId() { MenuImageCache.shared.reconcile(account: account, defaults: defaults) }
  }

  /// Tout le cache des recettes de listes, tous comptes confondus (identifiants changés : à relire).
  func purgeAll() {
    for key in defaults.dictionaryRepresentation().keys where key.hasPrefix(Self.prefix) {
      defaults.removeObject(forKey: key)
    }
  }

  private func dropOtherAccounts() {
    guard let account = accountId() else { return }
    let mine = "\(Self.prefix)\(account.uuidString.lowercased())."
    for key in defaults.dictionaryRepresentation().keys where key.hasPrefix(Self.prefix) && !key.hasPrefix(mine) {
      defaults.removeObject(forKey: key)
    }
  }
}

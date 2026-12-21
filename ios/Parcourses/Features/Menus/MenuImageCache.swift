import Foundation
import Observation
import UIKit

nonisolated struct MenuImage: Codable, Equatable, Hashable {
  let identifier: String
  let width: Int
  let height: Int
  let creditText: String
  var caption: String? = nil

  var hash: String? {
    guard identifier.hasPrefix("sha256:") else { return nil }
    let value = String(identifier.dropFirst(7))
    guard value.utf8.count == 64, value.utf8.allSatisfy({ (48...57).contains($0) || (97...102).contains($0) }) else {
      return nil
    }
    return value
  }
}

@MainActor @Observable final class MenuImageCache {
  static let shared = MenuImageCache()
  enum Variant: String, Sendable { case thumb, full }
  private(set) var account: UUID?
  private(set) var generation = UUID()
  @ObservationIgnored private var gateway: (any RemoteGateway)?
  @ObservationIgnored private var prefetch: Task<Void, Never>?
  @ObservationIgnored private var allowedHashes: Set<String>?

  @ObservationIgnored private let root: URL

  /// `root` : dossier propre à un test.
  init(root: URL = .applicationSupportDirectory.appending(path: "menu-images", directoryHint: .isDirectory)) {
    self.root = root
  }

  private var directory: URL? { account.map { root.appending(path: $0.uuidString, directoryHint: .isDirectory) } }

  func activate(account: UUID, gateway: any RemoteGateway) {
    if self.account != account {
      prefetch?.cancel()
      generation = UUID()
      self.account = account
      allowedHashes = nil
    }
    self.gateway = gateway
  }

  func purge() throws {
    prefetch?.cancel()
    account = nil
    gateway = nil
    allowedHashes = nil
    generation = UUID()
    if FileManager.default.fileExists(atPath: root.path) { try FileManager.default.removeItem(at: root) }
  }

  func image(_ image: MenuImage, variant: Variant) async -> UIImage? {
    guard let hash = image.hash, allowedHashes?.contains(hash) != false, let account, let directory, let gateway else {
      return nil
    }
    let stamp = generation
    let file = directory.appending(path: hash + "-" + variant.rawValue + ".webp")
    if let data = try? Data(contentsOf: file), let decoded = UIImage(data: data) {
      try? FileManager.default.setAttributes([.modificationDate: Date()], ofItemAtPath: file.path)
      return decoded
    }
    do {
      let path = String(hash.prefix(2)) + "/" + hash + "/" + variant.rawValue + ".webp"
      let data = try await gateway.menuImageData(path: path, account: account)
      guard !Task.isCancelled, stamp == generation, let decoded = UIImage(data: data) else { return nil }
      try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
      var folder = root
      var resources = URLResourceValues()
      resources.isExcludedFromBackup = true
      try folder.setResourceValues(resources)
      try data.write(to: file, options: .atomic)
      trim(directory)
      return decoded
    } catch { return nil }
  }

  /// Après une synchronisation réussie, les recettes encore accessibles déterminent les fichiers conservés.
  func reconcile(account id: UUID, defaults: UserDefaults = .standard) {
    guard account == id, let directory else { return }
    let snapshot =
      defaults.data(forKey: "menus.cache." + id.uuidString)
      .flatMap { try? JSONDecoder().decode(MenuSnapshot.self, from: $0) } ?? MenuSnapshot()
    // Un favori (#235) garde ses photos même si son plat a quitté le calendrier.
    var recipes = snapshot.entries.map(\.recipe) + snapshot.favorites.map(\.recipe)
    let prefix = ListRecipesStore.prefix + id.uuidString.lowercased() + "."
    for key in defaults.dictionaryRepresentation().keys where key.hasPrefix(prefix) {
      if let data = defaults.data(forKey: key), let list = try? JSONDecoder().decode(ListRecipes.self, from: data) {
        recipes += list.recipes.map(\.recipe)
      }
    }
    let hashes = Set(
      recipes.flatMap { recipe in
        [recipe.image].compactMap { $0 } + recipe.recipeIngredient.compactMap(\.image)
          + recipe.recipeInstructions.compactMap(\.image)
      }.compactMap(\.hash))
    let files = (try? FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil)) ?? []
    let obsolete = files.filter { !hashes.contains(String($0.lastPathComponent.prefix(64))) }
    let changed = allowedHashes != hashes
    allowedHashes = hashes
    guard changed || !obsolete.isEmpty else { return }
    prefetch?.cancel()
    generation = UUID()
    for file in obsolete { try? FileManager.default.removeItem(at: file) }
  }

  func update(entries: [MenuEntry]) {
    prefetch?.cancel()
    let today = HomeSummary.dayString(.now)
    let end = Calendar.current.date(byAdding: .day, value: 14, to: .now) ?? .now
    let last = HomeSummary.dayString(end)
    prefetchRecipes(entries.filter { $0.date >= today && $0.date < last }.map(\.recipe))
  }

  func prefetchRecipes(_ recipes: [MenuRecipe]) {
    let images = Set(
      recipes.flatMap { recipe in
        [recipe.image].compactMap { $0 } + recipe.recipeIngredient.compactMap(\.image)
          + recipe.recipeInstructions.compactMap(\.image)
      })
    prefetch?.cancel()
    prefetch = Task {
      for photo in images {
        guard !Task.isCancelled else { return }
        _ = await image(photo, variant: .thumb)
        _ = await image(photo, variant: .full)
      }
    }
  }

  private func trim(_ directory: URL) {
    let keys: Set<URLResourceKey> = [.fileSizeKey, .contentModificationDateKey]
    let files =
      (try? FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: Array(keys))) ?? []
    let records = files.compactMap { url -> (URL, Int, Date)? in
      guard let values = try? url.resourceValues(forKeys: keys), let size = values.fileSize else { return nil }
      return (url, size, values.contentModificationDate ?? .distantPast)
    }.sorted { $0.2 < $1.2 }
    var total = records.reduce(0) { $0 + $1.1 }
    for (url, size, _) in records where total > 100_000_000 {
      if (try? FileManager.default.removeItem(at: url)) != nil { total -= size }
    }
  }
}

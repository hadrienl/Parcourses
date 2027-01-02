import Foundation

nonisolated struct RecipePhotoSize: Equatable {
  var width: Double
  var height: Double
}

/// Bords du cadre tenus par le doigt : un coin en tient deux.
nonisolated struct RecipePhotoCropEdges: OptionSet {
  let rawValue: Int
  static let left = Self(rawValue: 1)
  static let top = Self(rawValue: 2)
  static let right = Self(rawValue: 4)
  static let bottom = Self(rawValue: 8)
}

/// Partie gardée de la photo (#423), en pixels de la photo. Mêmes calculs sur Android, vérifiés par les vecteurs
/// partagés `recipe-photo/crop.json`.
nonisolated struct RecipePhotoCropArea: Equatable {
  var x: Double
  var y: Double
  var width: Double
  var height: Double

  /// Plus petit côté du cadre, en part du petit côté de la photo.
  private static let minimumShare = 0.1

  static func whole(_ photo: RecipePhotoSize) -> Self {
    Self(x: 0, y: 0, width: photo.width, height: photo.height)
  }

  func moved(x dx: Double, y dy: Double) -> Self {
    Self(x: x + dx, y: y + dy, width: width, height: height)
  }

  /// Agrandit la photo de `factor` autour d'un point du cadre, de 0 à 1 dans chaque sens : ce point ne bouge pas.
  func zoomed(by factor: Double, anchorX: Double = 0.5, anchorY: Double = 0.5) -> Self {
    let size = RecipePhotoSize(width: width / factor, height: height / factor)
    return Self(
      x: x + (width - size.width) * anchorX, y: y + (height - size.height) * anchorY,
      width: size.width, height: size.height)
  }

  /// Tire les bords tenus, sans sortir de la photo ni croiser le bord opposé.
  func resized(_ edges: RecipePhotoCropEdges, x dx: Double, y dy: Double, in photo: RecipePhotoSize) -> Self {
    let least = Self.minimumSide(photo)
    var (left, top, right, bottom) = (x, y, x + width, y + height)
    if edges.contains(.left) { left = max(0, min(left + dx, right - least)) }
    if edges.contains(.right) { right = min(photo.width, max(right + dx, left + least)) }
    if edges.contains(.top) { top = max(0, min(top + dy, bottom - least)) }
    if edges.contains(.bottom) { bottom = min(photo.height, max(bottom + dy, top + least)) }
    return Self(x: left, y: top, width: right - left, height: bottom - top)
  }

  /// Cadre au repos : mêmes proportions, entièrement couvert par la photo, zoom borné.
  func settled(in photo: RecipePhotoSize) -> Self {
    let least = Self.minimumSide(photo)
    let scale = min(max(1, least / width, least / height), photo.width / width, photo.height / height)
    let size = RecipePhotoSize(width: width * scale, height: height * scale)
    return Self(
      x: max(0, min(x + (width - size.width) / 2, photo.width - size.width)),
      y: max(0, min(y + (height - size.height) / 2, photo.height - size.height)),
      width: size.width, height: size.height)
  }

  /// Cadre montré pendant le geste : au-delà des bornes, il suit le doigt de moins en moins.
  func stretched(in photo: RecipePhotoSize) -> Self {
    let rest = settled(in: photo)
    if rest == self { return self }
    let scale = pow(width / rest.width, 0.3)
    let size = RecipePhotoSize(width: rest.width * scale, height: rest.height * scale)
    let centerX = rest.x + rest.width / 2
    let centerY = rest.y + rest.height / 2
    return Self(
      x: centerX + Self.resisted(x + width / 2 - centerX, over: rest.width) - size.width / 2,
      y: centerY + Self.resisted(y + height / 2 - centerY, over: rest.height) - size.height / 2,
      width: size.width, height: size.height)
  }

  /// Pixels entiers à garder, toujours dans la photo.
  func pixels(in photo: RecipePhotoSize) -> Self {
    let left = min(x.rounded(), photo.width - 1)
    let top = min(y.rounded(), photo.height - 1)
    let right = min(photo.width, max((x + width).rounded(), left + 1))
    let bottom = min(photo.height, max((y + height).rounded(), top + 1))
    return Self(x: left, y: top, width: right - left, height: bottom - top)
  }

  private static func minimumSide(_ photo: RecipePhotoSize) -> Double {
    max(1, min(photo.width, photo.height) * minimumShare)
  }

  private static func resisted(_ distance: Double, over length: Double) -> Double {
    let pulled = (1 - 1 / (abs(distance) * 0.55 / length + 1)) * length
    return distance < 0 ? -pulled : pulled
  }
}

/// Place de la photo à l'écran : points par pixel, puis position de son coin en haut à gauche.
nonisolated struct RecipePhotoCropLayout: Equatable {
  var scale: Double
  var x: Double
  var y: Double

  /// Le cadre au centre de la vue, aussi grand que la marge le permet.
  static func fitting(_ area: RecipePhotoCropArea, in view: RecipePhotoSize, margin: Double) -> Self {
    let scale = max(
      0.0001, min((view.width - 2 * margin) / area.width, (view.height - 2 * margin) / area.height))
    return Self(
      scale: scale, x: (view.width - area.width * scale) / 2 - area.x * scale,
      y: (view.height - area.height * scale) / 2 - area.y * scale)
  }

  func frame(of area: RecipePhotoCropArea) -> RecipePhotoCropArea {
    RecipePhotoCropArea(
      x: x + area.x * scale, y: y + area.y * scale, width: area.width * scale, height: area.height * scale)
  }

  /// Bords pris par un doigt posé en (`x`, `y`). Le centre du cadre reste libre pour déplacer la photo, même petit.
  static func edges(x: Double, y: Double, of frame: RecipePhotoCropArea, reach: Double) -> RecipePhotoCropEdges {
    let right = frame.x + frame.width
    let bottom = frame.y + frame.height
    guard x >= frame.x - reach, x <= right + reach, y >= frame.y - reach, y <= bottom + reach else { return [] }
    let insideX = min(reach, frame.width / 4)
    let insideY = min(reach, frame.height / 4)
    var edges: RecipePhotoCropEdges = []
    if x <= frame.x + insideX { edges.insert(.left) }
    if x >= right - insideX { edges.insert(.right) }
    if y <= frame.y + insideY { edges.insert(.top) }
    if y >= bottom - insideY { edges.insert(.bottom) }
    return edges
  }
}

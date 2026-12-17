import UIKit
import XCTest

/// Contraste réel d'un texte, lu sur une capture : la lettre la plus pâle contre le fond. Échoue, plutôt que de
/// deviner, dès que l'image n'est pas du texte sur un fond uni.
nonisolated struct TextContrast {
  struct Unreliable: Error, CustomStringConvertible {
    let description: String
  }

  /// Seuil unique, celui du texte courant, même pour les grands textes.
  static let minimum = 4.5

  let ratio: Double
  let background: String
  let ink: String
  /// Lettres ou parties de lettre mesurées, une à une.
  let glyphs: Int

  var summary: String {
    "contraste \(String(format: "%.2f", ratio)):1, encre la plus pâle \(ink) sur \(background), \(glyphs) lettres"
  }

  /// `em` : taille de la police, en pixels de l'image.
  init(_ image: CGImage, em: Double) throws(Unreliable) {
    let (width, height) = (image.width, image.height)
    var bytes = [UInt8](repeating: 0, count: width * height * 4)
    let drawn = bytes.withUnsafeMutableBytes { buffer in
      guard let space = CGColorSpace(name: CGColorSpace.sRGB),
        let context = CGContext(
          data: buffer.baseAddress, width: width, height: height, bitsPerComponent: 8, bytesPerRow: width * 4,
          space: space, bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue)
      else { return false }
      context.draw(image, in: CGRect(x: 0, y: 0, width: width, height: height))
      return true
    }
    guard drawn, width > 2, height > 2 else { throw Unreliable(description: "image illisible") }
    let pixels = (0..<width * height).map { index in
      UInt32(bytes[index * 4]) << 16 | UInt32(bytes[index * 4 + 1]) << 8 | UInt32(bytes[index * 4 + 2])
    }

    var counts: [UInt32: Int] = [:]
    for pixel in pixels { counts[pixel, default: 0] += 1 }
    guard let fond = counts.max(by: { $0.value < $1.value }), fond.value * 2 > pixels.count else {
      throw Unreliable(description: "pas de fond uni")
    }
    let background = fond.key
    // Le moindre écart avec le fond compte : un mot presque de sa couleur doit être vu, et jugé trop pâle.
    let isInk = pixels.map { $0 != background }
    let ratios = Dictionary(uniqueKeysWithValues: counts.keys.map { ($0, Self.ratio($0, background)) })

    // Côté du plus grand carré d'une même couleur : un trait de lettre est fin. Un second fond ou un dégradé ne l'est
    // pas. L'anticrénelage, qui remplit le creux des petites lettres, change de couleur à chaque pixel.
    var squares = [Int](repeating: 0, count: pixels.count)
    var largest = 0
    for index in pixels.indices where isInk[index] {
      let isFlat =
        index >= width && index % width > 0 && Self.distance(pixels[index], pixels[index - 1]) <= Self.tolerance
        && Self.distance(pixels[index], pixels[index - width]) <= Self.tolerance
      squares[index] = isFlat ? 1 + min(squares[index - 1], squares[index - width], squares[index - width - 1]) : 1
      largest = max(largest, squares[index])
    }
    guard Double(largest) <= em * Self.thickestStroke else {
      throw Unreliable(description: "aplat de \(largest) px : second fond, image ou dégradé")
    }

    // Lettre par lettre (pixels qui se touchent) : un seul mot trop pâle compte, là où une moyenne le cacherait.
    var isSeen = [Bool](repeating: false, count: pixels.count)
    var weakest: (ratio: Double, ink: UInt32)?
    var glyphs = 0
    for start in pixels.indices where isInk[start] && !isSeen[start] {
      var glyph = [start]
      isSeen[start] = true
      var next = 0
      var (left, right, top, bottom) = (width, 0, height, 0)
      while next < glyph.count {
        let (x, y) = (glyph[next] % width, glyph[next] / width)
        next += 1
        guard x > 0, y > 0, x < width - 1, y < height - 1 else {
          throw Unreliable(description: "texte coupé ou recouvert au bord du cadre")
        }
        (left, right, top, bottom) = (min(left, x), max(right, x), min(top, y), max(bottom, y))
        for dy in -1...1 {
          for dx in -1...1 {
            let neighbour = (y + dy) * width + x + dx
            guard isInk[neighbour], !isSeen[neighbour] else { continue }
            isSeen[neighbour] = true
            glyph.append(neighbour)
          }
        }
      }
      guard Double(max(right - left, bottom - top)) <= em * Self.largestGlyph else {
        throw Unreliable(description: "forme de \(right - left) × \(bottom - top) px : image ou filet")
      }
      glyphs += 1
      // Cœur du trait : les pixels les plus éloignés du fond ; l'anticrénelage est entre les deux. Le dixième le plus
      // contrasté, pas le premier pixel : un point isolé ne doit pas cacher une lettre pâle.
      let core = glyph.map { (ratio: ratios[pixels[$0]] ?? 1, ink: pixels[$0]) }
        .sorted { $0.ratio > $1.ratio }[glyph.count / 10]
      if core.ratio < weakest?.ratio ?? .infinity { weakest = core }
    }
    guard let weakest else { throw Unreliable(description: "texte indiscernable du fond") }
    ratio = weakest.ratio
    ink = Self.name(weakest.ink)
    self.background = Self.name(background)
    self.glyphs = glyphs
  }

  /// Écart par composante, entre deux pixels voisins, d'un aplat ou d'un dégradé.
  private static let tolerance = 3
  /// Plus grande forme admise, en part de la taille de police : quelques lettres qui se touchent.
  private static let largestGlyph = 3.0
  /// Trait le plus épais admis, en part de la taille de police : 0,09 pour le texte courant, 0,15 en gras.
  private static let thickestStroke = 0.3

  private static func components(_ pixel: UInt32) -> [Int] {
    [Int(pixel >> 16 & 255), Int(pixel >> 8 & 255), Int(pixel & 255)]
  }

  private static func distance(_ a: UInt32, _ b: UInt32) -> Int {
    max(
      abs(Int(a >> 16 & 255) - Int(b >> 16 & 255)), abs(Int(a >> 8 & 255) - Int(b >> 8 & 255)),
      abs(Int(a & 255) - Int(b & 255)))
  }

  private static func name(_ pixel: UInt32) -> String { String(format: "#%06X", pixel) }

  /// Rapport de contraste WCAG.
  static func ratio(_ a: UInt32, _ b: UInt32) -> Double {
    let luminance = { (pixel: UInt32) in
      zip([0.2126, 0.7152, 0.0722], components(pixel)).reduce(0) { sum, part in
        let value = Double(part.1) / 255
        return sum + part.0 * (value <= 0.04045 ? value / 12.92 : pow((value + 0.055) / 1.055, 2.4))
      }
    }
    let (first, second) = (luminance(a), luminance(b))
    return (max(first, second) + 0.05) / (min(first, second) + 0.05)
  }
}

extension ParcoursesUITestCase {
  /// Mesure le contraste d'un texte de la liste `list` à l'écran. Lève une erreur si l'élément n'est pas un texte de
  /// cette liste, s'il n'est pas entièrement visible, ou si l'écran bouge pendant la capture.
  @MainActor
  func measureContrast(
    of element: XCUIElement?, in app: XCUIApplication, list: String, largestSize: Bool,
    reported: (type: XCUIElement.ElementType?, identifier: String, size: CGSize)
  ) throws -> (label: String, contrast: TextContrast) {
    guard let element else { throw TextContrast.Unreliable(description: "aucun élément désigné") }
    var moved = TextContrast.Unreliable(description: "l'écran bouge")
    for _ in 0..<3 {
      let text = try element.snapshot()
      // L'élément est relu après l'audit : ce doit être celui du signalement.
      guard text.elementType == reported.type, text.identifier == reported.identifier,
        abs(text.frame.width - reported.size.width) <= 1, abs(text.frame.height - reported.size.height) <= 1
      else { throw TextContrast.Unreliable(description: "ce n'est plus l'élément signalé") }
      let before = try app.snapshot()
      let shot = XCUIScreen.main.screenshot().image
      let after = try app.snapshot()
      let again = XCUIScreen.main.screenshot().image
      let frame = try Self.visibleFrame(of: text, in: before, list: list)
      guard let first = Self.crop(shot, to: frame, of: before.frame),
        let second = Self.crop(again, to: frame, of: before.frame)
      else { throw TextContrast.Unreliable(description: "capture illisible") }
      guard let later = try? Self.visibleFrame(of: text, in: after, list: list), later == frame,
        first.dataProvider?.data == second.dataProvider?.data
      else {
        moved = TextContrast.Unreliable(description: "l'écran bouge pendant la capture")
        Thread.sleep(forTimeInterval: 1)
        continue
      }
      let size: UIContentSizeCategory = largestSize ? .accessibilityExtraExtraExtraLarge : .large
      let font = UIFont.preferredFont(
        forTextStyle: .body, compatibleWith: UITraitCollection(preferredContentSizeCategory: size))
      let scale = Double(first.width) / Double(frame.width)
      return (text.label, try TextContrast(first, em: font.pointSize * scale))
    }
    throw moved
  }

  /// Cadre du texte dans l'instantané de l'app : unique dans la liste, entier entre les barres, et rien dessus.
  private static func visibleFrame(
    of text: XCUIElementSnapshot, in app: XCUIElementSnapshot, list identifier: String
  ) throws(TextContrast.Unreliable) -> CGRect {
    guard [.staticText, .link, .button].contains(text.elementType), !text.label.isEmpty else {
      throw TextContrast.Unreliable(description: "pas un texte")
    }
    let nodes = flattened(app)
    let lists = nodes.filter { $0.elementType == .collectionView && $0.identifier == identifier }
    guard lists.count == 1 else {
      throw TextContrast.Unreliable(description: "\(lists.count) liste(s) « \(identifier) »")
    }
    let matches = flattened(lists[0]).filter {
      $0.elementType == text.elementType && $0.identifier == text.identifier && $0.label == text.label
    }
    guard matches.count == 1 else {
      throw TextContrast.Unreliable(description: "\(matches.count) texte(s) de ce libellé dans la liste")
    }
    let frame = matches[0].frame
    let bars = nodes.filter { $0.elementType == .navigationBar }.map(\.frame.maxY)
    let tabs = nodes.filter { $0.elementType == .tabBar }.map(\.frame.minY)
    let visible = CGRect(
      x: app.frame.minX, y: bars.max() ?? app.frame.minY, width: app.frame.width,
      height: (tabs.min() ?? app.frame.maxY) - (bars.max() ?? app.frame.minY))
    guard !frame.isEmpty, visible.contains(frame) else {
      throw TextContrast.Unreliable(description: "texte pas entièrement visible")
    }
    let covers: [XCUIElement.ElementType] = [.alert, .sheet, .popover, .keyboard, .menu]
    let inner = flattened(matches[0]).map(\.frame)
    let isCovered = nodes.contains { node in
      if covers.contains(node.elementType) { return true }
      // Un autre élément qui a un libellé, posé sur le texte ; ni ses parents, ni la barre de défilement, étroite.
      guard node.children.isEmpty, !node.label.isEmpty, node.frame.width > 44, !inner.contains(node.frame) else {
        return false
      }
      let overlap = node.frame.intersection(frame)
      return overlap.width > 1 && overlap.height > 1
    }
    guard !isCovered else { throw TextContrast.Unreliable(description: "texte recouvert par un autre élément") }
    return frame
  }

  private static func flattened(_ node: XCUIElementSnapshot) -> [XCUIElementSnapshot] {
    [node] + node.children.flatMap(flattened)
  }

  /// Image du cadre, moins 1 pt de chaque côté : le filet entre deux lignes de la liste est sur le bord.
  private static func crop(_ image: UIImage, to frame: CGRect, of screen: CGRect) -> CGImage? {
    guard let source = image.cgImage, screen.width > 0 else { return nil }
    let scale = CGFloat(source.width) / screen.width
    let inner = frame.insetBy(dx: 1, dy: 1)
    guard
      let part = source.cropping(
        to: CGRect(
          x: (inner.minX * scale).rounded(.up), y: (inner.minY * scale).rounded(.up),
          width: (inner.width * scale).rounded(.down), height: (inner.height * scale).rounded(.down)))
    else { return nil }
    // Copie : le recadrage partage les données de la capture entière, dont l'horloge change.
    let format = UIGraphicsImageRendererFormat()
    format.scale = 1
    format.opaque = true
    let size = CGSize(width: part.width, height: part.height)
    return UIGraphicsImageRenderer(size: size, format: format).image { _ in
      UIImage(cgImage: part).draw(in: CGRect(origin: .zero, size: size))
    }.cgImage
  }
}

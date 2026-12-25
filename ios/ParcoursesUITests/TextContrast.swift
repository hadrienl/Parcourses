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
  /// Écart admis dans le fond d'une barre translucide, par composante : 4 mesuré autour de « Fermer » sur iOS 18.6 (run
  /// 51750323674), et une marge pour ce qui défile dessous.
  static let barHaze = 6

  let ratio: Double
  let background: String
  let ink: String
  /// Lettres ou parties de lettre mesurées, une à une.
  let glyphs: Int

  var summary: String {
    "contraste \(String(format: "%.2f", ratio)):1, encre la plus pâle \(ink) sur \(background), \(glyphs) lettres"
  }

  /// `em` : taille de la police, en pixels de l'image. `haze` : écart par composante admis dans le fond, pour une barre
  /// translucide ; ces pixels comptent comme le fond, jamais comme de l'encre.
  init(_ image: CGImage, em: Double, haze: Int = 0) throws(Unreliable) {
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
    // Petites étapes typées ici et plus bas : Xcode 26 ne vient pas à bout des mêmes calculs en une expression.
    var pixels = [UInt32](repeating: 0, count: width * height)
    for index in pixels.indices {
      let red = UInt32(bytes[index * 4])
      let green = UInt32(bytes[index * 4 + 1])
      let blue = UInt32(bytes[index * 4 + 2])
      pixels[index] = (red << 16) | (green << 8) | blue
    }

    var counts: [UInt32: Int] = [:]
    for pixel in pixels { counts[pixel, default: 0] += 1 }
    if haze > 0, let fond = counts.max(by: { $0.value < $1.value })?.key {
      counts = [:]
      for index in pixels.indices {
        if Self.distance(pixels[index], fond) <= haze { pixels[index] = fond }
        counts[pixels[index], default: 0] += 1
      }
    }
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
      var side = 1
      if index >= width, index % width > 0 {
        let (left, above) = (index - 1, index - width)
        let step = max(Self.distance(pixels[index], pixels[left]), Self.distance(pixels[index], pixels[above]))
        if step <= Self.tolerance {
          let smallest: Int = min(squares[left], squares[above], squares[above - 1])
          side = smallest + 1
        }
      }
      squares[index] = side
      largest = max(largest, side)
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

  private static func distance(_ a: UInt32, _ b: UInt32) -> Int {
    let red: Int = abs(Int((a >> 16) & 255) - Int((b >> 16) & 255))
    let green: Int = abs(Int((a >> 8) & 255) - Int((b >> 8) & 255))
    let blue: Int = abs(Int(a & 255) - Int(b & 255))
    return max(red, green, blue)
  }

  private static func name(_ pixel: UInt32) -> String { String(format: "#%06X", pixel) }

  /// Part d'une composante dans la luminance relative (WCAG).
  private static func linear(_ component: UInt32) -> Double {
    let value = Double(component & 255) / 255
    return value <= 0.04045 ? value / 12.92 : pow((value + 0.055) / 1.055, 2.4)
  }

  private static func luminance(_ pixel: UInt32) -> Double {
    let red: Double = 0.2126 * linear(pixel >> 16)
    let green: Double = 0.7152 * linear(pixel >> 8)
    let blue: Double = 0.0722 * linear(pixel)
    return red + green + blue
  }

  /// Rapport de contraste WCAG.
  static func ratio(_ a: UInt32, _ b: UInt32) -> Double {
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
    reported: (type: XCUIElement.ElementType?, identifier: String, frame: CGRect)
  ) throws -> (label: String, contrast: TextContrast) {
    guard let element else { throw TextContrast.Unreliable(description: "aucun élément désigné") }
    var moved = TextContrast.Unreliable(description: "l'écran bouge")
    for _ in 0..<3 {
      let text = try element.snapshot()
      // L'élément est relu après l'audit : ce doit être celui du signalement.
      guard text.elementType == reported.type, text.identifier == reported.identifier,
        reported.frame.insetBy(dx: -1, dy: -1).contains(text.frame),
        text.frame.insetBy(dx: -1, dy: -1).contains(reported.frame)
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

  /// Mesure le contraste d'un bouton de barre de navigation, désigné par son identifiant. Même exigence que
  /// `measureContrast` : élément du signalement, seul de cet identifiant, dans la barre, écran immobile. Chaque lettre
  /// du libellé doit être vue : une lettre presque de la couleur du fond ne passe pas pour du fond.
  @MainActor
  func measureBarButtonContrast(
    _ identifier: String, in app: XCUIApplication, reported: CGRect
  ) throws -> (label: String, contrast: TextContrast) {
    for _ in 0..<3 {
      let before = try Self.barButton(identifier, in: app.snapshot())
      let shot = XCUIScreen.main.screenshot().image
      let (after, screen) = try (Self.barButton(identifier, in: app.snapshot()), app.frame)
      let again = XCUIScreen.main.screenshot().image
      guard before.frame.insetBy(dx: -1, dy: -1).contains(reported),
        reported.insetBy(dx: -1, dy: -1).contains(before.frame)
      else { throw TextContrast.Unreliable(description: "ce n'est plus l'élément signalé") }
      // 2 pt de plus de chaque côté : la dernière lettre touche le bord du cadre. Rien d'autre ne doit s'y trouver.
      guard let first = Self.crop(shot, to: before.frame, of: screen, inset: -2),
        let second = Self.crop(again, to: before.frame, of: screen, inset: -2)
      else { throw TextContrast.Unreliable(description: "capture illisible") }
      guard after.frame == before.frame, first.dataProvider?.data == second.dataProvider?.data else {
        Thread.sleep(forTimeInterval: 1)
        continue
      }
      // Le système plafonne le texte des barres à `extraExtraExtraLarge`.
      let font = UIFont.preferredFont(
        forTextStyle: .body, compatibleWith: UITraitCollection(preferredContentSizeCategory: .extraExtraExtraLarge))
      let scale = Double(first.width) / Double(before.frame.width)
      let contrast = try TextContrast(first, em: font.pointSize * scale, haze: TextContrast.barHaze)
      let letters = before.label.filter { !$0.isWhitespace }.count
      guard contrast.glyphs >= letters else {
        throw TextContrast.Unreliable(description: "\(contrast.glyphs) lettre(s) vue(s) sur \(letters)")
      }
      return (before.label, contrast)
    }
    throw TextContrast.Unreliable(description: "l'écran bouge pendant la capture")
  }

  /// Le bouton, seul de cet identifiant, entier dans une barre de navigation.
  private static func barButton(
    _ identifier: String, in app: XCUIElementSnapshot
  ) throws(TextContrast.Unreliable) -> (label: String, frame: CGRect) {
    let nodes = flattened(app)
    let matches = nodes.filter { $0.elementType == .button && $0.identifier == identifier }
    guard matches.count == 1, let button = matches.first, !button.label.isEmpty else {
      throw TextContrast.Unreliable(description: "\(matches.count) bouton(s) « \(identifier) »")
    }
    guard nodes.contains(where: { $0.elementType == .navigationBar && $0.frame.contains(button.frame) }) else {
      throw TextContrast.Unreliable(description: "bouton hors de la barre de navigation")
    }
    return (button.label, button.frame)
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
    let bars = nodes.filter { $0.elementType == .navigationBar }.map { $0.frame.maxY }
    let tabs = nodes.filter { $0.elementType == .tabBar }.map { $0.frame.minY }
    let visible = CGRect(
      x: app.frame.minX, y: bars.max() ?? app.frame.minY, width: app.frame.width,
      height: (tabs.min() ?? app.frame.maxY) - (bars.max() ?? app.frame.minY))
    guard !frame.isEmpty, visible.contains(frame) else {
      throw TextContrast.Unreliable(description: "texte pas entièrement visible")
    }
    let covers: [XCUIElement.ElementType] = [.alert, .sheet, .popover, .keyboard, .menu]
    let inner = flattened(matches[0]).map { $0.frame }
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
  private static func crop(
    _ image: UIImage, to frame: CGRect, of screen: CGRect, inset: CGFloat = 1
  ) -> CGImage? {
    guard let source = image.cgImage, screen.width > 0 else { return nil }
    let scale = CGFloat(source.width) / screen.width
    let inner = frame.insetBy(dx: inset, dy: inset)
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

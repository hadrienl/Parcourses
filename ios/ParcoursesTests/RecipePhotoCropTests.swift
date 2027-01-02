import SwiftUI
import Testing

@testable import Parcourses

private final class RecipePhotoCropBundleToken {}

private struct CropVectors: Decodable {
  struct Area: Decodable {
    let name: String
    let photo: [Double]
    let area: [Double]
    let ops: [[Argument]]
    let expected: [Double]
  }
  struct Layout: Decodable {
    let name: String
    let view: [Double]
    let margin: Double
    let area: [Double]
    let expected: [Double]
  }
  struct Edges: Decodable {
    let name: String
    let frame: [Double]
    let reach: Double
    let point: [Double]
    let expected: [String]
  }
  enum Argument: Decodable {
    case text(String)
    case number(Double)
    case list([String])

    init(from decoder: Decoder) throws {
      let value = try decoder.singleValueContainer()
      if let number = try? value.decode(Double.self) {
        self = .number(number)
      } else if let text = try? value.decode(String.self) {
        self = .text(text)
      } else {
        self = .list(try value.decode([String].self))
      }
    }
  }

  let areas: [Area]
  let layouts: [Layout]
  let edges: [Edges]
}

@MainActor
struct RecipePhotoCropTests {
  private func vectors() throws -> CropVectors {
    let source = try #require(
      Bundle(for: RecipePhotoCropBundleToken.self).url(
        forResource: "crop", withExtension: "json", subdirectory: "recipe-photo"))
    return try JSONDecoder().decode(CropVectors.self, from: Data(contentsOf: source))
  }

  private func area(_ values: [Double]) -> RecipePhotoCropArea {
    RecipePhotoCropArea(x: values[0], y: values[1], width: values[2], height: values[3])
  }

  private func edges(_ names: [String]) -> RecipePhotoCropEdges {
    let known: [String: RecipePhotoCropEdges] = ["left": .left, "top": .top, "right": .right, "bottom": .bottom]
    return names.reduce(into: []) { $0.formUnion(known[$1] ?? []) }
  }

  private func close(_ actual: [Double], _ expected: [Double]) -> Bool {
    zip(actual, expected).allSatisfy { abs($0 - $1) < 0.000_001 }
  }

  @Test func followsTheSharedAreaVectors() throws {
    for vector in try vectors().areas {
      let photo = RecipePhotoSize(width: vector.photo[0], height: vector.photo[1])
      var result = area(vector.area)
      for step in vector.ops {
        guard case .text(let name) = step[0] else { continue }
        let numbers = step.compactMap { if case .number(let value) = $0 { value } else { nil } }
        switch name {
        case "move": result = result.moved(x: numbers[0], y: numbers[1])
        case "zoom": result = result.zoomed(by: numbers[0], anchorX: numbers[1], anchorY: numbers[2])
        case "resize":
          guard case .list(let held) = step[1] else { continue }
          result = result.resized(edges(held), x: numbers[0], y: numbers[1], in: photo)
        case "settle": result = result.settled(in: photo)
        case "stretch": result = result.stretched(in: photo)
        case "pixels": result = result.pixels(in: photo)
        default: Issue.record("opération inconnue : \(name)")
        }
      }
      #expect(close([result.x, result.y, result.width, result.height], vector.expected), "\(vector.name) : \(result)")
    }
  }

  @Test func followsTheSharedLayoutVectors() throws {
    for vector in try vectors().layouts {
      let view = RecipePhotoSize(width: vector.view[0], height: vector.view[1])
      let layout = RecipePhotoCropLayout.fitting(area(vector.area), in: view, margin: vector.margin)
      #expect(close([layout.scale, layout.x, layout.y], vector.expected), "\(vector.name) : \(layout)")
    }
  }

  @Test func followsTheSharedEdgeVectors() throws {
    for vector in try vectors().edges {
      let held = RecipePhotoCropLayout.edges(
        x: vector.point[0], y: vector.point[1], of: area(vector.frame), reach: vector.reach)
      #expect(held == edges(vector.expected), "\(vector.name)")
    }
  }

  /// L'image gardée est celle du cadre affiché : mêmes couleurs, point par point, pour chaque forme de photo.
  @Test(arguments: [(1600, 1200), (900, 2000), (3000, 400), (60, 45)])
  func keepsExactlyWhatTheFrameShows(width: Int, height: Int) throws {
    let image = UITestRecipePhoto.grid(width: width, height: height)
    let photo = image.photoSize
    let kept = RecipePhotoCropArea.whole(photo).zoomed(by: 1.7, anchorX: 0.8, anchorY: 0.3)
      .resized([.left, .bottom], x: photo.width * 0.07, y: -photo.height * 0.09, in: photo).settled(in: photo)
    let layout = RecipePhotoCropLayout.fitting(kept, in: RecipePhotoSize(width: 390, height: 700), margin: 24)
    let frame = CGRect(layout.frame(of: kept))
    let renderer = ImageRenderer(
      content: RecipePhotoCropScene(image: image, photo: CGRect(layout.frame(of: .whole(photo))), frame: frame)
        .frame(width: 390, height: 700))
    renderer.scale = 1
    let shown = try #require(renderer.cgImage)
    let cropped = try #require(image.cropped(to: kept))
    #expect(cropped.photoSize.width == (kept.x + kept.width).rounded() - kept.x.rounded())
    #expect(cropped.photoSize.height == (kept.y + kept.height).rounded() - kept.y.rounded())
    let result = try #require(cropped.cgImage)
    var compared = 0
    for column in 0..<20 {
      for row in 0..<20 {
        let (u, v) = ((Double(column) + 0.5) / 20, (Double(row) + 0.5) / 20)
        // À la limite de deux cases, le lissage de l'affichage mélange leurs couleurs.
        let onEdge = [(kept.x + u * kept.width) / photo.width, (kept.y + v * kept.height) / photo.height]
          .contains { abs(($0 * 10).rounded() - $0 * 10) < 0.25 }
        let point = CGPoint(x: frame.minX + u * frame.width, y: frame.minY + v * frame.height)
        // Les poignées débordent d'un trait sur le cadre.
        guard !onEdge, frame.insetBy(dx: 4, dy: 4).contains(point) else { continue }
        let on = try #require(color(shown, point.x, point.y))
        let kept = try #require(color(result, u * Double(result.width), v * Double(result.height)))
        #expect(zip(on, kept).allSatisfy { abs(Int($0) - Int($1)) <= 6 }, "\(u), \(v) : \(on) au lieu de \(kept)")
        compared += 1
      }
    }
    #expect(compared > 40)
  }

  private func color(_ image: CGImage, _ x: Double, _ y: Double) -> [UInt8]? {
    var bytes = [UInt8](repeating: 0, count: 4)
    guard let pixel = image.cropping(to: CGRect(x: Int(x), y: Int(y), width: 1, height: 1)),
      let space = CGColorSpace(name: CGColorSpace.sRGB),
      let context = CGContext(
        data: &bytes, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 4, space: space,
        bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)
    else { return nil }
    context.draw(pixel, in: CGRect(x: 0, y: 0, width: 1, height: 1))
    return Array(bytes.prefix(3))
  }
}

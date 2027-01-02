#if DEBUG
  import UIKit

  /// Photo déjà lue (#423), Debug seulement : `PARCOURSES_TEST_RECIPE_PHOTO=landscape|portrait|panorama|small` ouvre la
  /// fiche d'import à l'arrivée sur « Recettes », sans sélecteur ni lecture, pour les tests du recadrage.
  enum UITestRecipePhoto {
    static let recipe = RecipePhotoResult(
      name: "Gratin d’essai", servings: 4,
      ingredients: [RecipePhotoResult.Ingredient(name: "pommes de terre", value: 200, unit: "GRM")],
      steps: ["Faites cuire au four."])

    static var image: UIImage? {
      switch ProcessInfo.processInfo.environment["PARCOURSES_TEST_RECIPE_PHOTO"] {
      case "landscape": grid(width: 1600, height: 1200)
      case "portrait": grid(width: 900, height: 2000)
      case "panorama": grid(width: 3000, height: 400)
      case "small": grid(width: 60, height: 45)
      default: nil
      }
    }

    /// Dix cases sur dix, chacune de sa couleur : rouge de gauche à droite, vert de haut en bas.
    static func grid(width: Int, height: Int) -> UIImage {
      let format = UIGraphicsImageRendererFormat()
      format.scale = 1
      format.opaque = true
      let size = CGSize(width: width, height: height)
      let drawn = UIGraphicsImageRenderer(size: size, format: format).image { context in
        for column in 0..<10 {
          for row in 0..<10 {
            UIColor(red: 0.1 + Double(column) * 0.08, green: 0.1 + Double(row) * 0.08, blue: 0.5, alpha: 1).setFill()
            context.fill(
              CGRect(
                x: size.width * Double(column) / 10, y: size.height * Double(row) / 10, width: size.width / 10 + 1,
                height: size.height / 10 + 1))
          }
        }
      }
      return drawn.cgImage.map { UIImage(cgImage: $0) } ?? drawn
    }
  }
#endif

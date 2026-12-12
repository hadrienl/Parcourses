import SwiftUI
import TipKit

/// Astuce unique du mode courses (#181) : la première fois qu'une liste avec recettes passe en mode courses, elle
/// apprend l'appui long. Elle disparaît pour toujours quand on la ferme ou dès qu'une recette est ouverte.
struct RecipeTip: Tip {
  /// Une liste dont des articles viennent de recettes est en mode courses.
  @Parameter static var listHasRecipes: Bool = false

  var id: String { "recipeTip" }

  var title: Text {
    Text("Un doute sur un ingrédient ?")
  }

  var message: Text? {
    Text("Maintiens-le pour ouvrir sa recette.")
  }

  var image: Image? {
    Image(systemName: "book.closed")
  }

  var rules: [Rule] {
    #Rule(Self.$listHasRecipes) { $0 == true }
  }
}

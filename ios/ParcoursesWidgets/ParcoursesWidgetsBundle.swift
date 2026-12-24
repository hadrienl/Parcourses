import SwiftUI
import WidgetKit

/// Extension widgets : les Live Activities du mode courses (9.10) et des minuteurs de recette (#308), et le widget des minuteurs.
@main
struct ParcoursesWidgetsBundle: WidgetBundle {
  var body: some Widget {
    ShoppingLiveActivity()
    RecipeTimersWidget()
    if #available(iOS 26.0, *) { RecipeTimerLiveActivity() }
  }
}

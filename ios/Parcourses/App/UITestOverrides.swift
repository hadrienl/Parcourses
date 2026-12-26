import SwiftUI
import UIKit

extension View {
  /// Tests UI : apparence et réglages d'affichage forcés par l'environnement de lancement, pour l'audit
  /// d'accessibilité. Les variables ne sont lues qu'en Debug ; en Release, la vue est rendue telle quelle.
  @ViewBuilder func uiTestOverrides() -> some View {
    #if DEBUG
      modifier(UITestOverrides(variables: ProcessInfo.processInfo.environment))
    #else
      self
    #endif
  }
}

extension EnvironmentValues {
  /// « Réduire la transparence », tel que nos vues doivent le lire. En Release, c'est le réglage du système. En Debug,
  /// `PARCOURSES_TEST_REDUCE_TRANSPARENCY` le simule : sur iOS 18, poser la valeur privée de SwiftUI, même sur le contenu
  /// d'une feuille, n'a aucun effet mesurable sur ses boutons (run 51366402976). Le vrai réglage du système n'est
  /// vérifié par aucun test.
  var reducesTransparency: Bool {
    #if DEBUG
      if UITestTransparency.isReduced { return true }
    #endif
    return accessibilityReduceTransparency
  }
}

#if DEBUG
  /// - `PARCOURSES_TEST_COLOR_SCHEME=dark` : mode sombre (`XCUIDevice.appearance` ne s'applique pas de façon
  ///   fiable au simulateur). `light` : mode clair, même sur un simulateur réglé en sombre.
  /// - `PARCOURSES_TEST_INCREASE_CONTRAST=1` : Contraste augmenté, posé sur les traits de la scène. Les couleurs
  ///   système passent à leur variante contrastée et SwiftUI lit `colorSchemeContrast == .increased`, feuilles et
  ///   plein écran compris. Un test UI ne peut pas changer le réglage du simulateur (`simctl ui` se lance depuis
  ///   le Mac, pas depuis le test).
  /// - `PARCOURSES_TEST_REDUCE_TRANSPARENCY=1` : Réduire la transparence, vu par nos vues
  ///   (`reducesTransparency`). Les barres système gardent leur rendu : aucun trait ni réglage
  ///   accessible au test ne les change.
  private struct UITestOverrides: ViewModifier {
    let variables: [String: String]

    private var colorScheme: ColorScheme? {
      switch variables["PARCOURSES_TEST_COLOR_SCHEME"] {
      case "dark": .dark
      case "light": .light
      default: nil
      }
    }

    func body(content: Content) -> some View {
      content
        .transaction { transaction in
          if UITestAnimations.areDisabled { transaction.disablesAnimations = true }
        }
        .preferredColorScheme(colorScheme)
        .background {
          if variables["PARCOURSES_TEST_INCREASE_CONTRAST"] != nil { IncreasedContrast() }
        }
    }
  }

  /// Couleurs du mois (#285) en test : le thème de base, pour qu'aucun test ni capture ne dépende de la date.
  /// `PARCOURSES_TEST_THEME_DATE=2027-10-31` : celui de ce jour, avec le réglage de l'app. Seul le thème voit cette
  /// date ; les menus et l'accueil gardent la vraie. `2027-01-31,2027-02-01` : le second jour vaut dès que l'app passe à
  /// l'arrière-plan, pour voir le mois changer au retour.
  enum UITestThemeDate {
    static let isTesting = ProcessInfo.processInfo.environment.keys.contains {
      $0.hasPrefix("PARCOURSES_TEST_") || $0 == "XCTestConfigurationFilePath" || $0 == "XCTestBundlePath"
    }

    private static var hasLeft = false

    static var day: CurrentDay? {
      let days = ProcessInfo.processInfo.environment["PARCOURSES_TEST_THEME_DATE"]?.split(separator: ",") ?? []
      let dates = days.compactMap { try? Date("\($0)T12:00:00Z", strategy: .iso8601) }
      guard let first = dates.first, let last = dates.last else { return nil }
      if first != last {
        NotificationCenter.default.addObserver(
          forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main
        ) { _ in MainActor.assumeIsolated { hasLeft = true } }
      }
      return CurrentDay(now: { hasLeft ? last : first })
    }

    /// Réglage à part de celui de l'app, remis à neuf avec le store de test.
    static var defaults: UserDefaults {
      let suite = "uitests.theme"
      guard let defaults = UserDefaults(suiteName: suite) else { return .standard }
      if ProcessInfo.processInfo.environment["PARCOURSES_TEST_STORE_RESET"] != nil {
        defaults.removePersistentDomain(forName: suite)
      }
      return defaults
    }
  }

  private enum UITestTransparency {
    static let isReduced = ProcessInfo.processInfo.environment["PARCOURSES_TEST_REDUCE_TRANSPARENCY"] != nil
  }

  /// Animations coupées pendant les tests UI de la CI sur le dernier iOS (#188). Sur iOS 27, XCUITest attendait parfois
  /// en vain la fin des animations de l'app : 60 s perdues à chaque action (« App animations complete notification not
  /// received »), jusqu'à la fin du test, souvent dès le premier article ajouté. Un test en a cumulé plus de 57, et le
  /// job dépassait sa limite. Le réglage vient d'un défaut global du simulateur, posé par la CI
  /// (`defaults write -g ParcoursesTestAnimations off`) : il vaut pour chaque lancement sans toucher aux tests. Il n'agit
  /// qu'en test UI (une variable `PARCOURSES_TEST_` présente) ; un lancement à la main garde ses animations.
  enum UITestAnimations {
    static let areDisabled: Bool = {
      let environment = ProcessInfo.processInfo.environment
      return environment.keys.contains(where: { $0.hasPrefix("PARCOURSES_TEST_") })
        && UserDefaults.standard.string(forKey: "ParcoursesTestAnimations") == "off"
    }()

    /// Au lancement : coupe aussi les animations UIKit (présentations, menus contextuels, clavier de l'app).
    @MainActor static func configure() {
      if areDisabled { UIView.setAnimationsEnabled(false) }
    }
  }

  /// Pose le contraste élevé sur la scène qui affiche la vue.
  private struct IncreasedContrast: UIViewRepresentable {
    func makeUIView(context: Context) -> SceneTraitView { SceneTraitView() }
    func updateUIView(_ uiView: SceneTraitView, context: Context) {}

    final class SceneTraitView: UIView {
      override func didMoveToWindow() {
        super.didMoveToWindow()
        window?.windowScene?.traitOverrides.accessibilityContrast = .high
      }
    }
  }
#endif

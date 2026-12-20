#if DEBUG
  import SwiftUI

  /// Démonstration locale des recettes illustrées (#182), Debug seulement. `PARCOURSES_TEST_MENUS=illustrated` l'ouvre
  /// pour ce lancement. Avec `PARCOURSES_DEMO_PERSIST=1` en plus, elle reste active aux lancements suivants depuis
  /// l'icône, jusqu'à « Quitter la démonstration » ou `PARCOURSES_TEST_MENUS=off`. Les tests UI ne la mémorisent pas.
  nonisolated enum IllustratedDemoSwitch {
    static let key = "debug.illustratedDemo"

    static var isActive: Bool {
      let environment = ProcessInfo.processInfo.environment
      switch environment["PARCOURSES_TEST_MENUS"] {
      case "illustrated":
        if environment["PARCOURSES_DEMO_PERSIST"] == "1" { UserDefaults.standard.set(true, forKey: key) }
        return true
      case "off":
        UserDefaults.standard.removeObject(forKey: key)
        return false
      case nil:
        return UserDefaults.standard.bool(forKey: key)
      default:
        return false
      }
    }
  }

  /// Exemple local de #182, sans ouverture des données ou de la session de l'utilisateur.
  struct IllustratedRecipeDemo: View {
    struct Opening: Identifiable {
      let mode: RecipeDetailMode
      var id: String { String(describing: mode) }
    }

    @State private var entry: MenuEntry?
    /// Recette ouverte : `.sheet(item:)`, pour que la feuille reçoive le mode choisi au moment de l'ouverture.
    @State private var opened: Opening?
    @State private var failure: String?

    var body: some View {
      NavigationStack {
        List {
          if let entry {
            Section {
              // Carte du plat, comme la maquette #182 : vignette, titre, durée et parts (lecture seule).
              Button {
                opened = Opening(mode: .shopping)
              } label: {
                HStack(spacing: Space.s) {
                  DishThumbnail(recipe: entry.recipe, size: 72)
                  VStack(alignment: .leading, spacing: 4) {
                    Text("Dîner")
                      .font(Kitchen.Font.kicker)
                      .textCase(.uppercase)
                      .tracking(0.3)
                      .foregroundStyle(Kitchen.accent)
                    Text(entry.recipe.name)
                      .font(Kitchen.Font.dishName)
                      .foregroundStyle(Kitchen.ink)
                      .fixedSize(horizontal: false, vertical: true)
                    Text(DishMeta.compact(entry))
                      .font(Kitchen.Font.meta)
                      .foregroundStyle(Kitchen.inkMuted)
                  }
                  Spacer(minLength: 0)
                  Image(systemName: "chevron.right")
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(Kitchen.inkMuted)
                    .accessibilityHidden(true)
                }
                .contentShape(.rect)
              }
              .buttonStyle(.plain)
              .accessibilityLabel("Dîner, " + entry.recipe.name + ", " + DishMeta.spoken(entry))
              .accessibilityHint("Consulter la recette")
              .accessibilityIdentifier("demo.dish")
              .listRowBackground(Kitchen.card)
              Button("Cuisiner", systemImage: "frying.pan") {
                opened = Opening(mode: .cooking)
              }
              .font(.body.weight(.semibold))
              .listRowBackground(Kitchen.card)
            } header: {
              Text("Aujourd’hui")
                .font(Kitchen.Font.sectionTitle)
                .foregroundStyle(Kitchen.ink)
                .textCase(nil)
            }
          } else if let failure {
            Text("Démo indisponible : " + failure)
          } else {
            ProgressView()
          }
        }
        .scrollContentBackground(.hidden)
        .background(Kitchen.canvas)
        .navigationTitle("Menus")
        .toolbar {
          // Démonstration mémorisée : seul moyen de revenir à l'app depuis l'iPhone, sans Mac.
          if UserDefaults.standard.bool(forKey: IllustratedDemoSwitch.key) {
            ToolbarItem(placement: .bottomBar) {
              Button("Quitter la démonstration") {
                UserDefaults.standard.removeObject(forKey: IllustratedDemoSwitch.key)
                exit(0)
              }
            }
          }
        }
        .sheet(item: $opened) { opening in
          if let entry { RecipeDetail(entry: entry, mode: opening.mode, store: nil) }
        }
      }
      .tint(Kitchen.accent)
      .task {
        let gateway = UITestSharingGateway(scenario: .owner)
        do {
          let data = try await gateway.menusRequest(action: "snapshot", arguments: Data())
          let snapshot = try JSONDecoder().decode(MenuSnapshot.self, from: data)
          let account = try await gateway.currentAccountId()
          MenuImageCache.shared.activate(account: account, gateway: gateway)
          MenuImageCache.shared.update(entries: snapshot.entries)
          entry = snapshot.entries.first
          // Captures : ouvre directement la recette (`cooking` ou `shopping`).
          switch ProcessInfo.processInfo.environment["PARCOURSES_TEST_DEMO_OPEN"] {
          case "cooking": opened = Opening(mode: .cooking)
          case "shopping": opened = Opening(mode: .shopping)
          default: break
          }
        } catch {
          failure = String(describing: error)
        }
      }
    }
  }
#endif

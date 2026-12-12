import SwiftUI
import UIKit

/// Choix du magasin, présenté en sheet par le mode courses (9.9).
struct StorePickerView: View {
  private let theme = ListSurfaceTheme.market

  @State var model: StorePickerModel
  @Environment(\.scenePhase) private var scenePhase
  @Environment(\.openURL) private var openURL

  var body: some View {
    surface.marketListSurface()
  }

  @ViewBuilder private var surface: some View {
    NavigationStack {
      content
        // Papier du ticket derrière les cartes du système.
        .scrollContentBackground(.hidden)
        .background(theme.paper.ignoresSafeArea())
        .navigationTitle("Choisir le magasin")
        .navigationBarTitleDisplayMode(.inline)
        .safeAreaInset(edge: .bottom) { attribution }
        .opaqueBottomBar()
        .alert("Impossible d'enregistrer ce magasin", isPresented: selectionFailed) {
          Button("OK", role: .cancel) {}
        } message: {
          Text("Réessayez, ou continuez sans magasin.")
        }
    }
    .onAppear { model.start() }
    .onDisappear { model.cancel() }
    .onChange(of: scenePhase) { _, phase in
      if phase == .active { model.refreshAfterForeground() }
    }
  }

  private var selectionFailed: Binding<Bool> {
    Binding(get: { model.selectionFailed }, set: { if !$0 { model.dismissSelectionFailure() } })
  }

  @ViewBuilder private var content: some View {
    switch model.state {
    case .loading:
      VStack(spacing: 24) {
        ProgressView("Recherche des magasins proches…")
        continueWithoutStoreButton
      }
      .frame(maxWidth: .infinity, maxHeight: .infinity)
    case .precise(let proposed, let others):
      List {
        if let proposed {
          Section("Vous êtes ici ?") {
            StoreRow(store: proposed) { model.select(proposed) }
            Button("Faire mes courses ici") { model.select(proposed) }
              .prominentButton()
              .frame(maxWidth: .infinity)
              .listRowBackground(Color.clear)
              .accessibilityIdentifier("confirmProposal")
          }
        }
        stores(others, title: proposed == nil ? "Magasins proches" : "Autres magasins proches")
        // Après les magasins proches, comme sur Android : celui qu'on cherche peut manquer aux 10 plus proches.
        searchSection
        recentsSection
      }
    case .approximate(let candidates):
      List {
        Section {
          Label("Votre position est approximative : choisissez votre magasin.", systemImage: "location.circle")
          Button("Utiliser ma position précise") { Task { await model.requestPrecision() } }
          if model.precisionDeclined {
            Text("Position précise non accordée : choisissez dans la liste.")
              .font(.subheadline).foregroundStyle(theme.inkMuted)
          }
        }
        searchSection
        if !isSearching { stores(candidates, title: "Magasins dans le secteur") }
        recentsSection
      }
    case .denied:
      fallbackList(
        title: "Localisation désactivée",
        message: "Cherchez votre magasin par nom ou par adresse.", systemImage: "location.slash"
      ) {
        if model.canOpenSettings {
          Button("Ouvrir les Réglages") {
            if let url = URL(string: UIApplication.openSettingsURLString) { openURL(url) }
          }
        }
      }
    case .locationUnavailable:
      fallbackList(
        title: "Position introuvable", message: "Cherchez votre magasin par nom ou par adresse.",
        systemImage: "location.magnifyingglass"
      ) { retry }
    case .offline:
      fallbackList(
        title: "Hors ligne",
        message: "Cherchez votre magasin par nom, choisissez-en un récent, ou continuez sans magasin.",
        systemImage: "wifi.slash"
      ) { retry }
    case .serviceError:
      fallbackList(
        title: "Service indisponible",
        message: "Les magasins proches n'ont pas pu être chargés. Réessayez dans un instant.",
        systemImage: "exclamationmark.icloud"
      ) { retry }
    case .noStore:
      fallbackList(
        title: "Aucun magasin connu ici", message: "Cherchez-le par nom, ou continuez sans magasin.",
        systemImage: "mappin.slash"
      ) { EmptyView() }
    }
  }

  private var retry: some View {
    Button("Réessayer") { model.start() }
  }

  private var continueWithoutStoreButton: some View {
    Button {
      model.continueWithoutStore()
    } label: {
      Text("Continuer sans magasin").touchTarget()
    }
    .accessibilityIdentifier("continueWithoutStore")
  }

  private var isSearching: Bool {
    model.search != .idle
  }

  /// États sans magasin proche : explication, recherche si possible, récents, puis sortie sans magasin.
  private func fallbackList(
    title: String, message: String, systemImage: String, @ViewBuilder action: () -> some View
  ) -> some View {
    List {
      Section {
        VStack(alignment: .leading, spacing: 4) {
          Label(title, systemImage: systemImage).font(.headline)
          Text(message).font(.subheadline).foregroundStyle(theme.inkMuted)
        }
        .accessibilityElement(children: .combine)
        action()
      }
      if model.offersSearch { searchSection }
      recentsSection
      Section {
        continueWithoutStoreButton
      } footer: {
        Text("La liste suivra l'ordre générique des rayons.")
      }
    }
  }

  @ViewBuilder private var searchSection: some View {
    Section {
      TextField("Nom ou adresse du magasin", text: $model.query, prompt: Text("Nom ou adresse du magasin"))
        .textInputAutocapitalization(.words)
        .autocorrectionDisabled()
        .accessibilityIdentifier("storeSearch")
      switch model.search {
      case .idle:
        EmptyView()
      case .searching:
        ProgressView()
      case .results(let found) where found.isEmpty:
        Text("Aucun magasin trouvé.").foregroundStyle(theme.inkMuted)
      case .results(let found):
        ForEach(found) { store in StoreRow(store: store) { model.select(store) } }
      case .offline:
        Text("Recherche impossible hors ligne.").foregroundStyle(theme.inkMuted)
      case .failed:
        Text("La recherche a échoué. Réessayez.").foregroundStyle(theme.inkMuted)
      }
    }
  }

  @ViewBuilder private var recentsSection: some View {
    stores(model.recents, title: "Récents")
  }

  @ViewBuilder private func stores(_ stores: [StoreCandidate], title: String) -> some View {
    if !stores.isEmpty {
      Section(title) {
        ForEach(stores) { store in StoreRow(store: store) { model.select(store) } }
      }
    }
  }

  /// Les magasins viennent d'OpenStreetMap (#9 §8).
  private var attribution: some View {
    // Aplat opaque : le lien reste lisible quand la liste défile dessous.
    OSMAttribution().background(theme.paper)
  }
}

/// Ligne de magasin : nom, adresse et distance si elle a un sens.
private struct StoreRow: View {
  @Environment(\.listSurfaceTheme) private var theme

  let store: StoreCandidate
  let action: () -> Void

  var body: some View {
    Button(action: action) {
      HStack {
        VStack(alignment: .leading, spacing: 2) {
          Text(store.name).foregroundStyle(theme.ink)
          if let address = store.address {
            Text(address).font(.subheadline).foregroundStyle(theme.inkMuted)
          }
        }
        Spacer()
        if let distance = store.distanceM {
          Text(StoreDistance.text(metres: distance)).font(.subheadline).foregroundStyle(theme.inkMuted)
        }
      }
      .touchTarget()
    }
    // Style neutre : le nom se lit comme un contenu, pas comme un lien teinté.
    .buttonStyle(.plain)
    .accessibilityElement(children: .combine)
    .accessibilityAddTraits(.isButton)
  }
}

/// Distance lisible et arrondie : le GPS ne justifie pas le mètre près.
nonisolated enum StoreDistance {
  static func text(metres: Double) -> String {
    // Arrondi d'abord : 996 m ne doit pas s'écrire « 1000 m ».
    let rounded = Int((metres / 10).rounded()) * 10
    if rounded < 1000 { return "\(rounded) m" }
    let kilometres = (metres / 100).rounded() / 10
    return kilometres.formatted(.number.precision(.fractionLength(1)).locale(Locale(identifier: "fr_FR"))) + " km"
  }
}

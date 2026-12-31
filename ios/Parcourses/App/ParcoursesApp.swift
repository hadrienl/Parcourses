import SwiftUI

/// Point d'entrée de l'app.
@main
struct ParcoursesApp: App {
  @State private var runtime: AppModel?

  /// Lu une fois au lancement : la démonstration (#182, Debug) ne change pas pendant que l'app tourne.
  private static let illustratedDemo: Bool = {
    #if DEBUG
      IllustratedDemoSwitch.isActive
    #else
      false
    #endif
  }()
  /// Dictée des articles (#166) : un moteur pour l'app, qui survit à une suppression de compte.
  @State private var dictation = DictationCenter.live()
  /// Connexion d'agent à approuver (#158, lot 2), hors de l'environnement remis à neuf.
  @State private var pairing = PairingCenter()
  @Environment(\.scenePhase) private var scenePhase

  init() {
    _runtime = State(initialValue: Self.illustratedDemo ? nil : AppModel())
    // La démo n'ouvre ni le magasin de données ni la session de l'utilisateur.
    guard !Self.illustratedDemo else { return }
    // Couleurs du mois (#285), avant le premier écran.
    _ = MonthlyThemeSettings.shared
    // Astuces TipKit (#110), avant le premier écran.
    ParcoursesTips.configure()
    RecipeStepNotifications.shared.install()
    // Boutons de l'alarme d'un minuteur (#308), avant tout `perform()`.
    RecipeAlarmRouter.handler = RecipeAlarmActions.shared
    #if DEBUG
      // Tests UI de la CI sur le dernier iOS : animations coupées (#188).
      UITestAnimations.configure()
    #endif
  }

  var body: some Scene {
    WindowGroup {
      #if DEBUG
        if Self.illustratedDemo {
          IllustratedRecipeDemo()
        } else {
          applicationContent
        }
      #else
        applicationContent
      #endif
    }
    .onChange(of: scenePhase) { _, phase in
      guard let app = runtime else { return }
      switch phase {
      case .active:
        app.sync?.foreground()
        app.sharing?.scenePhaseChanged(isActive: true)
        // Minuteurs en cours (#308) : alertes reprises après une mise à jour ou un passage par Réglages.
        RecipeAlarmSettings.rearmRunningTimers()
        RecipeAlarmSettings.removeOrphanAlarms()
        // Après les écrans, qui ferment d'abord eux-mêmes une visite expirée (#412).
        Task { (try? app.environment.get())?.endIdleActivities() }
        Task {
          await app.foreground()
          // Canal temps réel et invitations, une fois le compte relu (#87, lot 87.4).
          await app.sharing?.foreground()
        }
      case .background:
        app.enteredBackground()
        if let environment = try? app.environment.get() {
          environment.endIdleActivities()
          // Le temps de finir avant la suspension.
          let work = BackgroundActivity(name: "idle-activities")
          work.begin {}
          Task {
            await environment.shoppingActivity.waitUntilIdle()
            work.end()
          }
        }
        let sharing = app.sharing
        // Drapeau posé tout de suite : une ouverture qui attend encore le compte ne rouvre pas le canal.
        sharing?.scenePhaseChanged(isActive: false)
        Task { await sharing?.background() }
        guard let sync = app.sync else { break }
        sync.enteredBackground()
        SyncRuntime.scheduleBackgroundRefresh()
      default: break
      }
    }
    .backgroundTask(.appRefresh(SyncRuntime.backgroundTaskIdentifier)) {
      await refreshInBackground()
    }
  }

  @ViewBuilder private var applicationContent: some View {
    if let app = runtime {
      switch app.environment {
      case .success(let environment):
        content(environment, app: app)
          // Lien d'invitation par le schéma de l'app (#87 §5) ou lien universel (lot 87.7) : la racine présente la carte.
          // Reçu au-dessus de la racine : pendant la reprise d'une suppression, elle n'est pas là, et le lien l'attend
          // dans `SharingCenter` (#248).
          .onOpenURL { url in
            // Widget des minuteurs (#308).
            if let link = RecipeTimersLink(url: url) { return RecipeTimersWidgetRouter.open(link) }
            if !pairing.open(url: url) { _ = app.sharing?.open(url: url) }
          }
          .onContinueUserActivity(NSUserActivityTypeBrowsingWeb) { activity in
            if !pairing.open(userActivity: activity) { _ = app.sharing?.open(userActivity: activity) }
          }
          // Teinte de l'app : l'accent du ticket (8:1 sur le papier en clair), avec sa variante Contraste augmenté.
          // Posée à la racine pour que les feuilles et le plein écran en héritent ; l'asset AccentColor (mêmes
          // valeurs, sans la variante Contraste augmenté) sert aux contrôles système hors de cette hiérarchie (alertes).
          .tint(Palette.accent)
          // Tests UI : apparence et réglages d'affichage forcés (Debug seulement).
          .uiTestOverrides()
      case .failure(let error):
        StoreFailureView(error: error)
      }
    }
  }

  /// Suppression interrompue par un arrêt de l'app : elle reprend avant tout, sans synchronisation ni connexion.
  @ViewBuilder private func content(_ environment: AppEnvironment, app: AppModel) -> some View {
    if app.isResumingDeletion, let deletion = app.deletion {
      AccountDeletionResumeView(deletion: deletion) {
        app.endDeletionResume()
      }
    } else {
      RootView(environment: environment)
        .environment(app.deletion)
        .environment(app.account)
        .environment(app.sharing)
        .environment(pairing)
        .environment(dictation)
        .task {
          // Scène déjà active au premier affichage : le canal temps réel peut s'ouvrir. Connectée en arrière-plan, il
          // attend le passage à `.active`.
          if scenePhase == .active { app.sharing?.scenePhaseChanged(isActive: true) }
          await app.resumePendingSwitch()
          environment.sync?.start()
          if let gateway = app.gateway {
            await AuthBootstrap.signIn(gateway)
            environment.sync?.sessionDidChange()
            // Preuve d'appareil (#137), compte anonyme seulement : tâche de fond, rien n'attend son issue.
            app.startAttestation()
          }
          await app.account?.refresh()
          await app.sharing?.foreground()
        }
        // Après une suppression : environnement neuf, écrans et modèles repartent de zéro.
        .id(app.generation)
    }
  }
}

extension ParcoursesApp {
  private func refreshInBackground() async {
    let sync = runtime?.sync
    // Une seule tâche planifiée à la fois : la suivante se demande ici.
    if sync != nil { SyncRuntime.scheduleBackgroundRefresh() }
    // Courses oubliées (#412) : l'app n'a pas été rouverte, l'activité quitte quand même l'îlot.
    if let environment = try? runtime?.environment.get() {
      environment.endIdleActivities()
      await environment.shoppingActivity.waitUntilIdle()
    }
    await sync?.backgroundRefresh()
  }
}

/// Écran d'échec d'ouverture du store : dit quoi faire et rassure sur les données.
struct StoreFailureView: View {
  let error: any Error

  var body: some View {
    ContentUnavailableView(
      "Impossible d'ouvrir vos listes", systemImage: "exclamationmark.triangle",
      description: Text(Self.message(for: error)))
  }

  static func message(for error: any Error) -> String {
    let localized = error as? any LocalizedError
    let advice =
      localized?.recoverySuggestion
      ?? "Fermez l'app puis rouvrez-la. Si le problème persiste, redémarrez l'iPhone ou installez une version à jour."
    let reassurance = "Aucune liste n'a été supprimée."
    return [error.localizedDescription, advice, reassurance].joined(separator: "\n\n")
  }
}

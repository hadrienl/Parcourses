import Foundation
import Observation

/// État racine de l'app : l'environnement courant, et sa reconstruction après une suppression de compte (#68).
@Observable
final class AppModel {
  /// Une erreur ici (store illisible, App Group absent) s'affiche : on ne repart jamais sur un store vide en silence.
  private(set) var environment: Result<AppEnvironment, any Error>
  /// Change à chaque reconstruction : `RootView` repart de zéro, modèles d'écran compris.
  private(set) var generation = 0
  private(set) var deletion: AccountDeletion?
  /// Compte de l'appareil (#87), reconstruit avec l'environnement.
  private(set) var account: AccountSession?
  /// Partage (#87, lot 87.4), reconstruit avec l'environnement.
  private(set) var sharing: SharingCenter?
  /// Drapeau `account.deletion` trouvé au lancement : la reprise de la suppression remplace l'app jusqu'à son issue,
  /// sans synchronisation ni `ensureSession`.
  private(set) var isResumingDeletion: Bool
  let gateway: (any RemoteGateway)?
  /// Une opération de compte à la fois (vérification d'un code, rejeux, déconnexion), même d'une reconstruction à
  /// l'autre de l'app.
  private let accountOperations = AccountOperationQueue()
  /// Passée en arrière-plan depuis le lancement : seule une activation qui suit est un retour au premier plan.
  @ObservationIgnored private var hasEnteredBackground = false
  /// Preuve d'appareil (#137), `nil` sans serveur. Gardée d'une reconstruction à l'autre : une tentative par lancement.
  @ObservationIgnored private let attestation: DeviceAttestation?
  @ObservationIgnored private var didStartAttestation = false

  /// `injected` : environnement des tests, sans serveur ni store de l'app.
  init(
    environment injected: AppEnvironment? = nil,
    flags: any AccountDeletionFlagStore = UserDefaultsAccountDeletionFlagStore(),
    signOutFlags: any AccountSignOutFlagStore = UserDefaultsAccountSignOutFlagStore()
  ) {
    // Une seule instance du Keychain pour la passerelle et les purges : un seul suivi de son état (#133).
    let keychain = GuardedSecureStore.live()
    let gateway = injected == nil ? AuthBootstrap.makeGateway(keychain: keychain) : nil
    self.gateway = gateway
    attestation = gateway.map { DeviceAttestation(gateway: $0) }
    // Rappels « à lancer la veille » (#364) : l'app peut être lancée en arrière-plan, sans écran.
    RecipeStartRefresh.configure(gateway: gateway)
    environment = Result { try injected ?? AppEnvironment.live(gateway: gateway, keychain: keychain) }
    isResumingDeletion = flags.isDeletionPending
    let current = try? environment.get()
    deletion = current?.makeAccountDeletion()
    deletion?.host = self
    account = current?.makeAccountSession(operations: accountOperations)
    account?.host = self
    sharing = current?.makeSharingCenter(account: account)
    // Déconnexion interrompue par un arrêt de l'app : la purge est achevée avant toute synchro, qui reste arrêtée sinon.
    if signOutFlags.isPending, account?.resumePendingSignOut() == true { current?.sync?.resume() }
    // Avant tout `perform()` : l'app peut être lancée en arrière-plan par « Cocher le suivant », sans scène.
    // Jamais pendant une suppression : la coche irait dans des données sur le point d'être effacées.
    if !isResumingDeletion { CheckNextItemRouter.handler = current?.activityActions }
  }

  /// Au lancement, avant la synchro : changement de compte interrompu (drapeau `account.switch`), achevé puis synchro
  /// reprise. Sinon la synchro reste arrêtée, et `foreground()` réessaie.
  func resumePendingSwitch() async {
    guard let account, account.hasPendingSwitch else { return }
    if await account.resumePendingSwitch() { resumeAfterSwitch() }
  }

  /// Retour au premier plan : un changement de compte encore dû (rejeu en échec, ou purge restée en attente après un
  /// code vérifié) est rejoué, puis le compte relu. Pas à l'activation du lancement : le rejeu de lancement
  /// (`resumePendingSwitch`) s'en charge, et un second essai compterait un second échec de purge (#129). Le drapeau
  /// est consommé : une activation sans passage en arrière-plan (Centre de contrôle, alerte système) ne rejoue pas.
  func foreground() async {
    let isReturning = hasEnteredBackground
    hasEnteredBackground = false
    if isReturning, await account?.replayPendingSwitch() == true { resumeAfterSwitch() }
    await account?.refresh()
  }

  /// Changement de compte achevé : la synchro reprend, et les rappels de la veille du nouveau compte sont posés (#364).
  private func resumeAfterSwitch() {
    sync?.resume()
    RecipeStartRefresh.start()
  }

  /// Après l'ouverture de session : une tentative d'attestation par lancement, en tâche de fond (#137). Elle ne bloque
  /// rien et ne remonte aucune erreur.
  func startAttestation() {
    guard !didStartAttestation, let attestation else { return }
    didStartAttestation = true
    attestation.start()
  }

  /// L'app est passée en arrière-plan : la prochaine activation est un retour au premier plan.
  func enteredBackground() {
    hasEnteredBackground = true
  }

  var sync: SyncRuntime? {
    try? environment.get().sync
  }

  /// Reprise terminée sans suppression (annulée ou refusée) : l'app démarre normalement.
  func endDeletionResume() {
    guard isResumingDeletion else { return }
    isResumingDeletion = false
    CheckNextItemRouter.handler = try? environment.get().activityActions
  }
}

extension AppModel: AccountDeletionHost {
  func suspendSync() async {
    await sync?.suspend()
  }

  func resumeSync() {
    sync?.resume()
    (try? environment.get())?.resumeShoppingAfterDeletion()
  }

  func stopSync() async {
    await sync?.stop()
  }

  func endShopping() {
    (try? environment.get())?.endShoppingForDeletion()
  }

  func restart() {
    guard let current = try? environment.get() else { return }
    environment = Result { try current.restarted() }
    generation += 1
    isResumingDeletion = false
    let next = try? environment.get()
    deletion = next?.makeAccountDeletion()
    deletion?.host = self
    account = next?.makeAccountSession(operations: accountOperations)
    account?.host = self
    // Le canal temps réel de l'ancien compte se ferme ; le nouveau s'ouvrira au premier plan, s'il y a lieu.
    let previousSharing = sharing
    Task { await previousSharing?.background() }
    sharing = next?.makeSharingCenter(account: account)
    // Lien d'invitation reçu pendant l'opération : sa carte attendait la fin, elle s'ouvre dans l'app reconstruite.
    sharing?.openedLink = previousSharing?.openedLink
    CheckNextItemRouter.handler = next?.activityActions
    // Aucune visite ne survit à la purge : toute activité encore affichée est orpheline.
    next?.endOrphanActivities(keeping: nil)
    SyncRuntime.scheduleBackgroundRefresh()
  }
}

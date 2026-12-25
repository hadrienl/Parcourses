import Foundation
import OSLog
import Observation

/// Échec d'une suppression de compte, tel que l'écran l'annonce. Mêmes cas sur Android.
nonisolated enum AccountDeletionError: Error, Equatable, Sendable {
  /// Pas de réseau, ou requête jamais partie : rien n'a été touché.
  case offline
  /// Refus définitif du serveur : rien n'a été effacé, la synchronisation a repris.
  case refused
  /// Compte e-mail suspendu (#336), découvert après une confirmation qui annonçait aussi le serveur : rien n'a été
  /// effacé. L'appareil seul peut encore l'être, après une confirmation qui le dit.
  case suspended
  /// Issue inconnue (réponse perdue, serveur indisponible) et compte toujours présent, ou impossible à vérifier.
  /// Le drapeau reste : « Réessayer » ou « Annuler ».
  case unknown
}

extension RemoteError {
  /// Suppression du compte : refus sans doute possible sur l'issue (requête refusée, fonction absente, 4xx sans
  /// code). Le reste (réseau, 5xx, `55P03`, `57014`, session refusée) laisse un doute, levé par
  /// `confirmAccountDeleted`.
  nonisolated var isDefinitiveDeletionRefusal: Bool {
    switch self {
    case .rejected, .constraint: true
    case .server: isCappedClientFailure
    default: false
    }
  }
}

/// Ce que la suppression demande au reste de l'app (#68 §5.3, §5.5).
protocol AccountDeletionHost: AnyObject {
  /// Étape 1 : plus aucune passe de synchronisation, celle en cours comprise, ni tâche d'arrière-plan.
  func suspendSync() async
  /// Suppression refusée ou abandonnée : la synchronisation reprend.
  func resumeSync()
  /// Avant la purge : le moteur est arrêté pour de bon, aucune connexion tardive ne doit le relancer.
  func stopSync() async
  /// Étape 2 : Live Activities retirées tout de suite, mode courses fermé sans clore la visite.
  func endShopping()
  /// Étape 5, après le message : état de l'app reconstruit sur le nouveau compte, synchronisation replanifiée.
  func restart()
}

/// Déroulé de la suppression du compte et de ses données (#68 §5.3). Chaque étape peut être rejouée : un arrêt du
/// processus laisse le drapeau `account.deletion`, et `resumeIfNeeded` reprend au lancement suivant.
///
/// 1. drapeau, synchronisation suspendue ; 2. Live Activities et mode courses fermés ; 3. RPC (15 s), doute levé
/// par `confirmAccountDeleted` ; 4. purge de l'appareil, déconnexion locale ; 5. drapeau effacé, puis
/// `ensureSession`.
///
/// Seules trois réponses de GoTrue prouvent la suppression (`accountGone`). Après un doute, rien n'efface le
/// drapeau sans que le serveur ait confirmé que le compte existe toujours : sinon la synchronisation reprise
/// renverrait toutes les données vers un nouveau compte.
///
/// Compte e-mail suspendu ou sans session (#336) : la confirmation annonce l'appareil seul (`delete(deviceOnly:)`), et le
/// serveur n'est jamais appelé. Une suspension découverte en route n'efface rien.
///
/// Un Keychain bloqué (`isSessionStorageStuck`, #133) compte comme une session absente : l'appareil seulement. Même
/// règle qu'Android (#51).
@Observable
final class AccountDeletion {
  nonisolated enum Status: Equatable, Sendable {
    case idle
    /// Voile « Suppression… », non annulable.
    case deleting
    case failed(AccountDeletionError)
    /// Compte supprimé sur le serveur (ou build sans serveur) et appareil purgé. `acknowledge()` reconstruit l'app.
    case deleted
    /// Pas de session sur l'appareil (ou Keychain bloqué, #133), ou celle d'un autre compte que celui à supprimer : le
    /// compte serveur est hors d'atteinte. L'appareil est purgé. Un compte anonyme sera supprimé du serveur après 365
    /// jours sans utilisation ; un compte e-mail après 3 ans, prévenu par e-mail au moins 30 jours avant (#118), ou plus
    /// tôt sur demande écrite. `isEmailAccount` vient du drapeau (#122) : la purge a déjà effacé `account.kind`.
    /// `deviceOnly` : demandé ainsi (`delete(deviceOnly:)`), le compte reste sur le serveur jusqu'à une demande écrite.
    case deletedFromDevice(isEmailAccount: Bool, deviceOnly: Bool = false)
  }

  /// Points de passage, dans l'ordre. Les tests y simulent un arrêt du processus.
  nonisolated enum Step: Equatable, Sendable {
    case flagged
    case syncSuspended
    case shoppingEnded
    case serverDeleted
    case purge(LocalDataPurge.Step)
    case signedOut
    case flagCleared
    case sessionCreated
  }

  /// Limite de chaque appel au serveur.
  static let timeout = Duration.seconds(15)
  /// « Annuler » attend ce délai après le dernier envoi de la RPC : une requête en retard pourrait encore
  /// supprimer le compte après que le serveur a dit qu'il existait.
  static let cancelDelay: TimeInterval = 30
  private static let logger = Logger(subsystem: "app.parcourses", category: "account")

  private(set) var status = Status.idle
  /// Change à chaque issue publiée, même identique à la précédente : l'écran la présente à nouveau.
  private(set) var revision = 0
  /// « Annuler » refusé pour l'instant (envoi trop récent, ou serveur muet) : « Réessayez dans un instant ».
  private(set) var isCancelDeferred = false
  /// « Supprimer toutes vos données ? » est affichée : rien ne doit s'ouvrir par-dessus (#233).
  var isConfirming = false
  /// Câblé par l'app après la construction : l'hôte possède la suppression.
  @ObservationIgnored weak var host: (any AccountDeletionHost)?

  private let gateway: (any RemoteGateway)?
  private let flags: any AccountDeletionFlagStore
  private let purge: LocalDataPurge
  /// Drapeau `account.kind` de l'appareil, noté dans le drapeau de suppression avant que la purge ne l'efface.
  private let accountKind: () -> AccountKind
  private let isOnline: () -> Bool
  private let hasOpenVisit: () -> Bool
  /// Keychain « bloqué » : il refuse tout depuis plusieurs essais (`KeyAccessMonitor`, #133). La session ne se relira
  /// pas : elle compte comme absente, sans quoi le doute ne se lèverait jamais.
  private let isSessionStorageStuck: () -> Bool
  private let timeout: Duration
  private let now: () -> Date
  /// Demande du temps d'exécution au système ; renvoie de quoi le rendre.
  private let beginBackgroundWork: () -> (() -> Void)
  private let checkpoint: (Step) throws -> Void
  /// Dernier envoi de la RPC par ce processus.
  @ObservationIgnored private var lastServerAttempt: Date?

  /// `gateway` à `nil` : build sans Supabase, la suppression ne purge que l'appareil (#68 §5.7).
  init(
    gateway: (any RemoteGateway)?, flags: any AccountDeletionFlagStore, purge: LocalDataPurge,
    accountKind: @escaping () -> AccountKind = { .anonymous },
    isOnline: @escaping () -> Bool, hasOpenVisit: @escaping () -> Bool = { false },
    isSessionStorageStuck: @escaping () -> Bool = { false },
    timeout: Duration = AccountDeletion.timeout, now: @escaping () -> Date = { .now },
    beginBackgroundWork: @escaping () -> (() -> Void) = { {} },
    checkpoint: @escaping (Step) throws -> Void = { _ in }
  ) {
    self.gateway = gateway
    self.flags = flags
    self.purge = purge
    self.accountKind = accountKind
    self.isOnline = isOnline
    self.hasOpenVisit = hasOpenVisit
    self.isSessionStorageStuck = isSessionStorageStuck
    self.timeout = timeout
    self.now = now
    self.beginBackgroundWork = beginBackgroundWork
    self.checkpoint = checkpoint
  }

  /// Faux dans un build sans Supabase : il n'y a rien à supprimer sur nos serveurs.
  var deletesServerData: Bool { gateway != nil }

  /// Une visite est ouverte : la confirmation prévient que les courses seront interrompues.
  var interruptsShopping: Bool { hasOpenVisit() }

  /// Une suppression a commencé et n'est pas finie (drapeau présent).
  var isPending: Bool { flags.isDeletionPending }

  /// La suppression en cours ne vise que l'appareil, comme annoncé : un doute ne porte pas sur le serveur.
  var isDeviceOnly: Bool { flags.load()?.deviceOnly == true }

  /// Suppression demandée par la personne. Réseau exigé avant de toucher à quoi que ce soit, sauf si la confirmation
  /// annonçait l'appareil seul (`deviceOnly`).
  func delete(deviceOnly: Bool = false) async {
    let isFree: Bool =
      switch status {
      case .idle, .failed(.offline), .failed(.refused), .failed(.suspended): true
      case .deleting, .deleted, .deletedFromDevice, .failed(.unknown): false
      }
    guard isFree else { return }
    if gateway != nil, !deviceOnly, !isOnline() {
      publish(.failed(.offline))
      return
    }
    status = .deleting
    await run {
      // Le drapeau d'abord : le compte de la session y est ajouté avant le premier envoi (`finish`). Le type de compte
      // y est noté tout de suite : la purge efface `account.kind`, une reprise le lira ici (#122).
      self.flags.save(
        AccountDeletionFlag(
          accountId: nil, phase: .requested, accountKind: self.accountKind(), deviceOnly: deviceOnly))
      try self.halt(.flagged)
      try await self.prepare()
      try await self.finish()
    }
  }

  /// Au lancement, drapeau présent : le processus a été arrêté en cours de route. Ni synchronisation ni
  /// `ensureSession` avant la fin. Avec la session du compte à supprimer, la RPC est rejouée (idempotente) ; sans
  /// elle, ou avec celle d'un autre compte, purge de l'appareil seulement.
  func resumeIfNeeded() async {
    guard flags.isDeletionPending, status != .deleting else { return }
    status = .deleting
    await run {
      try await self.prepare()
      try await self.finish()
    }
  }

  /// Après une issue inconnue : rejoue la suppression, avec le même drapeau.
  func retry() async {
    guard status == .failed(.unknown) else { return }
    status = .deleting
    await run { try await self.finish() }
  }

  /// Après une issue inconnue : abandon, seulement si la RPC est partie depuis au moins `cancelDelay` et que le
  /// serveur confirme, maintenant, que le compte existe. Preuve de suppression : la purge se fait. Sans session sur
  /// l'appareil, ou Keychain bloqué (#133), aucune preuve n'est possible : la personne garde ses données. Sinon :
  /// « Réessayez dans un instant ».
  func cancel() async {
    guard status == .failed(.unknown) else { return }
    guard let gateway, !isDeviceOnly else {
      // Sans serveur en jeu, l'issue inconnue vient d'une écriture locale : « Annuler » garde ce qui reste.
      keepData()
      return
    }
    if let lastServerAttempt, now().timeIntervalSince(lastServerAttempt) < Self.cancelDelay {
      publish(.failed(.unknown), cancelDeferred: true)
      return
    }
    status = .deleting
    await run {
      let local: UUID?
      do {
        local = try await gateway.localSessionAccountId()
      } catch {
        // Keychain bloqué : la session ne se relira pas, comme une session absente. Sinon, il se rouvrira peut-être.
        guard self.isSessionStorageStuck() else {
          self.publish(.failed(.unknown), cancelDeferred: true)
          return
        }
        local = nil
      }
      guard local != nil else {
        self.keepData()
        return
      }
      switch await self.verifyDeletion(gateway) {
      case .exists, .suspended:
        self.keepData()
      case .gone:
        try await self.purgeAndSignIn(outcome: .deleted)
      case .unknown:
        self.publish(.failed(.unknown), cancelDeferred: true)
      }
    }
  }

  /// Message lu. Après une suppression réussie, l'app repart sur le nouveau compte.
  func acknowledge() {
    switch status {
    case .deleted, .deletedFromDevice:
      publish(.idle)
      host?.restart()
    case .failed(.offline), .failed(.refused), .failed(.suspended):
      publish(.idle)
    case .idle, .deleting, .failed(.unknown):
      break
    }
  }

  // MARK: - Étapes

  /// Arrêt simulé (tests) : rien de ce qui suit n'est fait, comme si le processus avait été tué.
  private struct Halted: Error {}

  private func halt(_ step: Step) throws {
    do {
      try checkpoint(step)
    } catch {
      throw Halted()
    }
  }

  private func publish(_ status: Status, cancelDeferred: Bool = false) {
    isCancelDeferred = cancelDeferred
    self.status = status
    revision += 1
  }

  /// Le système laisse finir l'étape serveur et la purge si l'app passe en arrière-plan. À l'expiration, le
  /// drapeau reste : la suppression reprend au lancement suivant.
  private func run(_ work: () async throws -> Void) async {
    let end = beginBackgroundWork()
    defer { end() }
    do {
      try await work()
    } catch is Halted {
      return
    } catch {
      // Écriture locale impossible : le drapeau reste, « Réessayer » reprend la purge.
      Self.logger.error("Suppression interrompue : \(String(describing: error), privacy: .private)")
      publish(.failed(.unknown))
    }
  }

  /// Étapes 1 et 2, rejouables.
  private func prepare() async throws {
    await host?.suspendSync()
    try halt(.syncSuspended)
    host?.endShopping()
    try halt(.shoppingEnded)
  }

  /// Étapes 3 à 5. Un refus ou un envoi impossible n'arrêtent la suppression qu'au premier envoi de la RPC ; ensuite,
  /// un envoi précédent a peut-être abouti, et seul le serveur peut dire que le compte existe encore.
  private func finish() async throws {
    var flag = flags.load() ?? AccountDeletionFlag(accountId: nil, phase: .requested, rpcAttempted: true)
    guard let gateway, flag.phase == .requested else {
      try await purgeAndSignIn(outcome: .deleted)
      return
    }
    // Annoncé avant la confirmation : le serveur n'est jamais appelé, reprise comprise.
    if flag.deviceOnly {
      try await purgeAndSignIn(
        outcome: .deletedFromDevice(isEmailAccount: flag.accountKind == .email, deviceOnly: true))
      return
    }
    // Keychain illisible : doute, jamais refus. Bloqué (#133) : la session ne se relira pas, elle compte comme absente
    // et seul l'appareil est purgé.
    let local: UUID?
    do {
      local = try await gateway.localSessionAccountId()
    } catch {
      guard isSessionStorageStuck() else {
        publish(.failed(.unknown))
        return
      }
      local = nil
    }
    // Compte pas encore noté (arrêt juste après le drapeau) : aucun compte n'a pu être créé depuis, la session est
    // la sienne.
    if flag.accountId == nil, !flag.rpcAttempted, let local {
      flag.accountId = local
      flags.save(flag)
    }
    // Sans session (ou Keychain bloqué), ou avec celle d'un autre compte, le compte serveur est hors d'atteinte :
    // appareil seulement. Le type de compte vient du drapeau ; écrit avant #122, il n'y est pas, et `account.kind` le
    // donne encore s'il n'a pas été purgé. Il est alors noté avant la purge, qui efface `account.kind`, pour une
    // nouvelle interruption.
    guard let local, local == flag.accountId else {
      try await finishWithoutSession(&flag)
      return
    }

    let isFirstAttempt = !flag.rpcAttempted
    flag.rpcAttempted = true
    flags.save(flag)
    lastServerAttempt = now()
    switch await deleteOnServer(gateway) {
    case .deleted:
      break
    case .suspended:
      try await stopForSuspension(&flag)
      return
    case .failed(let failure) where isFirstAttempt:
      abandon(failure)
      return
    case .failed(let failure):
      switch await verifyDeletion(gateway) {
      case .gone:
        break
      case .exists:
        abandon(failure)
        return
      case .suspended:
        try await stopForSuspension(&flag)
        return
      case .unknown:
        publish(.failed(.unknown))
        return
      }
    case .doubtful:
      switch await verifyDeletion(gateway) {
      case .gone:
        break
      case .suspended:
        try await stopForSuspension(&flag)
        return
      case .exists, .unknown:
        publish(.failed(.unknown))
        return
      }
    }
    flag.phase = .serverDeleted
    flags.save(flag)
    try halt(.serverDeleted)
    try await purgeAndSignIn(outcome: .deleted)
  }

  /// Compte serveur hors d'atteinte : l'appareil seulement.
  private func finishWithoutSession(_ flag: inout AccountDeletionFlag) async throws {
    let kind = flag.accountKind ?? accountKind()
    if flag.accountKind == nil {
      flag.accountKind = kind
      flags.save(flag)
    }
    try await purgeAndSignIn(outcome: .deletedFromDevice(isEmailAccount: kind == .email))
  }

  /// Le serveur connaît le compte et refuse sa session : il existe toujours, rien n'a été supprimé. Un compte anonyme
  /// n'a pas d'autre choix à proposer : il suit la règle d'une session absente.
  private func stopForSuspension(_ flag: inout AccountDeletionFlag) async throws {
    if (flag.accountKind ?? accountKind()) == .email {
      abandon(.suspended)
    } else {
      try await finishWithoutSession(&flag)
    }
  }

  /// Annulation : la personne garde ses données, la synchronisation reprend.
  private func keepData() {
    flags.clear()
    host?.resumeSync()
    publish(.idle)
  }

  /// Rien n'a été supprimé, c'est certain : le drapeau part et la synchronisation reprend.
  private func abandon(_ failure: AccountDeletionError) {
    flags.clear()
    host?.resumeSync()
    publish(.failed(failure))
  }

  private enum ServerOutcome {
    case deleted
    case failed(AccountDeletionError)
    case suspended
    case doubtful
  }

  /// `gone` : GoTrue prouve que le compte n'existe plus. `unknown` : impossible de le savoir.
  private enum Verification {
    case gone
    case exists
    case suspended
    case unknown
  }

  private func deleteOnServer(_ gateway: any RemoteGateway) async -> ServerOutcome {
    do {
      try await withTimeout(timeout) { try await gateway.deleteAccount() }
      return .deleted
    } catch {
      let remote = error as? RemoteError ?? .unexpected
      Self.logger.notice("Suppression du compte sans réponse nette : \(String(describing: remote), privacy: .public)")
      switch remote {
      case .accountGone: return .deleted
      case .accountSuspended: return .suspended
      case .notSent: return .failed(.offline)
      default: return remote.isDefinitiveDeletionRefusal ? .failed(.refused) : .doubtful
      }
    }
  }

  private func verifyDeletion(_ gateway: any RemoteGateway) async -> Verification {
    do {
      return try await withTimeout(timeout) { try await gateway.confirmAccountDeleted() } ? .gone : .exists
    } catch {
      return error as? RemoteError == .accountSuspended ? .suspended : .unknown
    }
  }

  /// Étapes 4 et 5. Le drapeau part en dernier : tant qu'il existe, aucun compte ne peut être créé.
  private func purgeAndSignIn(outcome: Status) async throws {
    await host?.stopSync()
    try purge.run { try halt(.purge($0)) }
    try await gateway?.signOutLocally()
    try halt(.signedOut)
    flags.clear()
    try halt(.flagCleared)
    if let gateway {
      // Marqueurs vides : le nouveau compte est adopté sans reprise. Un échec ici n'empêche rien, la connexion
      // sera retentée au lancement de l'app reconstruite.
      do {
        _ = try await withTimeout(timeout) { try await gateway.ensureSession(captchaToken: nil) }
      } catch {
        Self.logger.notice("Nouveau compte reporté : \(String(describing: error), privacy: .private)")
      }
    }
    try halt(.sessionCreated)
    publish(outcome)
  }
}

/// Lève `RemoteError.network` au-delà de `duration` : une réponse perdue se traite comme une coupure.
nonisolated func withTimeout<T: Sendable>(
  _ duration: Duration, _ operation: @escaping @Sendable () async throws -> T
) async throws -> T {
  try await withThrowingTaskGroup(of: T.self) { group in
    group.addTask { try await operation() }
    group.addTask {
      try await Task.sleep(for: duration)
      throw RemoteError.network
    }
    defer { group.cancelAll() }
    guard let value = try await group.next() else { throw RemoteError.network }
    return value
  }
}

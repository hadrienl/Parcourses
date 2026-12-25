import Domain
import Foundation
import Supabase
import SwiftData
import Synchronization
import Testing

@testable import Parcourses

private final class ModerationVectorBundleToken {}

/// Fichier de `shared/test-vectors/moderation/`, copié dans le bundle de test.
nonisolated struct ModerationVectorFile: Sendable, CustomTestStringConvertible {
  let name: String
  let data: Data

  var testDescription: String { name }

  static let all: [ModerationVectorFile] = {
    guard
      let directory = Bundle(for: ModerationVectorBundleToken.self).url(forResource: "moderation", withExtension: nil),
      let files = try? FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil)
    else { return [] }
    return files.filter { $0.pathExtension == "json" }
      .sorted { $0.lastPathComponent < $1.lastPathComponent }
      .compactMap { url in
        (try? Data(contentsOf: url)).map { ModerationVectorFile(name: url.lastPathComponent, data: $0) }
      }
  }()
}

/// `ModerationDecisions` et `ModerationTexts` contre les vecteurs communs avec Android (#173). Une fonction ou une clé
/// inconnue fait échouer le test : un vecteur ajouté doit être pris en charge des deux côtés.
struct ModerationVectorTests {
  private struct Unknown: Error, CustomStringConvertible {
    let name: String
    var description: String { "inconnu : \(name)" }
  }

  @Test func everyFunctionHasItsVectors() throws {
    let functions = try ModerationVectorFile.all.map { file in
      let object = try #require(try JSONSerialization.jsonObject(with: file.data) as? [String: Any])
      #expect(object["format_version"] as? Int == 1, "\(file.name)")
      return try #require(object["function"] as? String)
    }
    #expect(Set(functions) == ["reportErrorKind", "moderationText"])
  }

  @Test(arguments: ModerationVectorFile.all)
  func vectorFileMatches(_ file: ModerationVectorFile) throws {
    let object = try #require(try JSONSerialization.jsonObject(with: file.data) as? [String: Any])
    let function = try #require(object["function"] as? String)
    let cases = try #require(object["cases"] as? [[String: Any]])
    #expect(!cases.isEmpty)
    for testCase in cases {
      let name = testCase["name"] as? String ?? "?"
      let input = try #require(testCase["input"] as? [String: Any])
      let expected = try #require(testCase["expected"] as? String)
      switch function {
      case "reportErrorKind":
        #expect(ModerationDecisions.reportErrorKind(input["error"] as? String).rawValue == expected, "\(name)")
      case "moderationText":
        let key = try #require(input["key"] as? String)
        let args = input["args"] as? [String: String] ?? [:]
        let text = try Self.text(key, args)
        // Chaque app garde son apostrophe (README) : ’ et ' se valent.
        #expect(Self.apostrophes(text) == Self.apostrophes(expected), "\(name)")
      default:
        throw Unknown(name: function)
      }
    }
  }

  private static func apostrophes(_ text: String) -> String {
    text.replacingOccurrences(of: "\u{2019}", with: "'")
  }

  private static func text(_ key: String, _ args: [String: String]) throws -> String {
    let name = args["name"] ?? ""
    let label = args["label"] ?? ""
    switch key {
    case "reportInvitationMenu": return ModerationTexts.reportInvitationMenu
    case "reportListMenu": return ModerationTexts.reportListMenu
    case "reportCalendarMenu": return ModerationTexts.reportCalendarMenu
    case "reportMemberMenu": return ModerationTexts.reportMemberMenu(name)
    case "reportProductMenu": return ModerationTexts.reportProductMenu(label)
    case "blockMenu": return ModerationTexts.blockMenu(name)
    case "reportTitle":
      let kind = try #require(ContentReportKind(rawValue: args["kind"] ?? ""))
      return ModerationTexts.reportTitle(kind: kind, name: args["name"])
    case "reportMessage": return ModerationTexts.reportMessage
    case "productReportMessage": return ModerationTexts.productReportMessage
    case "reportButton": return ModerationTexts.reportButton
    case "reportAndBlockButton": return ModerationTexts.reportAndBlockButton(name)
    case "blockButton": return ModerationTexts.blockButton
    case "cancelButton": return ModerationTexts.cancelButton
    case "blockTitle": return ModerationTexts.blockTitle(name)
    case "blockMessage": return ModerationTexts.blockMessage(name)
    case "reported": return ModerationTexts.reported
    case "productReported": return ModerationTexts.productReported(label)
    case "blocked": return ModerationTexts.blocked(name, leftList: args["leftList"])
    case "reportedAndBlocked": return ModerationTexts.reportedAndBlocked(name, leftList: args["leftList"])
    case "reportLimitError": return ModerationTexts.reportLimitError
    case "offlineError": return ModerationTexts.offlineError
    case "reportFailedError": return ModerationTexts.reportFailedError
    case "blockFailedError": return ModerationTexts.blockFailedError
    case "goneError": return ModerationTexts.goneError
    case "contactTitle": return ModerationTexts.contactTitle
    case "contactBody": return ModerationTexts.contactBody
    case "rulesLink": return ModerationTexts.rulesLink
    case "rulesNotice": return ModerationTexts.rulesNotice
    default: throw Unknown(name: key)
    }
  }
}

// MARK: - Contrat avec le serveur

struct ModerationContractTests {
  @Test func kindsAreTheServerValues() {
    #expect(ContentReportKind.allCases.map(\.rawValue) == ["list", "calendar", "invitation", "member", "product"])
  }

  @Test func reportBodyUsesTheFunctionNames() throws {
    let id = UUID(uuidString: "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa")!
    let data = try JSONEncoder().encode(ReportContentBody(kind: "invitation", targetId: id, block: true))
    let object = try #require(try JSONSerialization.jsonObject(with: data) as? [String: Any])
    #expect(object["kind"] as? String == "invitation")
    #expect((object["target_id"] as? String)?.lowercased() == id.uuidString.lowercased())
    #expect(object["block"] as? Bool == true)
    #expect(object.count == 3)
  }

  @Test func reportReplyIsRead() throws {
    let json = #"{"report_id":"aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa","notified":false}"#
    let wire = try JSONDecoder().decode(ReportContentWire.self, from: Data(json.utf8))
    #expect(wire.reportId.uuidString.lowercased() == "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa")
    #expect(!wire.notified)
  }

  @Test func functionErrorsAreRelayed() {
    #expect(SupabaseGateway.functionError(data: Data(#"{"error":"report_limit"}"#.utf8), status: 429) == "report_limit")
    #expect(SupabaseGateway.functionError(data: Data(), status: 401) == "unauthorized")
    #expect(SupabaseGateway.functionError(data: Data("<html>".utf8), status: 502) == "rpc_failed")
  }

  /// `inviter_id` est lu s'il est là, et facultatif pour un serveur qui ne le renvoie pas encore.
  @Test(arguments: [true, false])
  func invitationRowsReadTheInviter(withInviter: Bool) throws {
    let inviter = withInviter ? #","inviter_id":"11111111-1111-4111-8111-111111111111""# : ""
    let json = """
      [{"id":"55555555-5555-4555-8555-555555555555","list_id":"44444444-4444-4444-8444-444444444444",\
      "list_name":"Courses","inviter_name":"Camille","role":"editor","expires_at":"2026-12-15T10:00:00+00:00"\(inviter)}]
      """
    let rows = try PostgrestClient.Configuration.jsonDecoder.decode(
      [ReceivedInvitationRow].self, from: Data(json.utf8))
    let model = try #require(rows.first).model
    #expect(model.inviterId == (withInviter ? UUID(uuidString: "11111111-1111-4111-8111-111111111111") : nil))
    #expect(model.inviterName == "Camille")
  }

  @Test(arguments: [
    ("report_limit", ModerationTexts.reportLimitError), ("rpc_failed", ModerationTexts.reportFailedError),
  ])
  func errorsGiveTheirMessage(error: String, message: String) {
    #expect(ModerationTexts.error(SharingRequestError(error: error).reportKind) == message)
  }

  @Test func blockErrorsSayBlocking() {
    #expect(ModerationTexts.error(.unknown, blocking: true) == ModerationTexts.blockFailedError)
    #expect(ModerationTexts.error(.offline, blocking: true) == ModerationTexts.offlineError)
  }

  @Test func publicAddresses() {
    #expect(ModerationLinks.contact?.absoluteString == "mailto:parcourses@hadrien.eu")
    #expect(ModerationLinks.rules?.absoluteString == "https://parcourses.hadrien.eu/regles/")
  }
}

// MARK: - Écrans

private let hadrien = UITestSharingGateway.hadrien
private let lea = UITestSharingGateway.lea
private let tom = UITestSharingGateway.tom

@MainActor
@Suite(.serialized) struct ModerationScreenTests {
  private final class Forgotten {
    var ids: [UUID] = []
    var idsAtPull: [UUID] = []
    var pulls = 0
  }

  /// `owned` : listes partagées avec moi, par propriétaire, comme l'appareil les connaît.
  private func center(
    _ gateway: UITestSharingGateway, me: UUID, forgotten: Forgotten = Forgotten(), owned: [UUID: [UUID]] = [:]
  ) -> SharingCenter {
    SharingCenter(
      gateway: gateway, transport: nil,
      dependencies: SharingCenter.Dependencies(
        isEmailAccount: { true }, accountEmail: { "moi@exemple.fr" },
        requestPull: {
          // La descente annoncerait un retrait pour toute liste encore là : il faut l'avoir oubliée avant.
          forgotten.pulls += 1
          forgotten.idsAtPull = forgotten.ids
        },
        listExists: { $0 == UITestSharingGateway.listId }, forgetList: { forgotten.ids.append($0) },
        listsOwnedBy: { owned[$0] ?? [] }, accountId: { me }),
      monitorsNetwork: false)
  }

  /// Le modèle ne retient pas le centre (référence faible) : l'appelant le garde.
  private func sheet(_ center: SharingCenter) async -> ShareListModel {
    let model = center.makeShareModel(listId: UITestSharingGateway.listId, listName: "Courses de la semaine")
    await model.load()
    return model
  }

  /// Tom, lecteur : il signale Léa, la feuille reste ouverte avec « Merci… ».
  @Test func aMemberReportsAnotherMember() async throws {
    let gateway = UITestSharingGateway(scenario: .viewer, reportError: nil)
    let center = center(gateway, me: tom)
    let model = await sheet(center)
    let leaRow = try #require(model.members.first { $0.userId == lea })
    let request = model.reportRequest(for: leaRow)
    #expect(request.title == "Signaler Léa\u{00A0}?")
    #expect(request.person == ModerationRequest.Person(userId: lea, name: "Léa"))

    await model.moderate(request, .report)
    #expect(model.toast == ModerationTexts.reported)
    #expect(!model.didLeave)
    #expect(
      await gateway.reports == [
        ContentReportRecord(kind: .member, targetId: lea, block: false)
      ])
  }

  /// Bloquer le propriétaire fait quitter sa liste : la feuille se ferme, Mes listes l'annonce (maquette #175).
  @Test func blockingTheOwnerLeavesTheList() async throws {
    let gateway = UITestSharingGateway(scenario: .viewer, reportError: nil)
    let forgotten = Forgotten()
    let center = center(gateway, me: tom, forgotten: forgotten)
    let model = await sheet(center)
    let owner = try #require(model.members.first { $0.role == .owner })

    await model.moderate(model.blockRequest(for: owner), .block)
    #expect(model.didLeave)
    #expect(forgotten.ids == [UITestSharingGateway.listId])
    #expect(forgotten.pulls == 1)
    #expect(center.notice == "Vous avez bloqué Hadrien. Vous avez quitté «\u{00A0}Courses de la semaine\u{00A0}».")
    #expect(await gateway.blockedUsers == [hadrien])
  }

  /// « Signaler la liste » vise la liste ; « Signaler et bloquer » bloque son propriétaire.
  @Test func reportingTheListAndBlockingItsOwner() async throws {
    let gateway = UITestSharingGateway(scenario: .viewer, reportError: nil)
    let center = center(gateway, me: tom)
    let model = await sheet(center)
    let request = try #require(model.listReportRequest)
    #expect(request.kind == .list && request.targetId == UITestSharingGateway.listId)
    #expect(request.title == "Signaler la liste «\u{00A0}Courses de la semaine\u{00A0}»\u{00A0}?")
    #expect(request.person?.name == "Hadrien")

    await model.moderate(request, .reportAndBlock)
    #expect(model.didLeave)
    #expect(center.notice?.hasPrefix(ModerationTexts.reported) == true)
    #expect(await gateway.blockedUsers == [hadrien])
  }

  /// Le propriétaire bloque Tom : Tom quitte la liste, la feuille reste ouverte.
  @Test func theOwnerBlocksAMember() async throws {
    let gateway = UITestSharingGateway(scenario: .owner, reportError: nil)
    let center = center(gateway, me: hadrien)
    let model = await sheet(center)
    #expect(model.listReportRequest == nil)
    let tomRow = try #require(model.members.first { $0.userId == tom })

    await model.moderate(model.blockRequest(for: tomRow), .block)
    #expect(model.toast == "Vous avez bloqué Tom.")
    #expect(!model.didLeave)
    #expect(model.members.map(\.name) == ["Hadrien", "Léa"])
  }

  /// Bloquer Hadrien, qui partage aussi « Apéro » avec Tom : ses deux listes sont oubliées avant la descente, qui
  /// n'annonce donc aucun retrait (§6.3).
  @Test func blockingAnOwnerForgetsAllTheirListsBeforeThePull() async throws {
    let gateway = UITestSharingGateway(scenario: .viewer, reportError: nil, secondList: true)
    let forgotten = Forgotten()
    let other = UITestSharingGateway.secondListId
    let center = center(
      gateway, me: tom, forgotten: forgotten, owned: [hadrien: [UITestSharingGateway.listId, other]])
    let model = await sheet(center)
    let owner = try #require(model.members.first { $0.role == .owner })

    await model.moderate(model.blockRequest(for: owner), .block)
    #expect(Set(forgotten.idsAtPull) == [UITestSharingGateway.listId, other])
    #expect(forgotten.pulls == 1)
  }

  /// Même chose depuis une invitation : « Signaler et bloquer » demande d'abord l'expéditeur.
  @Test func reportingAndBlockingAnInviterForgetsTheirLists() async throws {
    let gateway = UITestSharingGateway(scenario: .invitation, reportError: nil)
    let forgotten = Forgotten()
    let other = UUID()
    let center = center(gateway, me: lea, forgotten: forgotten, owned: [hadrien: [other]])
    await center.loadInvitations()
    let invitation = try #require(center.invitations.first)
    let request = ModerationRequest.report(
      .invitation, targetId: invitation.id, subject: nil, person: center.makeCard(for: invitation).inviter)
    #expect(await center.perform(request, choice: .reportAndBlock) == .done(blocked: true))
    #expect(forgotten.idsAtPull == [other])
  }

  @Test(arguments: [
    ("report_limit", ModerationTexts.reportLimitError), ("offline", ModerationTexts.offlineError),
    ("rpc_failed", ModerationTexts.reportFailedError),
  ])
  func refusalsAreShown(error: String, message: String) async throws {
    let gateway = UITestSharingGateway(scenario: .viewer, reportError: error)
    let center = center(gateway, me: tom)
    let model = await sheet(center)
    let leaRow = try #require(model.members.first { $0.userId == lea })
    await model.moderate(model.reportRequest(for: leaRow), .report)
    #expect(model.toast == message)
    #expect(model.busy.isEmpty)
  }

  /// Léa signale et bloque l'expéditeur depuis la carte : l'invitation disparaît.
  @Test func reportingAndBlockingFromAnInvitation() async throws {
    let gateway = UITestSharingGateway(scenario: .invitation, reportError: nil)
    let center = center(gateway, me: lea)
    await center.loadInvitations()
    let invitation = try #require(center.invitations.first)
    let card = center.makeCard(for: invitation)
    #expect(card.canReport)
    // `my_invitations` ne donne pas l'expéditeur : seul « Signaler et bloquer » le bloque, côté serveur.
    #expect(card.inviter == ModerationRequest.Person(userId: nil, name: "Hadrien"))

    let request = ModerationRequest.report(.invitation, targetId: invitation.id, subject: nil, person: card.inviter)
    #expect(request.title == "Signaler cette invitation\u{00A0}?")
    #expect(await center.perform(request, choice: .report) == .done(blocked: false))
    #expect(center.invitations.count == 1)

    #expect(await center.perform(request, choice: .reportAndBlock) == .done(blocked: true))
    #expect(center.invitations.isEmpty)
    #expect(await gateway.blockedUsers == [hadrien])
  }

  /// « Bloquer Hadrien » sur la carte : l'expéditeur est demandé à `invitation_sender`, puis bloqué.
  @Test func blockingFromAnInvitationAsksForTheSender() async throws {
    let gateway = UITestSharingGateway(scenario: .invitation, reportError: nil)
    let center = center(gateway, me: lea)
    await center.loadInvitations()
    let invitation = try #require(center.invitations.first)
    let card = center.makeCard(for: invitation)
    let request = ModerationRequest.block(card.inviter, from: .invitation, targetId: invitation.id)
    #expect(request.title == "Bloquer Hadrien\u{00A0}?")
    #expect(await center.perform(request, choice: .block) == .done(blocked: true))
    #expect(center.invitations.isEmpty)
    #expect(await gateway.blockedUsers == [hadrien])
    #expect(await gateway.reports.isEmpty)
  }

  /// Membre parti entre-temps (`not_found`) : pas de « Réessayez », la feuille relit ses membres.
  @Test func aGoneMemberIsNotRetried() async throws {
    let gateway = UITestSharingGateway(scenario: .viewer, reportError: "not_found")
    let forgotten = Forgotten()
    let center = center(gateway, me: tom, forgotten: forgotten)
    let model = await sheet(center)
    let leaRow = try #require(model.members.first { $0.userId == lea })
    await model.moderate(model.reportRequest(for: leaRow), .report)
    #expect(model.toast == ModerationTexts.goneError)
    #expect(model.busy.isEmpty)
    #expect(forgotten.pulls == 1)
  }

  /// Invitation déjà traitée ailleurs : `invitation_sender` répond `not_found`, la carte quitte l'écran.
  @Test func blockingAGoneInvitationDropsIt() async throws {
    let gateway = UITestSharingGateway(scenario: .invitation, reportError: nil)
    let center = center(gateway, me: lea)
    await center.loadInvitations()
    let invitation = try #require(center.invitations.first)
    let request = ModerationRequest.block(
      ModerationRequest.Person(userId: nil, name: "Hadrien"), from: .invitation, targetId: invitation.id)
    // Acceptée sur un autre appareil.
    _ = try await gateway.acceptInvitation(id: invitation.id)
    #expect(await center.perform(request, choice: .block) == .gone)
    #expect(center.invitations.isEmpty)
    #expect(await gateway.blockedUsers.isEmpty)
  }

  /// Signaler une invitation disparue : même issue, aucun signalement enregistré.
  @Test func reportingAGoneInvitationDropsIt() async throws {
    let gateway = UITestSharingGateway(scenario: .invitation, reportError: nil)
    let center = center(gateway, me: lea)
    await center.loadInvitations()
    let invitation = try #require(center.invitations.first)
    _ = try await gateway.acceptInvitation(id: invitation.id)
    let request = ModerationRequest.report(.invitation, targetId: invitation.id, subject: nil)
    #expect(await center.perform(request, choice: .report) == .gone)
    #expect(center.invitations.isEmpty)
    #expect(await gateway.reports.isEmpty)
  }
}

// MARK: - Suggestions du catalogue

@MainActor
@Suite(.serialized) struct ReportedSuggestionTests {
  private let defaults: UserDefaults
  private let container: ModelContainer
  private let context: ModelContext
  private let lists: SwiftDataListRepository
  private let productId = UUID()

  init() throws {
    let suite = "moderation-tests-\(UUID().uuidString)"
    defaults = try #require(UserDefaults(suiteName: suite))
    defaults.removePersistentDomain(forName: suite)
    container = try PersistenceStack.makeContainer(storage: .inMemory)
    context = container.mainContext
    lists = SwiftDataListRepository(context: context)
    context.insert(Product(id: productId, name: "Yakitori", normalizedName: "yakitori", categoryId: "deli"))
    try context.save()
  }

  private func screen(_ listId: UUID) throws -> ListDetailModel {
    let model = ListDetailModel(
      listId: listId, lists: lists, products: SwiftDataProductRepository(context: context),
      categories: SwiftDataCategoryRepository(context: context), analyzer: try EntryAnalyzer(),
      reportedProducts: ReportedProducts(defaults: defaults))
    model.load()
    model.input = "yak"
    return model
  }

  @Test func aReportedProductLeavesTheSuggestionsForGood() throws {
    let listId = try lists.createList(name: "Apéro", at: .now).id
    let model = try screen(listId)
    let suggestion = try #require(model.suggestions.first)
    #expect(suggestion.label == "Yakitori" && suggestion.isFromCatalog)

    model.hideReportedProduct(productId)
    #expect(model.suggestions.isEmpty)
    // Redémarrage : un nouvel écran relit l'ensemble persistant.
    #expect(try screen(listId).suggestions.isEmpty)
    #expect(ReportedProducts(defaults: defaults).reportedProductIds == [productId])
  }

  /// Pendant l'appel, la suggestion est masquée (ni ajout ni second signalement) ; un refus la rend.
  @Test func aSuggestionIsHiddenWhileItIsReported() throws {
    let listId = try lists.createList(name: "Apéro", at: .now).id
    let model = try screen(listId)
    model.beginReporting(productId)
    #expect(model.suggestions.isEmpty)
    #expect(ReportedProducts(defaults: defaults).reportedProductIds.isEmpty)

    model.cancelReporting(productId)
    #expect(model.suggestions.map(\.label) == ["Yakitori"])

    model.beginReporting(productId)
    model.hideReportedProduct(productId)
    #expect(try screen(listId).suggestions.isEmpty)
  }

  /// Un libellé déjà saisi par la personne vient de son historique : il n'a pas « Signaler » et reste proposé.
  @Test func aLabelTypedBeforeIsNotReportable() throws {
    let listId = try lists.createList(name: "Apéro", at: .now).id
    let model = try screen(listId)
    model.input = "Yakitori"
    model.submit()
    model.toggle(try #require(model.sections.first?.items.first))
    model.input = "yak"
    let suggestion = try #require(model.suggestions.first)
    #expect(!suggestion.isFromCatalog)

    model.hideReportedProduct(productId)
    #expect(model.suggestions.map(\.label) == ["Yakitori"])
  }
}

// MARK: - Menus partagés (lot 3)

@MainActor
@Suite(.serialized) struct MenusModerationTests {
  private func center(_ gateway: UITestSharingGateway, me: UUID) -> SharingCenter {
    SharingCenter(
      gateway: gateway, transport: nil,
      dependencies: SharingCenter.Dependencies(
        isEmailAccount: { true }, accountEmail: { "moi@exemple.fr" }, requestPull: {}, listExists: { _ in false },
        accountId: { me }),
      monitorsNetwork: false)
  }

  private func menus(_ gateway: UITestSharingGateway, defaults: UserDefaults? = nil) async throws -> MenusModel {
    let suite = try #require(defaults ?? UserDefaults(suiteName: "MenusModerationTests.\(UUID().uuidString)"))
    let model = MenusModel(gateway: gateway, defaults: suite)
    await model.load()
    return model
  }

  /// Tom, membre : le menu nomme Hadrien, et le signalement vise le calendrier.
  @Test func aMemberReportsTheCalendar() async throws {
    let gateway = UITestSharingGateway(scenario: .viewer, reportError: nil, menusSharing: "shared")
    let model = try await menus(gateway)
    #expect(model.calendarOwner == ModerationRequest.Person(userId: hadrien, name: "Un autre membre"))
    await model.loadCalendarOwner()
    let owner = try #require(model.calendarOwner)
    #expect(owner == ModerationRequest.Person(userId: hadrien, name: "Hadrien"))
    let calendar = try #require(model.calendar)
    let request = ModerationRequest.report(.calendar, targetId: calendar.id, subject: calendar.name, person: owner)
    #expect(request.title == "Signaler le calendrier «\u{00A0}Menus du foyer\u{00A0}»\u{00A0}?")

    let reply = await model.moderate(request, .report, center: center(gateway, me: tom))
    #expect(reply == MenusModel.ModerationReply(message: ModerationTexts.reported))
    #expect(model.snapshot.calendars.count == 1)
    #expect(
      await gateway.reports == [ContentReportRecord(kind: .calendar, targetId: calendar.id, block: false)])
  }

  /// Bloquer le propriétaire fait quitter son calendrier, à l'écran et dans le cache.
  @Test(arguments: [ModerationChoice.block, .reportAndBlock])
  func blockingTheOwnerLeavesTheCalendar(choice: ModerationChoice) async throws {
    let gateway = UITestSharingGateway(scenario: .viewer, reportError: nil, menusSharing: "shared")
    let defaults = try #require(UserDefaults(suiteName: "MenusModerationTests.\(UUID().uuidString)"))
    let model = try await menus(gateway, defaults: defaults)
    await model.loadCalendarOwner()
    let owner = try #require(model.calendarOwner)
    let id = try #require(model.selected)
    let request =
      choice == .block
      ? ModerationRequest.block(owner, from: .calendar, targetId: id)
      : ModerationRequest.report(.calendar, targetId: id, subject: "Menus du foyer", person: owner)

    let reply = await model.moderate(request, choice, center: center(gateway, me: tom))
    let left = "Vous avez bloqué Hadrien. Vous avez quitté «\u{00A0}Menus du foyer\u{00A0}»."
    #expect(reply.message == (choice == .block ? left : "\(ModerationTexts.reported) \(left)"))
    #expect(model.snapshot.calendars.isEmpty && model.snapshot.entries.isEmpty)
    #expect(model.selected == nil && model.calendarOwner == nil)
    #expect(await gateway.blockedUsers == [hadrien])
    let cached = try #require(defaults.data(forKey: "menus.cache.\(tom)"))
    #expect(try JSONDecoder().decode(MenuSnapshot.self, from: cached).calendars.isEmpty)
  }

  /// Invitation à un calendrier : signalée, elle reste ; son expéditeur bloqué, elle part.
  @Test func reportingThenBlockingFromACalendarInvitation() async throws {
    let gateway = UITestSharingGateway(scenario: .owner, reportError: nil, menusSharing: "invitation")
    let model = try await menus(gateway)
    let center = center(gateway, me: hadrien)
    let invitation = try #require(model.snapshot.invitations.first)
    #expect(invitation.ownerId == hadrien && invitation.ownerName == "Hadrien")
    let person = ModerationRequest.Person(userId: nil, name: "Hadrien")
    let report = ModerationRequest.report(.invitation, targetId: invitation.id, subject: nil, person: person)
    #expect(await model.moderate(report, .report, center: center).message == ModerationTexts.reported)
    #expect(model.snapshot.invitations.count == 1)
    // Cache antérieur sans expéditeur : il est demandé à `invitation_sender`.
    let block = ModerationRequest.block(person, from: .invitation, targetId: invitation.id)
    #expect(await model.moderate(block, .block, center: center).message == "Vous avez bloqué Hadrien.")
    #expect(model.snapshot.invitations.isEmpty)
    #expect(await gateway.blockedUsers == [hadrien])
  }

  /// Le propriétaire bloque Léa : elle quitte son calendrier, qui reste.
  @Test func theOwnerBlocksACalendarMember() async throws {
    let gateway = UITestSharingGateway(scenario: .owner, reportError: nil, menusSharing: "members")
    let model = try await menus(gateway)
    #expect(model.calendarOwner == nil)
    let request = ModerationRequest.block(
      ModerationRequest.Person(userId: lea, name: "Léa"), from: .member, targetId: lea)
    let reply = await model.moderate(request, .block, center: center(gateway, me: hadrien))
    await model.rereading?.value
    #expect(reply == MenusModel.ModerationReply(message: "Vous avez bloqué Léa.", targetLeft: true))
    #expect(model.snapshot.calendars.count == 1)
    #expect((await model.perform("sharing")?["members"] as? [Any])?.isEmpty == true)
  }

  /// Refus : rien ne change. Contenu disparu : il quitte l'écran et le cache aussitôt, même si la relecture échoue.
  @Test func refusalsKeepTheInvitation() async throws {
    let gateway = UITestSharingGateway(scenario: .owner, reportError: "report_limit", menusSharing: "invitation")
    let model = try await menus(gateway)
    let invitation = try #require(model.snapshot.invitations.first)
    let request = ModerationRequest.report(.invitation, targetId: invitation.id, subject: nil)
    let reply = await model.moderate(request, .report, center: center(gateway, me: hadrien))
    #expect(reply == MenusModel.ModerationReply(message: ModerationTexts.reportLimitError))
    #expect(model.snapshot.invitations.count == 1)
  }

  private static let calendarId = UITestSharingGateway.menusCalendarId
  nonisolated private static let shared = Data(
    """
    {"calendars":[{"id":"\(UITestSharingGateway.menusCalendarId)","name":"Foyer","role":"editor",
      "owner_id":"\(UITestSharingGateway.hadrien)"}],
     "entries":[],"batches":[],"invitations":[]}
    """.utf8)

  /// Menus servis par `answer`, signalements par le serveur en mémoire.
  private func scripted(
    _ answer: @escaping @Sendable (String) async throws -> Data
  ) async throws -> (MenusModel, UserDefaults) {
    let menus = ScriptedSyncGateway()
    await menus.setMenus(answer)
    let defaults = try #require(UserDefaults(suiteName: "MenusModerationTests.\(UUID().uuidString)"))
    let model = MenusModel(gateway: menus, defaults: defaults)
    await model.load()
    return (model, defaults)
  }

  @Test func aGoneCalendarLeavesTheScreenEvenOffline() async throws {
    let reads = Mutex(0)
    let (model, defaults) = try await scripted { _ in
      let isFirst = reads.withLock { count in
        count += 1
        return count == 1
      }
      guard isFirst else { throw RemoteError.network }
      return Self.shared
    }
    let account = try #require(model.accountId)
    let gateway = UITestSharingGateway(scenario: .viewer, reportError: "not_found", menusSharing: "shared")
    let request = ModerationRequest.report(.calendar, targetId: Self.calendarId, subject: "Foyer")
    let reply = await model.moderate(request, .report, center: center(gateway, me: tom))
    #expect(reply == MenusModel.ModerationReply(message: ModerationTexts.goneError, targetLeft: true))
    await model.rereading?.value
    #expect(model.snapshot.calendars.isEmpty && model.selected == nil)
    let cached = try #require(defaults.data(forKey: "menus.cache.\(account)"))
    #expect(try JSONDecoder().decode(MenuSnapshot.self, from: cached).calendars.isEmpty)
  }

  /// Lecture partie avant le blocage, reçue après : elle ne remet pas le calendrier quitté.
  @Test func aStaleReadDoesNotBringTheCalendarBack() async throws {
    let reads = Mutex(0)
    let (gate, open) = AsyncStream.makeStream(of: Void.self)
    let (model, _) = try await scripted { _ in
      let read = reads.withLock { count in
        count += 1
        return count
      }
      if read == 2 { for await _ in gate {} }
      if read > 2 { throw RemoteError.network }
      return Self.shared
    }
    let stale = Task { await model.load() }
    while reads.withLock({ $0 }) < 2 { await Task.yield() }
    let gateway = UITestSharingGateway(scenario: .viewer, reportError: nil, menusSharing: "shared")
    let owner = ModerationRequest.Person(userId: hadrien, name: "Hadrien")
    let request = ModerationRequest.block(owner, from: .calendar, targetId: Self.calendarId)
    // La réponse n'attend pas la lecture en cours.
    let reply = await model.moderate(request, .block, center: center(gateway, me: tom))
    #expect(reply.targetLeft && model.snapshot.calendars.isEmpty)
    open.finish()
    await stale.value
    await model.rereading?.value
    #expect(model.snapshot.calendars.isEmpty)
  }

  /// Données effacées (déconnexion) pendant l'appel : le cache de l'ancien compte n'est pas réécrit.
  @Test func aPurgeDuringTheCallIsNotUndone() async throws {
    let (model, defaults) = try await scripted { _ in Self.shared }
    let account = try #require(model.accountId)
    let gateway = UITestSharingGateway(scenario: .viewer, reportError: nil, menusSharing: "shared")
    let purging = SharingCenter(
      gateway: gateway, transport: nil,
      dependencies: SharingCenter.Dependencies(
        isEmailAccount: { true }, accountEmail: { "moi@exemple.fr" },
        requestPull: {
          for key in defaults.dictionaryRepresentation().keys where key.hasPrefix("menus.") {
            defaults.removeObject(forKey: key)
          }
        }, listExists: { _ in false }, accountId: { tom }),
      monitorsNetwork: false)
    let owner = ModerationRequest.Person(userId: hadrien, name: "Hadrien")
    let request = ModerationRequest.block(owner, from: .calendar, targetId: Self.calendarId)
    // Vérifié avant la relecture, qui rouvre le compte de test.
    _ = await model.moderate(request, .block, center: purging)
    #expect(defaults.data(forKey: "menus.cache.\(account)") == nil)
    await model.rereading?.value
  }

  /// Un instantané gardé avant #173 reste lisible ; les nouveaux champs sont relus du cache.
  @Test func snapshotsReadTheOwnerWhenGiven() throws {
    let old =
      #"{"calendars":[{"id":"\#(hadrien)","name":"Foyer","role":"editor"}],"entries":[],"batches":[],"invitations":[{"id":"\#(lea)","name":"Foyer","role":"viewer"}]}"#
    let snapshot = try JSONDecoder().decode(MenuSnapshot.self, from: Data(old.utf8))
    #expect(snapshot.calendars.first?.ownerId == nil && snapshot.invitations.first?.ownerName == nil)
    let new = MenuSnapshot(
      calendars: [MenuCalendar(id: hadrien, name: "Foyer", role: "editor", suggestedStart: nil, ownerId: tom)],
      invitations: [MenuInvitation(id: lea, name: "Foyer", role: "viewer", ownerId: tom, ownerName: "Tom")])
    #expect(try JSONDecoder().decode(MenuSnapshot.self, from: JSONEncoder().encode(new)) == new)
  }
}

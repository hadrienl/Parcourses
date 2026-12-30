import SwiftUI
import Testing
import UIKit

@testable import Parcourses

/// Page du jour sous une recette ouverte d'ailleurs (#391) : une fois la recette fermée, elle doit être dessinée.
@MainActor
@Suite(.serialized) struct NotifiedRecipeDayTests {
  private struct Root: View {
    let model: MenusModel
    @Bindable var navigation: AppNavigation

    var body: some View {
      TabView(selection: Binding(get: { navigation.tab }, set: { navigation.select($0) })) {
        Tab("Aujourd'hui", systemImage: "house", value: AppTab.today) { Text("Accueil") }
        Tab("Menus", systemImage: "calendar", value: AppTab.menus) { MenusView(model: model, navigation: navigation) }
      }
      .environment(navigation)
      .environment(RootChrome())
    }
  }

  enum Start: String, CaseIterable { case cold, today, week, sameDay, otherDay, otherDayThenToday
    /// Données relues pendant que la recette couvre la page ; routes changées fenêtre cachée ; route posée avant
    /// que les menus soient lus.
    case dataWhileCovered, hiddenWindow, routeBeforeData
  }

  /// Perturbations pendant que la recette s'ouvre ou se ferme, depuis l'accueil. `ms` : instant après « Cuisiner ».
  enum Stress: String { case none, clearRoutes, routesOnlyWhileClosing, blockMain, closeEarly, memoryWarning }

  @Test(arguments: [
    (Stress.none, 0), (.clearRoutes, 30), (.clearRoutes, 250), (.clearRoutes, 500), (.routesOnlyWhileClosing, 0),
    (.routesOnlyWhileClosing, 200), (.blockMain, 0), (.blockMain, 60), (.blockMain, 300), (.closeEarly, 60),
    (.closeEarly, 250), (.closeEarly, 450), (.memoryWarning, 900),
  ])
  func stress(_ stress: Stress, ms: Int) async throws {
    let calendar = MenuCalendar(id: UUID(), name: "Menus du foyer", role: "owner", suggestedStart: nil)
    let day = HomeSummary.dayString(.now)
    let recipe = try JSONDecoder().decode(
      MenuRecipe.self,
      from: Data(#"{"name":"Gratin","recipeIngredient":[],"recipeInstructions":[{"text":"Cuire"}]}"#.utf8))
    let entry = MenuEntry(
      id: UUID(), calendarId: calendar.id, date: day, position: 0, servings: 2, recipe: recipe, ready: true,
      shoppingOutdated: false)
    let model = MenusModel(gateway: nil)
    model.snapshot = MenuSnapshot(calendars: [calendar], entries: [entry])
    model.selected = calendar.id
    let navigation = AppNavigation()
    let scene = try #require(UIApplication.shared.connectedScenes.first as? UIWindowScene)
    let window = UIWindow(windowScene: scene)
    window.rootViewController = UIHostingController(rootView: Root(model: model, navigation: navigation))
    window.makeKeyAndVisible()
    defer {
      window.rootViewController?.dismiss(animated: false)
      window.isHidden = true
      window.rootViewController = nil
    }
    func pause(_ ms: Int) async { try? await Task.sleep(for: .milliseconds(ms)) }
    await pause(700)
    navigation.cook(entry)
    await pause(ms)
    switch stress {
    case .none, .routesOnlyWhileClosing: break
    case .clearRoutes: navigation.closeMenusRoutes()
    case .blockMain: usleep(1_500_000)
    case .closeEarly: window.rootViewController?.dismiss(animated: true)
    case .memoryWarning:
      NotificationCenter.default.post(
        name: UIApplication.didReceiveMemoryWarningNotification, object: UIApplication.shared)
    }
    await pause(1300)
    let opened = window.rootViewController?.presentedViewController != nil
    window.rootViewController?.dismiss(animated: true)
    if stress == .routesOnlyWhileClosing {
      await pause(ms)
      navigation.menus = []
    }
    await pause(1100)
    let image = UIGraphicsImageRenderer(bounds: window.bounds).image { _ in
      window.drawHierarchy(in: window.bounds, afterScreenUpdates: true)
    }
    if let dir = ProcessInfo.processInfo.environment["X391_DIR"] {
      try image.pngData()?.write(to: URL(filePath: "\(dir)/stress-\(stress.rawValue)-\(ms).png"))
    }
    print("X391U \(stress.rawValue)-\(ms) opened=\(opened) route=\(navigation.menus.map(\.day)) recipe=\(navigation.menusRecipe != nil)")
  }

  /// Le même parcours répété, sombre, à des instants variables : une course rare ne se voit pas en un seul essai.
  @Test func repeated() async throws {
    let calendar = MenuCalendar(id: UUID(), name: "Menus du foyer", role: "owner", suggestedStart: nil)
    let day = HomeSummary.dayString(.now)
    let recipe = try JSONDecoder().decode(
      MenuRecipe.self,
      from: Data(#"{"name":"Gratin","recipeIngredient":[],"recipeInstructions":[{"text":"Cuire"}]}"#.utf8))
    let entry = MenuEntry(
      id: UUID(), calendarId: calendar.id, date: day, position: 0, servings: 2, recipe: recipe, ready: true,
      shoppingOutdated: false)
    let scene = try #require(UIApplication.shared.connectedScenes.first as? UIWindowScene)
    func pause(_ ms: Int) async { try? await Task.sleep(for: .milliseconds(ms)) }
    var reference: Data?
    var different = 0
    var notOpened = 0
    for index in 0..<30 {
      let model = MenusModel(gateway: nil)
      model.snapshot = MenuSnapshot(calendars: [calendar], entries: [entry])
      model.selected = calendar.id
      let navigation = AppNavigation()
      let window = UIWindow(windowScene: scene)
      window.overrideUserInterfaceStyle = .dark
      window.rootViewController = UIHostingController(rootView: Root(model: model, navigation: navigation))
      window.makeKeyAndVisible()
      await pause([0, 20, 60, 120, 300][index % 5])
      navigation.cook(entry)
      await pause([700, 900, 1200][index % 3])
      if window.rootViewController?.presentedViewController == nil { notOpened += 1 }
      window.rootViewController?.dismiss(animated: true)
      await pause(1100)
      let image = UIGraphicsImageRenderer(bounds: window.bounds).image { _ in
        window.drawHierarchy(in: window.bounds, afterScreenUpdates: true)
      }
      let png = image.pngData()
      if reference == nil { reference = png }
      if png != reference || index == 0 {
        if index > 0 { different += 1 }
        if let dir = ProcessInfo.processInfo.environment["X391_DIR"] {
          try png?.write(to: URL(filePath: "\(dir)/repeat-\(index).png"))
        }
      }
      window.isHidden = true
      window.rootViewController = nil
    }
    print("X391U repeated 30 different=\(different) notOpened=\(notOpened)")
  }

  @Test(arguments: Start.allCases, [0, 1])
  func explore(start: Start, round: Int) async throws {
    let calendar = MenuCalendar(id: UUID(), name: "Menus du foyer", role: "owner", suggestedStart: nil)
    let day = HomeSummary.dayString(.now)
    let recipe = try JSONDecoder().decode(
      MenuRecipe.self,
      from: Data(#"{"name":"Gratin","recipeIngredient":[],"recipeInstructions":[{"text":"Cuire"}]}"#.utf8))
    let entry = MenuEntry(
      id: UUID(), calendarId: calendar.id, date: day, position: 0, servings: 2, recipe: recipe, ready: true,
      shoppingOutdated: false)
    let model = MenusModel(gateway: nil)
    model.snapshot = MenuSnapshot(calendars: [calendar], entries: [entry])
    model.selected = calendar.id
    let navigation = AppNavigation()
    if start == .cold { navigation.cook(entry) }
    let scene = try #require(UIApplication.shared.connectedScenes.first as? UIWindowScene)
    let window = UIWindow(windowScene: scene)
    window.rootViewController = UIHostingController(rootView: Root(model: model, navigation: navigation))
    window.makeKeyAndVisible()
    defer {
      window.rootViewController?.dismiss(animated: false)
      window.isHidden = true
      window.rootViewController = nil
    }
    func pause(_ ms: Int) async { try? await Task.sleep(for: .milliseconds(ms)) }
    await pause(800)
    switch start {
    case .cold, .today, .dataWhileCovered: break
    case .hiddenWindow: window.isHidden = true
    case .routeBeforeData:
      model.snapshot = MenuSnapshot(calendars: [], entries: [])
      model.selected = nil
      navigation.openDay(day)
    case .week: navigation.openWeek()
    case .sameDay: navigation.openDay(day)
    case .otherDay, .otherDayThenToday: navigation.openDay(MenuWeek.day(day, offset: 1))
    }
    await pause(1200)
    if start == .otherDayThenToday {
      navigation.select(.today)
      await pause(500)
    }
    if start == .routeBeforeData {
      model.snapshot = MenuSnapshot(calendars: [calendar], entries: [entry])
      model.selected = calendar.id
    }
    if start != .cold { navigation.cook(entry) }
    await pause(1500)
    if start == .hiddenWindow {
      window.makeKeyAndVisible()
      await pause(1000)
    }
    if start == .dataWhileCovered {
      for index in 0..<4 {
        let other = MenuEntry(
          id: entry.id, calendarId: calendar.id, date: day, position: index, servings: 2, recipe: recipe, ready: true,
          shoppingOutdated: false)
        model.snapshot = MenuSnapshot(calendars: [calendar], entries: [other])
        await pause(150)
      }
    }
    let opened = window.rootViewController?.presentedViewController != nil
    if round == 0 {
      navigation.menusRecipe = nil
    } else {
      window.rootViewController?.dismiss(animated: true)
    }
    await pause(1500)
    let image = UIGraphicsImageRenderer(bounds: window.bounds).image { _ in
      window.drawHierarchy(in: window.bounds, afterScreenUpdates: true)
    }
    if let dir = ProcessInfo.processInfo.environment["X391_DIR"] {
      try image.pngData()?.write(to: URL(filePath: "\(dir)/\(start.rawValue)-\(round).png"))
    }
    print("X391U \(start.rawValue)-\(round) opened=\(opened) route=\(navigation.menus.map(\.day))")
  }
}

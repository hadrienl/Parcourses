import Foundation
import Observation
import SwiftUI

/// Réglage « Couleurs du mois » (#285), et habillage tenu à jour : au lancement, au changement de jour, d'heure ou de
/// fuseau, au retour dans l'app (`CurrentDay`) et dès que le réglage change. Gardé sur l'appareil, sans
/// synchronisation ; il survit à la déconnexion.
@MainActor @Observable final class MonthlyThemeSettings {
  static let shared = makeShared()
  static let key = "theme.monthlyColors"

  var isEnabled: Bool {
    didSet {
      guard isEnabled != oldValue else { return }
      defaults.set(isEnabled, forKey: Self.key)
      apply()
    }
  }

  @ObservationIgnored private let day: CurrentDay
  @ObservationIgnored private let theme: MonthlyTheme
  @ObservationIgnored private let defaults: UserDefaults

  init(day: CurrentDay, theme: MonthlyTheme, defaults: UserDefaults) {
    self.day = day
    self.theme = theme
    self.defaults = defaults
    // Absent : allumé.
    isEnabled = defaults.object(forKey: Self.key) as? Bool ?? true
    day.onChange = { [weak self] in self?.apply() }
    apply()
  }

  private func apply() {
    let look = MonthlyLook.look(at: day.date, timeZone: day.timeZone, isEnabled: isEnabled)
    if look != theme.look { theme.look = look }
  }

  private static func makeShared() -> MonthlyThemeSettings {
    #if DEBUG
      if let day = UITestThemeDate.day {
        return MonthlyThemeSettings(day: day, theme: .shared, defaults: UITestThemeDate.defaults)
      }
      // Tests : thème de base quelle que soit la date, sur un habillage que rien n'affiche.
      if UITestThemeDate.isTesting {
        return MonthlyThemeSettings(day: CurrentDay(), theme: MonthlyTheme(), defaults: UITestThemeDate.defaults)
      }
    #endif
    return MonthlyThemeSettings(day: .shared, theme: .shared, defaults: .standard)
  }
}

/// Section « Apparence », en tête d'À propos. L'explication en pied de section, comme « Rappel après une recette ».
struct MonthlyColorsSetting: View {
  @Bindable var settings: MonthlyThemeSettings = .shared

  var body: some View {
    Section {
      Toggle(isOn: $settings.isEnabled) {
        Text("Couleurs du mois").foregroundStyle(Kitchen.ink)
      }
      .tint(Kitchen.accent)
      .accessibilityIdentifier("settings.monthlyColors")
    } header: {
      Text("Apparence").foregroundStyle(Kitchen.inkMuted)
    } footer: {
      Text(
        "Le fond, les boutons et le panier de l'accueil changent chaque mois, au fil des saisons. Désactivé, Parcourses garde ses couleurs d'origine toute l'année. Sur cet appareil."
      )
      .foregroundStyle(Kitchen.inkMuted)
      .fixedSize(horizontal: false, vertical: true)
      .padding(.bottom, Space.m)
    }
    .kitchenRow()
  }
}

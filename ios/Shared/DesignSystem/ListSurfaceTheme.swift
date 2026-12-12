import SwiftUI

/// Habillage limité aux listes et à leurs surfaces associées (#213). Le défaut conserve le ticket historique,
/// notamment dans la Live Activity et les widgets ; aucun jeton global de `Palette` ou `TicketFont` ne change.
enum ListSurfaceTheme: Sendable {
  case ticket
  case market

  var paper: Color { self == .market ? Kitchen.canvas : Palette.paper }
  var surface: Color { self == .market ? Kitchen.card : Palette.paper }
  var paperEdge: Color { self == .market ? Kitchen.band : Palette.paperEdge }
  var outline: Color { self == .market ? Kitchen.outline : Palette.paperEdge }
  var ink: Color { self == .market ? Kitchen.ink : Palette.ink }
  var inkMuted: Color { self == .market ? Kitchen.inkMuted : Palette.inkMuted }
  var accent: Color { self == .market ? Kitchen.accent : Palette.accent }
  var onAccent: Color { self == .market ? Kitchen.onAccent : Palette.onAccent }
  var thread: Color { self == .market ? Kitchen.herb : Palette.thread }
  var threadIdle: Color { self == .market ? Kitchen.divider : Palette.threadIdle }
  var checked: Color { inkMuted }
  var checkFill: Color { self == .market ? Kitchen.herb : Palette.ink }
  var onCheck: Color { self == .market ? Kitchen.onHerb : Palette.paper }
  var caution: Color { self == .market ? Kitchen.onSaffronContainer : Palette.Sharing.caution }
  var cautionFill: Color { self == .market ? Kitchen.saffronContainer : Palette.Sharing.cautionFill }
  var accentFill: Color { self == .market ? Kitchen.accentContainer : Palette.Sharing.accentFill }
  var destructive: Color { Palette.Sharing.destructive }
  var deleteSwipe: Color { Palette.deleteSwipe }
  var notFoundSwipe: Color { Palette.notFoundSwipe }

  var fontDesign: Font.Design { self == .market ? .default : .monospaced }
  var title: Font { self == .market ? .system(.title, design: .rounded).weight(.heavy) : TicketFont.title }
  var titleTracking: CGFloat { self == .market ? 0 : TicketFont.titleTracking }
  var totalTracking: CGFloat { self == .market ? 0 : TicketFont.totalTracking }
  var meta: Font { self == .market ? .footnote : TicketFont.meta }
  var aisle: Font { self == .market ? .caption.weight(.bold) : TicketFont.aisle }
  var aisleTracking: CGFloat { self == .market ? 0.8 : TicketFont.aisleTracking }
  var item: Font { self == .market ? .body.weight(.medium) : TicketFont.item }
  var itemNext: Font { self == .market ? .title3.weight(.bold) : TicketFont.itemNext }
  var quantity: Font { self == .market ? .subheadline : TicketFont.quantity }
  var totalCaption: Font { self == .market ? .caption.weight(.semibold) : TicketFont.totalCaption }

  func total(size: CGFloat) -> Font {
    self == .market ? .system(size: size, weight: .heavy, design: .rounded) : TicketFont.total(size: size)
  }
}

extension EnvironmentValues {
  @Entry var listSurfaceTheme = ListSurfaceTheme.ticket
}

extension View {
  /// À poser sur une surface complète, pas sur la racine : les destinations hors périmètre restent indépendantes.
  func marketListSurface() -> some View {
    environment(\.listSurfaceTheme, .market)
      .tint(Kitchen.accent)
  }
}

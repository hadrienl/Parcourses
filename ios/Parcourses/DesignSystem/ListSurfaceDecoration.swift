import SwiftUI

/// Décorations existantes du ticket, résolues dans l'environnement de chaque surface. Les métriques et les
/// identités des vues restent inchangées ; seule l'apparence dépend du thème.
struct ListSurfaceDecoration: ViewModifier {
  enum Kind { case background, row, banner, statusBar }
  let kind: Kind
  @Environment(\.listSurfaceTheme) private var theme

  @ViewBuilder func body(content: Content) -> some View {
    switch kind {
    case .background:
      content.scrollContentBackground(.hidden).background(theme.paper)
    case .row:
      content
        .listRowInsets(EdgeInsets(top: 0, leading: Space.m, bottom: 0, trailing: Space.m))
        .listRowSeparator(.hidden)
        .listRowBackground(theme.paper)
    case .banner:
      let shape = RoundedRectangle(cornerRadius: TicketMetrics.primaryAction / 2, style: .continuous)
      content
        .background { shape.fill(theme.paper).shadow(color: .black.opacity(0.12), radius: 8, y: 2) }
        .overlay { shape.strokeBorder(theme.outline, lineWidth: 1) }
    case .statusBar:
      if #available(iOS 26, *) {
        content
      } else {
        content.safeAreaInset(edge: .top, spacing: 0) {
          Color.clear.frame(height: 0)
            .background(theme.paper.ignoresSafeArea(edges: .top))
            .accessibilityHidden(true)
        }
      }
    }
  }
}

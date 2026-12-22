import SwiftUI

/// Matière de la barre basse flottante (saisie et « Terminer ») (#9 §14, jeton `material.ios26`). Le ticket, lui,
/// reste opaque : le verre est réservé à la couche de contrôle. Les bannières (« Annuler ») sont en papier
/// (`ticketBanner()`).
/// - iOS 26+ : Liquid Glass (`glassEffect(.regular)`).
/// - iOS 18 : `.regularMaterial` et un filet de 0,5 pt.
/// - Réduire la transparence ou Contraste augmenté : papier opaque et filet, sur toutes les versions. Le verre laisse
///   transparaître la liste qui défile dessous : le texte posé dessus n'y tient pas le contraste renforcé.
private struct ParcoursesGlass<S: InsettableShape>: ViewModifier {
  @Environment(\.listSurfaceTheme) private var theme

  let shape: S
  @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
  @Environment(\.colorSchemeContrast) private var contrast

  func body(content: Content) -> some View {
    if reduceTransparency || contrast == .increased {
      // Réduire la transparence : aplat du bord du papier, qui détache le dock du ticket. Contraste augmenté : papier,
      // sur lequel l'accent garde 7:1, et filet foncé.
      content
        .background(contrast == .increased ? theme.paper : theme.paperEdge, in: shape)
        .overlay { shape.strokeBorder(theme.outline, lineWidth: contrast == .increased ? 1 : 0.5) }
    } else if #available(iOS 26, *) {
      content.glassEffect(.regular, in: shape)
    } else {
      content
        .background(.regularMaterial, in: shape)
        .overlay { shape.strokeBorder(theme.outline, lineWidth: 0.5) }
    }
  }
}

extension View {
  /// Verre de Parcourses, avec ses replis (iOS 18, Réduire la transparence).
  func parcoursesGlass<S: InsettableShape>(in shape: S) -> some View {
    modifier(ParcoursesGlass(shape: shape))
  }

  /// Verre d'une barre flottante : capsule tant qu'elle tient sur une ligne, coins de 28 pt quand elle s'empile.
  func parcoursesGlass() -> some View {
    parcoursesGlass(in: RoundedRectangle(cornerRadius: TicketMetrics.primaryAction / 2, style: .continuous))
  }
}

extension View {
  /// Réserve la place des contrôles à la fin, sans masquer le contenu qui défile sous eux ni sous les onglets.
  @ViewBuilder func floatingActionBar<Bar: View>(@ViewBuilder content: () -> Bar) -> some View {
    if #available(iOS 26, *) {
      safeAreaBar(edge: .bottom, spacing: 0, content: content)
    } else {
      safeAreaInset(edge: .bottom, spacing: 0, content: content)
    }
  }

  /// Action de premier plan : verre teinté interactif, matériau sur iOS 18, aplat si la transparence est réduite.
  /// `tonal` : action secondaire, verre sans teinte. `veil` : opacité d'un voile `canvas` sur le verre, là où des
  /// textes et des aplats vifs passent juste sous le libellé.
  func floatingActionButton(_ kind: KitchenButtonKind = .primary, veil: Double = 0) -> some View {
    buttonStyle(FloatingActionButtonStyle(kind: kind, veil: veil))
  }
}

private struct FloatingActionButtonStyle: ButtonStyle {
  let kind: KitchenButtonKind
  let veil: Double
  @Environment(\.isEnabled) private var isEnabled
  @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
  @Environment(\.colorSchemeContrast) private var contrast

  func makeBody(configuration: Configuration) -> some View {
    label(configuration)
      .opacity(configuration.isPressed ? 0.8 : 1)
      .contentShape(Capsule())
  }

  private var solidText: Color { kind == .primary ? Kitchen.onAccent : Kitchen.onAccentContainer }
  private var solidFill: Color { kind == .primary ? Kitchen.accent : Kitchen.accentContainer }

  @ViewBuilder private func label(_ configuration: Configuration) -> some View {
    let label = configuration.label
      .font(.body.weight(.bold))
      .padding(.horizontal, Space.l)
      .padding(.vertical, Space.xs / 2)
      .frame(minHeight: TicketMetrics.touchMin + 4)
    if reduceTransparency || contrast == .increased {
      label
        // Désactivé en Contraste augmenté : l'encre, car le filet fonce (comme `KitchenButtonStyle`).
        .foregroundStyle(isEnabled ? solidText : (contrast == .increased ? Kitchen.ink : Kitchen.inkMuted))
        .background(isEnabled ? solidFill : Kitchen.band, in: Capsule())
    } else if #available(iOS 26, *) {
      label
        .foregroundStyle(isEnabled ? Kitchen.ink : Kitchen.inkMuted)
        .background(Kitchen.canvas.opacity(veil), in: Capsule())
        .glassEffect(
          .regular.tint(Kitchen.accent.opacity(isEnabled && kind == .primary ? 0.18 : 0)).interactive(), in: Capsule())
    } else {
      label
        // Avec un voile, du contenu coloré passe dessous : l'encre, l'accent y tomberait sous 4,5:1.
        .foregroundStyle(isEnabled ? (veil > 0 ? Kitchen.ink : Kitchen.accent) : Kitchen.inkMuted)
        .background(Kitchen.canvas.opacity(veil), in: Capsule())
        .background(.regularMaterial, in: Capsule())
        .overlay { Capsule().strokeBorder(Kitchen.outline, lineWidth: 0.5) }
    }
  }
}

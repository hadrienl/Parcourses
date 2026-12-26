import SwiftUI

/// Avatar d'un membre : initiale en chasse fixe sur le bord du papier, cercle (jeton `sharing.avatar`). Décoratif : le
/// prénom passe dans le libellé du bouton ou de la ligne.
struct MemberAvatar: View {
  @Environment(\.listSurfaceTheme) private var theme

  private var resolvedStyle: AvatarStyle { theme == .market ? .kitchen : style }
  let label: String
  var size: CGFloat = 28
  /// Anneau couleur papier qui sépare les pastilles empilées.
  var ring = true
  /// Suit Dynamic Type : avatar posé dans le contenu, comme celui de la carte d'invitation. L'initiale prend alors un
  /// style de texte (`subheadline`, la taille de l'initiale d'un avatar de 36 pt à la taille par défaut), et le cercle
  /// grandit avec lui. Les pastilles de la barre et des lignes gardent leur taille, la barre ne s'agrandit pas.
  var scalesWithText = false
  /// Couleurs de la pastille : celles du ticket par défaut, celles de l'ambiance cuisine sur l'accueil (#202).
  var style = AvatarStyle.ticket
  @ScaledMetric(relativeTo: .subheadline) private var scale: CGFloat = 1

  var body: some View {
    let side = scalesWithText ? size * scale : size
    Text(label)
      .font(
        scalesWithText
          ? .system(.subheadline, design: theme.fontDesign).weight(.bold)
          : .system(size: size * 0.43, weight: .bold, design: theme.fontDesign)
      )
      .foregroundStyle(resolvedStyle.text)
      .lineLimit(1)
      .minimumScaleFactor(scalesWithText ? 1 : 0.6)
      .frame(width: side, height: side)
      .background(resolvedStyle.fill, in: Circle())
      .overlay { if ring { Circle().strokeBorder(resolvedStyle.ring, lineWidth: 2) } }
      .accessibilityHidden(true)
  }
}

/// Couleurs d'une pastille de membre : texte, fond, et anneau de la couleur du fond de l'écran.
struct AvatarStyle {
  let text: Color
  let fill: Color
  let ring: Color

  /// Ticket : encre sur `paperEdge`, anneau `paper`.
  static let ticket = AvatarStyle(text: Palette.ink, fill: Palette.paperEdge, ring: Palette.paper)
  /// Accueil « Marché », sur une carte : `onHerbContainer` sur `herbContainer`, anneau `card`.
  /// Calculé : `card` suit le mois (#285).
  static var kitchen: AvatarStyle {
    AvatarStyle(text: Kitchen.onHerbContainer, fill: Kitchen.herbContainer, ring: Kitchen.card)
  }
}

/// Pastilles empilées (8 pt de recouvrement). Aux tailles d'accessibilité, une seule pastille porte le nombre.
struct AvatarStack: View {
  let labels: [String]
  var size: CGFloat = 28
  var style = AvatarStyle.ticket
  @Environment(\.dynamicTypeSize) private var typeSize

  var body: some View {
    if typeSize >= .accessibility3, labels.count > 1 {
      MemberAvatar(label: "\(labels.count)", size: size, style: style)
    } else {
      HStack(spacing: -8) {
        ForEach(Array(labels.enumerated()), id: \.offset) { _, label in
          MemberAvatar(label: label, size: size, style: style)
        }
      }
    }
  }
}

/// Pastilles de la barre d'une liste partagée, dessinées (`Canvas`) : la barre de navigation ne fait pas suivre
/// Dynamic Type à ses éléments, et un texte de taille fixe y serait signalé par l'audit d'accessibilité, que l'audit ne
/// sait pas situer sur iOS 18. Décoratives : le bouton porte le libellé lu (« Membres : Léa, Tom et vous… ») et
/// montre la visionneuse de grand contenu (appui long), comme les boutons système de la barre.
struct BarAvatarStack: View {
  @Environment(\.listSurfaceTheme) private var theme

  let labels: [String]
  var size: CGFloat = 28
  @Environment(\.dynamicTypeSize) private var typeSize

  /// Aux tailles d'accessibilité, une seule pastille porte le nombre (comme `AvatarStack`).
  private var shown: [String] {
    typeSize >= .accessibility3 && labels.count > 1 ? ["\(labels.count)"] : labels
  }

  var body: some View {
    let shown = shown
    let step = size - 8
    // Lues ici, pas dans le dessin : la vue suit ainsi les couleurs du mois (#285).
    let (fill, ring) = (theme.paperEdge, theme.paper)
    Canvas { context, _ in
      for (index, label) in shown.enumerated() {
        let circle = CGRect(x: CGFloat(index) * step, y: 0, width: size, height: size)
        context.fill(Path(ellipseIn: circle), with: .color(fill))
        context.stroke(Path(ellipseIn: circle.insetBy(dx: 1, dy: 1)), with: .color(ring), lineWidth: 2)
        let text = context.resolve(
          Text(label).font(.system(size: size * 0.43, weight: .bold, design: theme.fontDesign))
            .foregroundStyle(theme.ink))
        context.draw(text, at: CGPoint(x: circle.midX, y: circle.midY))
      }
    }
    .frame(width: size + CGFloat(max(shown.count - 1, 0)) * step, height: size)
    .accessibilityHidden(true)
  }
}

/// Marque d'auteur d'un article : initiale au trait, après la quantité (20 pt à la taille par défaut). Elle suit
/// Dynamic Type : style de texte `caption2` pour l'initiale, cercle à l'échelle du même style. Décorative : le prénom
/// est dans le libellé lu de la ligne.
struct AuthorMark: View {
  @Environment(\.listSurfaceTheme) private var theme

  let initial: String
  @ScaledMetric(relativeTo: .caption2) private var side: CGFloat = 20

  var body: some View {
    Text(initial)
      .font(.system(.caption2, design: theme.fontDesign).weight(.bold))
      .foregroundStyle(theme.inkMuted)
      .lineLimit(1)
      .frame(width: side, height: side)
      .overlay { Circle().strokeBorder(theme.inkMuted, lineWidth: 1) }
      .accessibilityHidden(true)
  }
}

/// Badge « PARTAGÉE » ou « LECTURE SEULE » (jeton `sharing.badge`).
struct SharingBadge: View {
  @Environment(\.listSurfaceTheme) private var theme

  enum Kind {
    case shared
    case readOnly
  }

  let kind: Kind

  var body: some View {
    let shape = RoundedRectangle(cornerRadius: 4, style: .continuous)
    Label(kind == .shared ? "Partagée" : "Lecture seule", systemImage: kind == .shared ? "person.2" : "eye")
      .font(.system(.caption2, design: theme.fontDesign).weight(.bold))
      .textCase(.uppercase)
      .tracking(0.8)
      .foregroundStyle(kind == .shared ? theme.accent : theme.ink)
      .padding(.horizontal, 6)
      .padding(.vertical, 4)
      .background(kind == .shared ? Color.clear : theme.paperEdge, in: shape)
      .overlay { if kind == .shared { shape.strokeBorder(theme.accent, lineWidth: 1) } }
  }
}

/// Encart d'avertissement (e-mail non parti, autre adresse, accès abaissé) : fond `cautionFill`, filet `caution`.
struct CautionCard<Content: View>: View {
  @Environment(\.listSurfaceTheme) private var theme

  @ViewBuilder let content: Content

  var body: some View {
    let shape = RoundedRectangle(cornerRadius: TicketMetrics.radius * 2, style: .continuous)
    VStack(alignment: .leading, spacing: Space.xs) {
      content
    }
    .foregroundStyle(theme.ink)
    .padding(Space.m)
    .frame(maxWidth: .infinity, alignment: .leading)
    .background(theme.cautionFill, in: shape)
    .overlay { shape.strokeBorder(theme.caution, lineWidth: 1) }
  }
}

/// Message bref, en papier au-dessus du bas de l'écran ; disparaît seul et s'annonce à VoiceOver.
struct SharingToast: View {
  @Environment(\.listSurfaceTheme) private var theme

  let message: String

  var body: some View {
    Text(message)
      .font(.callout)
      .foregroundStyle(theme.ink)
      .multilineTextAlignment(.center)
      .fixedSize(horizontal: false, vertical: true)
      .padding(.horizontal, Space.m)
      .padding(.vertical, Space.s)
      .frame(minHeight: 44)
      .ticketBanner()
      .padding(.horizontal, Space.m)
      .padding(.bottom, Space.xs)
      .accessibilityIdentifier("sharingToast")
  }
}

extension View {
  /// Capsule qui affiche `message` 4 s, l'annonce à VoiceOver, puis appelle `dismiss`.
  func sharingToast(_ message: String?, revision: Int, dismiss: @escaping () -> Void) -> some View {
    safeAreaInset(edge: .bottom) {
      if let message {
        SharingToast(message: message)
          .transition(.opacity)
          .task(id: revision) {
            AccessibilityNotification.Announcement(message).post()
            try? await Task.sleep(for: .seconds(4))
            guard !Task.isCancelled else { return }
            dismiss()
          }
      }
    }
  }
}

extension View {
  /// Remplace le libellé lu seulement si `label` est donné.
  @ViewBuilder func accessibilityLabel(override label: String?) -> some View {
    if let label {
      accessibilityLabel(label)
    } else {
      self
    }
  }
}

/// Capsule propre à un écran : message et révision, qui relance la minuterie de 4 s quand le même message revient.
struct ToastState: Equatable {
  private(set) var message: String?
  private(set) var revision = 0

  mutating func show(_ message: String) {
    self.message = message
    revision += 1
  }

  mutating func dismiss() {
    message = nil
  }
}

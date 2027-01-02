import SwiftUI

/// Recadrage au doigt (#423) : glisser déplace la photo, pincer l'agrandit, les bords et les coins du cadre se tirent.
struct RecipePhotoCrop: View {
  let image: UIImage
  let apply: (UIImage, RecipePhotoCropArea) -> Void
  @State private var area: RecipePhotoCropArea
  /// Posé pendant qu'un bord est tiré : la photo ne bouge pas sous le cadre.
  @State private var layout: RecipePhotoCropLayout?
  @State private var edges: RecipePhotoCropEdges = []
  @State private var resizeStart: RecipePhotoCropArea?
  @State private var pulled = CGSize.zero
  @Environment(\.dismiss) private var dismiss
  @Environment(\.accessibilityReduceMotion) private var reduceMotion

  private static let margin = 24.0
  private static let reach = 28.0

  init(image: UIImage, area: RecipePhotoCropArea?, apply: @escaping (UIImage, RecipePhotoCropArea) -> Void) {
    self.image = image
    self.apply = apply
    _area = State(initialValue: area ?? .whole(image.photoSize))
  }

  private var photo: RecipePhotoSize { image.photoSize }

  var body: some View {
    VStack(spacing: 0) {
      bar
      GeometryReader { proxy in
        let view = RecipePhotoSize(width: proxy.size.width, height: proxy.size.height)
        let shown = layout == nil ? area.stretched(in: photo) : area
        let place = layout ?? .fitting(shown, in: view, margin: Self.margin)
        RecipePhotoCropScene(
          image: image, photo: CGRect(place.frame(of: .whole(photo))), frame: CGRect(place.frame(of: shown))
        )
        // Agrandie, la photo dépasse la scène : elle ne doit ni prendre l'appui sur « Terminé », ni agrandir
        // l'élément lu par VoiceOver, porté par la surface tactile.
        .allowsHitTesting(false)
        .accessibilityHidden(true)
        RecipePhotoCropTouches { touch(event: $0, view: view) }
          .accessibilityElement(children: .ignore)
          .accessibilityLabel("Photo à recadrer")
          .accessibilityValue(area.settled(in: photo).spokenValue(in: photo))
          .accessibilityIdentifier("recipePhotoCrop")
          .accessibilityAction(named: "Agrandir la photo") { adjust { $0.zoomed(by: 1.25) } }
          .accessibilityAction(named: "Réduire la photo") { adjust { $0.zoomed(by: 0.8) } }
          .accessibilityAction(named: "Déplacer le cadre à gauche") { adjust { $0.moved(x: -$0.width / 5, y: 0) } }
          .accessibilityAction(named: "Déplacer le cadre à droite") { adjust { $0.moved(x: $0.width / 5, y: 0) } }
          .accessibilityAction(named: "Déplacer le cadre vers le haut") { adjust { $0.moved(x: 0, y: -$0.height / 5) } }
          .accessibilityAction(named: "Déplacer le cadre vers le bas") { adjust { $0.moved(x: 0, y: $0.height / 5) } }
      }
    }
    .background { Color.black.ignoresSafeArea() }
    // Heure et batterie en blanc, en mode clair aussi.
    .preferredColorScheme(.dark)
  }

  /// Blanc sur noir dans les deux thèmes ; la taille du texte est plafonnée comme dans une barre du système.
  private var bar: some View {
    HStack {
      Button("Annuler") { dismiss() }.accessibilityShowsLargeContentViewer()
      Spacer()
      Button("Terminé") {
        let kept = area.settled(in: photo)
        if let cropped = image.cropped(to: kept) { apply(cropped, kept) }
      }
      .fontWeight(.semibold)
      .accessibilityShowsLargeContentViewer()
    }
    .buttonStyle(RecipePhotoCropButtonStyle())
    .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
    .padding(.horizontal, 12)
  }

  private func touch(event: RecipePhotoCropTouch, view: RecipePhotoSize) {
    switch event {
    case .began(let point):
      let place = RecipePhotoCropLayout.fitting(area, in: view, margin: Self.margin)
      edges = RecipePhotoCropLayout.edges(x: point.x, y: point.y, of: place.frame(of: area), reach: Self.reach)
      guard !edges.isEmpty else { return }
      layout = place
      resizeStart = area
      pulled = .zero
    case .moved(let delta):
      if let layout, let resizeStart {
        pulled.width += delta.width
        pulled.height += delta.height
        area = resizeStart.resized(edges, x: pulled.width / layout.scale, y: pulled.height / layout.scale, in: photo)
      } else {
        let scale = RecipePhotoCropLayout.fitting(area.stretched(in: photo), in: view, margin: Self.margin).scale
        area = area.moved(x: -delta.width / scale, y: -delta.height / scale)
      }
    case .pinched(let factor, let point):
      // Un second doigt pendant qu'un bord est tiré : le cadre est rendu, le pincement prend la suite.
      if layout != nil { release() }
      let shown = area.stretched(in: photo)
      let frame = RecipePhotoCropLayout.fitting(shown, in: view, margin: Self.margin).frame(of: shown)
      area = area.zoomed(
        by: factor, anchorX: (point.x - frame.x) / frame.width, anchorY: (point.y - frame.y) / frame.height)
    case .ended:
      release()
    }
  }

  private func release() {
    withAnimation(reduceMotion ? nil : .snappy(duration: 0.3)) {
      layout = nil
      resizeStart = nil
      area = area.settled(in: photo)
    }
  }

  private func adjust(_ change: (RecipePhotoCropArea) -> RecipePhotoCropArea) {
    withAnimation(reduceMotion ? nil : .snappy(duration: 0.3)) { area = change(area).settled(in: photo) }
    AccessibilityNotification.Announcement(area.settled(in: photo).spokenValue(in: photo)).post()
  }
}

/// Photo, zone écartée assombrie, cadre et poignées ; sans geste, pour être comparée à la photo enregistrée.
struct RecipePhotoCropScene: View {
  let image: UIImage
  let photo: CGRect
  let frame: CGRect

  var body: some View {
    // Posé par-dessus une vue vide : agrandie, la photo dépasse l'écran sans changer la taille de la scène.
    Color.clear.overlay(alignment: .topLeading) {
      ZStack(alignment: .topLeading) {
        Image(uiImage: image).resizable().frame(width: photo.width, height: photo.height)
          .offset(x: photo.minX, y: photo.minY)
        RecipePhotoCropShade(frame: frame).fill(.black.opacity(0.6), style: FillStyle(eoFill: true))
        RecipePhotoCropHandles(frame: frame.insetBy(dx: -0.5, dy: -0.5), length: 0).stroke(.white, lineWidth: 1)
        RecipePhotoCropHandles(frame: frame.insetBy(dx: -2, dy: -2), length: 22).stroke(.white, lineWidth: 4)
      }
    }
    .clipped()
  }
}

private struct RecipePhotoCropButtonStyle: ButtonStyle {
  func makeBody(configuration: Configuration) -> some View {
    configuration.label
      .foregroundStyle(.white)
      .frame(minHeight: 44)
      .padding(.horizontal, 12)
      .contentShape(.rect)
      .opacity(configuration.isPressed ? 0.6 : 1)
  }
}

nonisolated private struct RecipePhotoCropShade: Shape {
  var frame: CGRect
  var animatableData: CGRect.AnimatableData {
    get { frame.animatableData }
    set { frame.animatableData = newValue }
  }

  func path(in rect: CGRect) -> Path {
    var path = Path(rect)
    path.addRect(frame.intersection(rect))
    return path
  }
}

/// Trait du cadre (`length` nul), ou ses poignées : quatre coins et quatre milieux de côté.
nonisolated private struct RecipePhotoCropHandles: Shape {
  var frame: CGRect
  let length: Double
  var animatableData: CGRect.AnimatableData {
    get { frame.animatableData }
    set { frame.animatableData = newValue }
  }

  func path(in rect: CGRect) -> Path {
    guard length > 0 else { return Path(frame) }
    var path = Path()
    let horizontal = min(length, frame.width / 4)
    let vertical = min(length, frame.height / 4)
    for (x, inwardX) in [(frame.minX, horizontal), (frame.maxX, -horizontal)] {
      for (y, inwardY) in [(frame.minY, vertical), (frame.maxY, -vertical)] {
        path.move(to: CGPoint(x: x + inwardX, y: y))
        path.addLine(to: CGPoint(x: x, y: y))
        path.addLine(to: CGPoint(x: x, y: y + inwardY))
      }
      path.move(to: CGPoint(x: x, y: frame.midY - vertical / 2))
      path.addLine(to: CGPoint(x: x, y: frame.midY + vertical / 2))
    }
    for y in [frame.minY, frame.maxY] {
      path.move(to: CGPoint(x: frame.midX - horizontal / 2, y: y))
      path.addLine(to: CGPoint(x: frame.midX + horizontal / 2, y: y))
    }
    return path
  }
}

private enum RecipePhotoCropTouch {
  case began(CGPoint)
  case moved(CGSize)
  case pinched(Double, CGPoint)
  case ended
}

/// Glisser et pincer ensemble : les gestes d'UIKit se reconnaissent en même temps et donnent le centre des doigts.
private struct RecipePhotoCropTouches: UIViewRepresentable {
  let handle: (RecipePhotoCropTouch) -> Void

  func makeUIView(context: Context) -> UIView {
    let view = UIView()
    view.isMultipleTouchEnabled = true
    let pan = UIPanGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.pan))
    let pinch = UIPinchGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.pinch))
    for gesture in [pan, pinch] {
      gesture.delegate = context.coordinator
      view.addGestureRecognizer(gesture)
    }
    return view
  }

  func updateUIView(_ view: UIView, context: Context) { context.coordinator.handle = handle }
  func makeCoordinator() -> Coordinator { Coordinator(handle: handle) }

  final class Coordinator: NSObject, UIGestureRecognizerDelegate {
    var handle: (RecipePhotoCropTouch) -> Void
    /// Le geste est reconnu après quelques points : la poignée se choisit où le doigt s'est posé.
    private var firstTouch = CGPoint.zero
    private var active: Set<ObjectIdentifier> = []

    init(handle: @escaping (RecipePhotoCropTouch) -> Void) { self.handle = handle }

    func gestureRecognizer(_ gesture: UIGestureRecognizer, shouldReceive touch: UITouch) -> Bool {
      if gesture is UIPanGestureRecognizer, gesture.numberOfTouches == 0 {
        firstTouch = touch.location(in: gesture.view)
      }
      return true
    }

    func gestureRecognizer(
      _ gesture: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith other: UIGestureRecognizer
    ) -> Bool { gesture.view === other.view }

    @objc func pan(_ gesture: UIPanGestureRecognizer) {
      guard follow(gesture) else { return }
      let delta = gesture.translation(in: gesture.view)
      gesture.setTranslation(.zero, in: gesture.view)
      handle(.moved(CGSize(width: delta.x, height: delta.y)))
    }

    @objc func pinch(_ gesture: UIPinchGestureRecognizer) {
      guard follow(gesture), gesture.numberOfTouches > 1, gesture.scale > 0 else { return }
      handle(.pinched(gesture.scale, gesture.location(in: gesture.view)))
      gesture.scale = 1
    }

    /// Un seul début et une seule fin pour les deux gestes.
    private func follow(_ gesture: UIGestureRecognizer) -> Bool {
      switch gesture.state {
      case .began:
        if active.isEmpty, gesture is UIPanGestureRecognizer, gesture.numberOfTouches == 1 {
          handle(.began(firstTouch))
        }
        active.insert(ObjectIdentifier(gesture))
        return true
      case .changed:
        return true
      default:
        if active.remove(ObjectIdentifier(gesture)) != nil, active.isEmpty { handle(.ended) }
        return false
      }
    }
  }
}

extension RecipePhotoCropArea {
  /// Ce que le cadre garde, lu par VoiceOver.
  func spokenValue(in photo: RecipePhotoSize) -> String {
    func percent(_ value: Double, _ total: Double) -> Int { Int((value / total * 100).rounded()) }
    return "Largeur gardée de \(percent(x, photo.width)) à \(percent(x + width, photo.width)) %, "
      + "hauteur de \(percent(y, photo.height)) à \(percent(y + height, photo.height)) %"
  }
}

extension CGRect {
  init(_ area: RecipePhotoCropArea) { self.init(x: area.x, y: area.y, width: area.width, height: area.height) }
}

extension UIImage {
  var photoSize: RecipePhotoSize {
    RecipePhotoSize(width: Double(cgImage?.width ?? 1), height: Double(cgImage?.height ?? 1))
  }

  /// Exactement les pixels du cadre, sans rééchantillonnage.
  func cropped(to area: RecipePhotoCropArea) -> UIImage? {
    cgImage?.cropping(to: CGRect(area.pixels(in: photoSize))).map { UIImage(cgImage: $0) }
  }
}

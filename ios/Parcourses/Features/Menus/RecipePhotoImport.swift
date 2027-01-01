import AVFoundation
import ImageIO
import PhotosUI
import SwiftUI
import Vision

nonisolated struct RecipePhotoResult: Sendable {
  let name: String
  let servings: Int
  let ingredients: [Ingredient]
  let steps: [String]

  struct Ingredient: Sendable {
    let name: String
    let value: Double
    let unit: String
  }

  var payload: [String: Any] {
    [
      "servings": servings,
      "recipe": [
        "@context": "https://schema.org", "@type": "Recipe", "name": name,
        "recipeYield": ["@type": "QuantitativeValue", "value": 1, "unitText": "portion"],
        "recipeIngredient": ingredients.map {
          ["@type": "PropertyValue", "name": $0.name, "value": $0.value, "unitCode": $0.unit] as [String: Any]
        },
        "recipeInstructions": steps.map { ["@type": "HowToStep", "text": $0] },
      ],
    ]
  }

  var entry: MenuEntry {
    MenuEntry(
      id: UUID(), calendarId: MenuFavorite.noCalendar, date: "", position: 0, servings: Double(servings),
      recipe: MenuRecipe(
        name: name,
        recipeIngredient: ingredients.map { MenuIngredient(name: $0.name, value: $0.value, unitCode: $0.unit) },
        recipeInstructions: steps.map { MenuStep(text: $0) }),
      ready: false, shoppingOutdated: false)
  }

  /// Gabarit conservateur : une recette, sections explicites, parts et quantités lisibles.
  static func parse(_ text: String) -> Self? {
    let lines = text.split(whereSeparator: \.isNewline).map { $0.trimmingCharacters(in: .whitespaces) }
      .filter { !$0.isEmpty }
    func heading(_ line: String) -> String {
      line.folding(options: [.diacriticInsensitive, .caseInsensitive], locale: Locale(identifier: "fr"))
        .trimmingCharacters(in: CharacterSet(charactersIn: " :"))
    }
    // Un titre de section répété annonce une seconde recette : rien ne dit où la première s'arrête.
    let ingredientHeadings = lines.indices.filter { ["ingredients", "les ingredients"].contains(heading(lines[$0])) }
    let stepHeadings = lines.indices.filter { ["preparation", "etapes", "methode"].contains(heading(lines[$0])) }
    guard ingredientHeadings.count == 1, stepHeadings.count == 1,
      let ingredientsStart = ingredientHeadings.first, let stepsStart = stepHeadings.first,
      ingredientsStart > 0, stepsStart > ingredientsStart + 1, stepsStart + 1 < lines.count,
      let name = lines.first, name.count <= 200, name.contains(where: \.isLetter)
    else { return nil }
    let parts = lines[1..<ingredientsStart].compactMap { line in
      line.firstMatch(of: /(?i)^(?:pour\s+)?([1-9][0-9]{0,2})\s*(?:personnes?|parts?|pers\.?)(?!\p{L})/)
    }
    guard parts.count == 1, let servings = Int(parts[0].1) else { return nil }

    var ingredients: [Ingredient] = []
    for line in lines[(ingredientsStart + 1)..<stepsStart] {
      // Une seule ligne illisible refuse toute la recette : rien n'est deviné.
      guard let ingredient = ingredient(line, servings: servings) else { return nil }
      ingredients.append(ingredient)
    }

    var steps: [String] = []
    for line in lines[(stepsStart + 1)...] {
      if let numbered = line.wholeMatch(of: /[0-9]+[.)]\s+(.+)/) {
        steps.append(String(numbered.1))
      } else if let last = steps.popLast() {
        steps.append(last + " " + line)
      } else {
        steps.append(line)
      }
    }
    guard ingredients.count <= 100, steps.count <= 100, steps.allSatisfy({ $0.count <= 3000 }) else { return nil }
    return Self(name: name, servings: servings, ingredients: ingredients, steps: steps)
  }

  private static let units = [
    "kg": "KGM", "kilo": "KGM", "kilogramme": "KGM", "g": "GRM", "gr": "GRM", "gramme": "GRM", "ml": "MLT",
    "millilitre": "MLT", "cl": "CLT", "centilitre": "CLT", "l": "LTR", "litre": "LTR", "pièce": "C62",
  ]

  private static func ingredient(_ line: String, servings: Int) -> Ingredient? {
    guard
      let match = line.wholeMatch(
        of:
          /(?i)[•·–-]?\s*(\d+\/\d+|\d+(?:[,.]\d+)?|[¼½¾])\s*(?:(kgs?|kilos?|kilogrammes?|g|grs?|grammes?|ml|millilitres?|cl|centilitres?|l|litres?|pi[èÈ]ces?)\.?\s+|\s+)(.+)/
      )
    else { return nil }
    let quantity = String(match.1)
    let raw = String(match.3)
    let name = raw.replacingOccurrences(
      of: "^(?:de\\s+|d['’])", with: "", options: [.regularExpression, .caseInsensitive]
    ).trimmingCharacters(in: .whitespaces)
    // « 3 à 4 », « 2 x 400 g », « 1 ½ », « 1.500 » : plage ou quantité composée, jamais réduite à son premier nombre.
    guard name.count <= 200, name.first?.isLetter == true,
      name.lowercased().firstMatch(of: /^(?:à|a|ou|et|x|soit)(?!\p{L})/) == nil,
      quantity.wholeMatch(of: /[1-9]\d*\.\d{3}/) == nil
    else { return nil }
    let terms = quantity.split(separator: "/").map { Double($0.replacingOccurrences(of: ",", with: ".")) ?? 0 }
    let amount = ["¼": 0.25, "½": 0.5, "¾": 0.75][quantity] ?? (terms[0] / (terms.count == 2 ? terms[1] : 1))
    guard match.2 != nil || isCountable(raw, amount) else { return nil }
    let value = (amount / Double(servings) * 1000).rounded() / 1000
    guard value.isFinite, value > 0, value <= 1_000_000 else { return nil }
    var unit = match.2?.lowercased() ?? "pièce"
    if unit.hasSuffix("s") { unit.removeLast() }
    return units[unit].map { Ingredient(name: name, value: value, unit: $0) }
  }

  /// Sans unité, la ligne compte des pièces. « 200 de farine » ou « 2 cs d'huile » ont perdu la leur, et une centaine de
  /// pièces trahit une unité mal lue (« 2009 farine » pour « 200 g »).
  private static func isCountable(_ name: String, _ amount: Double) -> Bool {
    amount <= 100 && !name.lowercased().contains("cuill")
      && name.lowercased().firstMatch(
        of:
          /^(?:d['’]|(?:de|c|cs|cc|càs|càc|cas|cac|cà|cuil\p{L}*|décilitres?|pincées?|verres?|tasses?|mg|dl|dcl|oz|livres?|demi\p{L}*)(?!\p{L}))/
      ) == nil
  }

  static func recognize(_ photo: CGImage) async throws -> Self? {
    var request = RecognizeTextRequest()
    request.recognitionLevel = .accurate
    request.recognitionLanguages = [.init(identifier: "fr-FR")]
    request.usesLanguageCorrection = true
    let observations = try await request.perform(on: photo)
    return parse(observations.compactMap { $0.topCandidates(1).first?.string }.joined(separator: "\n"))
  }
}

enum RecipePhotoStore {
  private static func directory() throws -> URL {
    var folder = try FileManager.default.url(
      for: .applicationSupportDirectory, in: .userDomainMask, appropriateFor: nil, create: true
    ).appending(path: "ImportedRecipePhotos", directoryHint: .isDirectory)
    try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
    var resource = URLResourceValues()
    resource.isExcludedFromBackup = true
    try folder.setResourceValues(resource)
    return folder
  }

  private static func file(_ id: UUID) throws -> URL {
    try directory().appending(path: id.uuidString + ".jpg")
  }

  static func purge() throws {
    try FileManager.default.removeItem(at: directory())
  }

  static func image(_ id: UUID) -> UIImage? {
    guard let url = try? file(id) else { return nil }
    return UIImage(contentsOfFile: url.path)
  }

  static func save(_ image: UIImage, id: UUID) throws {
    let scale = min(1, 1280 / max(image.size.width, image.size.height))
    let size = CGSize(width: image.size.width * scale, height: image.size.height * scale)
    let format = UIGraphicsImageRendererFormat()
    format.scale = 1
    let bytes = UIGraphicsImageRenderer(size: size, format: format).jpegData(withCompressionQuality: 0.82) { _ in
      image.draw(in: CGRect(origin: .zero, size: size))
    }
    try bytes.write(to: file(id), options: [.atomic, .completeFileProtection])
  }

  static func remove(_ id: UUID) {
    if let url = try? file(id) { try? FileManager.default.removeItem(at: url) }
  }
}

/// Échec montré à la place de la fiche.
private enum RecipeImportFailure {
  case noRecipe, unreadablePhoto, noCamera, cameraDenied

  var title: String {
    switch self {
    case .noRecipe: "Aucune recette trouvée"
    case .unreadablePhoto: "Photo inaccessible"
    case .noCamera, .cameraDenied: "Appareil photo indisponible"
    }
  }

  var message: String {
    switch self {
    case .noRecipe: "Essayez avec une photo plus nette de la recette."
    case .unreadablePhoto: "Si la photo est dans iCloud, vérifiez la connexion, puis réessayez."
    case .noCamera: "Choisissez une photo dans la bibliothèque."
    case .cameraDenied: "Autorisez l’appareil photo dans Réglages, ou choisissez une photo dans la bibliothèque."
    }
  }
}

struct RecipePhotoImportButton: View {
  let model: MenusModel
  let saved: () -> Void
  @State private var library = false
  @State private var selection: PhotosPickerItem?
  @State private var camera = false
  @State private var capturedPhoto: Data?
  @State private var loading = false
  @State private var failure: RecipeImportFailure?
  @State private var saveFailure = false
  @State private var saveFailureMessage = ""
  @State private var photoSaveFailed = false
  @State private var photoLost = false
  @State private var photo: UIImage?
  @State private var original: UIImage?
  @State private var result: RecipePhotoResult?
  @State private var entry: MenuEntry?
  @State private var crop = false
  @State private var saving = false
  @AccessibilityFocusState private var focused: Bool
  @Environment(\.openURL) private var openURL

  var body: some View {
    Menu {
      Button("Depuis une URL", systemImage: "link") {}.disabled(true)
      Button("Depuis l’appareil photo", systemImage: "camera") {
        Task {
          if !UIImagePickerController.isSourceTypeAvailable(.camera) {
            failure = .noCamera
          } else if await AVCaptureDevice.requestAccess(for: .video) {
            camera = true
          } else {
            failure = .cameraDenied
          }
        }
      }
      Button("Depuis la bibliothèque", systemImage: "photo.on.rectangle") { library = true }
    } label: {
      Label("Ajouter une recette", systemImage: "plus").frame(minHeight: 44)
    }
    .accessibilityFocused($focused)
    .photosPicker(isPresented: $library, selection: $selection, matching: .images)
    .onChange(of: selection) { _, item in
      guard let item else { return }
      selection = nil
      loading = true
      Task {
        let data = try? await item.loadTransferable(type: Data.self)
        await read(data)
      }
    }
    .fullScreenCover(
      isPresented: $camera,
      onDismiss: {
        guard let data = capturedPhoto else { return }
        capturedPhoto = nil
        loading = true
        Task { await read(data) }
      }
    ) {
      RecipeCamera { data in
        capturedPhoto = data
        camera = false
      }.ignoresSafeArea()
    }
    .disabled(loading)
    .alert("Recette enregistrée sans photo", isPresented: $photoSaveFailed) {
      Button("Fermer", role: .cancel) {}
    }
    .sheet(
      isPresented: Binding(
        get: { !camera && (loading || entry != nil || failure != nil) },
        set: { if !$0 && !saving { reset() } }),
      // L’alerte attend la fermeture de la fiche : présentée pendant, elle se perdrait.
      onDismiss: {
        photoSaveFailed = photoLost
        photoLost = false
        // Après la fermeture : plus tôt, la feuille garde encore le focus de VoiceOver.
        focused = true
      },
      content: {
        if let item = entry {
          RecipeDetail(
            entry: item, mode: .shopping, store: nil,
            importPreview: RecipeImportPreview(
              photo: photo, changePhoto: { crop = true }, refuse: reset, validate: save, saving: saving)
          )
          .interactiveDismissDisabled()
          .sheet(isPresented: $crop) {
            if let original {
              RecipePhotoCrop(image: original) {
                photo = $0
                crop = false
              }
            }
          }
          .alert("Recette non enregistrée", isPresented: $saveFailure) {
            Button("Fermer", role: .cancel) {}
          } message: {
            Text(saveFailureMessage)
          }
        } else if let failure {
          ContentUnavailableView {
            Label(failure.title, systemImage: "doc.viewfinder")
          } description: {
            Text(failure.message)
          } actions: {
            if failure == .cameraDenied {
              Button("Ouvrir Réglages") {
                if let url = URL(string: UIApplication.openSettingsURLString) { openURL(url) }
              }
            }
            Button("Fermer", action: reset)
          }
        } else if loading {
          ProgressView("Lecture de la photo…").frame(maxWidth: .infinity, maxHeight: .infinity)
            .interactiveDismissDisabled()
        }
      })
  }

  private func read(_ data: Data?) async {
    defer { loading = false }
    guard let data, let source = CGImageSourceCreateWithData(data as CFData, nil),
      let image = CGImageSourceCreateThumbnailAtIndex(
        source, 0,
        [
          kCGImageSourceCreateThumbnailFromImageAlways: true,
          kCGImageSourceCreateThumbnailWithTransform: true,
          kCGImageSourceThumbnailMaxPixelSize: 3000,
        ] as CFDictionary)
    else {
      failure = .unreadablePhoto
      return
    }
    guard let recipe = try? await RecipePhotoResult.recognize(image) else {
      failure = .noRecipe
      return
    }
    let display = UIImage(cgImage: image)
    original = display
    photo = display
    result = recipe
    entry = recipe.entry
  }

  private func save() {
    guard !saving, let result else { return }
    saving = true
    Task {
      defer { saving = false }
      let outcome = await model.importFavorite(result)
      guard case .saved(let id) = outcome else {
        let reason: RecipeFavoriteOutcome = outcome == .limitReached ? .limitReached : .addFailed
        saveFailureMessage = reason.alertMessage
        saveFailure = true
        return
      }
      do {
        if let photo { try RecipePhotoStore.save(photo, id: id) }
      } catch {
        photoLost = true
      }
      saved()
      reset()
    }
  }

  private func reset() {
    entry = nil
    failure = nil
    result = nil
    photo = nil
    original = nil
  }
}

struct RecipeImportPreview {
  let photo: UIImage?
  let changePhoto: () -> Void
  let refuse: () -> Void
  let validate: () -> Void
  let saving: Bool
}

private struct RecipeCamera: UIViewControllerRepresentable {
  let done: (Data?) -> Void

  func makeUIViewController(context: Context) -> UIImagePickerController {
    let picker = UIImagePickerController()
    picker.sourceType = .camera
    picker.delegate = context.coordinator
    return picker
  }

  func updateUIViewController(_ controller: UIImagePickerController, context: Context) {}
  func makeCoordinator() -> Coordinator { Coordinator(done: done) }

  final class Coordinator: NSObject, UIImagePickerControllerDelegate, UINavigationControllerDelegate {
    let done: (Data?) -> Void
    init(done: @escaping (Data?) -> Void) { self.done = done }

    func imagePickerControllerDidCancel(_ picker: UIImagePickerController) { done(nil) }
    func imagePickerController(
      _ picker: UIImagePickerController, didFinishPickingMediaWithInfo info: [UIImagePickerController.InfoKey: Any]
    ) {
      done((info[.originalImage] as? UIImage)?.jpegData(compressionQuality: 0.95))
    }
  }
}

private struct RecipePhotoCrop: View {
  let image: UIImage
  let apply: (UIImage) -> Void
  @Environment(\.dismiss) private var dismiss
  @State private var zoom = 1.0
  @State private var horizontal = 0.5
  @State private var vertical = 0.5

  private var cropped: UIImage? {
    guard let source = image.cgImage else { return nil }
    let width = min(Double(source.width), Double(source.height) * 4 / 3) / zoom
    let height = width * 0.75
    let rect = CGRect(
      x: (Double(source.width) - width) * horizontal, y: (Double(source.height) - height) * vertical,
      width: width, height: height
    ).integral
    return source.cropping(to: rect).map { UIImage(cgImage: $0) }
  }

  /// iOS n'affiche pas le libellé d'un curseur : il est écrit au-dessus, et VoiceOver ne le lit qu'une fois.
  private func slider(_ title: String, _ value: Binding<Double>, in range: ClosedRange<Double>) -> some View {
    VStack(alignment: .leading, spacing: 0) {
      Text(title).accessibilityHidden(true)
      Slider(value: value, in: range) { Text(title) }
    }
  }

  var body: some View {
    NavigationStack {
      ScrollView {
        VStack {
          if let cropped { Image(uiImage: cropped).resizable().scaledToFit().accessibilityLabel("Aperçu du recadrage") }
          slider("Zoom", $zoom, in: 1...4)
          slider("Horizontal", $horizontal, in: 0...1)
          slider("Vertical", $vertical, in: 0...1)
        }.padding()
      }
      .navigationTitle("Recadrer la photo")
      .toolbar {
        ToolbarItem(placement: .cancellationAction) { Button("Annuler") { dismiss() } }
        ToolbarItem(placement: .confirmationAction) { Button("Appliquer") { if let cropped { apply(cropped) } } }
      }
    }
  }
}

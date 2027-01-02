import CoreGraphics
import Foundation
import Vision

/// Texte lu et sa place sur la page redressée, en pixels ; `y` est le milieu de la ligne.
nonisolated struct RecipePhotoLine: Sendable {
  var text: String
  var x: Double
  var y: Double
  var width: Double
  var height: Double

  var right: Double { x + width }
  /// Sans casse ni accents, à longueur égale : une position trouvée ici vaut aussi dans `text`.
  var folded: String { RecipePhotoResult.fold(text) }
}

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

  /// Une recette, parts et quantités lisibles, étapes titrées ou numérotées ; sinon rien : un doute refuse la page.
  static func parse(_ lines: [RecipePhotoLine]) -> Self? {
    guard let page = RecipePhotoPage(lines), let servings = page.servings,
      let list = RecipePhotoIngredients(page.ingredients, unit: page.unit, servings: servings),
      let steps = RecipePhotoSteps.read(page.steps, unit: page.unit)
    else { return nil }
    // Le contrat exige une quantité par ingrédient. Ceux qui n'en ont pas sur la page sont dits, sans en inventer.
    let unmeasured = list.unmeasured.joined(separator: ", ")
    let allSteps = (unmeasured.isEmpty ? [] : ["Prévoir aussi : \(unmeasured)."]) + steps
    guard !list.measured.isEmpty, list.measured.count <= 100, allSteps.count <= 100,
      allSteps.allSatisfy({ $0.count <= 3000 })
    else { return nil }
    return Self(name: page.name, servings: servings, ingredients: list.measured, steps: allSteps)
  }

  static func fold(_ text: String) -> String {
    text.folding(options: [.diacriticInsensitive, .caseInsensitive], locale: Locale(identifier: "fr"))
      .replacingOccurrences(of: "’", with: "'")
  }

  static func median(_ values: [Double]) -> Double {
    values.isEmpty ? 0 : values.sorted()[values.count / 2]
  }

  /// Suite d'une ligne coupée : « prolongez- » + « la » reste un seul mot.
  static func joined(_ start: String, _ end: String) -> String {
    start.hasSuffix("-") || start.hasSuffix("/") ? start + end : start + " " + end
  }
}

/// Page découpée en titre, parts, ingrédients et étapes, d'après les titres, les numéros et la place des lignes.
nonisolated private struct RecipePhotoPage {
  let name: String
  let servings: Int?
  let ingredients: [RecipePhotoLine]
  let steps: [RecipePhotoLine]
  /// Hauteur de ligne courante : toutes les distances s'y rapportent.
  let unit: Double

  init?(_ source: [RecipePhotoLine]) {
    let cleaned = source.map(Self.cleaned).filter { $0.text.contains(/[\p{L}\p{N}]/) }
    let unit = RecipePhotoResult.median(cleaned.map(\.height))
    self.unit = unit
    guard unit > 0 else { return nil }
    var lines = Self.attached(cleaned, unit: unit)
    // Numéro de page : un nombre seul, tout en bas.
    while let last = lines.max(by: { $0.y < $1.y }), last.text.allSatisfy(\.isNumber) { lines.removeAll { $0 == last } }

    // Un titre de section répété annonce une seconde recette : rien ne dit où la première s'arrête.
    let ingredientTitles = lines.filter {
      $0.folded.wholeMatch(
        of: /(?:les )?ingredients(?:\s*[:(]?\s*(?:pour .+|\d.*(?:personnes?|parts?|portions?|pers\.?)\)?))?\s*:?/)
        != nil
    }
    let stepTitles = lines.filter { line in
      line.folded.wholeMatch(
        of:
          /(?:(?:la |les )?(?:preparation|etapes|methode|realisation|recette|progression|instructions)|preparation de la recette|etapes de (?:la )?preparation)(?:\s*\([^)]*\))?\s*:?/
      ) != nil
        // « Préparation : » suivi de « 15 min » est une durée.
        && !lines.contains {
          abs($0.y - line.y) < unit * 0.6 && $0.x > line.x && $0.folded.firstMatch(of: /^\d+\s*(?:h|min)/) != nil
        }
    }
    let firstSteps = RecipePhotoSteps.starts(lines)
    guard ingredientTitles.count <= 1, stepTitles.count <= 1, firstSteps.count <= 1,
      let stepStart = stepTitles.first ?? firstSteps.first ?? Self.firstSentence(lines)
    else { return nil }
    let titled = !stepTitles.isEmpty
    let ingredientTitle = ingredientTitles.first

    // Parts : un seul nombre annoncé, hors du texte des étapes.
    let yields = lines.filter { line in
      Self.yield(line.folded) != nil
        && (line.y < stepStart.y + unit * 0.6 || line.x < stepStart.x - unit * 2
          || ingredientTitle.map { line.x >= $0.x - unit * 2 && $0.x > stepStart.x } == true)
    }
    // « Pour 4 personnes » puis « Ingrédients pour 4 personnes », dans la même colonne : une seule annonce.
    guard let yield = yields.first(where: { $0 == ingredientTitle }) ?? yields.first,
      yields.allSatisfy({
        $0 == yield
          || (yield == ingredientTitle && Self.isAnnouncement($0.folded) && abs($0.x - yield.x) < unit * 5
            && $0.y < yield.y + unit * 0.5
            && Self.yield($0.folded) == Self.yield(yield.folded))
      })
    else { return nil }
    lines.removeAll { $0 != yield && yields.contains($0) }
    servings = Self.yield(yield.folded)

    // Ingrédients et étapes : l'un sous l'autre, ou côte à côte.
    let below = lines.filter { $0.y > stepStart.y + unit * 0.6 }
    let stepsSpanPage = below.contains { $0.x < stepStart.x - unit * 2 && $0.right > stepStart.x + unit }
    let ingredientsRight = ingredientTitle.map { $0.x > stepStart.x + unit * 5 } ?? false
    func isStep(_ line: RecipePhotoLine) -> Bool {
      guard line.y > stepStart.y - unit * 0.5 else { return false }
      if ingredientsRight, let ingredientTitle { return line.x < ingredientTitle.x - unit * 2 }
      return stepsSpanPage || line.x >= stepStart.x - unit * 2
    }
    let zone = lines.filter { isStep($0) && !(titled && $0 == stepStart) && $0 != yield }
    // Une durée au-dessus de la première étape n'en fait pas partie ; plus bas, elle appartient au texte.
    let stepsTop = zone.filter { !Self.isMeta($0) }.map(\.y).min() ?? 0
    let under = zone.filter { $0.y >= stepsTop - unit * 0.5 && !($0.y < stepsTop + unit * 0.5 && Self.isMeta($0)) }
    let box = under.filter { Self.isEnd($0.folded) }.min { $0.y < $1.y }
    let steps = under.filter { $0.y <= (box?.y ?? .infinity) - unit * 0.5 }
    // Des étapes continuent sous l'encadré ou à côté, ou une seconde recette commence.
    let rest = under.filter { !steps.contains($0) }
    let resumes = box.map { box in
      RecipePhotoSteps.resume(steps, in: rest)
        || rest.contains { line in
          abs(line.x - box.x) > unit * 5 && steps.contains { abs($0.x - line.x) < unit * 2 }
        }
    }
    let plain = steps.filter { RecipePhotoSteps.number($0) == nil }.sorted { $0.y < $1.y }
    let widest = steps.map(\.width).max() ?? 0
    let quantities = plain.filter {
      $0.width < widest * 0.6 && $0.text.contains(/^(?:[•·–▪◦+-]\s*)?[\d¼½¾]/) && !$0.text.contains(/[.!?]$/)
    }
    guard resumes != true, quantities.isEmpty,
      !steps.contains(where: {
        Self.isAnnouncement($0.folded) || ($0.folded.hasPrefix("pour ") && Self.yield($0.folded) != nil)
      }),
      // Deux quantités de suite : la liste d'une autre recette.
      !zip(plain, plain.dropFirst()).contains(where: { line, next in
        [line, next].allSatisfy { RecipePhotoIngredients.ingredient($0.text, servings: 1) != nil }
      })
    else { return nil }
    let listStart = ingredientTitle?.y ?? yield.y
    let ingredients = lines.filter {
      $0.y > listStart - unit * 0.5 && $0 != ingredientTitle && $0 != yield && !isStep($0) && !Self.isMeta($0)
        && $0 != stepTitles.first
    }
    // Une quantité hors de la liste et des étapes : la page n'est pas comprise.
    let stray = lines.contains {
      !ingredients.contains($0) && !under.contains($0) && $0 != yield && !Self.isMeta($0)
        && RecipePhotoIngredients.ingredient($0.text, servings: 1) != nil
    }
    guard !ingredients.isEmpty, !steps.isEmpty, !stray else { return nil }
    let listTop = ingredients.map(\.y).min() ?? 0
    let heads = lines.filter {
      $0 != yield && $0 != ingredientTitle && $0 != stepStart && !Self.isMeta($0) && !steps.contains($0)
        && $0.y < listTop && ($0.y < yield.y || $0.height > unit * 1.3)
    }
    guard let name = Self.name(heads, unit: unit) else { return nil }
    self.name = name
    self.steps = steps
    self.ingredients = ingredients
  }

  /// Sans titre ni numéro, les étapes commencent à la première phrase sous la dernière quantité.
  private static func firstSentence(_ lines: [RecipePhotoLine]) -> RecipePhotoLine? {
    let quantities = lines.filter { RecipePhotoIngredients.ingredient($0.text, servings: 1) != nil }
    guard quantities.count >= 2, let last = quantities.map(\.y).max() else { return nil }
    // « 1 Pelez les tomates » sous des quantités : des étapes courtes, pas des ingrédients.
    let rows = lines.sorted { $0.y < $1.y }
    guard
      !zip(rows, rows.dropFirst()).contains(where: { line, next in
        RecipePhotoSteps.follow(line, next) && quantities.contains { $0.y < line.y }
      })
    else { return nil }
    return lines.filter { $0.y > last && $0.text.count >= 40 && $0.text.first?.isUppercase == true && !isMeta($0) }
      .min { $0.y < $1.y }
  }

  private static func cleaned(_ line: RecipePhotoLine) -> RecipePhotoLine {
    var line = line
    // Appels de note, marques et filets : jamais utiles à la recette.
    line.text = line.text.precomposedStringWithCanonicalMapping.replacing(/\s*[*®™|]+/, with: "")
      .replacing(/\s+/, with: " ").trimmingCharacters(in: .whitespaces)
    for (ligature, letters) in [("ﬁ", "fi"), ("ﬂ", "fl"), ("ﬀ", "ff")] {
      line.text = line.text.replacingOccurrences(of: ligature, with: letters)
    }
    return line
  }

  /// Un numéro ou une quantité lus à part rejoignent le texte à leur droite.
  private static func attached(_ source: [RecipePhotoLine], unit: Double) -> [RecipePhotoLine] {
    var lines = source
    for head in source
    where head.folded.wholeMatch(of: /(?:\d+(?:[.,\/]\d+)?|[¼½¾])\s*(?:[.)]|kg|g|gr|ml|cl|l)?/) != nil {
      guard let index = lines.firstIndex(of: head),
        let next = lines.filter({
          abs($0.y - head.y) < unit * 0.5 && $0.x >= head.right - unit * 0.5 && $0.x - head.right < unit * 3
        }).min(by: { $0.x < $1.x }), next.text.first?.isLetter == true,
        let target = lines.firstIndex(of: next)
      else { continue }
      lines[target] = RecipePhotoLine(
        text: head.text + " " + next.text, x: head.x, y: next.y, width: next.right - head.x, height: next.height)
      lines.remove(at: index)
    }
    return lines
  }

  /// Parts annoncées ; une fourchette vaut son plus petit nombre, comme pour les agents.
  static func yield(_ text: String) -> Int? {
    guard
      let match = text.firstMatch(
        of:
          /^(?:(?:les )?ingredients\s*:?\s*)?(?:recette )?\(?(?:pour )?(?::\s*)?([1-9]\d?)(?:\s*(?:[\/–-]|a|ou)\s*([1-9]\d?))?\s*(?:personnes?|pers\.?|convives|(?:parts?|portions?)(?! (?!environ)\p{L}))(?![a-z])/
      ), let least = Int(match.1)
    else { return nil }
    if let most = match.2.flatMap({ Int($0) }), most <= least { return nil }
    // Au-delà, une barre perdue (« 46 personnes » pour « 4/6 ») est plus probable qu'un banquet.
    return least <= 20 ? least : nil
  }

  /// Ligne qui ne dit que des parts : « 6 personnes », « Pour 8 crêpes ».
  private static func isAnnouncement(_ text: String) -> Bool {
    text.wholeMatch(
      of:
        /(?:recette )?\(?(?:pour )?(?::\s*)?\d{1,2}(?:\s*(?:[\/–-]|a|ou)\s*\d{1,2})?\s*(?:personnes?|parts?|portions?|pers\.?|convives)(?: environ)?\s*[:)]*|(?:recette )?pour \d{1,2}(?: (?!min|h|sec|jour)\p{L}+)?\s*:?/
    ) != nil
  }

  private static func isMeta(_ line: RecipePhotoLine) -> Bool {
    line.folded.wholeMatch(
      of:
        /(?:(?:temps de )?(?:preparation|prep\.?|cuisson|repos|marinade|refrigeration|congelation|trempage|attente)\s*:?\s*(?:\d+(?:\s*(?:a|-|–|\/)\s*\d+)?\s*(?:h|heures?|min|minutes?|mn)\.?\s*\d*\s*)+[,;.–-]?\s*)+|(?:programme|difficulte|cout|budget|niveau|calories|materiel|ustensiles?)\s*(?::.*)?|(?:temps de )?(?:cuisson|repos|marinade)\s*:?|(?:\d+(?:\s*(?:a|-|–|\/)\s*\d+)?\s*(?:h|heures?|min|minutes?|mn)\.?\s*\d*\s*)+/
    ) != nil
  }

  /// Encadré qui suit les étapes.
  private static func isEnd(_ text: String) -> Bool {
    text.firstMatch(
      of:
        /^(?:(?:nos?|notre|votre|l[ae]|les|l'|mon|mes) ?)?(?:petits? )?(?:astuces?|conseils?|trucs?|variantes?|suggestions?|bon a savoir|a savoir|remarques?|notes?|accords?|vins?)(?: (?:du chef|de pro|vin|mets))?\s*(?::|$)/
    ) != nil
  }

  /// Titre : le plus grand texte au-dessus de la recette, sur deux lignes au besoin.
  private static func name(_ lines: [RecipePhotoLine], unit: Double) -> String? {
    guard let tallest = lines.filter({ $0.text.contains(where: \.isLetter) }).map(\.height).max() else { return nil }
    let titles = lines.filter { $0.height > tallest * 0.75 && $0.text.contains(where: \.isLetter) }
      .sorted { $0.y < $1.y }
    guard var last = titles.first else { return nil }
    var name = last.text
    if tallest > unit * 1.3 {
      for next in titles.dropFirst()
      where next.y - last.y < tallest * 2 && abs(next.x - last.x) < tallest * 2 {
        name += " " + next.text
        last = next
      }
    }
    return name.count <= 200 ? name : nil
  }
}

/// Liste d'ingrédients : une seule ligne illisible refuse toute la recette.
nonisolated private struct RecipePhotoIngredients {
  private(set) var measured: [RecipePhotoResult.Ingredient] = []
  private(set) var unmeasured: [String] = []

  init?(_ source: [RecipePhotoLine], unit: Double, servings: Int) {
    for column in Self.columns(source, unit: unit) {
      guard let entries = Self.entries(column, unit: unit) else { return nil }
      for entry in entries {
        if let ingredient = Self.ingredient(entry, servings: servings) {
          measured.append(ingredient)
        } else if Self.isUnmeasured(entry) {
          unmeasured.append(entry.prefix(1).lowercased() + entry.dropFirst())
        } else {
          return nil
        }
      }
    }
  }

  /// Colonnes de gauche à droite, séparées par un blanc vertical continu.
  static func columns(_ source: [RecipePhotoLine], unit: Double) -> [[RecipePhotoLine]] {
    var columns: [[RecipePhotoLine]] = []
    var right = -Double.infinity
    for line in source.sorted(by: { $0.x < $1.x }) {
      if line.x > right + unit * 0.3 { columns.append([]) }
      columns[columns.count - 1].append(line)
      right = max(right, line.right)
    }
    return columns.map { $0.sorted { $0.y < $1.y } }
  }

  /// Lignes d'une colonne, suites rattachées ; `nil` si une ligne manque ou ne se rattache à rien.
  private static func entries(_ column: [RecipePhotoLine], unit: Double) -> [String]? {
    let gaps = zip(column, column.dropFirst()).map { $1.y - $0.y }
    let usual = RecipePhotoResult.median(gaps)
    var entries: [String] = []
    for (index, line) in column.enumerated() {
      if index > 0 {
        let gap = gaps[index - 1]
        // Deux textes sur une même rangée : colonnes mal séparées. Un blanc d'une ligne : une ligne n'a pas été lue.
        guard gap > unit * 0.4, gap < usual * 1.5 || (isSubtitle(line.folded) && line.text.first?.isUppercase == true)
        else { return nil }
      }
      let text = line.text.replacing(/^[•·–▪◦+-]\s*/, with: "")
      let folded = RecipePhotoResult.fold(text)
      // « pour le moule », en minuscule sous « 20 g de beurre », en est la suite.
      if isSubtitle(folded), entries.isEmpty || text.first?.isUppercase == true { continue }
      let previous = entries.last.map(RecipePhotoResult.fold)
      let open = previous.map(isOpen) ?? false
      if folded.contains(/^\p{N}/) {
        // « coupé en » puis « 8 morceaux » : ce nombre n'est pas une quantité.
        guard !open else { return nil }
        entries.append(text)
      } else if previous != nil,
        open || (continues(folded) && text.first?.isUppercase != true) || isOrigin(text), !folded.contains(":"),
        // « riz, » puis « sel » sont deux ingrédients ; « une branche de » puis « thym », un seul.
        !isUnmeasured(text) || (open && previous?.hasSuffix(",") != true), !hidesQuantity(folded)
      {
        entries[entries.count - 1] = RecipePhotoResult.joined(entries[entries.count - 1], text)
      } else {
        entries.append(text)
      }
    }
    // « 1 bouquet de » : la fin n'a pas été lue.
    return entries.contains { isOpen(RecipePhotoResult.fold($0)) && !$0.hasSuffix(",") } ? nil : entries
  }

  private static func isSubtitle(_ text: String) -> Bool {
    text.wholeMatch(of: /(?!.* et (?:une? |du |de la |de l'|des |quelques ))pour (?:la |le |les |l')[^\d:,]{1,40}:?/)
      != nil
  }

  /// Ligne qui attend une suite.
  static func isOpen(_ text: String) -> Bool {
    text.filter { $0 == "(" }.count > text.filter { ")]}".contains($0) }.count
      || text.replacing(/type \d+$/, with: "").firstMatch(
        of:
          /(?:^|[ '])(?:en|de|d'|du|des|a|au|aux|et|ou|avec|sans|pour|sur|la|le|les|l'|un|une|puis|dans|que|qui|env\.?|environ|,|\d+)$/
      )
        != nil
  }

  /// Début qui prolonge la ligne du dessus. « de farine » n'en est pas un : sa quantité a pu se perdre.
  private static func isContinuation(_ text: String) -> Bool {
    text.firstMatch(
      of:
        /^(?:\(|(?:en|a|au|aux|pour|sans|env|environ|soit|tres|bien|non|avec(?= (?:la |le |les |leurs? |sa |ses |son |l'))|(?:(?:et|ou) )?(?:(?:coup|eminc|hach|rap|pel|epluch|cisel|concass|ecras|fum|degerm|denoyaut|epepin|effeuill|emiett|press|sech|lav|egoutt|taill|grill|tamis)ee?s?|fondue?s?|battue?s?|cuite?s?)(?! d(?:e |u |es |'))|(?:noir|blanc|blanche|rouge|vert|verte|jaune|frais|fraiche|entier|entiere|liquide|epais|epaisse|doux|douce|demi-sel)s?(?: (?:noir|blanc|blanche|rouge|vert|verte|jaune|frais|fraiche|entier|entiere|liquide|epais|epaisse|doux|douce|demi-sel)s?)*(?=\s*(?:\(|a \d|$)))(?![a-z]))/
    ) != nil
  }

  /// « râpées, persil » : ce qui suit la virgule est un autre ingrédient.
  private static func continues(_ text: String) -> Bool {
    isContinuation(text)
      && text.replacing(/\([^)\]}]*[)\]}]?/, with: " ").split(separator: /,\s*|\set\s/).dropFirst()
        .allSatisfy { isContinuation(String($0)) }
  }

  /// « piment » puis « d'Espelette » : un nom propre n'est pas un ingrédient dont la quantité manque.
  private static func isOrigin(_ text: String) -> Bool { text.contains(/^d['’]\p{Lu}/) }

  /// Quantité d'un autre ingrédient mêlée au nom. Les parenthèses, les tailles et « coupé en 8 » n'en sont pas.
  private static func hidesQuantity(_ text: String) -> Bool {
    let rest = text.replacing(/\([^)\]}]*[)\]}]?/, with: " ")
      .replacing(/\d+(?:[.,]\d+)?\s*(?:(?:a|ou|x|-)\s*\d+(?:[.,]\d+)?\s*)?(?:cm|mm|%|°)/, with: " ")
      .replacing(/(?:^|\s)(?:en|de|a|type|n°)\s\d+(?:[.,]\d+)?(?:\s*(?:kg|gr?|[mcd]?l))?(?![a-z0-9])/, with: " ")
      .replacing(/(?:^|\s)en (?:une?|deux|trois|quatre|cinq|six|sept|huit|neuf|dix|douze)(?![a-z])/, with: " ")
      .replacing(/(?:^|\s)(?:quatre|cinq)[ -]epices/, with: " ")
    // « soo g de farine » : l'unité reste quand le nombre est mal lu.
    return rest.firstMatch(
      of:
        /(?:^|\s)(?:[\d¼½¾]|(?:kg|gr?|[mcd]?l|c\.? ?(?:a|s|c)\.?|une?|deux|trois|quatre|cinq|six|sept|huit|neuf|dix|douze|et demie?|quarts? de|tiers de|\+)(?:\s|$))/
    ) != nil
  }

  /// Ingrédient que la page donne sans quantité. Hors de ces mots, une quantité a pu se perdre à la lecture.
  private static func isUnmeasured(_ entry: String) -> Bool {
    let text = RecipePhotoResult.fold(entry)
    if text.wholeMatch(of: /(?:quelques |un peu d(?:e |u |')|(?:le )?(?:jus|zeste) d'une? )[^\d]{2,80}/) != nil {
      return true
    }
    let parts = text.split(separator: /\s*(?:[,.;+&]| et )\s*/)
    return !parts.isEmpty
      && parts.allSatisfy {
        $0.wholeMatch(
          of:
            /(?:(?:gros |fleur de )?sel(?: fin| de mer| de guerande)?|poivre(?: noir| blanc)?(?: du moulin| moulu)?|(?:noix de )?muscade|piment d'espelette|thym|laurier|herbes de provence|huile(?: d'olive)?|persil(?: plat| frise)?|ciboulette|basilic|coriandre|menthe|paprika|cumin|curry|cannelle)/
        ) != nil
      }
  }

  private static let units: [String: (code: String, factor: Double)] = [
    "kg": ("KGM", 1), "kilo": ("KGM", 1), "kilogramme": ("KGM", 1), "g": ("GRM", 1), "gr": ("GRM", 1),
    "gramme": ("GRM", 1), "ml": ("MLT", 1), "millilitre": ("MLT", 1), "cl": ("CLT", 1), "centilitre": ("CLT", 1),
    "l": ("LTR", 1), "litre": ("LTR", 1), "piece": ("C62", 1),
  ]

  static func ingredient(_ entry: String, servings: Int) -> RecipePhotoResult.Ingredient? {
    let folded = RecipePhotoResult.fold(entry)
    guard
      let match = folded.wholeMatch(
        of:
          /(\d+\/\d+|\d+(?:[,.]\d+)?|[¼½¾])\s*(?:(?:(kgs?|kilos?|kilogrammes?|g|grs?|grammes?|ml|millilitres?|cl|centilitres?|l|litres?|pieces?)|(?:c\.? ?a\.? ?|c\.? ?|cuil(?:l?\.|l?|lere?s?|leree?s?) ?a ?)(s\.?|c\.?|soupe|cafe)(?: rases?)?)\.?\s+|\s+)(.+)/
      )
    else { return nil }
    let quantity = String(match.1)
    let rest = String(match.4)
    let raw = String(entry.suffix(rest.count))
    let name = raw.replacingOccurrences(
      of: "^(?:de\\s+|d['’])", with: "", options: [.regularExpression, .caseInsensitive]
    ).trimmingCharacters(in: .whitespaces)
    // « 3 à 4 », « 2 x 400 g », « 1 ½ », « 1.500 » : plage ou quantité composée, jamais réduite à son premier nombre.
    guard name.count <= 200, name.first?.isLetter == true,
      RecipePhotoResult.fold(name).firstMatch(of: /^(?:a|ou|et|x|soit|bombee?s?|pleines?|rases?)(?![a-z])/) == nil,
      quantity.wholeMatch(of: /[1-9]\d*\.\d{3}/) == nil, !isAmbiguous(folded),
      !quantity.contains("/") || isFraction(quantity, folded), !hidesQuantity(RecipePhotoResult.fold(name))
    else { return nil }
    let terms = quantity.split(separator: "/").map { Double($0.replacingOccurrences(of: ",", with: ".")) ?? 0 }
    let amount = ["¼": 0.25, "½": 0.5, "¾": 0.75][quantity] ?? (terms[0] / (terms.count == 2 ? terms[1] : 1))
    let unit: (code: String, factor: Double)?
    if let spoon = match.3 {
      // Cuillères rases de cuisine : 15 ml à soupe, 5 ml à café.
      unit = ("MLT", spoon.hasPrefix("s") ? 15 : 5)
    } else if let written = match.2 {
      unit = units[written.hasSuffix("s") ? String(written.dropLast()) : String(written)]
    } else {
      unit = isCountable(rest, amount) ? ("C62", 1) : nil
    }
    guard let unit else { return nil }
    let value = (amount * unit.factor / Double(servings) * 1000).rounded() / 1000
    guard value.isFinite, value > 0, value <= 1_000_000 else { return nil }
    return RecipePhotoResult.Ingredient(name: name, value: value, unit: unit.code)
  }

  /// « 30 cc » : centimètres cubes, pas cuillères à café. « 1,250 g » : milliers, pas décimales ; « 1,500 kg » reste clair.
  private static func isAmbiguous(_ entry: String) -> Bool {
    entry.firstMatch(
      of:
        /^(?:\d{2,}(?:[,.]\d+)?\s*c\.?\s?c|[1-9]\d*,\d{3}\s*(?:grs?|g|grammes?|ml|millilitres?|cl|centilitres?))(?![a-z])/
    ) != nil
  }

  /// « 200/250 g » ou « 2/3 gousses » sont des plages : seules les fractions sans autre lecture sont admises.
  private static func isFraction(_ quantity: String, _ entry: String) -> Bool {
    if ["1/2", "1/3", "1/4"].contains(quantity) {
      return entry.firstMatch(of: /^\S+\s*(?!(?:gros|cs|ananas|radis|jus)(?!\p{L}))\p{L}+s(?!\p{L})/) == nil
    }
    return entry.firstMatch(of: /^(?:[23]\/[34]\s*(?:l|litre)|3\/4\s*(?:kg|kilo))(?![a-z])/) != nil
      && ["2/3", "3/4"].contains(quantity)
  }

  /// Sans unité, la ligne compte des pièces. « 200 de farine » a perdu la sienne, et une centaine de pièces trahit une
  /// unité mal lue (« 2009 farine » pour « 200 g »).
  private static func isCountable(_ name: String, _ amount: Double) -> Bool {
    (amount <= 12
      || (amount <= 100
        && name.contains(
          /^(?!(?:lardons|pois|petits pois|raisins|pignons|capres|lentilles|amandes|noisettes|mais)(?!\p{L}))\S*[sx](?!\p{L})/
        )))
      && !name.contains("cuill")
      && name.firstMatch(
        of:
          /^(?:d'|(?!os(?!\p{L}))\p{L}{1,2}(?!\p{L})|(?:farine|sucre|lait|beurre|huile|creme|eau|riz|sel|poivre|semoule|levure|miel|vin|parmesan|gruyere|emmental|chocolat|fecule|cacao)(?![a-z])|(?:cas|cac|cuil[a-z]*|decilitres?|dcl|livres?|demi[a-z]*|quarts?|tiers)(?![a-z]))/
      )
        == nil
  }
}

nonisolated private enum RecipePhotoSteps {
  /// Numéro et texte ; le point est facultatif si une majuscule suit.
  static func number(_ line: RecipePhotoLine) -> (Int, String)? {
    if let match = line.text.wholeMatch(of: /(\d{1,2})(?:\s?[.)]\s*|\s+[-–]?\s*)(\p{Lu}.+)/), let value = Int(match.1) {
      return (value, String(match.2))
    }
    return line.text.wholeMatch(of: /(\d{1,2})[.)]\s+(.+)/).flatMap { match in
      Int(match.1).map { ($0, String(match.2)) }
    }
  }

  /// Première étape de chaque suite 1, 2, 3… de phrases. « 1 Oignon, 2 Carottes » est trop court pour en être une.
  static func starts(_ lines: [RecipePhotoLine]) -> [RecipePhotoLine] {
    let numbered = lines.filter { number($0) != nil }
    return numbered.filter { first in
      guard let (value, text) = number(first), value == 1, text.count >= 25 else { return false }
      return numbered.contains { number($0).map { $0.0 == 2 && $0.1.count >= 25 } == true }
    }
  }

  private static func isBulleted(_ text: String) -> Bool { text.contains(/^[•·–▪◦+-]\s/) }

  /// Un numéro suivant, ou une puce comme celles des étapes, se trouve parmi d'autres lignes.
  static func resume(_ steps: [RecipePhotoLine], in rest: [RecipePhotoLine]) -> Bool {
    let last = steps.compactMap { number($0)?.0 }.max() ?? 0
    let bulleted = steps.contains { isBulleted($0.text) }
    return rest.contains { line in
      let value = line.text.firstMatch(of: /^(\d{1,2})(?:[.)\s]|$)/).flatMap { Int($0.1) }
      return value.map { $0 > last && $0 <= last + 5 } ?? (bulleted && line.text.contains(/^[•·–▪◦+-]/))
    }
  }

  /// Lignes numérotées 1 puis 2.
  static func follow(_ line: RecipePhotoLine, _ next: RecipePhotoLine) -> Bool {
    number(line)?.0 == 1 && number(next)?.0 == 2
  }

  private static func isSentence(_ text: String) -> Bool {
    text.last.map { ".!?…)»".contains($0) } == true
  }

  /// Début d'étape : son numéro ou, sans numéros, une puce ou une phrase qui commence après une fin de paragraphe.
  private static func opens(_ line: RecipePhotoLine, after above: RecipePhotoLine, numbered: Bool) -> Bool {
    if numbered { return number(line) != nil }
    if isBulleted(line.text) { return true }
    return above.text.last.map { ".!?".contains($0) } == true && line.text.first?.isUppercase == true
      && (above.right < line.right - line.height * 3 || line.y - above.y > max(line.height, above.height) * 1.9)
  }

  static func read(_ source: [RecipePhotoLine], unit: Double) -> [String]? {
    var steps: [String] = []
    let numbered = source.contains { number($0) != nil }
    var gaps = (inside: [Double](), between: [Double]())
    let columns = RecipePhotoIngredients.columns(source, unit: unit)
    for column in columns {
      for (line, next) in zip(column, column.dropFirst()) {
        if opens(next, after: line, numbered: numbered) {
          gaps.between.append(next.y - line.y)
        } else {
          gaps.inside.append(next.y - line.y)
        }
      }
    }
    // Peu de lignes : la médiane peut être le trou lui-même, le plus petit écart le révèle.
    let inside = min(RecipePhotoResult.median(gaps.inside), (gaps.inside.min() ?? 0) * 1.4)
    let between = RecipePhotoResult.median(gaps.between)
    // Interligne presque égal dans les étapes et entre elles : le plus sûr, tiré de toutes les lignes, vaut pour les deux.
    let usual = (inside: inside, between: inside > 0 && between < inside * 1.3 ? inside : between)
    // Sans numéros, rien ne dit dans quel ordre lire des colonnes, ni qu'elles sont toutes des étapes.
    guard numbered || columns.count == 1 else { return nil }
    for (index, column) in columns.enumerated() {
      // Une autre colonne sans numéro n'est pas la suite des étapes.
      if index > 0, numbered, !column.contains(where: { number($0)?.0 == steps.count + 1 }) { return nil }
      var previous: RecipePhotoLine?
      for line in column {
        let gap = previous.map { line.y - $0.y }
        if let gap, gap <= unit * 0.4 { return nil }
        // « . Ajoutez » ou « ? Ajoutez » : numéro non lu.
        if let first = line.text.first, ".,;:)?".contains(first) { return nil }
        let above = previous
        previous = line
        if let (value, text) = number(line) {
          // Un numéro sauté : une étape n'a pas été lue.
          guard value == steps.count + 1 else { return nil }
          if let gap, gap > usual.between * 1.5 { return nil }
          steps.append(text)
        } else if !numbered, above.map({ opens(line, after: $0, numbered: false) }) ?? true {
          if let gap, gap > usual.between * 1.5 { return nil }
          steps.append(String(line.text.trimmingPrefix(/[•·–▪◦+-]\s*/)))
        } else if let last = steps.last {
          if let gap, gap > usual.inside * 1.5 {
            // Une ligne sautée refuse ; un texte nettement plus bas, après la dernière phrase, n'est plus la recette.
            guard gap > usual.inside * 2.6, index == columns.count - 1, isSentence(last),
              // Un pied de page est court et sans point ; une phrase serait une consigne perdue.
              !column.contains(where: {
                $0.y >= line.y
                  && (isSentence($0.text) || $0.text.count >= 40 || opens($0, after: line, numbered: numbered))
              })
            else { return nil }
            break
          }
          steps[steps.count - 1] = RecipePhotoResult.joined(last, line.text)
        } else {
          return nil
        }
      }
    }
    // Une étape en suspens, ou une dernière sans point quand les autres en ont un : sa fin n'a pas été lue.
    guard let last = steps.last, isSentence(last) || !steps.dropLast().contains(where: isSentence),
      steps.allSatisfy({ $0.contains(/\p{L}/) }),
      !steps.contains(where: { RecipePhotoIngredients.isOpen(RecipePhotoResult.fold($0)) })
    else { return nil }
    return steps
  }
}

nonisolated extension RecipePhotoLine: Equatable {}

nonisolated extension RecipePhotoResult {
  static func recognize(_ photo: CGImage) async throws -> Self? {
    let page = try await read(photo)
    if let result = parse(page.lines) { return result }
    // Sur une double page, le texte n'occupe qu'une partie de l'image et Vision le lit moins bien : il est relu recadré.
    let photoFrame = CGRect(x: 0, y: 0, width: photo.width, height: photo.height)
    let margin = photoFrame.width * 0.02
    let zone = page.frame.insetBy(dx: -margin, dy: -margin).intersection(photoFrame).integral
    guard !page.lines.isEmpty, zone.width * zone.height < photoFrame.width * photoFrame.height * 0.8,
      let cropped = photo.cropping(to: zone)
    else { return nil }
    let closer = try await read(cropped)
    // Un texte qui touche le bord du cadre, et non celui de la photo, y est coupé : la première lecture l'avait manqué.
    let text = closer.frame.offsetBy(dx: zone.minX, dy: zone.minY)
    guard text.minX > zone.minX + margin / 2 || zone.minX <= 0, text.minY > zone.minY + margin / 2 || zone.minY <= 0,
      text.maxX < zone.maxX - margin / 2 || zone.maxX >= photoFrame.maxX,
      text.maxY < zone.maxY - margin / 2 || zone.maxY >= photoFrame.maxY
    else { return nil }
    return parse(closer.lines)
  }

  /// Lignes lues et cadre qui entoure tout le texte.
  static func read(_ photo: CGImage) async throws -> (lines: [RecipePhotoLine], frame: CGRect) {
    var request = RecognizeTextRequest()
    request.recognitionLevel = .accurate
    request.recognitionLanguages = [.init(identifier: "fr-FR")]
    request.usesLanguageCorrection = true
    let size = CGSize(width: photo.width, height: photo.height)
    let read = try await request.perform(on: photo).compactMap { observation in
      observation.topCandidates(1).first.map { candidate in
        (
          text: candidate.string,
          corners: [observation.topLeft, observation.topRight, observation.bottomLeft, observation.bottomRight].map {
            $0.toImageCoordinates(size, origin: .upperLeft)
          }
        )
      }
    }
    // Page de biais : les lignes sont redressées de l'angle le plus courant, et le texte d'une tranche est écarté.
    func angle(_ corners: [CGPoint]) -> Double { atan2(corners[1].y - corners[0].y, corners[1].x - corners[0].x) }
    let tilt = median(read.filter { $0.text.count > 8 }.map { angle($0.corners) })
    let lines = read.compactMap { text, corners -> RecipePhotoLine? in
      guard text.count < 4 || abs(angle(corners) - tilt) < 0.35 else { return nil }
      let middle = CGPoint(x: (corners[0].x + corners[2].x) / 2, y: (corners[0].y + corners[2].y) / 2)
      return RecipePhotoLine(
        text: text, x: middle.x * cos(tilt) + middle.y * sin(tilt), y: middle.y * cos(tilt) - middle.x * sin(tilt),
        width: hypot(corners[1].x - corners[0].x, corners[1].y - corners[0].y),
        height: hypot(corners[2].x - corners[0].x, corners[2].y - corners[0].y))
    }
    let corners = read.flatMap(\.corners)
    let frame = corners.dropFirst().reduce(CGRect(origin: corners.first ?? .zero, size: .zero)) {
      $0.union(CGRect(origin: $1, size: .zero))
    }
    return (lines, frame)
  }
}

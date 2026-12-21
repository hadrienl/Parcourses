/// Blancs de `\s` et de `trim()` en JavaScript, la référence des vecteurs partagés. Les blancs de Swift
/// (`whitespacesAndNewlines`, `isWhitespace`) comptent U+0085 et pas U+FEFF : ils donneraient un autre résultat.
enum JavaScriptBlanks {
  static func contains(_ scalar: Unicode.Scalar) -> Bool {
    switch scalar.value {
    case 0x09...0x0D, 0x20, 0xA0, 0x1680, 0x2000...0x200A, 0x2028, 0x2029, 0x202F, 0x205F, 0x3000, 0xFEFF: true
    default: false
    }
  }

  /// `text.trim()` : blancs de bord retirés.
  static func trim(_ text: String) -> String {
    let scalars = text.unicodeScalars
    guard let start = scalars.firstIndex(where: { !contains($0) }),
      let end = scalars.lastIndex(where: { !contains($0) })
    else { return "" }
    return String(scalars[start...end])
  }
}

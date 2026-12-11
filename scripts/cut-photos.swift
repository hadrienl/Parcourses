// Détourage des photos standard du catalogue (#182), variante A retenue : masque de premier plan de Vision
// (VNGenerateForegroundInstanceMaskRequest), sans ombre de contact. Les couleurs d'origine sont gardées partout ;
// seul le canal alpha change (PNG RGBA non prémultiplié), pour qu'un redimensionnement ne crée pas de liseré sombre.
//
// Entrée : un fichier TSV « clé<TAB>chemin du PNG d'origine » par ligne. Sortie : <dossier>/<clé>.png et, sur
// stdout, une ligne de mesures par photo (TSV) :
//   clé, instances, part transparente (alpha 0), part opaque (alpha 255), alpha max des coins 16×16,
//   pixels à alpha > 50 % dans une bande de 3 px au bord, durée en secondes.
//
// Usage (macOS 14 ou plus) :
//   swiftc -O -o /tmp/cut-photos scripts/cut-photos.swift
//   /tmp/cut-photos liste.tsv sortie/
import CoreGraphics
import CoreImage
import Foundation
import ImageIO
import Vision

let args = CommandLine.arguments
guard args.count == 3 else {
  FileHandle.standardError.write("usage : cut-photos <liste.tsv> <dossier de sortie>\n".data(using: .utf8)!)
  exit(2)
}
let outDir = URL(fileURLWithPath: args[2], isDirectory: true)
let srgb = CGColorSpace(name: CGColorSpace.sRGB)!

// Pixels RGBA 8 bits de l'image d'origine (opaque : la prémultiplication ne change rien).
func pixels(_ img: CGImage) -> [UInt8] {
  let w = img.width, h = img.height
  var px = [UInt8](repeating: 0, count: w * h * 4)
  let ctx = CGContext(data: &px, width: w, height: h, bitsPerComponent: 8, bytesPerRow: w * 4, space: srgb,
                      bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue)!
  ctx.draw(img, in: CGRect(x: 0, y: 0, width: w, height: h))
  return px
}

// Masque de premier plan (0…255) à la taille de l'image, et nombre d'instances trouvées.
func mask(_ img: CGImage) -> ([UInt8], Int) {
  let w = img.width, h = img.height
  let req = VNGenerateForegroundInstanceMaskRequest()
  let handler = VNImageRequestHandler(cgImage: img)
  try? handler.perform([req])
  guard let obs = req.results?.first, !obs.allInstances.isEmpty,
        let buf = try? obs.generateScaledMaskForImage(forInstances: obs.allInstances, from: handler)
  else { return ([UInt8](repeating: 0, count: w * h), 0) }
  CVPixelBufferLockBaseAddress(buf, .readOnly)
  defer { CVPixelBufferUnlockBaseAddress(buf, .readOnly) }
  let bw = CVPixelBufferGetWidth(buf), bh = CVPixelBufferGetHeight(buf), rb = CVPixelBufferGetBytesPerRow(buf)
  let base = CVPixelBufferGetBaseAddress(buf)!
  var m = [UInt8](repeating: 0, count: w * h)
  for y in 0..<h {
    let row = base.advanced(by: min(bh - 1, y * bh / h) * rb).assumingMemoryBound(to: Float32.self)
    for x in 0..<w { m[y * w + x] = UInt8((max(0, min(1, row[min(bw - 1, x * bw / w)])) * 255).rounded()) }
  }
  return (m, obs.allInstances.count)
}

func writePNG(_ px: [UInt8], _ w: Int, _ h: Int, _ url: URL) {
  let provider = CGDataProvider(data: Data(px) as CFData)!
  let img = CGImage(width: w, height: h, bitsPerComponent: 8, bitsPerPixel: 32, bytesPerRow: w * 4, space: srgb,
                    bitmapInfo: CGBitmapInfo(rawValue: CGImageAlphaInfo.last.rawValue), provider: provider,
                    decode: nil, shouldInterpolate: false, intent: .defaultIntent)!
  let dst = CGImageDestinationCreateWithURL(url as CFURL, "public.png" as CFString, 1, nil)!
  CGImageDestinationAddImage(dst, img, nil)
  CGImageDestinationFinalize(dst)
}

let list = try String(contentsOfFile: args[1], encoding: .utf8)
for line in list.split(separator: "\n") {
  let parts = line.split(separator: "\t").map(String.init)
  guard parts.count == 2 else { continue }
  let (key, path) = (parts[0], parts[1])
  let t0 = Date()
  guard let src = CGImageSourceCreateWithURL(URL(fileURLWithPath: path) as CFURL, nil),
        let img = CGImageSourceCreateImageAtIndex(src, 0, nil)
  else { print("\(key)\terreur-lecture"); continue }
  let w = img.width, h = img.height
  var px = pixels(img)
  // Les premiers appels de Vision dans un processus rendent parfois un masque vide : on retente.
  var (m, instances) = mask(img)
  for _ in 0..<2 where instances == 0 { (m, instances) = mask(img) }
  var transparent = 0, opaque = 0, corner: UInt8 = 0, edge = 0
  for y in 0..<h {
    for x in 0..<w {
      let a = m[y * w + x]
      px[(y * w + x) * 4 + 3] = a
      if a == 0 { transparent += 1 } else if a == 255 { opaque += 1 }
      if (x < 16 || x >= w - 16) && (y < 16 || y >= h - 16) { corner = max(corner, a) }
      if (x < 3 || y < 3 || x >= w - 3 || y >= h - 3) && a > 127 { edge += 1 }
    }
  }
  writePNG(px, w, h, outDir.appendingPathComponent("\(key).png"))
  let n = Double(w * h)
  print(String(format: "%@\t%d\t%.1f\t%.1f\t%d\t%d\t%.2f", key, instances, Double(transparent) / n * 100,
               Double(opaque) / n * 100, corner, edge, Date().timeIntervalSince(t0)))
}

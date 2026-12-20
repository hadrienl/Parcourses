import {
  ColorSpace,
  Gravity,
  ImageMagick,
  initializeImageMagick,
  MagickFormat,
  MagickReadSettings,
  ResourceLimits,
} from "npm:@imagemagick/magick-wasm@0.0.47";
import { imageSize } from "npm:image-size@2.0.2";
import { limit } from "./download.ts";

// Type réel d'après la signature du fichier, indépendamment du Content-Type annoncé.
export function sniff(input: Uint8Array) {
  if (input.length < 12) return null;
  const view = new DataView(input.buffer, input.byteOffset, input.byteLength);
  const magic = view.getUint32(0);
  return magic >>> 8 === 0xffd8ff
    ? "image/jpeg"
    : magic === 0x89504e47 && view.getUint32(4) === 0x0d0a1a0a
    ? "image/png"
    : magic === 0x52494646 && view.getUint32(8) === 0x57454250
    ? "image/webp"
    : null;
}
const formats = {
  "image/jpeg": MagickFormat.Jpeg,
  "image/png": MagickFormat.Png,
  "image/webp": MagickFormat.WebP,
} as const;
export function inspect(input: Uint8Array) {
  if (input.length > limit) throw new Error("image_too_large");
  const type = sniff(input);
  if (!type) throw new Error("image_not_an_image");
  const format = formats[type];
  const { width, height } = imageSize(input);
  // Mémoire bornée pour le runtime Edge hébergé (256 Mo) : un JPEG est décodé réduit (jpeg:size, mise à
  // l'échelle DCT), un PNG ou un WebP en entier. Au-delà de 4 mégapixels, ces derniers dépasseraient la marge.
  if (
    !width || !height ||
    width * height > (type === "image/jpeg" ? 40000000 : 4194304)
  ) throw new Error("image_too_large");
  if (Math.min(width, height) < 320) throw new Error("image_too_small");
  return { format, width, height };
}

let ready: Promise<void> | undefined;
async function init() {
  await initializeImageMagick(
    await Deno.readFile(
      new URL(
        import.meta.resolve("npm:@imagemagick/magick-wasm@0.0.47/magick.wasm"),
      ),
    ),
  );
  ResourceLimits.disk = 0n;
  ResourceLimits.memory = 128n * 1024n * 1024n;
  ResourceLimits.maxProfileSize = 4n * 1024n * 1024n;
}
// Un seul décodage à la fois par isolat : des imports simultanés ne cumulent pas leurs tampons.
let queue: Promise<unknown> = Promise.resolve();
export function encode(input: Uint8Array) {
  const run = queue.then(() => convert(input));
  queue = run.catch(() => {});
  return run;
}
async function convert(input: Uint8Array) {
  const info = inspect(input);
  await (ready ??= init());
  const settings = new MagickReadSettings({
    format: info.format,
    frameCount: 1,
  });
  if (info.format === MagickFormat.Jpeg) {
    settings.setDefine("jpeg:size", "1280x1280");
  }
  return ImageMagick.read(input, settings, (i) => {
    i.autoOrient();
    i.colorSpace = ColorSpace.sRGB;
    i.strip();
    if (Math.max(i.width, i.height) > 1280) i.thumbnail(1280, 1280);
    i.quality = 75;
    // Effort d'encodage WebP réduit (4 par défaut) : moins de CPU, taille quasi identique.
    i.settings.setDefine(MagickFormat.WebP, "method", "2");
    const { width, height } = i;
    const full = i.write(MagickFormat.WebP, (b) => new Uint8Array(b));
    const side = Math.min(width, height);
    i.crop(side, side, Gravity.Center);
    i.thumbnail(256, 256);
    const thumb = i.write(MagickFormat.WebP, (b) => new Uint8Array(b));
    if (full.length > 2097152 || thumb.length > 2097152) {
      throw new Error("image_too_large");
    }
    return { full, thumb, width, height };
  });
}

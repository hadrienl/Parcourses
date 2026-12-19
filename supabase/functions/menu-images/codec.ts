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

export function inspect(input: Uint8Array) {
  if (input.length > limit) throw new Error("image_too_large");
  const view = new DataView(input.buffer, input.byteOffset, input.byteLength);
  const magic = view.getUint32(0);
  const format = magic >>> 8 === 0xffd8ff
    ? MagickFormat.Jpeg
    : magic === 0x89504e47 && view.getUint32(4) === 0x0d0a1a0a
    ? MagickFormat.Png
    : magic === 0x52494646 && view.getUint32(8) === 0x57454250
    ? MagickFormat.WebP
    : null;
  if (!format) throw new Error("image_not_an_image");
  const { width, height } = imageSize(input);
  if (!width || !height || width * height > 40000000) {
    throw new Error("image_too_large");
  }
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
export async function encode(input: Uint8Array) {
  const info = inspect(input);
  await (ready ??= init());
  const settings = new MagickReadSettings({
    format: info.format,
    frameCount: 1,
  });
  if (Math.max(info.width, info.height) >= 2560) {
    settings.setDefine("jpeg:size", "1280x1280");
  }
  return ImageMagick.read(input, settings, (i) => {
    i.autoOrient();
    i.colorSpace = ColorSpace.sRGB;
    i.strip();
    if (Math.max(i.width, i.height) > 1280) i.thumbnail(1280, 1280);
    i.quality = 75;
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

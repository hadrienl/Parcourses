// Photos standard du catalogue (#182) : vérifie que chaque entrée de shared/catalog/photos.fr.json a ses deux
// fichiers WebP (style.master.path et style.app.path), au bon carré (style.master.size, style.app.size), et
// qu'aucun fichier n'est orphelin. Les photos sont détourées (fond transparent) : chaque fichier doit porter un canal
// alpha. Dimensions et canal alpha se lisent dans l'en-tête WebP, sans décoder l'image.
//
// Usage : deno run --allow-read scripts/check-photos.ts

const ROOT = new URL("../", import.meta.url);
const CATALOG = new URL("shared/catalog/photos.fr.json", ROOT);

type Variant = { format: string; size: number; path: string };
type Catalog = {
  style: { master: Variant; app: Variant };
  photos: { key: string }[];
};

const { style, photos } = JSON.parse(
  await Deno.readTextFile(CATALOG),
) as Catalog;
const errors: string[] = [];

const keys = photos.map((p) => p.key);
const dupes = keys.filter((k, i) => keys.indexOf(k) !== i);
if (dupes.length) errors.push(`clés en double : ${dupes.join(", ")}`);

// Vrai si le WebP porte un canal alpha : drapeau alpha de l'en-tête VP8X, ou bit alpha d'un VP8L.
export function webpHasAlpha(b: Uint8Array): boolean {
  const tag = String.fromCharCode(...b.subarray(12, 16));
  if (tag === "VP8X") return (b[20] & 0x10) !== 0;
  if (tag === "VP8L") return ((b[24] >> 4) & 1) === 1;
  return false;
}

// Largeur et hauteur d'un WebP (VP8, VP8L ou VP8X), ou null si l'en-tête n'est pas reconnu.
export function webpSize(b: Uint8Array): [number, number] | null {
  const tag = (o: number, n: number) =>
    String.fromCharCode(...b.subarray(o, o + n));
  if (b.length < 30 || tag(0, 4) !== "RIFF" || tag(8, 4) !== "WEBP") {
    return null;
  }
  const chunk = tag(12, 4);
  if (chunk === "VP8 ") {
    return [(b[26] | (b[27] << 8)) & 0x3fff, (b[28] | (b[29] << 8)) & 0x3fff];
  }
  if (chunk === "VP8L") {
    const v = b[21] | (b[22] << 8) | (b[23] << 16) | (b[24] << 24);
    return [(v & 0x3fff) + 1, ((v >>> 14) & 0x3fff) + 1];
  }
  if (chunk === "VP8X") {
    return [
      (b[24] | (b[25] << 8) | (b[26] << 16)) + 1,
      (b[27] | (b[28] << 8) | (b[29] << 16)) + 1,
    ];
  }
  return null;
}

for (
  const [name, v] of Object.entries({ master: style.master, app: style.app })
) {
  if (v.format !== "webp" || !v.path?.includes("{key}")) {
    errors.push(`style.${name} : format webp et chemin avec {key} attendus`);
    continue;
  }
  const dir = v.path.slice(0, v.path.lastIndexOf("/") + 1);
  const expected = new Set(
    keys.map((k) => v.path.replace("{key}", k).slice(dir.length)),
  );
  for (const k of keys) {
    const path = v.path.replace("{key}", k);
    let bytes: Uint8Array;
    try {
      bytes = await Deno.readFile(new URL(path, ROOT));
    } catch {
      errors.push(`${path} : fichier absent`);
      continue;
    }
    const size = webpSize(bytes);
    if (size && !webpHasAlpha(bytes)) {
      errors.push(`${path} : pas de canal alpha (photo non détourée)`);
    }
    if (!size) errors.push(`${path} : en-tête WebP illisible`);
    else if (size[0] !== v.size || size[1] !== v.size) {
      errors.push(
        `${path} : ${size[0]}×${size[1]} au lieu de ${v.size}×${v.size}`,
      );
    }
  }
  for await (const f of Deno.readDir(new URL(dir, ROOT))) {
    if (f.isFile && !expected.has(f.name)) {
      errors.push(`${dir}${f.name} : fichier orphelin`);
    }
  }
}

if (errors.length) {
  console.error(errors.join("\n"));
  Deno.exit(1);
}
console.log(
  `photos : ${keys.length} entrées, 2 fichiers WebP chacune, dimensions et canal alpha conformes`,
);

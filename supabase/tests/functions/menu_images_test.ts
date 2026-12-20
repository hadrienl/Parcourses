import { imageSize as inspectDimensions } from "npm:image-size@2.0.2";
import { assertEquals, assertThrows } from "jsr:@std/assert@1.0.13";
import { pinned, target } from "../../functions/menu-images/download.ts";
import { encode, inspect, sniff } from "../../functions/menu-images/codec.ts";
import { hasImage, prepare } from "../../functions/menu-images/prepare.ts";
import { failure } from "../../functions/menu-images/errors.ts";

Deno.test("Images : chaque cible exige un nom HTTPS et une réponse IPv4 intégralement publique", () => {
  for (
    const bad of [
      "http://example.org",
      "https://127.1",
      "https://[::1]",
      "https://2130706433",
      "https://a@example.org",
      "https://example.org:8080",
      "https://localhost",
    ]
  ) assertThrows(() => target(bad));
  for (
    const bad of [
      "0.0.0.0",
      "127.0.0.1",
      "10.0.0.1",
      "172.16.0.2",
      "192.168.9.9",
      "169.254.169.254",
      "100.64.0.1",
      "224.0.0.1",
      "168.63.129.16",
      "::ffff:127.0.0.1",
      "fd00::1",
    ]
  ) assertThrows(() => pinned(["8.8.8.8", bad]));
  assertEquals(pinned(["8.8.8.8"]), "8.8.8.8");
});
Deno.test("Images : formats actifs et dimensions refusés avant le décodage", () => {
  for (const bad of ["GIF89a", "<svg onload='x'>", "<html>"]) {
    assertThrows(() => inspect(new TextEncoder().encode(bad)));
  }
  const png = new Uint8Array(32);
  png.set([137, 80, 78, 71, 13, 10, 26, 10, 0, 0, 0, 13, 73, 72, 68, 82]);
  const v = new DataView(png.buffer);
  v.setUint32(16, 10000);
  v.setUint32(20, 5000);
  assertThrows(() => inspect(png), Error, "image_too_large");
  v.setUint32(20, 319);
  assertThrows(() => inspect(png), Error, "image_too_small");
});
Deno.test("Images : huit essais, aucune URL persistée, catalogue standard et étapes facultatives", async () => {
  let count = 0;
  const { recipe, warnings } = await prepare({
    recipeIngredient: [{ name: "tomate" }, { name: "xyzzy" }],
    recipeInstructions: [
      {},
      ...Array.from(
        { length: 9 },
        () => ({
          image: {
            "@type": "ImageObject",
            contentUrl: "https://example.org/photo",
          },
        }),
      ),
    ],
  }, () => {
    count++;
    return Promise.resolve({ error: "image_not_an_image" });
  });
  assertEquals(count, 8);
  assertEquals(JSON.stringify(recipe).includes("contentUrl"), false);
  assertEquals(
    warnings.filter((w) => w.code === "ingredient_image_missing").length,
    1,
  );
  assertEquals(
    warnings.filter((w) => w.code === "image_limit_reached").length,
    1,
  );
  assertEquals(warnings.length, 11);
});

Deno.test("Images : identifier seul résolu dans le calendrier, crédit client ignoré", async () => {
  const identifier = "sha256:" + "a".repeat(64);
  const metadata = {
    "@type": "ImageObject",
    identifier,
    width: 800,
    height: 640,
    creditText: "source",
  };
  const { recipe } = await prepare(
    { image: { "@type": "ImageObject", identifier, caption: "Plat" } },
    () => Promise.reject(new Error("aucune requête attendue")),
    (ids) => {
      assertEquals(ids, [identifier]);
      return Promise.resolve({ [identifier]: metadata });
    },
  );
  assertEquals(recipe.image, { ...metadata, caption: "Plat" });
});

Deno.test("Images : deux WebP sans EXIF, XMP ni profil embarqué", async () => {
  const bytes = await Deno.readFile(
    new URL("../../../shared/catalog/photos/tomato.webp", import.meta.url),
  );
  const { full, thumb } = await encode(bytes);
  for (const [file, size] of [[full, 512], [thumb, 256]] as const) {
    const { width, height } = inspectDimensions(file);
    assertEquals([width, height], [size, size]);
    const tags = new TextDecoder().decode(file);
    assertEquals(tags.slice(8, 12), "WEBP");
    assertEquals(/EXIF|XMP |ICCP/.test(tags), false);
  }
});

// Relecture #288 : erreurs transitoires non mémorisées, codes métier conservés.
Deno.test("Images : erreur transitoire rejouable, erreur métier transmise telle quelle", () => {
  for (
    const code of [
      "storage_failed",
      "request_in_progress",
      "temporarily_unavailable",
    ]
  ) {
    assertEquals(failure(new Error(code), "temporarily_unavailable"), {
      error: code,
      retryable: true,
    });
  }
  assertEquals(
    failure(new TypeError("fetch failed"), "temporarily_unavailable"),
    {
      error: "temporarily_unavailable",
      retryable: true,
    },
  );
  for (
    const code of [
      "image_not_an_image",
      "upload_expired",
      "idempotency_conflict",
      "invalid_recipe: image",
    ]
  ) {
    assertEquals(failure(new Error(code), "temporarily_unavailable"), {
      error: code,
    });
  }
  for (
    const code of [
      "invalid_parts",
      "invalid_parts_precision",
      "entry_not_found",
    ]
  ) {
    assertEquals(
      failure(
        Object.assign(new Error(code), { code: "22023", business: true }),
        "image_unreachable",
      ),
      {
        error: code,
        code: "22023",
      },
    );
  }
});
Deno.test("Images : signature réelle du fichier et PNG ou WebP bornés à 4 mégapixels", () => {
  assertEquals(
    sniff(new Uint8Array([0xff, 0xd8, 0xff, 0xe0, 0, 0, 0, 0, 0, 0, 0, 0])),
    "image/jpeg",
  );
  assertEquals(
    sniff(new TextEncoder().encode("RIFF\0\0\0\0WEBPVP8 ")),
    "image/webp",
  );
  assertEquals(sniff(new TextEncoder().encode("<html><body>")), null);
  const png = new Uint8Array(32);
  png.set([137, 80, 78, 71, 13, 10, 26, 10, 0, 0, 0, 13, 73, 72, 68, 82]);
  assertEquals(sniff(png), "image/png");
  const v = new DataView(png.buffer);
  v.setUint32(16, 2048);
  v.setUint32(20, 2048);
  assertEquals(inspect(png).width, 2048);
  v.setUint32(20, 2049);
  assertThrows(() => inspect(png), Error, "image_too_large");
});
Deno.test("Images : une recette sans image n'a pas besoin de menu-images", () => {
  assertEquals(
    hasImage({
      recipeIngredient: [{ name: "tomate" }],
      recipeInstructions: [{}],
    }),
    false,
  );
  assertEquals(hasImage({ recipeInstructions: [{ image: {} }] }), true);
  assertEquals(
    hasImage({ recipeIngredient: [{ image: { identifier: "x" } }] }),
    true,
  );
  assertEquals(hasImage(null), false);
});

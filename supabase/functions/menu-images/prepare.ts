import { matchStandardPhoto } from "../../../shared/reference/photos.ts";

type Node = {
  name?: string;
  image?: {
    contentUrl?: string;
    identifier?: string;
    caption?: string;
    "@type"?: string;
  };
};
type Recipe = Node & { recipeIngredient?: Node[]; recipeInstructions?: Node[] };
const messages: Record<string, string> = {
  recipe_image_missing: "Ajoutez une photo du plat dans image.contentUrl.",
  ingredient_image_missing:
    "Pas de photo standard pour ce produit. Ajoutez une photo si possible.",
  image_unreachable: "Adresse inaccessible. Essayez une autre source HTTPS.",
  image_too_small: "Le petit côté doit mesurer au moins 320 pixels.",
  image_too_large:
    "Maximum 10 Mio ; 40 mégapixels en JPEG, 4 mégapixels en PNG ou WebP.",
  image_limit_reached:
    "Limite atteinte (8 par appel, 100 par jour, 2 000 par calendrier).",
  image_not_an_image: "Donnez un fichier JPEG, PNG ou WebP valide.",
};
// Une recette sans aucune image passe par le chemin RPC historique, sans menu-images (#182, P0 de la relecture).
export function hasImage(recipe: unknown) {
  if (!recipe || typeof recipe !== "object") return false;
  const r = recipe as Recipe;
  return [
    r,
    ...(Array.isArray(r.recipeIngredient) ? r.recipeIngredient : []),
    ...(Array.isArray(r.recipeInstructions) ? r.recipeInstructions : []),
  ].some((n) => n && typeof n === "object" && "image" in n);
}
export async function prepare(
  recipe: Recipe,
  load: (url: string) => Promise<Node["image"] & { error?: string }>,
  resolve: (ids: string[]) => Promise<Record<string, Node["image"]>> = () =>
    Promise.resolve({}),
) {
  const ids = [
    recipe,
    ...(recipe.recipeIngredient ?? []),
    ...(recipe.recipeInstructions ?? []),
  ].flatMap((n) =>
    typeof n?.image?.identifier === "string" ? [n.image.identifier] : []
  );
  const known = ids.length ? await resolve(ids) : {};
  const warnings: { path: string; code: string; message: string }[] = [];
  let count = 0;
  async function visit(node: Node, path: string, missing?: string) {
    const warn = (code: string) =>
      warnings.push({
        path,
        code,
        message: messages[code] ?? messages.image_unreachable,
      });
    const image = node?.image;
    if (!image) {
      if (missing) warn(missing);
      return;
    }
    if (image.identifier && !("contentUrl" in image)) {
      if (
        image["@type"] !== "ImageObject" ||
        !Object.hasOwn(known, image.identifier)
      ) throw new Error("invalid_recipe: " + path);
      node.image = { ...known[image.identifier], caption: image.caption };
      return;
    }
    delete node.image;
    if (
      image["@type"] !== "ImageObject" || "identifier" in image ||
      typeof image.contentUrl !== "string" || !image.contentUrl
    ) return warn("image_not_an_image");
    if (++count > 8) return warn("image_limit_reached");
    try {
      const result = await load(image.contentUrl);
      if (result.error || !result.identifier) {
        return warn(result.error ?? "image_unreachable");
      }
      node.image = {
        ...result,
        caption: typeof image.caption === "string"
          ? image.caption.slice(0, 200)
          : undefined,
      };
    } catch {
      warn("image_unreachable");
    }
  }
  await Promise.all([
    visit(recipe, "image", "recipe_image_missing"),
    ...(recipe.recipeIngredient ?? []).map((i, n) =>
      visit(
        i,
        "recipeIngredient[" + n + "].image",
        typeof i?.name === "string" && !matchStandardPhoto(i.name)
          ? "ingredient_image_missing"
          : undefined,
      )
    ),
    ...(recipe.recipeInstructions ?? []).map((s, n) =>
      visit(s, "recipeInstructions[" + n + "].image")
    ),
  ]);
  return { recipe, warnings };
}

// Rayon choisi à la main pour un article (#186). Le choix (`chosen_category_id`, `chosen_category_at`) voyage avec
// l'article ; le rayon affiché et trié (`category_id`) est recalculé ici à l'ajout, à la réception, au renommage et au
// choix, puis enregistré sur l'appareil. `sort.ts` reçoit le résultat et ne connaît pas la notion de choix.

import { OTHER } from "./classify.ts";
import { BIO_CATEGORY } from "./effective_category.ts";

/** Rayon choisi, et heure du choix (ISO 8601 ; `null` si elle est inconnue : le choix est alors le plus ancien). */
export interface CategoryChoice {
  category_id: string;
  chosen_at: string | null;
}

/** Article de l'historique : listes non supprimées, article ajouté ou reçu compris. */
export interface ChoiceHistoryItem {
  id: string;
  normalized_name: string;
  chosen_category_id: string | null;
  chosen_category_at: string | null;
}

/** Un choix inconnu de cette version de l'app est ignoré, sans être effacé. « bio » dépend du magasin (#28). */
function usable(categoryId: string | null, known: string[]): categoryId is string {
  return categoryId !== null && categoryId !== BIO_CATEGORY && known.includes(categoryId);
}

/**
 * Choix retenu pour un mot : celui de l'article de même forme normalisée dont l'heure du choix est la plus récente.
 * À heure égale, le plus petit `id`, en minuscules, comparé octet par octet. Une forme vide n'est jamais retenue.
 */
export function rememberedChoice(
  input: { normalized_name: string; history: ChoiceHistoryItem[]; known: string[] },
): CategoryChoice | null {
  if (input.normalized_name === "") return null;
  const time = (item: ChoiceHistoryItem) =>
    item.chosen_category_at === null ? -Infinity : Date.parse(item.chosen_category_at);
  let best: ChoiceHistoryItem | null = null;
  for (const item of input.history) {
    if (item.normalized_name !== input.normalized_name) continue;
    if (!usable(item.chosen_category_id, input.known)) continue;
    if (
      best === null || time(item) > time(best) ||
      (time(item) === time(best) && item.id.toLowerCase() < best.id.toLowerCase())
    ) best = item;
  }
  return best === null
    ? null
    : { category_id: best.chosen_category_id!, chosen_at: best.chosen_category_at };
}

/**
 * Rayon d'un article : choix porté par l'article, sinon choix retenu pour le mot, sinon rayon du produit au catalogue
 * (« Autres » ne dit rien), sinon rayon du classifieur.
 */
export function resolvedCategory(
  input: {
    chosen: string | null;
    remembered: string | null;
    product: string | null;
    classified: string;
    known: string[];
  },
): string {
  if (usable(input.chosen, input.known)) return input.chosen;
  if (usable(input.remembered, input.known)) return input.remembered;
  if (input.product !== null && input.product !== OTHER && input.known.includes(input.product)) {
    return input.product;
  }
  return input.classified;
}

/** Vrai si l'app propose de ranger l'article qui vient d'être ajouté : rien ni personne ne connaît son rayon. */
export function offersCategoryChoice(
  input: { match: string; remembered: string | null; product: string | null; known: string[] },
): boolean {
  return input.match === "none" &&
    resolvedCategory({ ...input, chosen: null, classified: OTHER }) === OTHER &&
    !usable(input.remembered, input.known);
}

/**
 * Choix porté par l'article après « Enregistrer » dans son panneau. Un rayon choisi dans le panneau l'emporte ; sinon un
 * libellé de même forme garde le choix, et une autre forme prend celui retenu pour le nouveau mot, ou aucun.
 */
export function choiceAfterEdit(
  input: {
    current: CategoryChoice | null;
    picked: CategoryChoice | null;
    same_form: boolean;
    remembered: CategoryChoice | null;
  },
): CategoryChoice | null {
  if (input.picked !== null) return input.picked;
  return input.same_form ? input.current : input.remembered;
}

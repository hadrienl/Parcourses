// Coches d'une recette en cuisine (#184) : référence des règles partagées par iOS et Android.
// Tout est local à l'appareil ; ces fonctions pures décrivent l'état après une suite d'actions.

/** Avancement d'un repas du calendrier (entrée `menus.entries`), indices base 0, triés, sans doublon. */
export interface RecipeProgress {
  entryId: string;
  revision: number;
  checkedIngredients: number[];
  checkedSteps: number[];
}

export type RecipeProgressAction =
  | { action: "toggleIngredient"; index: number }
  | { action: "toggleStep"; index: number }
  | { action: "open"; revision: number }
  | { action: "reset" }
  | { action: "undoReset" };

function toggled(indices: number[], index: number): number[] {
  if (index < 0) return indices;
  if (indices.includes(index)) return indices.filter((i) => i !== index);
  return [...indices, index].sort((a, b) => a - b);
}

/** Ordre des unités de code, comme `sorted()` en Kotlin et `sorted()` en Swift, sans règle de langue. */
function byCodeUnit(a: string, b: string): number {
  if (a === b) return 0;
  return a < b ? -1 : 1;
}

/** Première étape non cochée ; `null` si toutes sont faites ou s'il n'y a pas d'étape. */
export function currentStepIndex(checkedSteps: number[], stepCount: number): number | null {
  for (let i = 0; i < stepCount; i++) if (!checkedSteps.includes(i)) return i;
  return null;
}

/** Recette terminée : au moins une étape, toutes cochées. Les ingrédients ne comptent pas. */
export function isFinished(checkedSteps: number[], stepCount: number): boolean {
  return stepCount > 0 && currentStepIndex(checkedSteps, stepCount) === null;
}

/** Rejoue des actions sur un repas ; une revision différente efface les coches. */
export function recipeProgress(input: {
  revision: number;
  stepCount: number;
  actions: RecipeProgressAction[];
}) {
  const empty = (revision: number): RecipeProgress => ({
    entryId: "entry",
    revision,
    checkedIngredients: [],
    checkedSteps: [],
  });
  let progress = empty(input.revision);
  let undo: RecipeProgress | null = null;
  for (const a of input.actions) {
    switch (a.action) {
      case "toggleIngredient":
        progress = {
          ...progress,
          checkedIngredients: toggled(progress.checkedIngredients, a.index),
        };
        break;
      case "toggleStep":
        progress = { ...progress, checkedSteps: toggled(progress.checkedSteps, a.index) };
        break;
      case "open":
        if (a.revision !== progress.revision) progress = empty(a.revision);
        undo = null;
        break;
      case "reset":
        undo = progress;
        progress = empty(progress.revision);
        break;
      case "undoReset":
        if (undo) progress = undo;
        undo = null;
        break;
    }
  }
  return {
    revision: progress.revision,
    checkedIngredients: progress.checkedIngredients,
    checkedSteps: progress.checkedSteps,
    currentStepIndex: currentStepIndex(progress.checkedSteps, input.stepCount),
    isFinished: isFinished(progress.checkedSteps, input.stepCount),
  };
}

/** Nettoyage : ne garde que les repas encore présents dans le calendrier reçu. Pas de limite de durée. */
export function pruneProgress(input: { stored: string[]; keeping: string[] }): string[] {
  return input.stored.filter((id) => input.keeping.includes(id)).sort(byCodeUnit);
}

/** Plats du jour de l'accueil (#392) : les cuisinés passent à la fin, chaque groupe garde l'ordre du calendrier. */
export function cookedLast(input: { dishes: string[]; cooked: string[] }): string[] {
  const isCooked = (id: string) => input.cooked.includes(id);
  return [...input.dishes.filter((id) => !isCooked(id)), ...input.dishes.filter(isCooked)];
}

/** Plat du calendrier, désigné par un nom. */
export interface Dish {
  id: string;
  calendar: string;
  date: string;
  position: number;
}

/** Ordre du calendrier : jour, puis position. */
function byCalendarOrder(a: Dish, b: Dish): number {
  return byCodeUnit(a.date, b.date) || a.position - b.position;
}

/**
 * « Plat suivant » de la fin de recette (#408) : premier plat non cuisiné du même calendrier, après `after` et pas
 * avant aujourd'hui ; `null` s'il n'en reste aucun.
 */
export function nextDish(input: {
  dishes: Dish[];
  after: string;
  today: string;
  cooked: string[];
}): string | null {
  const after = input.dishes.find((dish) => dish.id === input.after);
  if (!after) return null;
  const left = input.dishes.filter((dish) =>
    dish.calendar === after.calendar && byCalendarOrder(dish, after) > 0 &&
    dish.date >= input.today && !input.cooked.includes(dish.id)
  );
  return left.sort(byCalendarOrder)[0]?.id ?? null;
}

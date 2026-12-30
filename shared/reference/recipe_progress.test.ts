// Vecteurs des coches de recette (#184) relus depuis le disque, comme le font iOS et Android.

import * as decisions from "./recipe_progress.ts";
import { runVectors } from "./vector_runner.ts";

runVectors("RecipeProgress", new URL("../test-vectors/recipe-progress/", import.meta.url), {
  recipeProgress: decisions.recipeProgress,
  pruneProgress: decisions.pruneProgress,
  cookedLast: decisions.cookedLast,
  nextDish: decisions.nextDish,
});

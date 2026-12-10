// Vecteurs du menu de recettes d'un article (#181) relus depuis le disque, comme le font iOS et Android.

import * as decisions from "./list_recipes.ts";
import { runVectors } from "./vector_runner.ts";

runVectors("ListRecipes", new URL("../test-vectors/list-recipes/", import.meta.url), {
  recipeMenu: decisions.recipeMenu,
  rowMenu: decisions.rowMenu,
  recipeSheet: decisions.recipeSheet,
});

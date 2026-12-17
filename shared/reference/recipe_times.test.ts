// Vecteurs des temps de recette (#225) relus depuis le disque, comme le font iOS et Android.

import * as times from "./recipe_times.ts";
import { runVectors } from "./vector_runner.ts";

runVectors("RecipeTimes", new URL("../test-vectors/recipe-times/", import.meta.url), {
  durationText: times.durationText,
  recipeTimes: times.recipeTimesVector,
  startsToday: times.startsToday,
  startReminders: times.startReminders,
  stepDuration: times.stepDuration,
});

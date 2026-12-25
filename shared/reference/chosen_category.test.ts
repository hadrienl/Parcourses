// Vecteurs du rayon choisi (#186) relus depuis le disque, comme le font iOS et Android.

import {
  choiceAfterEdit,
  offersCategoryChoice,
  rememberedChoice,
  resolvedCategory,
} from "./chosen_category.ts";
import { runVectors } from "./vector_runner.ts";

runVectors("ChosenCategory", new URL("../test-vectors/chosen-category/", import.meta.url), {
  rememberedChoice,
  resolvedCategory,
  offersCategoryChoice,
  choiceAfterEdit,
});

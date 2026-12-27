// Vecteurs de la carte « agent » des Menus vides (#385), relus depuis le disque comme le font iOS et Android.

import * as reference from "./menus_agent_card.ts";
import { runVectors } from "./vector_runner.ts";

runVectors("MenusAgentCard", new URL("../test-vectors/menus-agent-card/", import.meta.url), {
  card: reference.card,
  grantCalendars: reference.grantCalendars,
  firstMealWeek: reference.firstMealWeek,
});

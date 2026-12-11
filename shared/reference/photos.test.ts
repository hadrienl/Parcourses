// Vecteurs des photos standard (#182) relus depuis le disque, comme le font iOS et Android ; et chaque photo du
// catalogue est atteinte par au moins une de ses expressions.

import { assert } from "@std/assert";
import catalog from "../catalog/photos.fr.json" with { type: "json" };
import { matchStandardPhoto } from "./photos.ts";
import { runVectors } from "./vector_runner.ts";

runVectors("StandardPhoto", new URL("../test-vectors/photos/", import.meta.url), {
  matchStandardPhoto: (input: { label: string }) => matchStandardPhoto(input.label),
});

Deno.test("chaque photo du catalogue est atteinte par une de ses expressions", () => {
  const unreachable = catalog.photos.filter((p) =>
    ![p.name, ...p.match].some((raw) => matchStandardPhoto(raw) === p.key)
  ).map((p) => p.key);
  assert(unreachable.length === 0, `photos inaccessibles : ${unreachable.join(", ")}`);
});

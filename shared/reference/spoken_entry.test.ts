// Vecteurs du découpage d'une phrase dictée (#166) relus depuis le disque, comme le font iOS et Android.

import { assert, assertEquals } from "@std/assert";
import rules from "../categories/spoken-entry.fr.json" with { type: "json" };
import { normalizeText } from "./normalize.ts";
import { SpokenEntrySplitter } from "./spoken_entry.ts";
import { runVectors } from "./vector_runner.ts";

const splitter = new SpokenEntrySplitter();

runVectors("SpokenEntrySplitter", new URL("../test-vectors/spoken-entry/", import.meta.url), {
  splitSpokenEntry: ({ text, knownLabels }: { text: string; knownLabels: string[] }) =>
    splitter.split(text, knownLabels),
});

Deno.test("les mots des règles sont déjà normalisés", () => {
  const words = [
    ...Object.values(rules).filter((v) => Array.isArray(v)).flat(),
    ...[rules.numbers, rules.tens, rules.collectives, rules.measures].flatMap((m) =>
      Object.keys(m)
    ),
  ];
  for (const word of words) assertEquals(normalizeText(word), word);
});

Deno.test("découper une saisie déjà découpée ne la change pas", () => {
  for (
    const entry of ["lait", "3 yaourts nature", "1 kg pommes", "1,5 kg tomates", "2 paquets pâtes"]
  ) {
    assertEquals(splitter.split(entry), [entry]);
  }
});

Deno.test("une phrase très longue reste rapide", () => {
  const start = performance.now();
  splitter.split("des bidulos trucmuche du lait ".repeat(1000));
  assert(performance.now() - start < 2000);
});

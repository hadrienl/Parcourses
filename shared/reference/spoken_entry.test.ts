// Vecteurs du découpage d'une phrase dictée (#166) relus depuis le disque, comme le font iOS et Android.

import { assert, assertEquals } from "@std/assert";
import rules from "../categories/spoken-entry.fr.json" with { type: "json" };
import { wordLists } from "../generator/spoken_entry_cases.ts";
import { Classifier } from "./classify.ts";
import { normalizeText } from "./normalize.ts";
import { SpokenEntryRules, SpokenEntrySplitter } from "./spoken_entry.ts";
import { runVectors } from "./vector_runner.ts";

const DIR = new URL("../test-vectors/spoken-entry/", import.meta.url);
const splitter = new SpokenEntrySplitter();

runVectors("SpokenEntrySplitter", DIR, {
  splitSpokenEntry: ({ text, knownLabels }: { text: string; knownLabels: string[] }) =>
    splitter.split(text, knownLabels),
});

Deno.test("les mots des règles sont déjà normalisés et sans doublon", () => {
  for (const [list, words] of wordLists()) {
    // L'article élidé garde son apostrophe : « l » seul est l'abréviation de « litre ».
    for (const word of words) assertEquals(normalizeText(word), word.replace(/l'$/, "l"));
    assertEquals(new Set(words).size, words.length, list);
  }
});

Deno.test("retirer un mot d'une liste fait échouer un vecteur", () => {
  const { cases } = JSON.parse(
    Deno.readTextFileSync(new URL("101-generated-each-word.json", DIR)),
  ) as { cases: { input: { text: string }; expected: string[] }[] };
  const classifier = new Classifier();
  const unused: string[] = [];
  for (const [list, words] of wordLists()) {
    for (const word of words) {
      const without = structuredClone(rules) as Record<string, unknown>;
      const value = without[list];
      if (Array.isArray(value)) without[list] = value.filter((w) => w !== word);
      else delete (value as Record<string, unknown>)[word];
      const changed = new SpokenEntrySplitter(classifier, without as SpokenEntryRules);
      const fails = cases.some((c) =>
        JSON.stringify(changed.split(c.input.text)) !== JSON.stringify(c.expected)
      );
      if (!fails) unused.push(`${list} : ${word}`);
    }
  }
  assertEquals(unused, []);
});

Deno.test("découper une saisie déjà découpée ne la change pas", () => {
  const entries = ["lait", "3 yaourts nature", "1 kg pommes", "1,5 kg tomates", "2 paquets pâtes"];
  for (const entry of entries) assertEquals(splitter.split(entry), [entry]);
});

Deno.test("une phrase très longue reste rapide", () => {
  const start = performance.now();
  splitter.split("des bidulos trucmuche du lait ".repeat(1000));
  splitter.split("des bidulos " + "à la liste ".repeat(5000));
  assert(performance.now() - start < 2000);
});

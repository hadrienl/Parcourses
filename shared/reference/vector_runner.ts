// Lecteur commun des vecteurs « fonction + cas » (recipe-progress, list-recipes…), comme le font iOS et Android.

import { assert, assertEquals } from "@std/assert";

interface Vector {
  id: string;
  function: string;
  format_version: number;
  cases: { name: string; input: unknown; expected: unknown }[];
}

/** Déclare un test par fichier de `dir` ; chaque fonction doit avoir son fichier, et aucune fonction inconnue. */
export function runVectors(
  label: string,
  dir: URL,
  functions: Record<string, (input: never) => unknown>,
): void {
  const vectors: Vector[] = [...Deno.readDirSync(dir)]
    .filter((e) => e.name.endsWith(".json"))
    .sort((a, b) => a.name < b.name ? -1 : 1)
    .map((e) => JSON.parse(Deno.readTextFileSync(new URL(e.name, dir))));

  Deno.test(`chaque fonction de ${label} a son fichier de vecteurs`, () => {
    assertEquals(new Set(vectors.map((v) => v.function)), new Set(Object.keys(functions)));
  });

  for (const v of vectors) {
    Deno.test(`vecteurs ${v.id}`, () => {
      assertEquals(v.format_version, 1);
      const run = functions[v.function];
      assert(run, `fonction inconnue : ${v.function}`);
      assert(v.cases.length > 0, "aucun cas");
      for (const c of v.cases) assertEquals(run(c.input as never), c.expected, c.name);
    });
  }
}

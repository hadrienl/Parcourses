// Phrases générées pour le découpage d'une phrase dictée (#166), rejouées par les trois versions.
// 101 : chaque mot des listes de spoken-entry.fr.json dans une phrase où il change le résultat.
// 102 : bornes des règles (dernier mot, plus grand nombre lu, mot collé…).
// 103 : phrases aléatoires à graine fixe, souvent absurdes, pour comparer les versions entre elles.
// 104 : de même, avec surtout des quantités placées avant ou après le nom.

import rules from "../categories/spoken-entry.fr.json" with { type: "json" };
import { SpokenEntrySplitter } from "../reference/spoken_entry.ts";
import { Prng } from "./prng.ts";

interface SpokenEntryFile {
  id: string;
  function: string;
  description: string;
  format_version: number;
  cases: { name: string; input: { text: string; knownLabels: string[] }; expected: string[] }[];
}

const RANDOM_PHRASES = 1500;
const QUANTITY_PHRASES = 600;
const MAX_PIECES = 14;

const title = (word: string) => word[0].toUpperCase() + word.slice(1);

/** Phrases témoins de chaque liste ; « bidulos » n'est dans aucun dictionnaire. */
const TEMPLATES: Record<string, ((word: string) => string)[]> = {
  fillers: [(w) => `du lait ${w} du pain`, (w) => `trois, ${w}, yaourts`],
  connectors: [(w) => `bidulos ${w} trucmuche`],
  needs: [(w) => `${w} bidulos`, (w) => `du pain ${w} de lait`],
  verbs: [(w) => `je ${w} bidulos`, (w) => `du pain ${w} du lait`],
  verb_prefixes: [(w) => `${w} ajoute bidulos`],
  verb_suffixes: [(w) => `ajoute ${w} bidulos`],
  head_words: [(w) => `${w} bidulos`],
  closers: [(w) => `bidulos ${w}`],
  articles: [(w) => `${w} bidulos`],
  cut_articles: [(w) => `du pain ${w} lait`],
  title_names: [(w) => `du pain et ${title(w)} bidulos`, (w) => `des bidulos ${title(w)}`],
  prepositions: [(w) => `du pain ${w} le lait`, (w) => `du pain ${w} prendre demain`],
  complements: [(w) => `du lait de la ${w} pain`],
  blends: [(w) => `une pizza quatre ${w}s jambon`],
  capacities: [(w) => `des ${w}s trucmuche 50 litres`],
  modifiers: [(w) => `bidulos 2 l ${w}`],
  negations: [(w) => `faut ${w} de bidulos`],
  expressions: [(w) => `du ${w} et du pain`],
  half: [(w) => `une ${w} bouteille de vin`, (w) => `un litre et ${w} de lait`],
  quarter: [(w) => `trois ${w} de litre de lait`],
  numbers: [(w) => `${w} litres de lait`, (w) => `vingt ${w} litres de lait`],
  tens: [(w) => `${w} pommes`, (w) => `${w} et un litres de lait`],
  collectives: [(w) => `une ${w} de pommes`],
  measures: [(w) => `deux ${w} de pommes`],
  containers: [(w) => `deux ${w} de pommes`],
};

/** Listes de mots du fichier de règles : tableaux, ou clés des tables de nombres et d'unités. */
export function wordLists(): [string, string[]][] {
  return Object.entries(rules)
    .filter(([, value]) => typeof value === "object")
    .map(([name, value]) => [name, Array.isArray(value) ? value : Object.keys(value)]);
}

const LIMITS: [string, string[]?][] = [
  ["trois quarts"],
  ["trois quarts de litre lait"],
  ["dix ou cinq cents grammes de riz"],
  ["deux ou deux pommes"],
  ["999,999 pommes"],
  ["1000 pommes"],
  ["1,125 kg de farine"],
  ["1,1255 kg de farine"],
  ["cinq ou mille grammes de riz"],
  ["deux ou trois mille cinq cents grammes de riz"],
  ["neuf ou dix mille grammes de riz"],
  ["neuf cents grammes de riz"],
  ["quatre-vingts"],
  ["farine quatre-vingts grammes"],
  ["soixante et onze grammes de riz"],
  ["vingt et onze pommes"],
  ["soixante et deux pommes"],
  ["soixante-dix-neuf pommes"],
  ["dix-neuf pommes"],
  ["dix-sept"],
  ["pommes dix-sept"],
  ["neuf cent quatre-vingt-dix-neuf mille neuf cent quatre-vingt-dix-neuf grammes de riz"],
  ["lait un litre et demi"],
  ["un litre et demi"],
  ["un kilo et demi-sel"],
  ["deux litres et demi lait"],
  ["deux bouteilles et demie lait"],
  ["une douzaine et demie œufs"],
  ["2,a 2.b a,2"],
  ["du pain euh crème fraîche et ciboulette", ["Crème fraîche et ciboulette"]],
  ["crème fraîche et ciboulette pain et beurre", ["Crème fraîche et ciboulette", "Pain et beurre"]],
  ["du pain le lait fermier", ["Le lait fermier"]],
  ["deux baguettes et demie"],
  ["et demi"],
  ["du lait et"],
  ["que je tu on nous vous me peux veux ajoute bidulos"],
];

const PIECES = [
  ..."du|de la|de|d'|l'|des|un|une|le|la|les|La|et|puis|aussi|avec|ou|euh|,|.|-|–|!|\n|\u00a0"
    .split("|"),
  ..."lait|pain|œufs|oeufs|pâtes|pâté|pommes|pommes de terre|yaourts nature|crème fraîche".split(
    "|",
  ),
  ..."surgelées|bidulos|fromages|quart|quarts|7up|ÉPICES|marque|😀|Merci|merci|dés".split("|"),
  ..."deux|trois|quatre|six|dix|sept|vingt|vingts|soixante|onze|cent|cents|mille|demi|demie".split(
    "|",
  ),
  ..."½|1/2|1,5|2|500|000|1664|x2|6x33cl|500g|1.2.3|1234567|0,1234|quatre-vingt-dix".split("|"),
  ..."kilo|kilos|kg|litre|litres|paquet|paquets|boîte|bouteilles|douzaine|dizaine".split("|"),
  ..."demi-baguette|vingt-et-un|mille-feuilles|il faut|j'ai besoin|ajoute|mets|achète-moi".split(
    "|",
  ),
  ..."tu peux|que j'achète|prendre|à la liste|s'il te plaît|sans|à|aujourd'hui|’".split("|"),
];
const QUANTITY_PIECES = [
  ..."lait|pain|riz|œufs|pommes|poires|crème|farine|viande|sacs poubelle|bidulos|fromages".split(
    "|",
  ),
  ..."1 kg|2 kg|deux litres|2 l|3 L|500 g|un paquet|une boîte|trois|deux ou trois kilos".split("|"),
  ..."1 kg|2 l|un kilo et demi|trois quarts de litre|deux paquets|1|L".split("|"),
  ..."du|de la|de l'|de|d'|des|la|l'|et|euh|,|merci|s'il te plaît|de la marque|faut|bio|écrémé|demi-sel|surgelées|pas"
    .split("|"),
];
const KNOWN_LABELS = [
  [],
  [],
  ["Crème fraîche et lait"],
  ["Pain et du lait", "lait"],
  ["deux pommes", "deux kilos"],
];

function randomPhrases(
  seed: number,
  count: number,
  pieces: string[],
): { text: string; knownLabels: string[] }[] {
  const rng = new Prng(seed);
  const phrases = new Map<string, string[]>();
  while (phrases.size < count) {
    let text = "";
    for (let n = rng.int(2, MAX_PIECES); n > 0; n--) {
      const piece = pieces[rng.int(0, pieces.length - 1)];
      text += piece + (piece.endsWith("'") || rng.chance(5) ? "" : " ");
    }
    phrases.set(text, KNOWN_LABELS[rng.int(0, KNOWN_LABELS.length - 1)]);
  }
  return [...phrases].map(([text, knownLabels]) => ({ text, knownLabels }));
}

export function spokenEntryFiles(): SpokenEntryFile[] {
  const splitter = new SpokenEntrySplitter();
  const file = (
    id: string,
    description: string,
    inputs: { name: string; text: string; knownLabels: string[] }[],
  ): SpokenEntryFile => ({
    id,
    function: "splitSpokenEntry",
    description,
    format_version: 1,
    cases: inputs.map(({ name, text, knownLabels }) => ({
      name,
      input: { text, knownLabels },
      expected: splitter.split(text, knownLabels),
    })),
  });
  const words = wordLists().flatMap(([list, entries]) =>
    entries.flatMap((word) =>
      TEMPLATES[list].map((template, i) => ({
        name: `${list} : ${word} (${i + 1})`,
        text: template(word),
        knownLabels: [],
      }))
    )
  );
  return [
    file("101-generated-each-word", "Généré : chaque mot des listes, une à deux phrases.", words),
    file(
      "102-generated-limits",
      "Généré : bornes des règles.",
      LIMITS.map(([text, knownLabels = []]) => ({ name: text, text, knownLabels })),
    ),
    file(
      "103-generated-random-phrases",
      "Généré : phrases aléatoires à graine fixe. Les attendus sont ceux de la référence, sans jugement.",
      randomPhrases(166, RANDOM_PHRASES, PIECES).map((p, i) => ({
        name: `phrase ${i + 1}`,
        ...p,
      })),
    ),
    file(
      "104-generated-quantities",
      "Généré : phrases aléatoires à graine fixe, surtout des quantités. Attendus de la référence, sans jugement.",
      randomPhrases(1662, QUANTITY_PHRASES, QUANTITY_PIECES).map((p, i) => ({
        name: `phrase ${i + 1}`,
        ...p,
      })),
    ),
  ];
}

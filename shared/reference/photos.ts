// Photos standard (#182) : associe un libellé d'article à la photo du catalogue shared/catalog/photos.fr.json.
// Règle du catalogue (`matching.$rule`) : libellé normalisé (normalize.ts), l'expression la plus longue gagne,
// puis la plus à gauche ; une forme d'achat (`matching.formModifiers`) présente dans le libellé mais absente de
// l'expression trouvée annule la photo (pas de photo plutôt qu'une photo trompeuse). Les formes se lisent sur
// normalizeText, car normalize retire « boîte ». Une expression qui commence par un mot vide est ignorée :
// sans accents, « Dés de jambon » commence par « des » et se réduirait à « jambon ». Réécrite en Swift et en
// Kotlin, vérifiée par test-vectors/photos/.

import catalog from "../catalog/photos.fr.json" with { type: "json" };
import rules from "../categories/normalization.json" with { type: "json" };
import { normalize, normalizeText, singularize } from "./normalize.ts";

export interface PhotoEntry {
  key: string;
  name: string;
  category: string;
  match: string[];
}

export interface PhotoCatalog {
  matching: { formModifiers: string[] };
  photos: PhotoEntry[];
}

/** Une forme est-elle écrite dans ce texte ? Mot à mot, au pluriel ou au féminin près (« hachées » → « haché »). */
function hasForm(words: string[], form: string[]): boolean {
  const same = (w: string, f: string) =>
    w === f || w === f + "s" || w === f + "e" || w === f + "es" || singularize(w) === f;
  for (let start = 0; start + form.length <= words.length; start++) {
    if (form.every((f, i) => same(words[start + i], f))) return true;
  }
  return false;
}

export class StandardPhotoCatalog {
  /** Expression normalisée → clé de photo et formes écrites dans ses expressions d'origine. */
  private readonly expressions = new Map<string, { key: string; forms: Set<string> }>();
  private readonly forms: { id: string; words: string[] }[];
  private readonly maxWords: number;

  constructor(c: PhotoCatalog = catalog as PhotoCatalog, stopwords: string[] = rules.stopwords) {
    this.forms = c.matching.formModifiers.map((f) => ({
      id: f,
      words: normalizeText(f).split(" "),
    }));
    let maxWords = 1;
    for (const p of c.photos) {
      for (const raw of [p.name, ...p.match]) {
        const n = normalize(raw);
        if (n === "" || stopwords.includes(normalizeText(raw).split(" ")[0])) continue;
        // Première entrée gagnante : une expression partagée par deux photos reste à la première du fichier.
        const found = this.expressions.get(n);
        if (found && found.key !== p.key) continue;
        const entry = found ?? { key: p.key, forms: new Set<string>() };
        for (const f of this.formsIn(raw)) entry.forms.add(f);
        this.expressions.set(n, entry);
        maxWords = Math.max(maxWords, n.split(" ").length);
      }
    }
    this.maxWords = maxWords;
  }

  private formsIn(raw: string): string[] {
    const words = normalizeText(raw).split(" ");
    return this.forms.filter((f) => hasForm(words, f.words)).map((f) => f.id);
  }

  /** Clé de la photo standard d'un libellé, ou null. */
  match(label: string): string | null {
    const normalized = normalize(label);
    if (normalized === "") return null;
    const tokens = normalized.split(" ");
    for (let n = Math.min(this.maxWords, tokens.length); n >= 1; n--) {
      for (let start = 0; start + n <= tokens.length; start++) {
        const found = this.expressions.get(tokens.slice(start, start + n).join(" "));
        if (!found) continue;
        // La forme du libellé doit être celle de l'expression : sinon, pas de photo.
        return this.formsIn(label).every((f) => found.forms.has(f)) ? found.key : null;
      }
    }
    return null;
  }
}

const DEFAULT = new StandardPhotoCatalog();

/** Clé de la photo standard du libellé (catalogue français embarqué), ou null. */
export function matchStandardPhoto(label: string): string | null {
  return DEFAULT.match(label);
}

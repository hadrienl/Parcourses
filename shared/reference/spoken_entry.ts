// Référence du découpage d'une phrase dictée (#166, lot 1) : SpokenEntrySplitter, que les deux apps
// portent sous le même nom (Swift : paquet Domain ; Kotlin : core/categorizer), vérifiée par les
// vecteurs de test-vectors/spoken-entry/. Règles déterministes, sans IA ; les listes de mots viennent
// de categories/spoken-entry.fr.json.
//
// Sortie : des saisies comme on les taperait au clavier (« lait », « 3 yaourts nature »,
// « 1 kg pommes »), passées ensuite à l'analyse de la saisie rapide (QuickEntryParser).

import rules from "../categories/spoken-entry.fr.json" with { type: "json" };
import { Classifier } from "./classify.ts";
import { normalizeText, singularize } from "./normalize.ts";

/** Mot de la phrase. `sep` : ce qui le relie au précédent (espace, trait d'union, rien après « l' »). */
interface Token {
  sep: string;
  text: string;
  norm: string;
  stem: string;
  /** Une hésitation (« euh ») le précède. */
  pause: boolean;
}

/** Morceau entre deux signes de ponctuation. */
interface Segment {
  tokens: Token[];
  startsWithFiller: boolean;
  endsWithFiller: boolean;
}

/** Nombre lu, en millièmes. `article` : « un » ou « une » seul. */
interface SpokenNumber {
  value: number;
  end: number;
  article: boolean;
}

/** Quantité lue en tête. `other` : seconde valeur de « deux ou trois ». */
interface SpokenQuantity {
  value: number;
  other: number | null;
  unit: string | null;
  end: number;
}

interface Entry {
  key: string;
  label: string;
  quantity: SpokenQuantity | null;
}

const ONE = 1000;
const HALF = 500;
const MAX_INTEGER_DIGITS = 6;
const MAX_FRACTION_DIGITS = 3;
/** Au-delà, un nombre sans unité est un nom (« 1664 bière »), comme dans QuickEntryParser. */
const MAX_BARE_VALUE = 999 * ONE + 999;

const SEPARATORS = new Set([
  ",",
  ";",
  ".",
  "!",
  "?",
  ":",
  "…",
  "•",
  "\n",
  "\r",
  "\u2028",
  "\u2029",
]);
const APOSTROPHES = new Set(["'", "’", "ʼ"]);
const HYPHENS = new Set(["-", "\u2010", "\u2011"]);
const DASHES = new Set(["-", "\u2010", "\u2011", "–", "—", "*"]);
const ELIDED = new Set(["l", "d", "j", "s", "n", "m", "c", "t", "qu"]);

const isDigit = (c: string | undefined) => c !== undefined && c >= "0" && c <= "9";
const isBlank = (c: string | undefined) => c === undefined || /\s/.test(c);

const phrases = (list: string[]) =>
  list.map((p) => p.split(" ")).sort((a, b) => b.length - a.length);

const fillers = new Set(rules.fillers);
const connectors = new Set(rules.connectors);
const prepositions = new Set(rules.prepositions);
const complements = new Set(rules.complements);
const blends = new Set(rules.blends);
const half = new Set(rules.half);
const containers = new Set(rules.containers);
const numbers = new Map(Object.entries(rules.numbers));
const tens = new Map(Object.entries(rules.tens));
const collectives = new Map(Object.entries(rules.collectives));
const measures = new Map(Object.entries(rules.measures));
const openers = phrases(rules.openers);
const headPhrases = phrases([
  ...rules.openers,
  ...rules.head_words,
  ...rules.closers,
  ...rules.connectors,
]);
const closers = phrases(rules.closers);
const articles = phrases(rules.articles);
const cutArticles = phrases(rules.cut_articles);

const join = (tokens: Token[]) => tokens.map((t, i) => (i === 0 ? "" : t.sep) + t.text).join("");

/** Coupe le texte en morceaux sur la ponctuation, puis en mots. « 1,5 » et « 1.5 » restent entiers. */
function tokenize(text: string): Segment[] {
  const chars = [...text];
  const segments: Segment[] = [];
  let tokens: Token[] = [];
  let word = "";
  let sep = " ";
  const endWord = (nextSep: string) => {
    if (word !== "" && !(word.length === 1 && DASHES.has(word))) {
      const norm = normalizeText(word);
      // Un mot sans lettre ni chiffre (émoji) garde son texte : il ne doit pas se confondre avec un autre.
      const stem = norm === "" ? word : singularize(norm);
      tokens.push({ sep, text: word, norm, stem, pause: false });
    } else if (word !== "") {
      endSegment();
    }
    word = "";
    sep = nextSep;
  };
  const endSegment = () => {
    if (tokens.length > 0) segments.push(withoutFillers(tokens));
    tokens = [];
  };
  chars.forEach((c, i) => {
    const decimal = (c === "," || c === ".") && isDigit(chars[i - 1]) && isDigit(chars[i + 1]);
    if (SEPARATORS.has(c) && !decimal) {
      endWord(" ");
      endSegment();
    } else if (isBlank(c)) {
      endWord(" ");
    } else if (APOSTROPHES.has(c) && ELIDED.has(normalizeText(word))) {
      word += c;
      endWord("");
    } else if (HYPHENS.has(c) && word !== "" && !isBlank(chars[i + 1])) {
      endWord(c);
    } else {
      word += c;
    }
  });
  endWord(" ");
  endSegment();
  return segments;
}

/** Retire les hésitations ; le mot qui suit garde la trace de la pause. */
function withoutFillers(tokens: Token[]): Segment {
  const kept: Token[] = [];
  let pause = false;
  for (const t of tokens) {
    if (fillers.has(t.norm)) {
      pause = true;
    } else {
      kept.push(pause ? { ...t, sep: " ", pause } : t);
      pause = false;
    }
  }
  return {
    tokens: kept,
    startsWithFiller: fillers.has(tokens[0].norm),
    endsWithFiller: fillers.has(tokens[tokens.length - 1].norm),
  };
}

/** Longueur de la plus longue expression de `list` qui commence en `i` ; 0 sinon. */
function phraseAt(list: string[][], tokens: Token[], i: number, end = tokens.length): number {
  const found = list.find((p) =>
    i + p.length <= end && p.every((w, k) => tokens[i + k].norm === w)
  );
  return found?.length ?? 0;
}

const isGlued = (t: Token | undefined) => t !== undefined && HYPHENS.has(t.sep);

/** Nombre de 1 à 99 en lettres. */
function below100(tokens: Token[], i: number, end: number): { value: number; end: number } | null {
  const norm = (k: number) => (k < end ? tokens[k].norm : "");
  let base = tens.get(norm(i));
  let next = i + 1;
  if (norm(i) === "quatre" && (norm(i + 1) === "vingt" || norm(i + 1) === "vingts")) {
    base = 80;
    next = i + 2;
  }
  const unit = (k: number) => {
    const value = numbers.get(norm(k));
    if (value === undefined) return null;
    const more = value === 10 ? numbers.get(norm(k + 1)) : undefined;
    return more !== undefined && more >= 7 && more <= 9
      ? { value: 10 + more, end: k + 2 }
      : { value, end: k + 1 };
  };
  if (base === undefined) return unit(i);
  // « vingt et un », « soixante et onze ».
  const joined = norm(next) === "et" ? unit(next + 1) : null;
  if (joined && (joined.value === 1 || (base === 60 && joined.value === 11))) {
    return { value: base + joined.value, end: joined.end };
  }
  const added = unit(next);
  const limit = base === 60 || base === 80 ? 19 : 9;
  return added && added.value <= limit
    ? { value: base + added.value, end: added.end }
    : { value: base, end: next };
}

/** Nombre en chiffres ou en lettres, jusqu'à 999 en lettres. */
function readNumber(tokens: Token[], i: number, end: number): SpokenNumber | null {
  if (i >= end) return null;
  const digits = /^([0-9]+)(?:[.,]([0-9]+))?$/.exec(tokens[i].text);
  if (digits) {
    const [, integer, fraction = ""] = digits;
    if (integer.length > MAX_INTEGER_DIGITS || fraction.length > MAX_FRACTION_DIGITS) return null;
    const value = Number(integer) * ONE + Number(fraction.padEnd(MAX_FRACTION_DIGITS, "0"));
    return isGlued(tokens[i + 1]) ? null : { value, end: i + 1, article: false };
  }
  const isHundred = (k: number) => k < end && /^cents?$/.test(tokens[k].norm);
  const factor = numbers.get(tokens[i].norm) ?? 0;
  let hundreds = 0;
  let next = i;
  if (isHundred(i)) {
    hundreds = 1;
    next = i + 1;
  } else if (factor >= 2 && factor <= 9 && isHundred(i + 1)) {
    hundreds = factor;
    next = i + 2;
  }
  const rest = below100(tokens, next, end);
  if (hundreds === 0 && rest === null) return null;
  const stop = rest?.end ?? next;
  // « quatre-quarts », « trois-mâts » : un mot composé, pas un nombre.
  if (stop < tokens.length && isGlued(tokens[stop])) return null;
  const value = hundreds * 100 + (rest?.value ?? 0);
  return { value: value * ONE, end: stop, article: value === 1 && stop === i + 1 };
}

/** Unité de mesure (abrégée) ou contenant (tel que dit) en `i`. */
function unitAt(tokens: Token[], i: number, end: number): string | null {
  if (i >= end || isGlued(tokens[i + 1]) || [...tokens[i].text].some((c) => APOSTROPHES.has(c))) {
    return null;
  }
  return measures.get(tokens[i].norm) ??
    (containers.has(tokens[i].norm) ? tokens[i].text.toLowerCase() : null);
}

const isHalf = (tokens: Token[], i: number, end: number) =>
  i < end && (half.has(tokens[i].norm) || tokens[i].text === "½" || tokens[i].text === "1/2");

const isPartitive = (tokens: Token[], i: number, end: number) =>
  i < end && (tokens[i].norm === "de" || tokens[i].norm === "d");

/** Quantité en tête de morceau. « Un » et « une » n'en sont une que devant une unité, « ou », « douzaine ». */
function readQuantity(tokens: Token[], i: number, end: number): SpokenQuantity | null {
  const first = readNumber(tokens, i, end);
  // « une demi-douzaine », « un demi-litre », « demi-litre ».
  const h = first?.article ? first.end : i;
  if (isHalf(tokens, h, end)) {
    const group = h + 1 < end ? collectives.get(tokens[h + 1].norm) : undefined;
    if (group !== undefined) return { value: group * HALF, other: null, unit: null, end: h + 2 };
    const unit = unitAt(tokens, h + 1, end);
    return unit === null ? null : { value: HALF, other: null, unit, end: h + 2 };
  }
  if (first === null) return null;

  // « deux ou trois », « deux trois » : les deux valeurs sont gardées.
  const or = first.end < end && tokens[first.end].norm === "ou";
  const second = readNumber(tokens, first.end + (or ? 1 : 0), end);
  if (
    second && !second.article &&
    (or ? second.value > first.value : !first.article && follows(first, second))
  ) {
    const unit = unitAt(tokens, second.end, end);
    return {
      value: first.value,
      other: second.value,
      unit,
      end: second.end + (unit === null ? 0 : 1),
    };
  }

  let value = first.value;
  let next = first.end;
  const andHalf = (k: number) =>
    k + 1 < end && tokens[k].norm === "et" && isHalf(tokens, k + 1, end);
  const group = next < end ? collectives.get(tokens[next].norm) : undefined;
  if (group !== undefined) {
    value *= group;
    next += 1;
    if (andHalf(next)) {
      return { value: value + group * HALF, other: null, unit: null, end: next + 2 };
    }
    return { value, other: null, unit: null, end: next };
  }
  if (andHalf(next) && unitAt(tokens, next + 2, end) !== null) {
    value += HALF;
    next += 2;
  }
  const unit = unitAt(tokens, next, end);
  if (unit === null) {
    return first.article || value > MAX_BARE_VALUE
      ? null
      : { value, other: null, unit: null, end: next };
  }
  next += 1;
  if (andHalf(next)) {
    value += HALF;
    next += 2;
  } else if (
    first.article && containers.has(tokens[next - 1].norm) && !isPartitive(tokens, next, end)
  ) {
    // « une boîte à œufs », « un pack familial » : un nom, pas une quantité.
    return null;
  }
  return { value, other: null, unit, end: next };
}

const follows = (a: SpokenNumber, b: SpokenNumber) => b.value === a.value + ONE;

function formatNumber(value: number): string {
  const fraction = String(value % ONE).padStart(MAX_FRACTION_DIGITS, "0").replace(/0+$/, "");
  return `${Math.floor(value / ONE)}${fraction === "" ? "" : `,${fraction}`}`;
}

/** Saisie telle qu'on la taperait. « 2 ou 3 » suit le libellé : en tête, la saisie rapide lirait « 2 ». */
function render({ label, quantity }: Entry): string {
  if (quantity === null) return label;
  const unit = quantity.unit === null ? "" : ` ${quantity.unit}`;
  const number = formatNumber(quantity.value);
  return quantity.other === null
    ? `${number}${unit} ${label}`
    : `${label} ${number} ou ${formatNumber(quantity.other)}${unit}`;
}

export class SpokenEntrySplitter {
  constructor(private readonly classifier: Classifier = new Classifier()) {}

  /**
   * Phrase dictée → saisies, dans l'ordre dit. `knownLabels` : libellés des articles de la liste et de
   * ses suggestions, jamais coupés (« crème fraîche et ciboulette »).
   */
  split(text: string, knownLabels: string[] = []): string[] {
    const known = [...rules.expressions, ...knownLabels]
      .map((label) => tokenize(label).flatMap((s) => s.tokens).map((t) => t.stem))
      .filter((words) => words.length > 1);
    const entries: Entry[] = [];
    for (const tokens of this.joinHesitations(tokenize(text))) {
      const covered = this.cover(tokens, known);
      for (const [start, end] of this.chunks(tokens, covered)) {
        const entry = this.entry(tokens, covered, start, end);
        if (entry) this.merge(entries, entry);
      }
    }
    return entries.map(render);
  }

  /** « trois, euh, yaourts » : un morceau sans nom se rattache au suivant s'il y a eu une hésitation. */
  private joinHesitations(segments: Segment[]): Token[][] {
    const result: Token[][] = [];
    let pending: Token[] = [];
    let hesitant = false;
    for (const s of segments) {
      if (s.tokens.length === 0) {
        hesitant = true;
        continue;
      }
      const last = pending[pending.length - 1];
      const open = last !== undefined && (last.norm === "de" || phraseAt(articles, [last], 0) > 0);
      if (
        pending.length > 0 && (open || hesitant || s.startsWithFiller) && this.isNameless(pending)
      ) {
        pending = [...pending, ...s.tokens];
      } else {
        if (pending.length > 0) result.push(pending);
        pending = s.tokens;
      }
      hesitant = s.endsWithFiller;
    }
    if (pending.length > 0) result.push(pending);
    return result;
  }

  /** Vrai si le morceau n'a qu'une quantité ou des articles : il manque le nom de l'article. */
  private isNameless(tokens: Token[]): boolean {
    const none = tokens.map(() => false);
    const { start, quantity } = this.head(tokens, none, 0, tokens.length);
    const next = quantity?.end ?? start;
    return next + (isPartitive(tokens, next, tokens.length) ? 1 : 0) >= tokens.length;
  }

  /** Mots pris dans une expression ou un libellé connu, comparés au singulier. */
  private cover(tokens: Token[], known: string[][]): boolean[] {
    const covered = tokens.map(() => false);
    for (const words of known) {
      for (let i = 0; i + words.length <= tokens.length; i++) {
        if (words.every((w, k) => tokens[i + k].stem === w)) {
          covered.fill(true, i, i + words.length);
        }
      }
    }
    return covered;
  }

  /** Bornes des articles d'un morceau : sur « et », « puis », une nouvelle formule d'appel, ou un article. */
  private chunks(tokens: Token[], covered: boolean[]): [number, number][] {
    const result: [number, number][] = [];
    let start = 0;
    for (let i = 0; i < tokens.length; i++) {
      if (covered[i] && (i === 0 || covered[i - 1])) continue;
      if (!covered[i] && connectors.has(tokens[i].norm)) {
        if (this.isInsideNumber(tokens, i)) continue;
        result.push([start, i]);
        start = i + 1;
        continue;
      }
      // « du lait à prendre » : après une préposition, ce n'est pas une nouvelle demande.
      const opener = covered[i] || (i > start && prepositions.has(tokens[i - 1].norm))
        ? 0
        : phraseAt(openers, tokens, i);
      if (i > start && (opener > 0 || this.startsItem(tokens, covered, start, i))) {
        result.push([start, i]);
        start = i;
      }
      i += Math.max(opener - 1, 0);
    }
    result.push([start, tokens.length]);
    return result;
  }

  /** « et » de « vingt et un » ou de « un kilo et demi » : pas une coupure. */
  private isInsideNumber(tokens: Token[], i: number): boolean {
    if (tokens[i].norm !== "et" || i === 0 || i + 1 >= tokens.length) return false;
    const previous = tokens[i - 1].norm;
    const next = tokens[i + 1].norm;
    if (tens.has(previous) && (next === "un" || next === "une" || next === "onze")) return true;
    if (!isHalf(tokens, i + 1, tokens.length) || isGlued(tokens[i + 2])) return false;
    return measures.has(previous) || containers.has(previous) || collectives.has(previous) ||
      readNumber(tokens, i - 1, i) !== null || i + 2 >= tokens.length ||
      isPartitive(tokens, i + 2, tokens.length);
  }

  /** Fin du marqueur (article, quantité) qui peut ouvrir un article en `i` ; `null` sinon. */
  private marker(tokens: Token[], covered: boolean[], i: number): number | null {
    if (!covered[i]) {
      const quantity = readQuantity(tokens, i, tokens.length);
      if (quantity) return quantity.end;
      const article = phraseAt(cutArticles, tokens, i);
      if (article > 0) return i + article;
    }
    return tokens[i].pause ? i : null;
  }

  /**
   * Sans virgule ni « et » (« du lait du pain des œufs ») : coupe devant un article, une quantité ou
   * après une hésitation, si le dictionnaire reconnaît un produit des deux côtés.
   */
  private startsItem(tokens: Token[], covered: boolean[], start: number, i: number): boolean {
    const after = this.marker(tokens, covered, i);
    if (after === null || prepositions.has(tokens[i - 1].norm)) return false;
    let name = after;
    if (isPartitive(tokens, name, tokens.length)) name += 1;
    if (name >= tokens.length || complements.has(tokens[name].stem)) return false;
    // « pizza quatre fromages », « jus trois fruits » : un mélange, pas un second article.
    if (readNumber(tokens, i, tokens.length) && name === after && blends.has(tokens[name].stem)) {
      return false;
    }
    let end = name + 1;
    while (
      end < tokens.length && !connectors.has(tokens[end].norm) &&
      this.marker(tokens, covered, end) === null
    ) end++;
    // « frites, euh, surgelées » : après une simple pause, un modificateur seul n'est pas un article.
    if (after === i && this.classifier.classify(tokens[i].text).match === "override") return false;
    // Le côté droit d'abord : il est court, le gauche peut être toute la phrase.
    return this.isProduct(tokens.slice(name, end)) && this.isProduct(tokens.slice(start, i));
  }

  private isProduct(tokens: Token[]): boolean {
    const { match } = this.classifier.classify(join(tokens));
    return match !== "none" && match !== "fuzzy";
  }

  /** Retire formules, mots de liaison et articles en tête, et lit la quantité. */
  private head(
    tokens: Token[],
    covered: boolean[],
    from: number,
    end: number,
  ): { start: number; quantity: SpokenQuantity | null } {
    let start = from;
    while (start < end && !covered[start]) {
      const phrase = phraseAt(headPhrases, tokens, start, end);
      if (phrase > 0) {
        start += phrase;
        continue;
      }
      const quantity = readQuantity(tokens, start, end);
      if (quantity) return { start, quantity };
      const article = phraseAt(articles, tokens, start, end);
      if (article === 0) break;
      start += article;
    }
    return { start, quantity: null };
  }

  private entry(tokens: Token[], covered: boolean[], from: number, to: number): Entry | null {
    let end = to;
    for (let i = from; i < end; i++) {
      // Formule de fin : elle doit aller jusqu'au bout du morceau.
      if (
        !covered[i] && closers.some((p) => i + p.length === end && phraseAt([p], tokens, i, end))
      ) {
        end = i;
        i = from - 1;
      }
    }
    const { start, quantity } = this.head(tokens, covered, from, end);
    if (start >= end) return null;
    const named = (first: number, q: SpokenQuantity | null): Entry => ({
      key: tokens.slice(first, end).map((t) => t.stem).join(" "),
      label: join(tokens.slice(first, end)),
      quantity: q,
    });
    if (quantity === null) return named(start, null);
    const name = quantity.end + (isPartitive(tokens, quantity.end, end) ? 1 : 0);
    // Une quantité sans nom (« deux kilos ») reste telle quelle : rien n'est perdu.
    return name >= end ? named(start, null) : named(name, quantity);
  }

  /** Même article dit deux fois : une seule saisie. Même unité : les quantités s'ajoutent. */
  private merge(entries: Entry[], entry: Entry): void {
    for (const [i, existing] of entries.entries()) {
      if (existing.key !== entry.key) continue;
      const quantity = this.sum(existing.quantity, entry.quantity);
      if (quantity === undefined) continue;
      // « du pain et deux pains » : le libellé suit la quantité.
      const { label } = existing.quantity === null ? entry : existing;
      entries[i] = { ...existing, label, quantity };
      return;
    }
    entries.push(entry);
  }

  /** `undefined` : unités différentes ou « 2 ou 3 », les deux saisies sont gardées. */
  private sum(
    a: SpokenQuantity | null,
    b: SpokenQuantity | null,
  ): SpokenQuantity | null | undefined {
    if (a === null || b === null) return a ?? b;
    if (a.other !== null || b.other !== null) return undefined;
    if (singular(a.unit) !== singular(b.unit)) return undefined;
    const isContainer = a.unit !== null && containers.has(normalizeText(a.unit));
    const unit = isContainer && !a.unit!.endsWith("s") ? `${a.unit}s` : a.unit;
    return { ...a, unit, value: a.value + b.value };
  }
}

const singular = (unit: string | null) => unit === null ? "" : singularize(normalizeText(unit));

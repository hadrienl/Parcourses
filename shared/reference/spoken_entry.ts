// Référence du découpage d'une phrase dictée (#166, lot 1) : SpokenEntrySplitter, que les deux apps
// portent sous le même nom (Swift : paquet Domain ; Kotlin : core/categorizer), vérifiée par les
// vecteurs de test-vectors/spoken-entry/. Règles déterministes, sans IA ; les listes de mots viennent
// de categories/spoken-entry.fr.json.
//
// Sortie : des saisies comme on les taperait au clavier (« lait », « 3 yaourts nature »,
// « 1 kg pommes »), passées ensuite à l'analyse de la saisie rapide (QuickEntryParser).
// Principe : dans le doute, garder deux articles plutôt qu'en perdre un.

import defaultRules from "../categories/spoken-entry.fr.json" with { type: "json" };
import normalization from "../categories/normalization.json" with { type: "json" };
import { Classifier } from "./classify.ts";
import { normalizeText, singularize } from "./normalize.ts";

export type SpokenEntryRules = typeof defaultRules;

/** Mot de la phrase. */
interface Token {
  /** Ce qui le relie au précédent : espace, trait d'union, rien après « l' ». */
  sep: string;
  text: string;
  /**
   * Forme comparée aux listes de mots ; vide pour un nom propre (« La Laitière ») ou « dés ». L'article élidé
   * garde son apostrophe (`l'`) : « l » seul est l'abréviation de « litre ».
   */
  norm: string;
  /** Au singulier, sans accent : reconnaît les expressions connues. */
  stem: string;
  /** Au singulier, avec ses accents : « pâte » et « pâté » sont deux articles. */
  key: string;
  /** Une hésitation (« euh ») le précède. */
  pause: boolean;
}

/** Morceau entre deux signes de ponctuation. */
interface Segment {
  tokens: Token[];
  startsWithFiller: boolean;
  endsWithFiller: boolean;
}

/** Nombre entier lu en lettres. `scale` : 100 ou 1000 pour « cinq cents », « trois mille ». */
interface Words {
  value: number;
  end: number;
  scale: number;
}

/** Nombre lu, en millièmes. `article` : « un » ou « une » seul. */
interface SpokenNumber extends Words {
  article: boolean;
}

/** Quantité lue, en millièmes. `other` : seconde valeur de « deux ou trois ». */
interface SpokenQuantity {
  value: number;
  other: number | null;
  /** Mesure abrégée, ou contenant au singulier. */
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
const QUARTER = 250;
const MAX_INTEGER_DIGITS = 6;
const MAX_FRACTION_DIGITS = 3;
/** Au-delà, un nombre sans unité est un nom (« 1664 bière »), comme dans QuickEntryParser. */
const MAX_BARE_VALUE = 999 * ONE + 999;
/** Au plus autant de mots avant un verbe (« est-ce que tu peux me… »). */
const MAX_VERB_PREFIXES = 8;
/** Au plus autant de mots dans une quantité placée après le nom. */
const MAX_TRAILING_WORDS = 8;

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
const isGlued = (t: Token | undefined) => t !== undefined && HYPHENS.has(t.sep);
const join = (tokens: Token[]) => tokens.map((t, i) => (i === 0 ? "" : t.sep) + t.text).join("");

/** Expressions en mots, de la plus longue à la plus courte. */
const phrases = (list: string[]) =>
  list.map((p) => p.split(" ")).sort((a, b) => b.length - a.length);

const matches = (phrase: string[], tokens: Token[], i: number, end: number) =>
  i + phrase.length <= end && phrase.every((w, k) => tokens[i + k].norm === w);

/** Longueur de la plus longue expression de `list` qui commence en `i` ; 0 sinon. */
const phraseAt = (list: string[][], tokens: Token[], i: number, end = tokens.length) =>
  list.find((p) => matches(p, tokens, i, end))?.length ?? 0;

/** Minuscules et ligatures, accents séparés des lettres (NFD). */
function decompose(text: string): string {
  let s = text.toLowerCase();
  for (const [from, to] of Object.entries(normalization.ligatures)) s = s.split(from).join(to);
  return s.normalize("NFD");
}

/** Clé de doublon d'un mot : minuscules, NFC, singulier, accents gardés. */
function keyOf(text: string): string {
  const letters = decompose(text).replace(/[^a-z0-9\u0300-\u036f]/g, "").normalize("NFC");
  // Un mot sans lettre ni chiffre (émoji) garde son texte : il ne doit pas se confondre avec un autre.
  return letters === "" ? text : singularize(letters);
}

const isAccented = (text: string) => /[\u0300-\u036f]/.test(decompose(text));

/** « La », « Merci » : une majuscule puis rien d'autre en majuscule. */
function isTitleCase(text: string): boolean {
  const [first, ...rest] = [...text];
  const tail = rest.join("");
  return first !== first.toLowerCase() && tail === tail.toLowerCase();
}

function formatNumber(value: number): string {
  const fraction = String(value % ONE).padStart(MAX_FRACTION_DIGITS, "0").replace(/0+$/, "");
  return `${Math.floor(value / ONE)}${fraction === "" ? "" : `,${fraction}`}`;
}

/** Lit nombres, demis, unités et contenants. */
class QuantityReader {
  private readonly half: Set<string>;
  private readonly quarter: Set<string>;
  private readonly numbers: Map<string, number>;
  private readonly tens: Map<string, number>;
  private readonly collectives: Map<string, number>;
  private readonly measures: Map<string, string>;
  private readonly containers: Set<string>;

  constructor(rules: SpokenEntryRules) {
    this.half = new Set(rules.half);
    this.quarter = new Set(rules.quarter);
    this.numbers = new Map(Object.entries(rules.numbers));
    this.tens = new Map(Object.entries(rules.tens));
    this.collectives = new Map(Object.entries(rules.collectives));
    this.measures = new Map(Object.entries(rules.measures));
    this.containers = new Set(rules.containers);
  }

  /**
   * Quantité en `i`. « Un » et « une » n'en sont une que devant une unité, « ou », « douzaine ».
   * `isTrailing` : elle suit le nom, « un paquet » final compte donc (« du riz un paquet »).
   */
  read(tokens: Token[], i: number, end: number, isTrailing = false): SpokenQuantity | null {
    const first = this.number(tokens, i, end);
    // « une demi-douzaine », « un demi-litre », « demi-litre ».
    const h = first?.article ? first.end : i;
    if (this.isHalf(tokens, h, end)) {
      const group = this.collective(tokens, h + 1, end);
      if (group !== undefined) return { value: group * HALF, other: null, unit: null, end: h + 2 };
      const unit = this.unit(tokens, h + 1, end);
      return unit === null ? null : { value: HALF, other: null, unit, end: h + 2 };
    }
    if (i + 1 < end && this.quarter.has(tokens[i + 1].norm)) return this.quarters(tokens, i, end);
    if (first === null) return null;
    return this.range(tokens, first, end) ?? this.counted(tokens, first, end, isTrailing);
  }

  /** « trois quarts de litre », « un quart de litre » ; `null` sans mesure : « un quart de brie ». */
  private quarters(tokens: Token[], i: number, end: number): SpokenQuantity | null {
    const count = this.numbers.get(tokens[i].norm) ?? 0;
    const at = i + 2 + (this.isPartitive(tokens, i + 2, end) ? 1 : 0);
    const unit = at < end ? this.measures.get(tokens[at].norm) : undefined;
    return count < 1 || count > 3 || unit === undefined
      ? null
      : { value: count * QUARTER, other: null, unit, end: at + 1 };
  }

  /** « deux ou trois », « deux trois », « quatre ou cinq cents » : les deux valeurs sont gardées. */
  private range(tokens: Token[], first: SpokenNumber, end: number): SpokenQuantity | null {
    const or = first.end < end && tokens[first.end].norm === "ou";
    const second = this.number(tokens, first.end + (or ? 1 : 0), end);
    if (second === null || second.article) return null;
    // « quatre ou cinq cents » : 400 ou 500.
    const value = first.value < 10 * ONE ? first.value * second.scale : first.value;
    const isRange = or
      ? second.value > value
      : !first.article && second.value === value + ONE * second.scale;
    if (!isRange) return null;
    const unit = this.unit(tokens, second.end, end);
    return { value, other: second.value, unit, end: second.end + (unit === null ? 0 : 1) };
  }

  /** « deux », « deux kilos », « un kilo et demi », « deux douzaines et demie ». */
  private counted(
    tokens: Token[],
    first: SpokenNumber,
    end: number,
    isTrailing: boolean,
  ): SpokenQuantity | null {
    const { value, end: i } = first;
    const group = this.collective(tokens, i, end);
    if (group !== undefined) {
      return this.isAndHalf(tokens, i + 1, end)
        ? { value: value * group + group * HALF, other: null, unit: null, end: i + 3 }
        : { value: value * group, other: null, unit: null, end: i + 1 };
    }
    const unit = this.unit(tokens, i, end);
    if (unit === null) {
      return first.article || value > MAX_BARE_VALUE ? null : { value, other: null, unit, end: i };
    }
    if (this.isAndHalf(tokens, i + 1, end)) {
      return { value: value + HALF, other: null, unit, end: i + 3 };
    }
    // « une boîte à œufs », « un pack familial » : un nom, pas une quantité.
    const isName = first.article && this.containers.has(tokens[i].norm) &&
      !this.isPartitive(tokens, i + 1, end) && !(isTrailing && i + 1 === end);
    return isName ? null : { value, other: null, unit, end: i + 1 };
  }

  /** Nombre en chiffres ou en lettres. « quatre-quarts », « trois-mâts » : un mot composé, pas un nombre. */
  number(tokens: Token[], i: number, end: number): SpokenNumber | null {
    if (i >= end) return null;
    const read = isDigit(tokens[i].text[0])
      ? this.digits(tokens, i, end)
      : this.words(tokens, i, end);
    return read === null || isGlued(tokens[read.end]) ? null : read;
  }

  /** `2`, `1,5`, et les milliers séparés par une espace : « 1 000 ». */
  private digits(tokens: Token[], i: number, end: number): SpokenNumber | null {
    let text = tokens[i].text;
    let next = i + 1;
    while (
      next < end && /^[0-9]{1,3}$/.test(text) && tokens[next].sep === " " && !tokens[next].pause &&
      /^[0-9]{3}([.,][0-9]+)?$/.test(tokens[next].text)
    ) {
      text += tokens[next].text;
      next += 1;
    }
    const parts = /^([0-9]+)(?:[.,]([0-9]+))?$/.exec(text);
    if (parts === null) return null;
    const [, integer, fraction = ""] = parts;
    if (integer.length > MAX_INTEGER_DIGITS || fraction.length > MAX_FRACTION_DIGITS) return null;
    const value = Number(integer) * ONE + Number(fraction.padEnd(MAX_FRACTION_DIGITS, "0"));
    return { value, end: next, scale: 1, article: false };
  }

  /** Nombre en lettres, jusqu'à 999 999. */
  private words(tokens: Token[], i: number, end: number): SpokenNumber | null {
    let read = this.below1000(tokens, i, end);
    const m = read?.end ?? i;
    // « deux mille-feuilles » : deux, pas deux mille.
    if (m < end && tokens[m].norm === "mille" && !isGlued(tokens[m + 1])) {
      const thousands = read?.value ?? 1;
      const rest = this.below1000(tokens, m + 1, end);
      read = {
        value: thousands * 1000 + (rest?.value ?? 0),
        end: rest?.end ?? m + 1,
        scale: rest === null && read !== null && thousands < 10 ? 1000 : 1,
      };
    }
    if (read === null) return null;
    return { ...read, value: read.value * ONE, article: read.value === 1 && read.end === i + 1 };
  }

  private below1000(tokens: Token[], i: number, end: number): Words | null {
    const isHundred = (k: number) => k < end && /^cents?$/.test(tokens[k].norm);
    const factor = i < end ? this.numbers.get(tokens[i].norm) ?? 0 : 0;
    let hundreds = 0;
    let next = i;
    if (isHundred(i)) {
      hundreds = 1;
      next = i + 1;
    } else if (factor >= 2 && factor <= 9 && isHundred(i + 1)) {
      hundreds = factor;
      next = i + 2;
    }
    const rest = this.below100(tokens, next, end);
    if (hundreds === 0) return rest;
    return {
      value: hundreds * 100 + (rest?.value ?? 0),
      end: rest?.end ?? next,
      scale: rest === null && next === i + 2 ? 100 : 1,
    };
  }

  private below100(tokens: Token[], i: number, end: number): Words | null {
    if (i >= end) return null;
    const isEighty = tokens[i].norm === "quatre" && i + 1 < end &&
      /^vingts?$/.test(tokens[i + 1].norm);
    const base = isEighty ? 80 : this.tens.get(tokens[i].norm);
    if (base === undefined) return this.below20(tokens, i, end);
    const next = i + (isEighty ? 2 : 1);
    // « vingt et un », « soixante et onze ».
    const joined = next < end && tokens[next].norm === "et"
      ? this.below20(tokens, next + 1, end)
      : null;
    if (joined && (joined.value === 1 || (base === 60 && joined.value === 11))) {
      return { value: base + joined.value, end: joined.end, scale: 1 };
    }
    const added = this.below20(tokens, next, end);
    const limit = base === 60 || base === 80 ? 19 : 9;
    return added && added.value <= limit
      ? { value: base + added.value, end: added.end, scale: 1 }
      : { value: base, end: next, scale: 1 };
  }

  /** Nombre de 1 à 19 en lettres, « dix-sept » compris. */
  private below20(tokens: Token[], i: number, end: number): Words | null {
    const value = i < end ? this.numbers.get(tokens[i].norm) : undefined;
    if (value === undefined) return null;
    const more = value === 10 && i + 1 < end ? this.numbers.get(tokens[i + 1].norm) ?? 0 : 0;
    return more >= 7 && more <= 9
      ? { value: 10 + more, end: i + 2, scale: 1 }
      : { value, end: i + 1, scale: 1 };
  }

  /** Mesure (abrégée) ou contenant (au singulier) en `i`. */
  private unit(tokens: Token[], i: number, end: number): string | null {
    if (i >= end || isGlued(tokens[i + 1])) return null;
    const { text, norm } = tokens[i];
    if ([...text].some((c) => APOSTROPHES.has(c))) return null;
    return this.measures.get(norm) ??
      (this.containers.has(norm) ? text.toLowerCase().replace(/s$/, "") : null);
  }

  private collective(tokens: Token[], i: number, end: number): number | undefined {
    return i < end ? this.collectives.get(tokens[i].norm) : undefined;
  }

  isHalf(tokens: Token[], i: number, end: number): boolean {
    return i < end &&
      (this.half.has(tokens[i].norm) || tokens[i].text === "½" || tokens[i].text === "1/2");
  }

  isPartitive(tokens: Token[], i: number, end: number): boolean {
    return i < end && (tokens[i].norm === "de" || tokens[i].norm === "d");
  }

  private isAndHalf(tokens: Token[], i: number, end: number): boolean {
    return i + 1 < end && tokens[i].norm === "et" && this.isHalf(tokens, i + 1, end);
  }

  /** « et » de « vingt et un » ou de « un kilo et demi » : pas une coupure. */
  isInsideNumber(tokens: Token[], i: number): boolean {
    if (tokens[i].norm !== "et" || i === 0 || i + 1 >= tokens.length) return false;
    const previous = tokens[i - 1].norm;
    if (this.tens.has(previous) && /^(une?|onze)$/.test(tokens[i + 1].norm)) return true;
    if (!this.isHalf(tokens, i + 1, tokens.length) || isGlued(tokens[i + 2])) return false;
    return this.measures.has(previous) || this.containers.has(previous) ||
      this.collectives.has(previous) || i + 2 >= tokens.length ||
      this.isPartitive(tokens, i + 2, tokens.length);
  }

  /** Vrai pour une mesure (« l »), faux pour un contenant (« paquet »). */
  isMeasure(unit: string): boolean {
    return !this.containers.has(normalizeText(unit));
  }

  /** « 2 paquets », « 1 paquet », « 2 ou 3 kg » : contenant accordé. */
  format({ value, other, unit }: SpokenQuantity): string {
    const number = other === null
      ? formatNumber(value)
      : `${formatNumber(value)} ou ${formatNumber(other)}`;
    if (unit === null) return number;
    const isPlural = (other ?? value) >= 2 * ONE && !this.isMeasure(unit);
    return `${number} ${unit}${isPlural ? "s" : ""}`;
  }
}

export class SpokenEntrySplitter {
  private readonly quantities: QuantityReader;
  private readonly expressions: string[];
  private readonly fillers: Set<string>;
  private readonly connectors: Set<string>;
  private readonly prepositions: Set<string>;
  private readonly complements: Set<string>;
  private readonly blends: Set<string>;
  private readonly capacities: Set<string>;
  private readonly negations: Set<string>;
  /** Adjectifs, en formes au singulier (`stem`). */
  private readonly modifiers: string[][];
  private readonly titleNames: Set<string>;
  private readonly needs: string[][];
  private readonly verbs: string[][];
  private readonly verbPrefixes: string[][];
  private readonly verbSuffixes: string[][];
  private readonly headPhrases: string[][];
  private readonly closers: string[][];
  private readonly articles: string[][];
  private readonly cutArticles: string[][];

  constructor(
    private readonly classifier: Classifier = new Classifier(),
    rules: SpokenEntryRules = defaultRules,
  ) {
    this.quantities = new QuantityReader(rules);
    this.expressions = rules.expressions;
    this.fillers = new Set(rules.fillers);
    this.connectors = new Set(rules.connectors);
    this.prepositions = new Set(rules.prepositions);
    this.complements = new Set(rules.complements);
    this.blends = new Set(rules.blends);
    this.capacities = new Set(rules.capacities);
    this.negations = new Set(rules.negations);
    this.modifiers = phrases(rules.modifiers).map((p) => p.map((w) => singularize(w)));
    this.titleNames = new Set(rules.title_names);
    this.needs = phrases(rules.needs);
    this.verbs = phrases(rules.verbs);
    this.verbPrefixes = phrases(rules.verb_prefixes);
    this.verbSuffixes = phrases(rules.verb_suffixes);
    this.headPhrases = phrases([...rules.head_words, ...rules.closers]);
    this.closers = phrases(rules.closers);
    this.articles = phrases(rules.articles);
    this.cutArticles = phrases(rules.cut_articles);
  }

  /**
   * Phrase dictée → saisies, dans l'ordre dit. `knownLabels` : libellés des articles de la liste et de
   * ses suggestions, jamais coupés (« crème fraîche et ciboulette »).
   */
  split(text: string, knownLabels: string[] = []): string[] {
    const known = [...this.expressions, ...knownLabels]
      .map((label) => this.tokenize(label).flatMap((s) => s.tokens))
      // Un libellé réduit à une quantité (« deux kilos ») n'est pas un nom d'article.
      .filter((tokens) => tokens.length > 1 && !this.isNameless(tokens))
      .map((tokens) => tokens.map((t) => t.stem));
    const entries: Entry[] = [];
    for (const tokens of this.joinHesitations(this.tokenize(text))) {
      const covered = this.cover(tokens, known);
      for (const [start, end] of this.chunks(tokens, covered)) {
        const entry = this.entry(tokens, covered, start, end);
        if (entry) this.merge(entries, entry);
      }
    }
    return entries.map((e) => this.render(e));
  }

  /** Coupe le texte en morceaux sur la ponctuation, puis en mots. « 1,5 » et « 1.5 » restent entiers. */
  private tokenize(text: string): Segment[] {
    const chars = [...text];
    const segments: Segment[] = [];
    let tokens: Token[] = [];
    let word = "";
    let sep = " ";
    const endSegment = () => {
      if (tokens.length > 0) segments.push(this.withoutFillers(tokens));
      tokens = [];
    };
    const endWord = (nextSep: string) => {
      if (DASHES.has(word)) endSegment();
      else if (word !== "") tokens.push(this.token(word, sep, tokens.length === 0));
      word = "";
      sep = nextSep;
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

  private token(text: string, sep: string, isFirst: boolean): Token {
    const letters = normalizeText(text);
    const isElided = letters === "l" && [...text].some((c) => APOSTROPHES.has(c));
    const norm = isElided ? "l'" : letters;
    // « dés » n'est pas « des » ; « La Laitière » ou « Merci », en cours de phrase, sont des noms.
    const isName = (!isFirst && this.titleNames.has(norm) && isTitleCase(text)) ||
      (isAccented(text) && this.articles.some((a) => a.length === 1 && a[0] === norm));
    return {
      sep,
      text,
      norm: isName ? "" : norm,
      stem: letters === "" ? text : singularize(letters),
      key: keyOf(text),
      pause: false,
    };
  }

  /** Retire les hésitations ; le mot qui suit garde la trace de la pause. */
  private withoutFillers(tokens: Token[]): Segment {
    const kept: Token[] = [];
    let pause = false;
    for (const t of tokens) {
      if (this.fillers.has(t.norm)) {
        pause = true;
      } else {
        kept.push(pause ? { ...t, sep: " ", pause } : t);
        pause = false;
      }
    }
    return {
      tokens: kept,
      startsWithFiller: this.fillers.has(tokens[0].norm),
      endsWithFiller: this.fillers.has(tokens[tokens.length - 1].norm),
    };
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
      const open = pending.length > 0 && this.isArticle(pending, pending.length - 1);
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

  private isArticle(tokens: Token[], i: number): boolean {
    return phraseAt(this.articles, tokens, i, i + 1) > 0;
  }

  /** Début du nom après une quantité : « de », et « de la », « de l' » après une unité (« un kilo de la viande »). */
  private skipPartitive(
    tokens: Token[],
    covered: boolean[],
    i: number,
    end: number,
    quantity: SpokenQuantity | null,
  ): number {
    if (!this.quantities.isPartitive(tokens, i, end)) return i;
    const next = i + 1;
    const hasArticle = next < end && !covered[next] && /^l(a|')$/.test(tokens[next].norm);
    return hasArticle && quantity !== null && quantity.unit !== null ? next + 1 : next;
  }

  /** Vrai si le morceau n'a qu'une quantité ou des articles : il manque le nom de l'article. */
  private isNameless(tokens: Token[]): boolean {
    const none = tokens.map(() => false);
    const { start, quantity } = this.head(tokens, none, 0, tokens.length);
    const end = tokens.length;
    return this.skipPartitive(tokens, none, quantity?.end ?? start, end, quantity) >= end;
  }

  /** Mots pris dans une expression ou un libellé connu, comparés au singulier et sans accent. */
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

  /**
   * Longueur de la formule d'appel en `i` ; 0 sinon. Besoin (« il me faut ») ou verbe, avec ce qui
   * l'entoure (« tu peux m'ajouter », « achète-moi »), l'un après l'autre (« il faut que j'achète »).
   * Suivie de « pas », ce n'est pas une demande (« faut pas de lait ») ; « faut pas mal de lait » en est une.
   */
  private openerAt(tokens: Token[], i: number, end = tokens.length): number {
    let stop = i;
    while (true) {
      let next = stop + phraseAt(this.needs, tokens, stop, end);
      if (next === stop) {
        for (let n = 0; n < MAX_VERB_PREFIXES; n++) {
          const prefix = phraseAt(this.verbPrefixes, tokens, next, end);
          if (prefix === 0) break;
          next += prefix;
        }
        const verb = phraseAt(this.verbs, tokens, next, end);
        if (verb === 0) return this.isNegation(tokens, stop, end) ? 0 : stop - i;
        next += verb;
        next += phraseAt(this.verbSuffixes, tokens, next, end);
      }
      stop = next;
    }
  }

  /** « pas » en `i`, sauf dans un article (« pas mal de »). */
  private isNegation(tokens: Token[], i: number, end: number): boolean {
    return i < end && this.negations.has(tokens[i].norm) &&
      phraseAt(this.articles, tokens, i, end) === 0;
  }

  /** Bornes des articles d'un morceau : sur « et », « puis », une nouvelle formule d'appel, ou un article. */
  private chunks(tokens: Token[], covered: boolean[]): [number, number][] {
    const result: [number, number][] = [];
    let start = 0;
    let i = 0;
    while (i < tokens.length) {
      if (!covered[i] && this.connectors.has(tokens[i].norm)) {
        if (!this.quantities.isInsideNumber(tokens, i)) {
          result.push([start, i]);
          start = i + 1;
        }
        i += 1;
        continue;
      }
      const opener = covered[i] ? 0 : this.openerAt(tokens, i);
      const opens = opener > 0 && this.canOpen(tokens, i);
      // Jamais de coupe à l'intérieur d'une expression connue.
      const inside = covered[i] && i > 0 && covered[i - 1];
      if (i > start && !inside && (opens || this.startsItem(tokens, covered, start, i))) {
        result.push([start, i]);
        start = i;
      }
      // Une formule qui n'ouvre rien reste entière : « du pain que tu mets au four ».
      i += Math.max(opener, 1);
    }
    result.push([start, tokens.length]);
    return result;
  }

  /**
   * Vrai si la formule en `i`, en cours de morceau, est une nouvelle demande. Faux après un article (« du
   * mets chinois ») ou une préposition (« du lait à prendre »), et pour « que… ».
   */
  private canOpen(tokens: Token[], i: number): boolean {
    return i > 0 && !this.isArticle(tokens, i - 1) && !this.prepositions.has(tokens[i - 1].norm) &&
      !this.prepositions.has(tokens[i].norm);
  }

  /** Fin de la quantité ou de l'article qui peut ouvrir un article de la liste en `i` ; `i` sinon. */
  private marker(tokens: Token[], covered: boolean[], i: number): number {
    if (covered[i]) return i;
    return this.quantities.read(tokens, i, tokens.length)?.end ??
      i + phraseAt(this.cutArticles, tokens, i);
  }

  /**
   * Sans virgule ni « et » (« du lait du pain des œufs ») : coupe devant un article, une quantité ou
   * après une hésitation, si le dictionnaire reconnaît un produit des deux côtés.
   */
  private startsItem(tokens: Token[], covered: boolean[], start: number, i: number): boolean {
    const after = this.marker(tokens, covered, i);
    if (this.prepositions.has(tokens[i - 1].norm)) return false;
    if (after === i && !tokens[i].pause && !this.followsQuantity(tokens, covered, start, i)) {
      return false;
    }
    const quantity = this.quantities.read(tokens, i, tokens.length);
    const name = this.skipPartitive(tokens, covered, after, tokens.length, quantity);
    if (name >= tokens.length || this.complements.has(tokens[name].stem)) return false;
    if (quantity) {
      // « pizza quatre fromages », « jus trois fruits » : un mélange, pas un second article.
      if (name === after && this.blends.has(tokens[name].stem)) return false;
      // « du lait deux litres du pain », « … de la crème » : la quantité va avec ce qui précède.
      if (this.marker(tokens, covered, after) > after) return false;
      if (this.isAfterName(tokens, covered, start, i)) return false;
    }
    // « frites, euh, surgelées » : après une simple pause, un modificateur seul n'est pas un article.
    if (after === i && this.classifier.classify(tokens[i].text).match === "override") return false;
    const end = this.nameEnd(tokens, covered, name);
    // Le côté droit d'abord : il est court, le gauche peut être toute la phrase.
    return this.isProduct(tokens.slice(name, end)) && this.isProduct(tokens.slice(start, i));
  }

  /** Fin des adjectifs qui commencent en `i` (« surgelées », « demi-écrémé bio ») ; `i` sinon. */
  private modifiersEnd(tokens: Token[], covered: boolean[], i: number): number {
    let end = i;
    while (end < tokens.length && !covered[end]) {
      const words = this.modifiers.find((p) => p.every((w, k) => tokens[end + k]?.stem === w));
      if (words === undefined) break;
      end += words.length;
    }
    return end;
  }

  /** Fin du nom qui commence en `name` : mot de liaison, pause ou marqueur suivant. */
  private nameEnd(tokens: Token[], covered: boolean[], name: number): number {
    let end = name + 1;
    while (
      end < tokens.length && !this.connectors.has(tokens[end].norm) && !tokens[end].pause &&
      this.marker(tokens, covered, end) === end
    ) end++;
    return end;
  }

  /**
   * « pommes 1 kg poires 2 kg » : vrai si le morceau commence par un nom et si, à partir de la quantité en `i`,
   * chaque quantité est dite après son nom. « pommes 1 kg poires » : faux, rien ne le montre. Un adjectif juste
   * après la quantité le montre (« lait 2 l écrémé »).
   */
  private isAfterName(tokens: Token[], covered: boolean[], start: number, i: number): boolean {
    if (this.head(tokens, covered, start, i).quantity !== null) return false;
    let at = i;
    while (at < tokens.length) {
      const quantity = covered[at] ? null : this.quantities.read(tokens, at, tokens.length);
      if (quantity === null || quantity.unit === null) return false;
      const next = quantity.end;
      if (
        next >= tokens.length || this.connectors.has(tokens[next].norm) ||
        phraseAt(this.closers, tokens, next) > 0 || this.marker(tokens, covered, next) > next ||
        this.modifiersEnd(tokens, covered, next) > next
      ) return true;
      if (this.quantities.isPartitive(tokens, next, tokens.length)) return false;
      at = this.nameEnd(tokens, covered, next);
    }
    return false;
  }

  /**
   * « poires » de « pommes 1 kg poires 2 kg » : vrai juste après une quantité dite après son nom, et après
   * l'adjectif qui la suit (« pommes 1 kg bio poires »).
   */
  private followsQuantity(tokens: Token[], covered: boolean[], start: number, i: number): boolean {
    for (let k = Math.max(start + 1, i - MAX_TRAILING_WORDS); k < i; k++) {
      const quantity = this.quantities.read(tokens, k, tokens.length);
      if (quantity !== null && this.modifiersEnd(tokens, covered, quantity.end) === i) {
        return this.isAfterName(tokens, covered, start, k);
      }
    }
    return false;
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
    // Après un article vient un nom : « du mets chinois », « des merci ».
    let afterArticle = false;
    while (start < end && !covered[start]) {
      if (!afterArticle) {
        const phrase = this.openerAt(tokens, start, end) ||
          phraseAt(this.headPhrases, tokens, start, end);
        if (phrase > 0) {
          start += phrase;
          continue;
        }
      }
      const quantity = this.quantities.read(tokens, start, end);
      if (quantity) return { start, quantity };
      const article = phraseAt(this.articles, tokens, start, end);
      if (article === 0) break;
      start += article;
      afterArticle = true;
    }
    return { start, quantity: null };
  }

  private entry(tokens: Token[], covered: boolean[], from: number, to: number): Entry | null {
    const end = this.withoutClosers(tokens, covered, from, to);
    const { start, quantity } = this.head(tokens, covered, from, end);
    if (start >= end) return null;
    const named = (words: Token[], q: SpokenQuantity | null): Entry => ({
      key: words.map((t) => t.key).join(" "),
      label: join(words),
      quantity: q,
    });
    if (quantity === null) {
      const trailing = this.trailingQuantity(tokens, covered, start, end);
      if (trailing === null) return named(tokens.slice(start, end), null);
      // « lait 2 l écrémé » : l'adjectif rejoint le nom.
      const modifiers = tokens.slice(trailing.quantity.end, end);
      return named([...tokens.slice(start, trailing.start), ...modifiers], trailing.quantity);
    }
    const name = this.skipPartitive(tokens, covered, quantity.end, end, quantity);
    // Une quantité sans nom (« deux kilos ») reste telle quelle : rien n'est perdu.
    return name >= end
      ? named(tokens.slice(start, end), null)
      : named(tokens.slice(name, end), quantity);
  }

  /** Fin du morceau sans ses formules de fin (« à la liste s'il te plaît merci »). */
  private withoutClosers(tokens: Token[], covered: boolean[], from: number, to: number): number {
    let end = to;
    while (true) {
      const closer = this.closers.find((p) => {
        const i = end - p.length;
        return i >= from && !covered[i] && matches(p, tokens, i, end) &&
          !(i > from && this.isArticle(tokens, i - 1));
      });
      if (closer === undefined) return end;
      end -= closer.length;
    }
  }

  /**
   * « lait deux litres », « pommes 2 kg », « riz un paquet », « lait 2 l écrémé » : quantité avec unité, dite
   * après le nom, seulement suivie d'adjectifs.
   * « sacs poubelle 50 litres » : une contenance, qui reste dans le nom.
   */
  private trailingQuantity(
    tokens: Token[],
    covered: boolean[],
    start: number,
    end: number,
  ): { start: number; quantity: SpokenQuantity } | null {
    for (let i = Math.max(start + 1, end - MAX_TRAILING_WORDS); i < end; i++) {
      if (covered[i] || this.prepositions.has(tokens[i - 1].norm)) continue;
      const quantity = this.quantities.read(tokens, i, end, true);
      if (quantity === null || quantity.unit === null) continue;
      if (this.modifiersEnd(tokens, covered, quantity.end) === end) {
        const isCapacity = this.quantities.isMeasure(quantity.unit) &&
          tokens.slice(start, i).some((t) => this.capacities.has(t.stem));
        return isCapacity ? null : { start: i, quantity };
      }
    }
    return null;
  }

  /** Même article dit deux fois : une seule saisie. Même unité : les quantités s'ajoutent. */
  private merge(entries: Entry[], entry: Entry): void {
    for (const [i, existing] of entries.entries()) {
      if (existing.key !== entry.key) continue;
      const a = existing.quantity;
      const b = entry.quantity;
      if (b === null) return;
      if (a === null) {
        // « du pain et deux pains » : le libellé suit la quantité.
        entries[i] = entry;
        return;
      }
      // Unités différentes ou « 2 ou 3 » : les deux saisies sont gardées.
      if (a.unit !== b.unit || a.other !== null || b.other !== null) continue;
      entries[i] = { ...existing, quantity: { ...a, value: a.value + b.value } };
      return;
    }
    entries.push(entry);
  }

  /** Saisie telle qu'on la taperait. « 2 ou 3 » suit le libellé : en tête, la saisie rapide lirait « 2 ». */
  private render({ label, quantity }: Entry): string {
    if (quantity === null) return label;
    const text = this.quantities.format(quantity);
    return quantity.other === null ? `${text} ${label}` : `${label} ${text}`;
  }
}

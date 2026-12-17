// Temps d'une recette et rappel « à lancer la veille » (#225) : référence des règles partagées par iOS et Android.
// Mêmes noms sur les deux plateformes : `RecipeDuration` (minutes, text, spoken), `RecipeTimes`, `RecipeStart`.

/** Plafond de lecture : 100 h, comme `menus.recipe_minutes` en base. */
export const MAX_MINUTES = 6000;
/** Seuil du rappel : un total d'au moins 8 h se lance un jour avant. */
export const START_THRESHOLD_MINUTES = 8 * 60;
/** Heure du rappel, la veille (heure locale). */
export const REMINDER_HOUR = 18;
/** Nombre de rappels programmés au plus (iOS garde 64 notifications en attente par app). */
export const MAX_REMINDERS = 20;

/**
 * Secondes d'une durée ISO 8601 `PT…H…M…S`, au millième : 1.1 × 3600 vaut 3960,0000000000005 en virgule flottante, et
 * l'arrondi supérieur donnerait une seconde ou une minute de trop. `null` si la valeur manque, est illisible ou dépasse
 * 100 h.
 */
export function seconds(iso: string | null | undefined): number | null {
  if (typeof iso !== "string" || !iso.startsWith("PT")) return null;
  let total = 0;
  let number = "";
  let units = 0;
  for (const c of iso.slice(2)) {
    if ((c >= "0" && c <= "9") || c === ".") {
      number += c;
      continue;
    }
    if (!/^[0-9]*\.?[0-9]+$|^[0-9]+\.?$/.test(number)) return null;
    const value = Number(number);
    if (c === "H") total += value * 3600;
    else if (c === "M") total += value * 60;
    else if (c === "S") total += value;
    else return null;
    number = "";
    units++;
  }
  if (units === 0 || number !== "" || total > MAX_MINUTES * 60) return null;
  return Math.round(total * 1000) / 1000;
}

/**
 * Minutes d'une durée, arrondies à la minute supérieure. Lecture tolérante (secondes et décimales des recettes
 * antérieures à #225). `PT0M` vaut 0 (plat sans cuisson).
 */
export function minutes(iso: string | null | undefined): number | null {
  const s = seconds(iso);
  return s === null ? null : Math.ceil(s / 60);
}

/** « 35 min », « 1 h », « 1 h 05 ». */
export function text(m: number): string {
  if (m < 60) return `${m} min`;
  const rest = m % 60;
  return rest === 0
    ? `${Math.floor(m / 60)} h`
    : `${Math.floor(m / 60)} h ${String(rest).padStart(2, "0")}`;
}

/** Pour le lecteur d'écran : « 35 minutes », « 1 heure 5 minutes ». */
export function spoken(m: number): string {
  const hours = Math.floor(m / 60);
  const rest = m % 60;
  const parts: string[] = [];
  if (hours > 0) parts.push(`${hours} heure${hours > 1 ? "s" : ""}`);
  if (rest > 0 || hours === 0) parts.push(`${rest} minute${rest > 1 ? "s" : ""}`);
  return parts.join(" ");
}

export interface RecipeTimesInput {
  prepTime?: string | null;
  cookTime?: string | null;
  totalTime?: string | null;
}

export interface RecipeTimes {
  /** Préparation ; `null` si absente ou nulle. */
  prepMinutes: number | null;
  /** Cuisson ; 0 = sans cuisson ; `null` si absente. */
  cookMinutes: number | null;
  /** Avant de passer à table : `totalTime`, sinon préparation + cuisson ; `null` sans aucun temps. */
  totalMinutes: number | null;
  /** Attente (repos, marinade…) = total − préparation − cuisson, seulement si les trois sont connus ; `null` sinon. */
  waitMinutes: number | null;
  /** Temps passé à cuisiner (écran de fin) = préparation + cuisson ; `null` s'il est nul. */
  activeMinutes: number | null;
  /** Jours d'avance pour lancer la recette ; `null` sous 8 h. */
  startDaysBefore: number | null;
}

/** Les temps d'une recette, lus de son JSON. Un `totalTime` plus court que préparation + cuisson est ignoré. */
export function recipeTimes(input: RecipeTimesInput): RecipeTimes {
  const prep = minutes(input.prepTime);
  const prepMinutes = prep === 0 ? null : prep;
  const cookMinutes = minutes(input.cookTime);
  const sum = prepMinutes === null && cookMinutes === null
    ? null
    : (prepMinutes ?? 0) + (cookMinutes ?? 0);
  const given = minutes(input.totalTime);
  const totalMinutes = given !== null && given > 0 && given >= (sum ?? 0)
    ? given
    : sum !== null && sum > 0
    ? sum
    : null;
  const wait = totalMinutes !== null && prepMinutes !== null && cookMinutes !== null
    ? totalMinutes - prepMinutes - cookMinutes
    : 0;
  return {
    prepMinutes,
    cookMinutes,
    totalMinutes,
    waitMinutes: wait > 0 ? wait : null,
    activeMinutes: sum !== null && sum > 0 ? sum : null,
    startDaysBefore: startDaysBefore(totalMinutes),
  };
}

/**
 * Jours d'avance : 1 (la veille) de 8 h à 26 h, soit un lancement la veille à 18 h pour un repas vers 20 h le
 * lendemain ; un jour de plus par tranche de 24 h au-delà. `null` sous 8 h.
 */
export function startDaysBefore(totalMinutes: number | null): number | null {
  if (totalMinutes === null || totalMinutes < START_THRESHOLD_MINUTES) return null;
  return 1 + Math.max(0, Math.ceil((totalMinutes - 26 * 60) / (24 * 60)));
}

/** Puce de la carte et de la fiche : « À lancer la veille », « À lancer l'avant-veille », « À lancer 3 jours avant ». */
export function startLabel(days: number): string {
  if (days <= 1) return "À lancer la veille";
  if (days === 2) return "À lancer l'avant-veille";
  return `À lancer ${days} jours avant`;
}

const WEEKDAYS = ["dimanche", "lundi", "mardi", "mercredi", "jeudi", "vendredi", "samedi"];

/** Jour civil `YYYY-MM-DD` décalé de `delta` jours, sans fuseau. */
export function addDays(date: string, delta: number): string {
  const d = new Date(`${date}T00:00:00Z`);
  d.setUTCDate(d.getUTCDate() + delta);
  return d.toISOString().slice(0, 10);
}

/** « demain » si le repas est le lendemain de `from`, sinon le jour de la semaine (« jeudi »). */
export function mealDayText(from: string, meal: string): string {
  if (addDays(from, 1) === meal) return "demain";
  return WEEKDAYS[new Date(`${meal}T00:00:00Z`).getUTCDay()];
}

export interface StartEntry extends RecipeTimesInput {
  entryId: string;
  /** Jour du repas, `YYYY-MM-DD`. */
  date: string;
  name: string;
}

export interface StartNotice {
  entryId: string;
  /** Jour où lancer la recette, `YYYY-MM-DD`. */
  startDate: string;
  /** Bandeau de l'accueil et de la vue jour : « Pour demain : Bœuf mariné, à lancer ce soir ». */
  banner: string;
  /** Corps de la notification : « À lancer ce soir, pour demain : 12 h 35 avant de passer à table ». */
  body: string;
}

function notice(e: StartEntry): StartNotice | null {
  const times = recipeTimes(e);
  if (times.startDaysBefore === null || times.totalMinutes === null) return null;
  const startDate = addDays(e.date, -times.startDaysBefore);
  const day = mealDayText(startDate, e.date);
  return {
    entryId: e.entryId,
    startDate,
    banner: `Pour ${day} : ${e.name}, à lancer ce soir`,
    body: `À lancer ce soir, pour ${day} : ${text(times.totalMinutes)} avant de passer à table`,
  };
}

/** Plats à lancer aujourd'hui (`today`), dans l'ordre reçu (jour puis position du plat). */
export function startsToday(input: { today: string; entries: StartEntry[] }): StartNotice[] {
  return input.entries.map(notice).filter((n): n is StartNotice => n?.startDate === input.today);
}

export interface StartReminder extends StartNotice {
  /** Identifiant de la notification locale. */
  id: string;
  /** Déclenchement, heure locale `YYYY-MM-DDTHH:MM`. */
  fireAt: string;
  /** Titre : le nom du plat. */
  title: string;
}

/**
 * Rappels à programmer : un par plat à lancer d'avance, à 18 h le jour du lancement, seulement s'il est encore à
 * venir (`now`, heure locale `YYYY-MM-DDTHH:MM`). Triés par déclenchement puis ordre reçu ; au plus 20.
 */
export function startReminders(input: { now: string; entries: StartEntry[] }): StartReminder[] {
  const hour = `T${String(REMINDER_HOUR).padStart(2, "0")}:00`;
  return input.entries
    .map((e, index) => ({ e, index, n: notice(e) }))
    .filter((x): x is { e: StartEntry; index: number; n: StartNotice } => x.n !== null)
    .map((x) => ({
      index: x.index,
      reminder: {
        ...x.n,
        id: `recipe-start-${x.e.entryId}`,
        fireAt: `${x.n.startDate}${hour}`,
        title: x.e.name,
      },
    }))
    .filter((x) => x.reminder.fireAt > input.now)
    .sort((a, b) =>
      a.reminder.fireAt === b.reminder.fireAt
        ? a.index - b.index
        : a.reminder.fireAt < b.reminder.fireAt
        ? -1
        : 1
    )
    .slice(0, MAX_REMINDERS)
    .map((x) => x.reminder);
}

/** Vecteur `durationText` : texte affiché et texte lu. */
export function durationText(input: { iso: string | null }) {
  const m = minutes(input.iso);
  return { minutes: m, text: m === null ? null : text(m), spoken: m === null ? null : spoken(m) };
}

/** Vecteur `recipeTimes` : temps calculés et puce de lancement. */
export function recipeTimesVector(input: RecipeTimesInput) {
  const t = recipeTimes(input);
  return { ...t, startLabel: t.startDaysBefore === null ? null : startLabel(t.startDaysBefore) };
}

// Minuteur d'une étape (#229) : `RecipeStepDuration`.

/** Espace horizontale, fines et insécables comprises : le `\h` des deux apps. */
const H = "[\\t\\p{Zs}]";
/** Nombre collé à l'unité d'avant : « 1h30min » se lit « 1h 30min ». */
const GLUED = new RegExp(`([0-9]${H}*(?:h|min))(?=[0-9])`, "gu");
const TOKEN = new RegExp(
  `(?<![\\p{L}\\p{N}.,+−\\-])([0-9]+)${H}*(heures?|h|minutes?|mins?|secondes?|secs?|s)(?![\\p{L}\\p{N}])`,
  "gu",
);
/** Avant la durée : fourchette (« 5 à »), heure d'horloge (« à », « vers »), durée en lettres (« une heure et »). */
const MISLEADING_PREFIX = new RegExp(
  `(?:[0-9]${H}*(?:à|a|et|ou|[-–—−/])|(?:^|[^\\p{L}])(?:à|vers)|\\p{L}${H}*(?:heures?|minutes?)(?:${H}*et)?)${H}*$`,
  "u",
);
/** Ce qui fait d'un nombre une température ou une quantité, pas une durée. */
const QUANTITY = "(?:[°º%×]|(?:x|fois|kg|g|mg|grammes?|ml|cl|dl|l|cm|mm|degr[ée]s?|c|f)(?!\\p{L}))";
const NOT_QUANTITY =
  `(?![0-9]+(?:[.,][0-9]+)?(?:${H}*(?:à|a|ou|[-–—−/])${H}*[0-9]+)?${H}*${QUANTITY})`;
/** Minutes en lettres : « 1 heure trente ». */
const MINUTE_WORDS = "cinq|dix|quinze|vingt|trente|quarante|cinquante";
const NUMBER_WORDS =
  `deux|trois|quatre|six|sept|huit|neuf|onze|douze|treize|quatorze|seize|soixante|${MINUTE_WORDS}`;
/** « 30 » de « 1 h 30 » : deux chiffres, au plus 59, sans unité étrangère derrière. */
const TRAILING_PART = new RegExp(
  `^${H}*([0-5][0-9])(?![\\p{L}\\p{N}])(?![.,][0-9])(?!${H}*(?:[/½¼¾]|${QUANTITY}))`,
  "u",
);
/** Après la durée, ce qui la prolonge ou en fait une fourchette. */
const UNREAD_SUFFIX = new RegExp(
  "^(?:" + [
    // « 1 h 5 », « 10 min - 15 », « 1 h et 30 »
    `${H}*(?:[0-9½¼¾⅓⅔⅛]|[-–—−/+]${H}*[0-9]|et${H}*[0-9½¼¾])`,
    // « 1 h. 30 », mais pas « 10 min. 30 g de beurre »
    `${H}*\\.${H}*${NOT_QUANTITY}(?:[0-5][0-9](?![0-9])|[0-9]/[0-9]|[½¼¾⅓⅔⅛])`,
    // « 10 min (15 au four) »
    `(?:${H}*\\.)?${H}*\\(${H}*(?:[-–—−/+]${H}*)?${NOT_QUANTITY}[0-9]`,
    // « 10 min à 12 », « 10 min (ou 15) », mais pas « 45 min à 180 °C »
    `(?:${H}*[.,(])*${H}*(?:(?:jusqu['’])?à|a|ou|voire|puis)${H}*(?:${NOT_QUANTITY}[0-9½¼¾]|(?:${NUMBER_WORDS})(?!\\p{L}))`,
    // « 1 heure trente », « 1 h et demie »
    `(?:${H}*\\.)?${H}*(?:et${H}*)?(?:${MINUTE_WORDS}|moins|demie?|(?:un${H}+)?quart|trois(?:${H}|-)+quarts)(?!\\p{L})`,
  ].join("|") + ")",
  "u",
);
const UNITS = "HMS";
const STRUCTURED =
  /^PT(?:[0-9]+(?:\.[0-9]+)?H)?(?:[0-9]+(?:\.[0-9]+)?M)?(?:[0-9]+(?:\.[0-9]+)?S)?$/;

/**
 * Durée du minuteur d'une étape, en secondes. `timeRequired` positif prime, sinon une seule durée explicite du texte :
 * « 45 min », « 1 h 20 min », « 1 h 30 », « 1 min 30 ». `null` (coche seule) dès qu'un doute subsiste : un minuteur
 * absent vaut mieux qu'un minuteur faux.
 */
export function stepDuration(
  input: { timeRequired?: string | null; text: string },
): number | null {
  const explicit = STRUCTURED.test(input.timeRequired ?? "") ? seconds(input.timeRequired) : null;
  if (explicit !== null && explicit > 0) return Math.ceil(explicit);
  const text = input.text.toLowerCase().replace(GLUED, "$1 ");
  const tokens = [...text.matchAll(TOKEN)];
  if (tokens.length === 0 || MISLEADING_PREFIX.test(text.slice(0, tokens[0].index))) return null;
  let iso = "PT";
  let unit = -1;
  let end = tokens[0].index;
  for (const token of tokens) {
    const next = UNITS.indexOf(token[2][0].toUpperCase());
    if (next <= unit || text.slice(end, token.index).trim() !== "") return null;
    iso += token[1] + UNITS[next];
    unit = next;
    end = token.index + token[0].length;
  }
  const part = unit < 2 ? TRAILING_PART.exec(text.slice(end)) : null;
  if (part) {
    iso += part[1] + UNITS[unit + 1];
    end += part[0].length;
  }
  if (UNREAD_SUFFIX.test(text.slice(end))) return null;
  return seconds(iso) || null;
}

// Carte « agent » des Menus vides (#385) : référence des règles et des textes, communs à iOS et Android.

type Rights = { id: string; writable: boolean };
export type Agent = {
  client_id: string;
  name: string | null;
  kind: "oauth" | "token";
  calendars: Rights[];
};
type CardInput = {
  /** Champ `agents` de `snapshot` ; `null` : absent (ancien serveur, ancien cache), donc inconnu. */
  agents: Agent[] | null;
  /** Calendrier choisi ; `null` : aucun. */
  calendar: { id: string; role: string } | null;
  /** Calendrier de chaque plat de l'instantané, toutes dates confondues. */
  entries: string[];
};
export type Card = {
  state: "connect" | "ask" | "readOnly";
  title: string;
  text: string;
  button: string;
  /** Agent auquel le bouton donne l'écriture ; `null` : le bouton n'en donne pas. */
  grantClientId: string | null;
};

/** Les droits d'un jeton sont fixés à sa création. */
const TOKEN_TEXT = "Les droits d’un jeton ne changent pas. Créez-en un autre, avec l’écriture.";

const nameOf = (agent: Agent) => agent.name?.trim() || "Votre agent";

export function card({ agents, calendar, entries }: CardInput): Card | null {
  if (!calendar || !["owner", "editor"].includes(calendar.role)) return null;
  if (!agents || entries.includes(calendar.id)) return null;
  if (agents.length === 0) {
    return {
      state: "connect",
      title: "Vos menus, préparés par votre agent IA",
      text:
        "Demandez vos repas à Claude, Grok ou ChatGPT. L’agent choisit les recettes et les pose ici, jour par jour.",
      button: "Connecter un agent",
      grantClientId: null,
    };
  }
  const rights = (agent: Agent) => agent.calendars.find((it) => it.id === calendar.id);
  const writers = agents.filter((agent) => rights(agent)?.writable);
  if (writers.length > 0) {
    const one = writers.length === 1;
    return {
      state: "ask",
      title: one
        ? `${nameOf(writers[0])} peut remplir ce calendrier`
        : "Vos agents peuvent remplir ce calendrier",
      text: one
        ? "Demandez-lui vos repas, ils arriveront ici."
        : "Demandez vos repas à l’un d’eux, ils arriveront ici.",
      button: "Copier la demande",
      grantClientId: null,
    };
  }
  if (agents.length > 1) {
    return {
      state: "readOnly",
      title: "Vos agents ne peuvent pas encore ajouter de plats",
      text: agents.every((agent) => agent.kind === "token")
        ? TOKEN_TEXT
        : "Donnez l’écriture à l’un de vos agents en le connectant de nouveau.",
      button: "Voir mes agents",
      grantClientId: null,
    };
  }
  const [agent] = agents;
  const title = `${nameOf(agent)} ne peut pas encore ajouter de plats`;
  if (agent.kind === "token") {
    return {
      state: "readOnly",
      title,
      text: TOKEN_TEXT,
      button: "Voir mes agents",
      grantClientId: null,
    };
  }
  return {
    state: "readOnly",
    title,
    text: rights(agent)
      ? "Il lit ce calendrier, sans pouvoir le modifier. Vous pouvez lui en donner le droit ici."
      : "Il n’a pas accès à ce calendrier. Vous pouvez le lui donner ici.",
    button: "Autoriser l’écriture",
    grantClientId: agent.client_id,
  };
}

/** Droits à envoyer avec `agent_grant`, qui remplace tous ceux de l'agent : les siens, plus l'écriture ici. */
export function grantCalendars(
  { agent, calendarId }: { agent: Agent; calendarId: string },
): Rights[] {
  return [...agent.calendars.filter((it) => it.id !== calendarId), {
    id: calendarId,
    writable: true,
  }];
}

const DAY = 86_400_000;
const monday = (day: string) => {
  const date = new Date(`${day}T00:00:00Z`);
  return new Date(date.getTime() - ((date.getUTCDay() + 6) % 7) * DAY).toISOString().slice(0, 10);
};

/**
 * Premiers plats reçus : lundi de la semaine à montrer, ou `null` pour ne pas bouger. Seulement si ce calendrier était
 * connu et vide, si la semaine en cours est affichée et si elle reste vide.
 */
export function firstMealWeek(
  { wasEmpty, dates, shownWeek, today }: {
    wasEmpty: boolean;
    dates: string[];
    shownWeek: string;
    today: string;
  },
): string | null {
  if (!wasEmpty || shownWeek !== monday(today)) return null;
  if (dates.some((date) => monday(date) === shownWeek)) return null;
  const next = dates.filter((date) => date > today).sort()[0];
  return next ? monday(next) : null;
}

// Page de consentement OAuth des agents (#158) : délai du récepteur 127.0.0.1 des clients Codex et reprise de session.
// Cas réel du 7 décembre 2026 : Codex a fermé son récepteur 300 s après le lancement (07:17:43 → 07:22:43) pendant
// que l'utilisateur attendait encore son code e-mail ; le retour est tombé sur une page morte.
//   deno test --allow-read scripts/oauth_flow_test.ts
import { assert, assertEquals } from "jsr:@std/assert@1";

await import("../site/oauth/flow.js");
// deno-lint-ignore no-explicit-any
const flow = (globalThis as any).ParcoursesOAuthFlow;

class MemoryStorage {
  data = new Map<string, string>();
  get length() {
    return this.data.size;
  }
  key(i: number) {
    return [...this.data.keys()][i] ?? null;
  }
  getItem(k: string) {
    return this.data.get(k) ?? null;
  }
  setItem(k: string, v: string) {
    this.data.set(k, v);
  }
  removeItem(k: string) {
    this.data.delete(k);
  }
}

const codex = "http://127.0.0.1:51832/callback/-kFcw2AWzQKu";
const claude = "https://claude.ai/api/mcp/auth_callback";

Deno.test("Retour loopback : reconnu, HTTPS sans délai, autres schémas refusés", () => {
  assert(flow.isLoopback(codex));
  assert(flow.isLoopback("http://localhost:4000/cb"));
  assert(flow.isLoopback("http://[::1]:4000/cb"));
  assert(!flow.isLoopback(claude));
  assert(!flow.isLoopback("http://example.com:4000/cb"));
  assert(flow.isAllowedRedirect(codex) && flow.isAllowedRedirect(claude));
  assert(!flow.isAllowedRedirect("http://example.com/cb"));
  assert(!flow.isAllowedRedirect("javascript:alert(1)"));
  assert(!flow.isAllowedRedirect("pas une url"));
  assertEquals(flow.loopbackRemainingMs(claude, 0, 10 * 60000), null);
  assertEquals(flow.redirectHost(codex), "127.0.0.1:51832");
  assertEquals(flow.redirectHost(claude), "claude.ai");
});

Deno.test("Délai Codex : expiré avant les 300 s du client", () => {
  const start = Date.UTC(2026, 11, 7, 7, 17, 43);
  assert(flow.loopbackRemainingMs(codex, start, start + 60000) > 0);
  assert(flow.LOOPBACK_WINDOW_MS < 300000);
  assertEquals(flow.loopbackRemainingMs(codex, start, start + 300000), 0);
  // Retour de l'utilisateur à 07:24:56 : la page doit l'arrêter au lieu de rediriger.
  assertEquals(
    flow.loopbackRemainingMs(codex, start, Date.UTC(2026, 11, 7, 7, 24, 56)),
    0,
  );
  assertEquals(flow.formatRemaining(65000), "1:05");
});

Deno.test("Compteur : stable au rechargement, anciens compteurs purgés", () => {
  const s = new MemoryStorage();
  assertEquals(flow.authorizationStart(s, "a1", 1000), 1000);
  assertEquals(flow.authorizationStart(s, "a1", 5000), 1000);
  assertEquals(flow.authorizationStart(s, "a2", 5000), 5000);
  flow.authorizationStart(s, "a3", 5000 + 3 * flow.LOOPBACK_WINDOW_MS);
  assertEquals(
    [...s.data.keys()].filter((k) => k.includes(".start.")).length,
    1,
  );
  const broken = {
    length: 0,
    key: () => null,
    getItem: () => {
      throw new Error("bloqué");
    },
    setItem: () => {},
    removeItem: () => {},
  };
  assertEquals(flow.authorizationStart(broken, "a4", 7000), 7000);
});

Deno.test("Session : jeton de rafraîchissement seul, 30 min au plus, effaçable", () => {
  const s = new MemoryStorage();
  flow.saveSession(s, {
    access_token: "acces",
    refresh_token: "rafraichi",
    user: { email: "a@b.c" },
  }, 1000);
  assert(
    !s.getItem(flow.SESSION_KEY)!.includes("acces"),
    "jeton d'accès stocké",
  );
  assertEquals(flow.loadSession(s, 2000), {
    refresh_token: "rafraichi",
    email: "a@b.c",
    saved_at: 1000,
  });
  assertEquals(flow.loadSession(s, 1000 + flow.SESSION_MAX_AGE_MS), null);
  assertEquals(s.getItem(flow.SESSION_KEY), null, "session périmée effacée");
  flow.saveSession(s, { refresh_token: "r" }, 1000);
  flow.clearSession(s);
  assertEquals(flow.loadSession(s, 1000), null);
  s.setItem(flow.SESSION_KEY, "{corrompu");
  assertEquals(flow.loadSession(s, 1000), null);
});

Deno.test("Droits d’un calendrier : lecture seule par défaut, écriture jamais proposée à un lecteur", () => {
  const values = (role?: string) =>
    flow.calendarRights(role).map((r: { value: string }) => r.value);
  assertEquals(values("owner"), ["read", "write"]);
  assertEquals(values("editor"), ["read", "write"]);
  assertEquals(values("viewer"), ["read"]);
  assertEquals(values(undefined), ["read"], "rôle absent : lecture seule");
  assertEquals(values("admin"), ["read"], "rôle inconnu : lecture seule");
  assertEquals(
    flow.calendarRights("owner")[1].effect,
    "L’assistant pourra consulter, ajouter, modifier et supprimer des menus.",
  );
  assertEquals(
    flow.calendarRights("viewer")[0].effect,
    "L’assistant pourra seulement consulter les menus.",
  );
});

Deno.test("Pré-cochage : le calendrier unique seulement, jamais parmi plusieurs", () => {
  assertEquals(flow.preselectedCalendar([]), null);
  assertEquals(flow.preselectedCalendar([{ id: "a", role: "owner" }]), "a");
  assertEquals(flow.preselectedCalendar([{ id: "a", role: "viewer" }]), "a");
  assertEquals(
    flow.preselectedCalendar([{ id: "a", role: "owner" }, {
      id: "b",
      role: "owner",
    }]),
    null,
  );
  assertEquals(flow.preselectedCalendar(undefined), null);
});

// Page réelle dans un DOM minimal.
const settle = () => new Promise((r) => setTimeout(r, 30));
type El = Record<string, unknown> & {
  textContent: string;
  hidden: boolean;
  disabled: boolean;
  listeners: Record<string, () => void>;
};
const PAGE_GLOBALS = [
  "PARCOURSES_OAUTH",
  "location",
  "document",
  "fetch",
  "setInterval",
  "clearInterval",
  "top",
  "Option",
];

// Nœud créé par la page (lignes de calendriers) : juste assez de DOM pour les cases, menus et textes.
type Node = Record<string, unknown> & {
  tag: string;
  children: Node[];
  parent?: Node | El;
  value: string;
  checked: boolean;
  textContent: string;
  append: (...c: (Node | string)[]) => void;
  querySelector: (sel: string) => Node | null;
};
function node(tag: string): Node {
  const n: Node = {
    tag,
    children: [],
    className: "",
    textContent: "",
    value: "",
    checked: false,
    dataset: {},
    attributes: {},
    listeners: {},
    addEventListener(t: string, f: () => void) {
      (n.listeners as Record<string, () => void>)[t] = f;
    },
    setAttribute(k: string, v: string) {
      (n.attributes as Record<string, string>)[k] = v;
    },
    append(...c: (Node | string)[]) {
      for (const child of c) {
        if (typeof child === "string") continue;
        child.parent = n;
        n.children.push(child);
      }
    },
    add(o: Node) {
      n.append(o);
    },
    closest(sel: string) {
      let cur: Node | El | undefined = n;
      while (cur && "." + cur.className !== sel) cur = cur.parent as Node;
      return cur;
    },
    querySelector(sel: string) {
      return descendants(n).find((d) =>
        sel.startsWith(".") ? "." + d.className === sel : d.tag === sel
      ) ?? null;
    },
  };
  return n;
}
const descendants = (n: { children?: Node[] }): Node[] =>
  (n.children ?? []).flatMap((c) => [c, ...descendants(c)]);

async function runPage(
  options: {
    refreshStatus?: number;
    refreshPlan?: (number | "offline")[];
    refreshBody?: unknown;
    detailsBodyAt?: Record<number, unknown>;
    authorizationStatus?: number;
    otp?: { status: number; body: unknown } | "offline";
    verifyStatus?: number;
    authorizationBody?: unknown;
    authorizationPlan?: (number | "offline")[];
    detailsBody?: unknown;
    verifyBody?: unknown;
    verifyErrorBody?: unknown;
    rpcStatus?: Record<string, number>;
    calendarsBody?: unknown;
    consentStatus?: number;
    consentBody?: unknown;
    // Lecture préalable (#237) : null, agent jamais autorisé. Un nombre : statut en erreur.
    review?: unknown[];
    grants?: { client_id: string }[];
    rpcPlan?: Record<string, (number | "offline")[]>;
    calendars?: { id: string; name: string; role?: string }[];
    // Création du premier calendrier (#398), essai par essai. « lost » : créé, mais la réponse n'arrive pas.
    createPlan?: ("ok" | "lost" | "offline" | "malformed" | number)[];
    // Calendriers ajoutés ou retirés par ailleurs, juste avant la n-ième lecture de la liste.
    beforeList?: Record<number, (calendars: { id: string; name: string; role?: string }[]) => void>;
  },
  check: (page: {
    els: Record<string, El>;
    el: (id: string) => El;
    calls: string[];
    rpcs: { p_action: string; p_args: Record<string, unknown> }[];
    assigned: string[];
    store: MemoryStorage;
    tick: (ms: number) => void;
    focused: string[];
    calendars: { id: string; name: string; role?: string }[];
  }) => Promise<void> | void,
) {
  // Calendriers du compte simulé, et demandes de création déjà traitées (comme menus.requests).
  const calendars = [...options.calendars ?? []];
  const created = new Map<string, { name: string; id: string }>();
  const els: Record<string, El> = {};
  const focused: string[] = [];
  const el = (id: string): El => {
    els[id] ??= {
      id,
      hidden: [
        "verify",
        "consent",
        "refused",
        "retry",
        "suspended",
        "deadline",
        "send-error",
        "keep",
        "doubt",
      ]
        .includes(id),
      textContent: "",
      value: "",
      disabled: false,
      listeners: {},
      addEventListener(t: string, f: () => void) {
        (this as El).listeners[t] = f;
      },
      children: [] as Node[],
      replaceChildren() {
        (this as El).children = [];
      },
      append(...c: Node[]) {
        for (const child of c) {
          child.parent = this as El;
          ((this as El).children as Node[]).push(child);
        }
      },
      // Focus déplacé par la page d'une étape à l'autre (accessibilité) ; sans effet ici.
      // Comme un navigateur : un bouton désactivé ne prend pas le focus.
      focus() {
        if (!(this as El).disabled) focused.push(id);
      },
      querySelectorAll(sel: string) {
        return sel === "input:checked"
          ? descendants(this as { children?: Node[] }).filter((d) =>
            d.tag === "input" && d.checked
          )
          : [];
      },
      checkValidity: () => true,
    };
    return els[id];
  };
  let now = 1_000_000;
  const store = new MemoryStorage();
  flow.saveSession(store, {
    refresh_token: "ancien",
    email: "cuisine@example.invalid",
  }, now - 60000);
  const calls: string[] = [];
  let authorizationCalls = 0;
  let refreshCalls = 0;
  let reviewCalls = 0;
  const rpcCalls: Record<string, number> = {};
  const rpcs: { p_action: string; p_args: Record<string, unknown> }[] = [];
  const assigned: string[] = [];
  const intervals: (() => void)[] = [];
  // deno-lint-ignore no-explicit-any
  const g = globalThis as any;
  // Certains globals de Deno (location, localStorage) ne sont ni énumérables ni remplaçables par affectation.
  const descriptors = Object.fromEntries(
    [...PAGE_GLOBALS, "localStorage"].map((
      k,
    ) => [k, Object.getOwnPropertyDescriptor(g, k)]),
  );
  const define = (k: string, value: unknown) =>
    Object.defineProperty(g, k, { value, configurable: true, writable: true });
  define("localStorage", store);
  define("top", g);
  define("PARCOURSES_OAUTH", {
    url: "https://test.supabase.co",
    key: "publique",
  });
  define("location", {
    href: "https://parcourses.hadrien.eu/oauth/?authorization_id=auth1",
    assign: (u: string) => assigned.push(u),
  });
  define("document", {
    body: el("body"),
    getElementById: el,
    querySelectorAll: () =>
      [
        "send",
        "check",
        "approve",
        "deny",
        "keep",
        "logout",
        "retry-button",
        "other-email",
      ]
        .map(el),
    createElement: node,
    createTextNode: (t: string) => t,
  });
  define("setInterval", (f: () => void) => {
    intervals.push(f);
    return 1;
  });
  define("clearInterval", () => {});
  define("Option", function (this: Node, label: string, value: string) {
    return Object.assign(node("option"), { textContent: label, value });
  });
  define("fetch", (input: string, init: RequestInit) => {
    const path = input.replace("https://test.supabase.co", "");
    calls.push((init.method ?? "GET") + " " + path);
    let status = 200;
    let body: unknown = {};
    if (path.startsWith("/auth/v1/token?grant_type=refresh_token")) {
      const refreshPlanned = options.refreshPlan?.[
        Math.min(refreshCalls++, options.refreshPlan.length - 1)
      ];
      if (refreshPlanned === "offline") {
        return Promise.reject(new TypeError("Failed to fetch"));
      }
      status = refreshPlanned ?? options.refreshStatus ?? 200;
      body = status === 200
        ? {
          access_token: "neuf",
          refresh_token: "suivant",
          user: { email: "cuisine@example.invalid" },
        }
        : options.refreshBody ?? { msg: "Invalid Refresh Token" };
    } else if (path === "/auth/v1/oauth/authorizations/auth1") {
      const plan = options.authorizationPlan;
      const callNo = authorizationCalls++;
      const planned = plan?.[Math.min(callNo, plan.length - 1)];
      if (planned === "offline") {
        return Promise.reject(new TypeError("Failed to fetch"));
      }
      status = planned ?? options.authorizationStatus ?? 200;
      body = status === 200
        ? options.detailsBodyAt?.[callNo] ?? options.detailsBody ?? {
          authorization_id: "auth1",
          redirect_uri: codex,
          client: { id: "c1", name: "codex" },
          scope: "openid",
        }
        : options.authorizationBody ?? { msg: "authorization not found" };
    } else if (path === "/auth/v1/oauth/authorizations/auth1/consent") {
      status = options.consentStatus ?? 200;
      body = status === 200
        ? { redirect_url: "https://claude.ai/api/mcp/auth_callback?code=x" }
        : options.consentBody ?? { msg: "authorization not found" };
    } else if (path === "/auth/v1/otp") {
      if (options.otp === "offline") {
        return Promise.reject(new TypeError("Failed to fetch"));
      }
      status = options.otp?.status ?? 200;
      body = options.otp?.body ?? {};
    } else if (path === "/auth/v1/verify") {
      status = options.verifyStatus ?? 200;
      body = status === 200
        ? options.verifyBody ?? {
          access_token: "jeton",
          refresh_token: "apres-code",
          user: { email: "cuisine@example.invalid" },
        }
        : options.verifyErrorBody ?? { msg: "Token has expired or is invalid" };
    } else if (path === "/rest/v1/rpc/oauth_request_review") {
      assertEquals(JSON.parse(String(init.body)), {
        p_authorization_id: "auth1",
      });
      const plan = options.review ?? [null];
      const planned = plan[Math.min(reviewCalls++, plan.length - 1)];
      if (planned === "offline") {
        return Promise.reject(new TypeError("Failed to fetch"));
      }
      status = typeof planned === "number" ? planned : 200;
      body = status === 200 ? planned : { code: "PGRST202", message: "x" };
    } else if (path === "/rest/v1/rpc/menus_execute") {
      const call = JSON.parse(String(init.body));
      rpcs.push(call);
      const rpcPlan = options.rpcPlan?.[call.p_action];
      const no = rpcCalls[call.p_action] ?? 0;
      rpcCalls[call.p_action] = no + 1;
      const planned = rpcPlan?.[Math.min(no, rpcPlan.length - 1)];
      if (planned === "offline") {
        return Promise.reject(new TypeError("Failed to fetch"));
      }
      status = planned ?? options.rpcStatus?.[call.p_action] ?? 200;
      if (call.p_action === "calendars_list") options.beforeList?.[no]?.(calendars);
      if (call.p_action === "calendar_create") {
        const plan = options.createPlan ?? ["ok"];
        const outcome = plan[Math.min(no, plan.length - 1)];
        const { name, request_id } = call.p_args;
        if (outcome === "offline") return Promise.reject(new TypeError("Failed to fetch"));
        if (typeof outcome === "number") {
          return Promise.resolve(new Response("{}", { status: outcome }));
        }
        const before = created.get(request_id);
        if (before && before.name !== name) {
          return Promise.resolve(Response.json({ message: "idempotency_conflict" }, { status: 400 }));
        }
        if (before && !calendars.some((c) => c.id === before.id)) {
          return Promise.resolve(Response.json({ code: "42501" }, { status: 403 }));
        }
        const id = before?.id ?? "neuf-" + (created.size + 1);
        if (!before) {
          created.set(request_id, { name, id });
          calendars.push({ id, name, role: "owner" });
        }
        if (outcome === "lost") return Promise.reject(new TypeError("Failed to fetch"));
        return Promise.resolve(Response.json(outcome === "malformed" ? {} : { calendar_id: id }));
      }
      body = status !== 200
        ? { message: "JWT expired" }
        : call.p_action === "calendars_list"
        ? options.calendarsBody ?? { calendars }
        : call.p_action === "agent_grants"
        ? { grants: options.grants ?? [{ client_id: "c1" }] }
        : {};
    }
    return Promise.resolve(new Response(JSON.stringify(body), { status }));
  });
  const realNow = Date.now;
  Date.now = () => now;
  try {
    await import("../site/oauth/oauth.js?" + crypto.randomUUID());
    // Laisse les promesses de la page (fetch simulé, JSON) se résoudre.
    await settle();
    await check({
      els,
      el,
      calls,
      rpcs,
      assigned,
      store,
      focused,
      calendars,
      tick: (ms) => {
        now += ms;
        intervals.at(-1)?.();
      },
    });
  } finally {
    Date.now = realNow;
    for (const [k, d] of Object.entries(descriptors)) {
      if (d) Object.defineProperty(g, k, d);
      else delete g[k];
    }
  }
}

Deno.test("Page : session reprise sans code, accord refusé après le délai Codex", async () => {
  await runPage({}, async ({ els, calls, assigned, store, tick }) => {
    assert(
      !calls.some((c) => c.includes("/auth/v1/otp")),
      "code e-mail redemandé",
    );
    assertEquals(els.consent.hidden, false);
    assertEquals(
      JSON.parse(store.getItem(flow.SESSION_KEY)!).refresh_token,
      "suivant",
    );
    assertEquals(els.target.textContent, "Retour vers 127.0.0.1:51832.");
    assertEquals(els.deadline.hidden, false);
    assert(
      els.deadline.textContent.includes("4:45"),
      els.deadline.textContent,
    );
    assert(els.deadline.textContent.includes("--no-browser"));
    tick(300000);
    assert(
      els.deadline.textContent.includes("codex mcp login parcourses"),
    );
    assertEquals(els.approve.disabled, true);
    els.approve.listeners.click();
    await settle();
    assert(
      !calls.some((c) => c.endsWith("/consent")),
      "accord envoyé après le délai",
    );
    assertEquals(assigned, [], "redirection vers un récepteur fermé");
  });
});

Deno.test("Page : session refusée par Supabase, retour au code e-mail", async () => {
  await runPage({ refreshStatus: 400 }, ({ els, calls, store }) => {
    assertEquals(store.getItem(flow.SESSION_KEY), null);
    assertEquals(els.consent?.hidden ?? true, true, "écran d’accord affiché");
    assert(!calls.some((c) => c.includes("/oauth/authorizations")));
  });
});

Deno.test("Page : erreur de consentement affichée, session conservée", async () => {
  await runPage({ authorizationStatus: 404 }, ({ els, store }) => {
    assertEquals(els.refused.hidden, false);
    assertEquals(els.status.textContent, "");
    assertEquals(
      JSON.parse(store.getItem(flow.SESSION_KEY)!).refresh_token,
      "suivant",
    );
  });
});

// Réponse réelle de Supabase au clic sur « Recevoir un code » pour une adresse sans compte (7 décembre 2026 : e-mail
// mal saisi). La page n'affichait que ce message brut, en anglais, dans la ligne d'état en haut de page.
const OTP_DISABLED = {
  code: 422,
  error_code: "otp_disabled",
  msg: "Signups not allowed for otp",
};

Deno.test("Envoi du code : messages en français selon la réponse de Supabase", () => {
  assertEquals(
    flow.errorMessage("/auth/v1/otp", 422, OTP_DISABLED),
    "Aucun compte Parcourses n’utilise cette adresse. Vérifiez la saisie, puis réessayez.",
  );
  assert(
    flow.errorMessage("/auth/v1/otp", 400, {
      error_code: "email_address_invalid",
    }).startsWith("Cette adresse ne semble pas valide."),
  );
  assert(
    flow.errorMessage("/auth/v1/otp", 429, {
      error_code: "over_email_send_rate_limit",
    }).startsWith("Trop de demandes de code pour le moment."),
  );
  assert(flow.errorMessage("/auth/v1/otp", 0, {}).includes("injoignable"));
  // Le texte du serveur n'est plus jamais repris.
  assertEquals(
    flow.errorMessage("/auth/v1/otp", 500, { msg: "boom" }),
    "Le code n’a pas pu être envoyé. Réessayez.",
  );
});

for (
  const [name, otp, expected] of [
    ["adresse sans compte (422 otp_disabled)", {
      status: 422,
      body: OTP_DISABLED,
    }, "Aucun compte Parcourses n’utilise cette adresse."],
    [
      "service injoignable",
      "offline",
      "Le code n’a pas pu être envoyé : le service Parcourses est injoignable.",
    ],
  ] as const
) {
  Deno.test(`Page : envoi du code refusé, ${name} : message sous le bouton, bouton réutilisable`, async () => {
    await runPage({ refreshStatus: 400, otp }, async ({ els, el, calls }) => {
      el("email").value = "marie@exemple.fr";
      els.send.listeners.click();
      await settle();
      assert(calls.includes("POST /auth/v1/otp"));
      assertEquals(els["send-error"].hidden, false);
      assert(
        els["send-error"].textContent.startsWith(expected),
        els["send-error"].textContent,
      );
      assertEquals(el("verify").hidden, true);
      assertEquals(els.send.disabled, false);
    });
  });
}

Deno.test("Page : envoi du code réussi, message d'erreur précédent effacé", async () => {
  await runPage({ refreshStatus: 400 }, async ({ els, el }) => {
    el("send-error").textContent = "ancienne erreur";
    el("send-error").hidden = false;
    el("email").value = "marie@exemple.fr";
    els.send.listeners.click();
    await settle();
    assertEquals(els["send-error"].hidden, true);
    assertEquals(els.verify.hidden, false);
  });
});

// Revue de #170 : un nouvel envoi refusé ne doit pas laisser « un code a été envoyé » ni le champ du code ouvert.
Deno.test("Page : envoi réussi puis envoi refusé, retour à l'état initial", async () => {
  await runPage({ refreshStatus: 400 }, async ({ els, el }) => {
    el("email").value = "a@exemple.fr";
    els.send.listeners.click();
    await settle();
    assertEquals(els.verify.hidden, false);
    el("code").value = "12";
    // deno-lint-ignore no-explicit-any
    const g = globalThis as any;
    const ok = g.fetch;
    g.fetch = () =>
      Promise.resolve(
        new Response(JSON.stringify(OTP_DISABLED), { status: 422 }),
      );
    try {
      el("email").value = "b@exemple.fr";
      els.send.listeners.click();
      await settle();
    } finally {
      g.fetch = ok;
    }
    assertEquals(els.verify.hidden, true);
    assertEquals(els.code.value, "");
    assertEquals(
      els.status.textContent,
      "Identifiez-vous avec l’adresse de votre compte Parcourses.",
    );
    assert(
      els["send-error"].textContent.startsWith(
        "Aucun compte Parcourses n’utilise cette adresse.",
      ),
    );
  });
});

// Revue de #172 : après un bon code, une erreur de l'écran d'accord (autorisation expirée…) ne doit pas s'afficher sous
// le champ du code, qui laisserait croire le code faux alors que la session est ouverte.
Deno.test("Code accepté puis accord en erreur : message dans la ligne d’état, pas sous le code", async () => {
  await runPage(
    { refreshStatus: 400, authorizationStatus: 404 },
    async ({ els, el, store }) => {
      el("code").value = "123456";
      els.check.listeners.click();
      await settle();
      assertEquals(els.refused.hidden, false);
      assertEquals(els["code-error"]?.textContent ?? "", "");
      assertEquals(
        JSON.parse(store.getItem(flow.SESSION_KEY)!).refresh_token,
        "apres-code",
        "session ouverte et conservée",
      );
    },
  );
});

Deno.test("Code refusé : message sous le champ du code, ligne d’état inchangée", async () => {
  await runPage(
    { refreshStatus: 400, verifyStatus: 403 },
    async ({ els, el, calls }) => {
      const before = el("status").textContent;
      el("code").value = "000000";
      els.check.listeners.click();
      await settle();
      assertEquals(
        els["code-error"].textContent,
        "Ce code est faux ou a expiré. Vérifiez-le, ou demandez un nouveau code.",
      );
      assertEquals(els["code-error"].hidden, false);
      assertEquals(els.status.textContent, before);
      assert(!calls.some((c) => c.includes("/oauth/authorizations")));
    },
  );
});

const CALENDARS = [
  { id: "cal-famille", name: "Famille", role: "owner" },
  { id: "cal-coloc", name: "Colocation", role: "editor" },
  { id: "cal-parents", name: "Chez les parents", role: "viewer" },
];
const rows = (els: Record<string, El>) => els.calendars.children as Node[];

Deno.test("Page : lecture seule par défaut, écriture au choix, rien de coché parmi plusieurs", async () => {
  await runPage({ calendars: CALENDARS }, async ({ els, rpcs }) => {
    const [famille, coloc, parents] = rows(els);
    for (const row of [famille, coloc]) {
      const select = row.querySelector("select") as Node;
      assertEquals(select.value, "read", "lecture seule choisie par défaut");
      assertEquals(select.children.map((o) => o.value), ["read", "write"]);
    }
    assertEquals(
      parents.querySelector("select"),
      null,
      "pas d’écriture proposée",
    );
    assert(
      /Lecture seule/.test(
        String((parents.querySelector(".right") as Node).textContent),
      ),
    );
    for (const row of rows(els)) {
      assertEquals(
        (row.querySelector("input") as Node).checked,
        false,
        "aucun calendrier coché d’office",
      );
    }
    for (const row of rows(els)) {
      (row.querySelector("input") as Node).checked = true;
    }
    els.approve.listeners.click();
    await settle();
    const grant = rpcs.find((r) => r.p_action === "agent_grant");
    assertEquals(grant?.p_args.calendars, [
      { id: "cal-famille", writable: false },
      { id: "cal-coloc", writable: false },
      { id: "cal-parents", writable: false },
    ]);
  });
});

Deno.test("Page : écriture choisie, accord avec écriture", async () => {
  await runPage({ calendars: CALENDARS }, async ({ els, rpcs }) => {
    const [famille] = rows(els);
    (famille.querySelector("input") as Node).checked = true;
    const select = famille.querySelector("select") as Node;
    const effect = famille.querySelector(".right") as Node;
    assertEquals(
      effect.textContent,
      "L’assistant pourra seulement consulter les menus.",
    );
    select.value = "write";
    (select.listeners as Record<string, () => void>).change();
    assertEquals(
      effect.textContent,
      "L’assistant pourra consulter, ajouter, modifier et supprimer des menus.",
    );
    els.approve.listeners.click();
    await settle();
    const grant = rpcs.find((r) => r.p_action === "agent_grant");
    assertEquals(grant?.p_args.calendars, [{
      id: "cal-famille",
      writable: true,
    }]);
  });
});

// #320 : un agent connecté lit les favoris, sans case à part ; la page le dit, et n'envoie plus de choix.
Deno.test("Page : lecture des favoris annoncée, sans case", async () => {
  const html = await Deno.readTextFile("site/oauth/index.html");
  assert(!html.includes("read-favorites"));
  assert(html.includes("lire toutes vos recettes favorites"));
  assert(html.includes('aria-describedby="favorites-note"'));
  await runPage({ calendars: CALENDARS }, async ({ els, rpcs }) => {
    assertEquals(
      els.status.textContent,
      "Seuls les calendriers cochés seront accessibles.",
    );
    (rows(els)[0].querySelector("input") as Node).checked = true;
    els.approve.listeners.click();
    await settle();
    const grant = rpcs.find((r) => r.p_action === "agent_grant");
    assertEquals("read_favorites" in (grant?.p_args ?? {}), false);
  });
});

Deno.test("Page : calendrier unique coché d’office en lecture seule, accord en un geste", async () => {
  await runPage(
    { calendars: [CALENDARS[0]] },
    async ({ els, rpcs, assigned }) => {
      const [famille] = rows(els);
      assertEquals((famille.querySelector("input") as Node).checked, true);
      assertEquals((famille.querySelector("select") as Node).value, "read");
      els.approve.listeners.click();
      await settle();
      const grant = rpcs.find((r) => r.p_action === "agent_grant");
      assertEquals(grant?.p_args.calendars, [{
        id: "cal-famille",
        writable: false,
      }]);
      assertEquals(assigned, [GRANT_URL]);
    },
  );
});

Deno.test("Page : consentement disponible avec un ancien flow.js en cache", async () => {
  const preselected = flow.preselectedCalendar;
  const calendarRights = flow.calendarRights;
  delete flow.preselectedCalendar;
  flow.calendarRights = (role: string) => calendarRights(role).reverse();
  try {
    await runPage({ calendars: [CALENDARS[0]] }, async ({ els, rpcs }) => {
      assertEquals(els.consent.hidden, false);
      const [calendar] = rows(els);
      assertEquals((calendar.querySelector("input") as Node).checked, true);
      assertEquals((calendar.querySelector("select") as Node).value, "read");
      els.approve.listeners.click();
      await settle();
      assertEquals(
        rpcs.find((r) => r.p_action === "agent_grant")?.p_args.calendars,
        [{
          id: "cal-famille",
          writable: false,
        }],
      );
    });
  } finally {
    flow.preselectedCalendar = preselected;
    flow.calendarRights = calendarRights;
  }
});

// Réponses de Supabase Auth (supabase/auth, internal/api/oauthserver/authorize.go) : tout est refusé en français.
const ENGLISH =
  /[Tt]oken|authorization|origin|request|invalid|expired|not found|unauthorized|boom|JWT/;
Deno.test("Erreurs : jamais de texte du serveur, type « authorization » pour la demande de l’agent", () => {
  const refusals: [number, unknown][] = [
    [404, {
      error_code: "oauth_authorization_not_found",
      msg: "authorization not found",
    }],
    [400, {
      error_code: "validation_failed",
      msg: "unauthorized request origin",
    }],
    [400, {
      error_code: "validation_failed",
      msg: "authorization request is no longer pending",
    }],
  ];
  for (
    const path of [
      "/auth/v1/oauth/authorizations/a1",
      "/auth/v1/oauth/authorizations/a1/consent",
    ]
  ) {
    for (const [status, data] of refusals) {
      const e = flow.describeError(path, status, data);
      assertEquals(
        e.kind,
        "authorization",
        `${status} ${JSON.stringify(data)}`,
      );
      assert(e.message.includes("a expiré ou a été refusée"), e.message);
      assert(e.message.includes("une nouvelle page s’ouvrira"), e.message);
      assert(!e.message.includes("sans nouveau code"), e.message);
      assert(
        e.message.includes("Relancez la connexion depuis votre agent"),
        e.message,
      );
      assert(!ENGLISH.test(e.message), e.message);
    }
  }
  // Service en panne ou injoignable : ce n'est pas une demande refusée.
  assertEquals(
    flow.describeError("/auth/v1/oauth/authorizations/a1", 502, {}).kind,
    "unavailable",
  );
  assertEquals(
    flow.describeError("/auth/v1/oauth/authorizations/a1", 0, {}).kind,
    "network",
  );
  const cases: [string, number, unknown, string][] = [
    ["/auth/v1/verify", 403, {
      error_code: "otp_expired",
      msg: "Token has expired or is invalid",
    }, "code"],
    ["/auth/v1/verify", 422, {
      error_code: "validation_failed",
      msg: "Invalid email format",
    }, "code"],
    ["/auth/v1/verify", 500, { msg: "boom" }, "unavailable"],
    ["/auth/v1/token?grant_type=refresh_token", 400, {
      error_code: "refresh_token_not_found",
      msg: "Invalid Refresh Token: Refresh Token Not Found",
    }, "other"],
    ["/rest/v1/rpc/menus_execute", 401, { message: "JWT expired" }, "session"],
    ["/rest/v1/rpc/menus_execute", 400, { message: "invalid input" }, "other"],
    ["/rest/v1/rpc/menus_execute", 500, { message: "boom" }, "unavailable"],
    ["/auth/v1/verify", 429, {
      error_code: "over_request_rate_limit",
      msg: "Too many",
    }, "unavailable"],
    ["/auth/v1/verify", 0, {}, "network"],
    ["/rest/v1/rpc/menus_execute", 0, {}, "network"],
  ];
  for (const [path, status, data, kind] of cases) {
    const e = flow.describeError(path, status, data);
    assertEquals(e.kind, kind, `${path} ${status}`);
    assert(
      e.message.length > 0 && !ENGLISH.test(e.message),
      `${path} ${status} : ${e.message}`,
    );
  }
});

// Cas signalé : code e-mail valide, puis le serveur refuse la demande d'autorisation (origine refusée).
const ORIGIN_REFUSED = {
  error_code: "validation_failed",
  msg: "unauthorized request origin",
};
function assertRefusedScreen(
  { els, focused, store }: {
    els: Record<string, El>;
    focused: string[];
    store: MemoryStorage;
  },
) {
  assertEquals(els.refused.hidden, false);
  assertEquals(
    els["refused-text"].textContent,
    flow.describeError("/auth/v1/oauth/authorizations/x", 404, {}).message,
    "texte de l’écran : une seule source, dans flow.js",
  );
  assertEquals(els.retry.hidden, true);
  assertEquals(
    els.login.hidden,
    true,
    "formulaire d’identification encore visible",
  );
  assertEquals(els.verify.hidden, true, "champ du code encore visible");
  assertEquals(els.consent.hidden, true);
  assertEquals(els["code-error"]?.textContent ?? "", "");
  assertEquals(els.status.textContent, "");
  assert(
    !ENGLISH.test(els.status.textContent + els["code-error"]?.textContent),
  );
  assertEquals(focused.at(-1), "refused-title", "le focus doit aller au titre");
  assertEquals(els.progress.hidden, true, "étapes affichées");
  assert(
    store.getItem(flow.SESSION_KEY),
    "session perdue : il faudrait un nouveau code",
  );
}
Deno.test("Code valide puis demande refusée par le serveur : écran dédié, pas de retour au code", async () => {
  await runPage(
    {
      refreshStatus: 400,
      authorizationStatus: 400,
      authorizationBody: ORIGIN_REFUSED,
    },
    async (page) => {
      page.el("code").value = "123456";
      page.els.check.listeners.click();
      await settle();
      assertRefusedScreen(page);
      assertEquals(page.els.check.disabled, false);
    },
  );
});
Deno.test("Reprise de session puis demande expirée : même écran", async () => {
  await runPage({
    authorizationStatus: 404,
    authorizationBody: {
      error_code: "oauth_authorization_not_found",
      msg: "authorization not found",
    },
  }, (page) => {
    assertRefusedScreen(page);
  });
});
Deno.test("Accord refusé par le serveur après affichage : même écran", async () => {
  await runPage(
    {
      calendars: [{ id: "c1", name: "Famille", role: "owner" }],
      consentStatus: 404,
    },
    async (page) => {
      const box = (page.els.calendars.children as Node[])[0].querySelector(
        "input",
      )!;
      box.checked = true;
      page.els.approve.listeners.click();
      await settle();
      assertRefusedScreen(page);
      assertEquals(page.assigned, []);
    },
  );
});

// ---- Corrections de la relecture de #261 --------------------------------------------------------------------------
const verifyCalls = (calls: string[]) =>
  calls.filter((c) => c === "POST /auth/v1/verify").length;
const consentCalls = (calls: string[]) =>
  calls.filter((c) => c.endsWith("/consent"));
const GRANT_URL = "https://claude.ai/api/mcp/auth_callback?code=x";

Deno.test("Describe : session, droit retiré, compte suspendu, 429 et 5xx", () => {
  const rpc = "/rest/v1/rpc/menus_execute";
  for (const status of [401, 403]) {
    const e = flow.describeError(rpc, status, {}, "calendars_list");
    assertEquals(e.kind, "session", `calendars_list ${status}`);
    assert(!e.message.includes("Changer de compte"), e.message);
  }
  assertEquals(flow.describeError(rpc, 401, {}, "agent_grant").kind, "session");
  const grant = flow.describeError(rpc, 403, {}, "agent_grant");
  assertEquals(grant.kind, "other");
  assert(grant.message.includes("droit"), grant.message);
  assert(!grant.message.includes("session"), grant.message);
  assertEquals(
    flow.describeError("/auth/v1/oauth/authorizations/a", 403, {
      error_code: "bad_jwt",
      msg: "authentication required",
    }).kind,
    "session",
  );
  const banned = flow.describeError("/auth/v1/verify", 403, {
    error_code: "user_banned",
    msg: "User is banned",
  });
  assertEquals(banned.kind, "suspended");
  assert(banned.message.includes("suspendu"), banned.message);
  assert(!banned.message.includes("code est faux"), banned.message);
  assertEquals(flow.describeError(rpc, 429, {}).kind, "unavailable");
  assertEquals(flow.describeError(rpc, 503, {}).kind, "unavailable");
  assertEquals(flow.describeError(rpc, 0, {}).kind, "network");
});

Deno.test("Écran « demande refusée » : texte sans contradiction, lien de contact, bouton Réessayer", async () => {
  const html = await Deno.readTextFile("site/oauth/index.html");
  const refused = html.slice(
    html.indexOf('<section id="refused"'),
    html.indexOf("</section>", html.indexOf('<section id="refused"')),
  );
  assert(refused.includes("Si cela se reproduit"));
  assert(refused.includes('href="mailto:parcourses@hadrien.eu"'));
  assert(refused.includes('id="refused-text"'));
  for (
    const old of [
      "revenez sur cette page",
      "fermer cet onglet",
      "pas de code à ressaisir",
      "réidentifier",
    ]
  ) assert(!html.includes(old), old);
  assert(html.includes('id="retry-button"'));
  assert(html.includes("Réessayer"));
});

Deno.test("Refuser : succès, retour vers l’agent ; erreur de service, message et page utilisable", async () => {
  await runPage({ calendars: CALENDARS }, async ({ els, calls, assigned }) => {
    els.deny.listeners.click();
    await settle();
    assertEquals(consentCalls(calls).length, 1);
    assertEquals(assigned, [GRANT_URL]);
  });
  await runPage(
    { calendars: CALENDARS, consentStatus: 503 },
    async ({ els, assigned }) => {
      els.deny.listeners.click();
      await settle();
      assertEquals(assigned, []);
      assertEquals(els["consent-error"].hidden, false);
      assert(
        els["consent-error"].textContent.startsWith(
          "Le service Parcourses est indisponible",
        ),
        els["consent-error"].textContent,
      );
      assertEquals(els.consent.hidden, false);
      assertEquals(els.deny.disabled, false);
    },
  );
  await runPage(
    { calendars: CALENDARS, consentStatus: 404 },
    async (page) => {
      page.els.deny.listeners.click();
      await settle();
      assertRefusedScreen(page);
    },
  );
});

Deno.test("Autoriser : droits envoyés une fois, puis redirection vers l’agent", async () => {
  await runPage(
    { calendars: CALENDARS },
    async ({ els, calls, rpcs, assigned }) => {
      (rows(els)[0].querySelector("input") as Node).checked = true;
      els.approve.listeners.click();
      await settle();
      assertEquals(rpcs.filter((r) => r.p_action === "agent_grant").length, 1);
      assertEquals(consentCalls(calls).length, 1);
      assertEquals(assigned, [GRANT_URL]);
    },
  );
});

Deno.test("Double clic : une seule requête (envoi du code, vérification, accord)", async () => {
  await runPage({ refreshStatus: 400 }, async ({ els, el, calls }) => {
    el("email").value = "marie@exemple.fr";
    els.send.listeners.click();
    els.send.listeners.click();
    await settle();
    assertEquals(calls.filter((c) => c === "POST /auth/v1/otp").length, 1);
    el("code").value = "123456";
    els.check.listeners.click();
    els.check.listeners.click();
    await settle();
    assertEquals(verifyCalls(calls), 1);
  });
  await runPage({ calendars: CALENDARS }, async ({ els, calls, rpcs }) => {
    (rows(els)[0].querySelector("input") as Node).checked = true;
    els.approve.listeners.click();
    els.approve.listeners.click();
    await settle();
    assertEquals(rpcs.filter((r) => r.p_action === "agent_grant").length, 1);
    assertEquals(consentCalls(calls).length, 1);
  });
});

// Code accepté puis le service ne répond pas : « Réessayer » relance seulement l’écran d’accord.
for (
  const [name, plan, text] of [
    ["coupure réseau", ["offline", 200], "injoignable"],
    ["erreur 503", [503, 200], "indisponible"],
    ["limite 429", [429, 200], "Trop de tentatives"],
  ] as const
) {
  Deno.test(`Code accepté puis ${name} : Réessayer sans nouveau code`, async () => {
    await runPage(
      {
        refreshStatus: 400,
        calendars: CALENDARS,
        authorizationPlan: [...plan],
      },
      async ({ els, el, calls, focused, store }) => {
        el("code").value = "123456";
        els.check.listeners.click();
        await settle();
        assertEquals(els.retry.hidden, false);
        assertEquals(els.login.hidden, true, "champ du code encore visible");
        assertEquals(els.consent.hidden, true);
        assert(
          els["retry-text"].textContent.includes(text),
          els["retry-text"].textContent,
        );
        assert(!ENGLISH.test(els["retry-text"].textContent));
        assertEquals(focused.at(-1), "retry-button");
        assertEquals(els["retry-button"].disabled, false);
        assert(store.getItem(flow.SESSION_KEY), "session conservée");
        el("code").value = "";
        els["retry-button"].listeners.click();
        await settle();
        assertEquals(verifyCalls(calls), 1, "code revérifié");
        assertEquals(els.retry.hidden, true);
        assertEquals(els.consent.hidden, false);
        assertEquals(focused.at(-1), "client");
      },
    );
  });
}

Deno.test("Réessayer : nouvel échec, l’écran reste, le bouton est réutilisable", async () => {
  await runPage(
    { refreshStatus: 400, authorizationPlan: [503, 503, 200] },
    async ({ els, el, calls }) => {
      el("code").value = "123456";
      els.check.listeners.click();
      await settle();
      els["retry-button"].listeners.click();
      await settle();
      assertEquals(els.retry.hidden, false);
      assertEquals(els["retry-button"].disabled, false);
      els["retry-button"].listeners.click();
      await settle();
      assertEquals(els.consent.hidden, false);
      assertEquals(verifyCalls(calls), 1);
    },
  );
});

Deno.test("Session plus valable (401 ou 403 sur la liste des calendriers) : retour à l’identification", async () => {
  for (const status of [401, 403]) {
    await runPage(
      { refreshStatus: 400, rpcStatus: { calendars_list: status } },
      async ({ els, el, focused, store }) => {
        el("code").value = "123456";
        els.check.listeners.click();
        await settle();
        assertEquals(els.login.hidden, false);
        assertEquals(els.verify.hidden, true);
        assertEquals(els.consent.hidden, true);
        assertEquals(els.retry.hidden, true);
        assertEquals(els["send-error"].hidden, false);
        assert(els["send-error"].textContent.includes("session"));
        assert(!els["send-error"].textContent.includes("Changer de compte"));
        assertEquals(store.getItem(flow.SESSION_KEY), null);
        assertEquals(focused.at(-1), "email");
      },
    );
  }
});

Deno.test("Accord : 403 de agent_grant = droit retiré (session gardée), 401 = session perdue", async () => {
  await runPage(
    { calendars: CALENDARS, rpcStatus: { agent_grant: 403 } },
    async ({ els, calls, store }) => {
      (rows(els)[0].querySelector("input") as Node).checked = true;
      els.approve.listeners.click();
      await settle();
      assertEquals(els.consent.hidden, false);
      assert(
        els["consent-error"].textContent.includes("plus le droit"),
        els["consent-error"].textContent,
      );
      assertEquals(consentCalls(calls).length, 0);
      assert(store.getItem(flow.SESSION_KEY));
      assertEquals(els.approve.disabled, false);
    },
  );
  await runPage(
    { calendars: CALENDARS, rpcStatus: { agent_grant: 401 } },
    async ({ els, store }) => {
      (rows(els)[0].querySelector("input") as Node).checked = true;
      els.approve.listeners.click();
      await settle();
      assertEquals(els.login.hidden, false);
      assertEquals(store.getItem(flow.SESSION_KEY), null);
    },
  );
});

Deno.test("Réponse 200 mal formée : message français, jamais d’erreur JavaScript", async () => {
  const unexpected = "La réponse du service Parcourses est inattendue.";
  await runPage(
    { refreshStatus: 400, verifyBody: {} },
    async ({ els, el, calls }) => {
      el("code").value = "123456";
      els.check.listeners.click();
      await settle();
      assert(
        els["code-error"].textContent.startsWith(unexpected),
        els["code-error"].textContent,
      );
      assert(!calls.some((c) => c.includes("/oauth/authorizations")));
    },
  );
  for (
    const options of [
      { detailsBody: {} },
      {
        detailsBody: { client: { id: "c" }, redirect_uri: codex },
        calendarsBody: {},
      },
      {
        detailsBody: { client: { id: "c" }, redirect_uri: codex },
        calendarsBody: { calendars: [null] },
      },
    ]
  ) {
    await runPage(options, ({ els }) => {
      assertEquals(els.retry.hidden, false, JSON.stringify(options));
      assert(els["retry-text"].textContent.startsWith(unexpected));
      assert(
        !/undefined|Cannot read|TypeError/.test(els["retry-text"].textContent),
      );
    });
  }
});

Deno.test("Compte suspendu au code : écran dédié, ni « code faux » ni formulaire seul", async () => {
  await runPage(
    {
      refreshStatus: 400,
      verifyStatus: 403,
      verifyErrorBody: { error_code: "user_banned", msg: "User is banned" },
    },
    async (page) => {
      page.el("code").value = "123456";
      page.els.check.listeners.click();
      await settle();
      assertSuspendedScreen(page);
    },
  );
});

// ---- Suivi de #261 : reprise de session, redirection, session_not_found, compte suspendu -------------------------
const BANNED = { error_code: "user_banned", msg: "User is banned" };
function assertSuspendedScreen(
  { els, focused, store }: {
    els: Record<string, El>;
    focused: string[];
    store: MemoryStorage;
  },
) {
  assertEquals(els.suspended.hidden, false);
  assert(els["suspended-text"].textContent.includes("suspendu"));
  assertEquals(
    els["suspended-text"].textContent,
    flow.describeError("/auth/v1/verify", 403, BANNED).message,
    "une seule source",
  );
  assertEquals(
    els.login.hidden,
    true,
    "formulaire d’adresse e-mail laissé seul",
  );
  assertEquals(els.consent.hidden, true);
  assertEquals(els.retry.hidden, true);
  assertEquals(store.getItem(flow.SESSION_KEY), null, "session enregistrée");
  assertEquals(focused.at(-1), "suspended-title");
  assertEquals(els.progress.hidden, true);
  assertEquals(els["code-error"]?.textContent ?? "", "");
}

for (
  const [name, plan, text] of [
    ["coupure réseau", ["offline", 200], "injoignable"],
    ["erreur 503", [503, 200], "indisponible"],
    ["limite 429", [429, 200], "Trop de tentatives"],
  ] as const
) {
  Deno.test(`Reprise de session, ${name} : session gardée, Réessayer sans nouveau code`, async () => {
    await runPage(
      { refreshPlan: [...plan], calendars: CALENDARS },
      async ({ els, calls, store, focused }) => {
        assertEquals(els.retry.hidden, false);
        assertEquals(
          els.login.hidden,
          true,
          "formulaire e-mail encore affiché",
        );
        assertEquals(els.consent.hidden, true);
        assert(
          els["retry-text"].textContent.includes(text),
          els["retry-text"].textContent,
        );
        assertEquals(focused.at(-1), "retry-button");
        assert(
          store.getItem(flow.SESSION_KEY),
          "session effacée sur une panne",
        );
        assertEquals(
          JSON.parse(store.getItem(flow.SESSION_KEY)!).refresh_token,
          "ancien",
        );
        els["retry-button"].listeners.click();
        await settle();
        assertEquals(els.retry.hidden, true);
        assertEquals(els.consent.hidden, false);
        assert(!calls.some((c) => c.includes("/otp") || c.includes("/verify")));
        assertEquals(
          calls.filter((c) => c.includes("grant_type=refresh_token")).length,
          2,
        );
      },
    );
  });
}

Deno.test("Reprise de session : seul un vrai refus (4xx hors 429) efface la session", async () => {
  for (const status of [400, 401, 403]) {
    await runPage({ refreshStatus: status }, ({ els, store }) => {
      assertEquals(store.getItem(flow.SESSION_KEY), null, `refus ${status}`);
      assertEquals(
        els.login?.hidden ?? false,
        false,
        "formulaire e-mail masqué",
      );
      assertEquals(els.retry?.hidden ?? true, true);
    });
  }
});

Deno.test("Réessayer la reprise : nouvel échec, l’écran reste ; refus, retour à l’identification ; session trop vieille, idem", async () => {
  await runPage({ refreshPlan: [503, 503, 200] }, async ({ els }) => {
    els["retry-button"].listeners.click();
    await settle();
    assertEquals(els.retry.hidden, false);
    assertEquals(els["retry-button"].disabled, false);
    els["retry-button"].listeners.click();
    await settle();
    assertEquals(els.retry.hidden, true);
  });
  await runPage(
    { refreshPlan: [503, 400] },
    async ({ els, store, focused }) => {
      els["retry-button"].listeners.click();
      await settle();
      assertEquals(els.login.hidden, false);
      assertEquals(els.retry.hidden, true);
      assertEquals(store.getItem(flow.SESSION_KEY), null);
      assert(els["send-error"].textContent.includes("session a expiré"));
      assertEquals(focused.at(-1), "email");
    },
  );
  await runPage({ refreshPlan: ["offline"] }, async ({ els, tick }) => {
    tick(31 * 60000);
    els["retry-button"].listeners.click();
    await settle();
    assertEquals(els.login.hidden, false);
    assertEquals(els.retry.hidden, true);
    assert(els["send-error"].textContent.includes("session a expiré"));
  });
});

// #237 : Auth peut approuver la demande dès sa lecture. Sans geste de la personne, ce retour n'est jamais suivi.
Deno.test("Demande approuvée d’office par Auth : aucun départ sans choix affiché", async () => {
  const detailsBody = {
    redirect_url: "https://claude.ai/api/mcp/auth_callback?code=y",
  };
  await runPage({ detailsBody }, ({ els, assigned, rpcs }) => {
    assertEquals(assigned, []);
    assertEquals(rpcs, []);
    assertEquals(els.refused.hidden, false);
    assertEquals(els["refused-text"].textContent, UNCHANGED);
  });
  await runPage(
    { authorizationPlan: [503, 200], detailsBodyAt: { 1: detailsBody } },
    async ({ els, assigned }) => {
      els["retry-button"].listeners.click();
      await settle();
      assertEquals(assigned, []);
      assertEquals(els.retry.hidden, true);
      assertEquals(els["refused-text"].textContent, UNCHANGED);
    },
  );
});

Deno.test("403 session_not_found : session perdue (identification), jamais « demande refusée » ni droit retiré", async () => {
  for (const code of ["session_not_found", "session_expired"]) {
    const body = {
      error_code: code,
      msg: "Session from session_id claim in JWT does not exist",
    };
    assertEquals(
      flow.describeError("/auth/v1/oauth/authorizations/a", 403, body).kind,
      "session",
    );
    assertEquals(
      flow.describeError("/rest/v1/rpc/menus_execute", 403, body, "agent_grant")
        .kind,
      "session",
    );
    assertEquals(
      flow.describeError(
        "/rest/v1/rpc/menus_execute",
        403,
        body,
        "calendars_list",
      ).kind,
      "session",
    );
  }
  // Toujours un refus de la demande pour un 403 sans code de session, et un droit retiré pour agent_grant.
  assertEquals(
    flow.describeError("/auth/v1/oauth/authorizations/a", 403, {
      error_code: "validation_failed",
    }).kind,
    "authorization",
  );
  assertEquals(
    flow.describeError("/rest/v1/rpc/menus_execute", 403, {}, "agent_grant")
      .kind,
    "other",
  );
  await runPage(
    {
      refreshStatus: 400,
      authorizationStatus: 403,
      authorizationBody: { error_code: "session_not_found", msg: "x" },
    },
    async ({ els, el, store, focused }) => {
      el("code").value = "123456";
      els.check.listeners.click();
      await settle();
      assertEquals(els.refused.hidden, true);
      assertEquals(els.login.hidden, false);
      assertEquals(store.getItem(flow.SESSION_KEY), null);
      assertEquals(focused.at(-1), "email");
    },
  );
});

Deno.test("Compte suspendu à la reprise : session effacée, écran dédié, pas de formulaire seul", async () => {
  await runPage(
    { refreshStatus: 403, refreshBody: BANNED },
    (page) => {
      assertSuspendedScreen(page);
    },
  );
  await runPage(
    { refreshStatus: 400, refreshBody: BANNED },
    (page) => {
      assertSuspendedScreen(page);
    },
  );
});

Deno.test("Compte suspendu : « Utiliser une autre adresse » repart de zéro, sans rechargement, jusqu’à l’accord", async () => {
  await runPage(
    {
      refreshStatus: 403,
      refreshBody: BANNED,
      calendars: [],
      verifyBody: {
        access_token: "jeton",
        refresh_token: "apres-code",
        user: { email: "autre@example.invalid" },
      },
    },
    async (page) => {
      const { els, el, calls, focused, store, assigned } = page;
      assertSuspendedScreen(page);
      // Restes possibles de l’ancien compte dans les champs et les messages.
      el("email").value = "cuisine@example.invalid";
      el("code").value = "111111";
      el("account").textContent = "Connecté avec cuisine@example.invalid.";
      el("send-error").textContent = "ancienne erreur";
      els["send-error"].hidden = false;
      el("verify").hidden = false;
      els["other-email"].listeners.click();
      await settle();
      assertEquals(els.suspended.hidden, true);
      assertEquals(els.login.hidden, false);
      assertEquals(els.verify.hidden, true);
      assertEquals(els["send-error"].hidden, true);
      for (const id of ["email", "code"]) assertEquals(els[id].value, "", id);
      for (const id of ["account", "suspended-text", "send-error"]) {
        assertEquals(els[id].textContent, "", id);
      }
      assertEquals(els.progress.hidden, false);
      assertEquals(
        els["step-label"].textContent,
        "Étape 1 sur 3 : adresse e-mail",
      );
      assert(els.status.textContent.startsWith("Identifiez-vous"));
      assertEquals(focused.at(-1), "email");
      assertEquals(store.getItem(flow.SESSION_KEY), null);
      assertEquals(assigned, []);
      // La nouvelle adresse suit le parcours normal : code, puis accord.
      el("email").value = "autre@example.invalid";
      els.send.listeners.click();
      await settle();
      assertEquals(els.verify.hidden, false);
      el("code").value = "123456";
      els.check.listeners.click();
      await settle();
      assert(calls.includes("POST /auth/v1/verify"));
      assertEquals(els.consent.hidden, false);
      assertEquals(
        els.account.textContent,
        "Connecté avec autre@example.invalid.",
      );
    },
  );
});

Deno.test("Autre adresse, demande déjà rattachée au compte suspendu : écran « demande refusée », relancer depuis l’agent", async () => {
  // Supabase ne montre une autorisation qu’au compte qui l’a ouverte : 404 pour le suivant.
  await runPage(
    {
      refreshStatus: 403,
      refreshBody: BANNED,
      authorizationStatus: 404,
      authorizationBody: { error_code: "oauth_authorization_not_found" },
    },
    async ({ els, el, focused }) => {
      els["other-email"].listeners.click();
      el("email").value = "autre@example.invalid";
      els.send.listeners.click();
      await settle();
      el("code").value = "123456";
      els.check.listeners.click();
      await settle();
      assertEquals(els.refused.hidden, false);
      assertEquals(els.login.hidden, true);
      assertEquals(els.suspended.hidden, true);
      assert(
        els["refused-text"].textContent.includes(
          "Relancez la connexion depuis votre agent",
        ),
      );
      assertEquals(focused.at(-1), "refused-title");
    },
  );
});

Deno.test("QR du jumelage : modules noirs sur fond blanc avec marge, sans le contour des icônes du site", async () => {
  const css = await Deno.readTextFile("site/oauth/oauth.css");
  const rule = (selector: string) =>
    css.split("\n").find((line) => line.startsWith(selector + " {")) ?? "";
  assert(rule(".qr svg").includes("fill: #000;"));
  assert(rule(".qr svg").includes("stroke: none;"));
  assert(rule(".qr").includes("background: #fff;"));
  assert(rule(".qr").includes("padding: 1.25rem;"));
  assert(rule(".qr").includes("forced-color-adjust: none;"));
});

Deno.test("HTML : écran « compte suspendu » avec contact et « Utiliser une autre adresse »", async () => {
  const html = await Deno.readTextFile("site/oauth/index.html");
  const start = html.indexOf('<section id="suspended"');
  const section = html.slice(start, html.indexOf("</section>", start));
  assert(section.includes('href="mailto:parcourses@hadrien.eu"'));
  assert(section.includes('id="suspended-text"'));
  assert(section.includes('id="other-email"'));
  assert(section.includes("Utiliser une autre adresse"));
});

// #237 : agent déjà autorisé qui se reconnecte (docs/design/237-calendriers-autorises.md).
const UNCHANGED =
  "Cette page n’a rien modifié. Relancez la connexion depuis votre agent.";
const RETURN = "https://chatgpt.com/connector_platform_oauth_redirect?code=z";
const BACK = { redirect_url: RETURN };
const known = (
  grants: unknown[] = [{ calendar_id: "cal-famille", writable: true }],
  redirect_uri = "https://chatgpt.com/connector_platform_oauth_redirect",
) => ({
  client_id: "c1",
  client_name: "ChatGPT",
  redirect_uri,
  scope: "email",
  grants,
});
const checkedIds = (els: Record<string, El>) =>
  rows(els).map((row) => row.querySelector("input") as Node).filter((c) =>
    c.checked
  ).map((c) => (c.dataset as { calendar: string }).calendar);
const box = (els: Record<string, El>, index: number) =>
  rows(els)[index].querySelector("input") as Node;
const grantsSent = (rpcs: { p_action: string }[]) =>
  rpcs.filter((r) => r.p_action === "agent_grant");
const readsOfAuth = (calls: string[]) =>
  calls.filter((c) => c === "GET /auth/v1/oauth/authorizations/auth1").length;

Deno.test("Droits actuels : niveau repris, écriture perdue avec le rôle, calendrier inaccessible ignoré", () => {
  assertEquals(
    flow.currentRights([
      { calendar_id: "cal-famille", writable: true },
      { calendar_id: "cal-coloc", writable: false },
      { calendar_id: "cal-parents", writable: true },
      { calendar_id: "parti", writable: true },
    ], CALENDARS),
    { "cal-famille": "write", "cal-coloc": "read", "cal-parents": "read" },
  );
  assertEquals(flow.currentRights([], CALENDARS), {});
});

Deno.test("Reconnexion : choix affiché avec les droits actuels, rien d’envoyé à Auth ni écrit", async () => {
  await runPage(
    { calendars: CALENDARS, review: [known()], detailsBody: BACK },
    ({ els, calls, rpcs, assigned, focused }) => {
      assertEquals(els.consent.hidden, false);
      assertEquals(els.client.textContent, "ChatGPT est déjà autorisé");
      assertEquals(els.target.textContent, "Retour vers chatgpt.com.");
      assertEquals(
        els.status.textContent,
        "Vos choix actuels sont cochés. Modifiez-les, ou gardez-les tels quels.",
      );
      assertEquals(checkedIds(els), ["cal-famille"]);
      const select = rows(els)[0].querySelector("select") as Node;
      assertEquals(select.value, "write");
      assertEquals(
        (rows(els)[0].querySelector(".right") as Node).textContent,
        "L’assistant pourra consulter, ajouter, modifier et supprimer des menus.",
      );
      assertEquals(
        (rows(els)[1].querySelector("select") as Node).value,
        "read",
        "calendrier à ajouter : lecture seule",
      );
      assertEquals(els.approve.textContent, "Enregistrer ces accès");
      assertEquals([els.keep.hidden, els.deny.hidden, els.doubt.hidden], [
        false,
        true,
        false,
      ]);
      assertEquals(focused.at(-1), "client");
      assertEquals(readsOfAuth(calls), 0, "demande approuvée sans geste");
      assertEquals(grantsSent(rpcs).length, 0);
      assertEquals(assigned, []);
    },
  );
});

Deno.test("Reconnexion : ajout de B, retrait de A, droits écrits une fois puis départ", async () => {
  await runPage(
    { calendars: CALENDARS, review: [known()], detailsBody: BACK },
    async ({ els, calls, rpcs, assigned }) => {
      box(els, 0).checked = false;
      box(els, 1).checked = true;
      els.approve.listeners.click();
      els.approve.listeners.click();
      await settle();
      const sent = grantsSent(rpcs) as unknown as {
        p_args: Record<string, unknown>;
      }[];
      assertEquals(sent.length, 1);
      assertEquals(sent[0].p_args.client_id, "c1");
      assertEquals(sent[0].p_args.calendars, [{
        id: "cal-coloc",
        writable: false,
      }]);
      assertEquals(readsOfAuth(calls), 1);
      assertEquals(consentCalls(calls).length, 0);
      assertEquals(assigned, [RETURN]);
      assertEquals(els.consent.hidden, true);
      assertEquals(
        els.status.textContent,
        "Accès enregistrés. Retour vers votre agent…",
      );
    },
  );
});

Deno.test("Reconnexion : « Garder » n’écrit rien, même après avoir changé les cases", async () => {
  await runPage(
    { calendars: CALENDARS, review: [known()], detailsBody: BACK },
    async ({ els, rpcs, assigned }) => {
      box(els, 0).checked = false;
      box(els, 2).checked = true;
      els.keep.listeners.click();
      await settle();
      assertEquals(grantsSent(rpcs).length, 0);
      assertEquals(assigned, [RETURN]);
      assertEquals(
        els.status.textContent,
        "Accès inchangés. Retour vers votre agent…",
      );
    },
  );
});

Deno.test("Reconnexion : au moins un calendrier, sans appel à Auth", async () => {
  await runPage(
    { calendars: CALENDARS, review: [known()], detailsBody: BACK },
    async ({ els, calls, rpcs, assigned }) => {
      box(els, 0).checked = false;
      els.approve.listeners.click();
      await settle();
      assertEquals(
        els["consent-error"].textContent,
        "Sélectionnez au moins un calendrier.",
      );
      assertEquals(readsOfAuth(calls), 0);
      assertEquals(grantsSent(rpcs).length, 0);
      assertEquals(assigned, []);
    },
  );
});

Deno.test("Reconnexion : plus aucun droit utilisable, « Garder » masqué ; aucun calendrier, premier à nommer", async () => {
  const lost = known([{ calendar_id: "parti", writable: true }]);
  await runPage({ calendars: CALENDARS, review: [lost] }, ({ els }) => {
    assertEquals(els.keep.hidden, true);
    assertEquals(checkedIds(els), []);
    assert(els.status.textContent.startsWith("Cet agent n’a plus accès"));
  });
  await runPage(
    { calendars: CALENDARS.slice(0, 1), review: [lost] },
    ({ els }) => {
      assertEquals(checkedIds(els), ["cal-famille"]);
      assertEquals(
        (rows(els)[0].querySelector("select") as Node).value,
        "read",
      );
    },
  );
  await runPage({ calendars: [], review: [lost] }, ({ els }) => {
    assertEquals(els.status.textContent, "Donnez un nom à votre premier calendrier.");
    assertEquals(els.keep.hidden, true);
    assertEquals(els.approve.textContent, "Enregistrer ces accès");
  });
});

for (const button of ["approve", "keep"]) {
  Deno.test(`Reconnexion : demande expirée ou réponse d’Auth perdue avant « ${button} » : rien d’écrit`, async () => {
    await runPage(
      { calendars: CALENDARS, review: [known()], authorizationStatus: 404 },
      async ({ els, rpcs, assigned }) => {
        els[button].listeners.click();
        await settle();
        assertEquals(els.refused.hidden, false);
        assertEquals(els["refused-text"].textContent, UNCHANGED);
        assertEquals(grantsSent(rpcs).length, 0);
        assertEquals(assigned, []);
      },
    );
    // Réponse perdue : Auth a pu approuver. Le second essai est refusé, et rien n'a été écrit.
    await runPage(
      {
        calendars: CALENDARS,
        review: [known()],
        authorizationPlan: ["offline", 400],
      },
      async ({ els, rpcs, assigned }) => {
        els[button].listeners.click();
        await settle();
        assertEquals(els.consent.hidden, false);
        assert(els["consent-error"].textContent.includes("injoignable"));
        els[button].listeners.click();
        await settle();
        assertEquals(els["refused-text"].textContent, UNCHANGED);
        assertEquals(grantsSent(rpcs).length, 0);
        assertEquals(assigned, []);
      },
    );
  });

  Deno.test(`Reconnexion : accord révoqué pendant l’affichage, « ${button} » ne recrée rien`, async () => {
    await runPage(
      { calendars: CALENDARS, review: [known()] },
      async ({ els, calls, rpcs, assigned }) => {
        els[button].listeners.click();
        await settle();
        assertEquals(els.client.textContent, "codex demande un accès");
        assertEquals([els.keep.hidden, els.deny.hidden, els.doubt.hidden], [
          true,
          false,
          true,
        ]);
        assertEquals(checkedIds(els), [], "anciens droits encore cochés");
        assertEquals(grantsSent(rpcs).length, 0);
        assertEquals(consentCalls(calls).length, 0);
        assertEquals(assigned, []);
      },
    );
    // Calendriers illisibles à cet instant : l'ancien écran et ses boutons ne restent pas.
    for (const failure of [503, 400]) {
      await runPage(
        {
          calendars: CALENDARS,
          review: [known(), null],
          rpcPlan: { calendars_list: [200, failure, 200] },
        },
        async ({ els, rpcs }) => {
          els[button].listeners.click();
          await settle();
          assertEquals([els.consent.hidden, els.retry.hidden], [true, false]);
          els["retry-button"].listeners.click();
          await settle();
          assertEquals(els.client.textContent, "codex demande un accès");
          assertEquals(grantsSent(rpcs).length, 0);
        },
      );
    }
  });

  Deno.test(`Reconnexion : délai 127.0.0.1 dépassé, « ${button} » désactivé et sans effet`, async () => {
    await runPage(
      { calendars: CALENDARS, review: [known(undefined, codex)] },
      async ({ els, calls, rpcs, tick }) => {
        assertEquals(els.deadline.hidden, false);
        tick(300000);
        assertEquals(els[button].disabled, true);
        els[button].listeners.click();
        await settle();
        assertEquals(readsOfAuth(calls), 0);
        assertEquals(grantsSent(rpcs).length, 0);
      },
    );
  });
}

Deno.test("Reconnexion : écriture refusée ou perdue, sélection gardée, puis reprise sans relire Auth", async () => {
  for (const failure of [403, 503, "offline"] as const) {
    await runPage(
      {
        calendars: CALENDARS,
        review: [known()],
        detailsBody: BACK,
        rpcPlan: { agent_grant: [failure, 200] },
      },
      async ({ els, calls, rpcs, assigned }) => {
        box(els, 1).checked = true;
        els.approve.listeners.click();
        await settle();
        assertEquals(assigned, [], "départ sans droits écrits");
        assertEquals(els.consent.hidden, false);
        assertEquals(els["consent-error"].hidden, false);
        assertEquals(checkedIds(els), ["cal-famille", "cal-coloc"]);
        // Refus : annulé en bloc. Réponse perdue : droits peut-être écrits, « Garder » ne serait plus vrai.
        assertEquals([els.keep.hidden, els.doubt.hidden], [
          failure !== 403,
          failure !== 403,
        ]);
        assertEquals(
          els["consent-error"].textContent.startsWith(
            "Vos accès sont peut-être",
          ),
          failure !== 403,
        );
        els.approve.listeners.click();
        await settle();
        assertEquals(grantsSent(rpcs).length, 2);
        assertEquals(readsOfAuth(calls), 1);
        assertEquals(assigned, [RETURN]);
      },
    );
  }
});

Deno.test("Reconnexion : agent révoqué entre deux essais, l’accès n’est pas recréé", async () => {
  await runPage(
    {
      calendars: CALENDARS,
      review: [known()],
      detailsBody: BACK,
      rpcPlan: { agent_grant: [403, 200] },
      grants: [{ client_id: "autre" }],
    },
    async ({ els, rpcs, assigned }) => {
      els.approve.listeners.click();
      await settle();
      els.approve.listeners.click();
      await settle();
      assertEquals(grantsSent(rpcs).length, 1);
      assertEquals(assigned, []);
      assertEquals(
        els["refused-text"].textContent,
        "Cet agent n’a plus accès à vos calendriers. Relancez la connexion depuis votre agent.",
      );
    },
  );
});

Deno.test("Reconnexion : retour non pris en charge, aucun droit écrit", async () => {
  await runPage(
    {
      calendars: CALENDARS,
      review: [known()],
      detailsBody: { redirect_url: "http://example.com/cb" },
    },
    async ({ els, rpcs, assigned }) => {
      els.approve.listeners.click();
      await settle();
      assertEquals(
        els["consent-error"].textContent,
        "Adresse de retour non prise en charge.",
      );
      assertEquals(grantsSent(rpcs).length, 0);
      assertEquals(assigned, []);
    },
  );
});

Deno.test("Lecture préalable en échec : « Réessayer », jamais de repli sur Auth", async () => {
  for (const failure of [404, 400, 503, "offline", {}]) {
    await runPage(
      { calendars: CALENDARS, review: [failure, known()], detailsBody: BACK },
      async ({ els, calls, assigned }) => {
        assertEquals(els.retry.hidden, false);
        assertEquals(readsOfAuth(calls), 0);
        assertEquals(assigned, []);
        els["retry-button"].listeners.click();
        await settle();
        assertEquals(els.client.textContent, "ChatGPT est déjà autorisé");
      },
    );
  }
  await runPage({ review: [401] }, ({ els }) => {
    assertEquals(els.login.hidden, false);
    assert(els["send-error"].textContent.includes("session"));
  });
});

Deno.test("Reconnexion : changement de compte, la demande n’est pas encore liée", async () => {
  await runPage(
    { calendars: CALENDARS, review: [known(), null] },
    async ({ els, el, calls }) => {
      els.logout.listeners.click();
      await settle();
      assertEquals(readsOfAuth(calls), 0);
      el("email").value = "autre@example.invalid";
      els.send.listeners.click();
      await settle();
      el("code").value = "123456";
      els.check.listeners.click();
      await settle();
      assertEquals(els.client.textContent, "codex demande un accès");
      assertEquals(checkedIds(els), []);
      assertEquals([els.keep.hidden, els.deny.hidden], [true, false]);
    },
  );
});

// #398 : compte sans calendrier, le premier se crée sur place. Mêmes règles que FirstCalendar dans l'app.
const field = (els: Record<string, El>, id: string) =>
  descendants((els.calendars ?? {}) as { children?: Node[] }).find((n) => n.id === id);
const fire = (n: Node, type: string) => (n.listeners as Record<string, () => void>)[type]();
const typeName = (els: Record<string, El>, value: string) => {
  const name = field(els, "first-name")!;
  name.value = value;
  fire(name, "input");
};
const uncheckWriting = (els: Record<string, El>) => {
  const write = field(els, "first-write")!;
  write.checked = false;
  fire(write, "change");
};
const press = async (els: Record<string, El>, id = "approve") => {
  els[id].listeners.click();
  await settle();
};
type Rpc = { p_action: string; p_args: Record<string, unknown> };
const creations = (rpcs: Rpc[]) => rpcs.filter((r) => r.p_action === "calendar_create").map((r) => r.p_args);
const granted = (rpcs: Rpc[]) => rpcs.filter((r) => r.p_action === "agent_grant").map((r) => r.p_args.calendars);
const AGENT = "https://claude.ai/api/mcp/auth_callback?code=x";
const FAILURE = "Le calendrier n’a pas pu être créé. Vérifiez la connexion, puis réessayez.";
const UNSURE = "Le calendrier a peut-être été créé. Relisez vos calendriers avant de recommencer.";
const CHANGED = "Vos calendriers ont changé. Vérifiez ceux que vous partagez, puis réessayez.";

Deno.test("Premier calendrier : nommé, créé, partagé en écriture, puis accord", async () => {
  await runPage({}, async ({ els, rpcs, calls, assigned, calendars }) => {
    assertEquals(els.status.textContent, "Donnez un nom à votre premier calendrier.");
    assertEquals(field(els, "first-name")!.value, "Menus du foyer");
    assertEquals(field(els, "first-write")!.checked, true);
    assertEquals(field(els, "first-name-problem")!.hidden, true);
    assertEquals([els.approve.textContent, els.approve.disabled], ["Autoriser", false]);
    assertEquals(creations(rpcs), [], "rien de créé sans un geste");
    typeName(els, "  Menus <b>d’été</b> ");
    els.approve.listeners.click();
    assertEquals(field(els, "first-name")!.disabled, true, "nom figé pendant la création");
    await press(els);
    assertEquals(creations(rpcs).map((c) => c.name), ["Menus <b>d’été</b>"]);
    assertEquals(granted(rpcs), [[{ id: "neuf-1", writable: true }]]);
    assertEquals(rpcs.map((r) => r.p_action), ["calendars_list", "calendar_create", "agent_grant"]);
    assertEquals(consentCalls(calls).length, 1);
    assertEquals(assigned, [AGENT]);
    assertEquals(calendars.length, 1);
  });
  assert(!/innerHTML|insertAdjacentHTML/.test(await Deno.readTextFile("site/oauth/oauth.js")));
});

Deno.test("Premier calendrier : nom vide ou trop long, « Autoriser » inactif et raison sous le champ", async () => {
  await runPage({}, async ({ els, rpcs }) => {
    const problem = field(els, "first-name-problem")!;
    const name = field(els, "first-name")!;
    const invalid = () => (name.attributes as Record<string, string>)["aria-invalid"];
    assertEquals((problem.attributes as Record<string, string>).role, "alert");
    for (
      const [value, text] of [
        ["", "Donnez un nom au calendrier pour continuer."],
        [" \n ", "Donnez un nom au calendrier pour continuer."],
        ["a".repeat(101), "Ce nom est trop long : 100 caractères au plus."],
        ["🍲".repeat(101), "Ce nom est trop long : 100 caractères au plus."],
      ]
    ) {
      typeName(els, value);
      assertEquals([problem.textContent, problem.hidden, invalid()], [text, false, "true"]);
      assertEquals([els.approve.disabled, els.deny.disabled], [true, false]);
      await press(els);
    }
    assertEquals(creations(rpcs), []);
    // Points de code, comme char_length : 100 émojis passent, espaces autour non comptés.
    typeName(els, " " + "🍲".repeat(100) + " ");
    assertEquals([problem.hidden, invalid(), els.approve.disabled], [true, "false", false]);
    await press(els);
    assertEquals(creations(rpcs).map((c) => c.name), ["🍲".repeat(100)]);
  });
});

Deno.test("Premier calendrier : création en échec, saisie et droit décoché gardés, même demande renvoyée", async () => {
  for (const failure of ["offline", 503, 429] as const) {
    await runPage({ createPlan: [failure, "ok"] }, async ({ els, rpcs, assigned, calendars }) => {
      typeName(els, "Vacances");
      uncheckWriting(els);
      await press(els);
      assertEquals([els["consent-error"].textContent, els["consent-error"].hidden], [FAILURE, false]);
      assertEquals([field(els, "first-name")!.value, field(els, "first-write")!.checked], ["Vacances", false]);
      assertEquals([els.approve.disabled, field(els, "first-name")!.disabled ?? false], [false, false]);
      assertEquals([granted(rpcs), assigned], [[], []]);
      await press(els);
      const [one, two] = creations(rpcs);
      assertEquals(one, two, "même numéro de demande");
      assertEquals(granted(rpcs), [[{ id: "neuf-1", writable: false }]]);
      assertEquals([assigned, calendars.length], [[AGENT], 1]);
    });
  }
});

Deno.test("Premier calendrier : réponse perdue ou illisible, calendrier retrouvé sans doublon", async () => {
  for (const outcome of ["lost", "malformed"] as const) {
    for (const writable of [true, false]) {
      await runPage({ createPlan: [outcome] }, async ({ els, rpcs, assigned, calendars }) => {
        if (!writable) uncheckWriting(els);
        await press(els);
        assertEquals(creations(rpcs).length, 1);
        assertEquals(granted(rpcs), [[{ id: "neuf-1", writable }]]);
        assertEquals([assigned, calendars.length], [[AGENT], 1]);
      });
    }
  }
});

Deno.test("Premier calendrier : réponse perdue puis liste illisible, « Réessayer » relit avant tout", async () => {
  for (const second of ["offline", 503, 400] as const) {
    await runPage(
      { createPlan: ["lost"], rpcPlan: { calendars_list: [200, second, 200] } },
      async ({ els, rpcs, assigned, calendars, focused }) => {
        uncheckWriting(els);
        await press(els);
        assertEquals([els.retry.hidden, els.consent.hidden], [false, true]);
        assertEquals(els["retry-text"].textContent, UNSURE);
        assertEquals(focused.at(-1), "retry-button");
        await press(els, "retry-button");
        // Retrouvé : coché avec le droit choisi, partagé seulement au prochain appui.
        assertEquals(checkedIds(els), ["neuf-1"]);
        assertEquals((rows(els)[0].querySelector("select") as Node).value, "read");
        assertEquals([granted(rpcs), assigned], [[], []]);
        await press(els);
        assertEquals([creations(rpcs).length, calendars.length], [1, 1]);
        assertEquals(granted(rpcs), [[{ id: "neuf-1", writable: false }]]);
        assertEquals(assigned, [AGENT]);
      },
    );
  }
});

Deno.test("Premier calendrier : première demande arrivée en retard, un autre nom ne fait pas de doublon", async () => {
  await runPage({
    createPlan: ["lost", "ok"],
    // La liste relue ne montre pas encore le calendrier ; la suivante, si.
    beforeList: { 1: (c) => late.push(...c.splice(0)), 2: (c) => void c.push(...late.splice(0)) },
  }, async ({ els, rpcs, assigned, calendars }) => {
    await press(els);
    assertEquals(els["consent-error"].textContent, FAILURE);
    typeName(els, "Autre nom");
    await press(els);
    assertEquals(els["consent-error"].textContent, CHANGED);
    assertEquals([calendars.length, granted(rpcs), assigned], [1, [], []]);
    assertEquals((rows(els)[0].querySelector("select") as Node).value, "read");
  });
});
const late: { id: string; name: string; role?: string }[] = [];

Deno.test("Premier calendrier : un autre calendrier apparu entre-temps n’est jamais partagé d’office", async () => {
  await runPage({
    createPlan: [503],
    beforeList: { 1: (c) => void c.push({ id: "invite", name: "Menus du foyer", role: "editor" }) },
  }, async ({ els, rpcs, assigned }) => {
    await press(els);
    assertEquals(els["consent-error"].textContent, CHANGED);
    assertEquals([granted(rpcs), assigned], [[], []]);
    assertEquals(els.approve.textContent, "", "libellé habituel de la page");
    await press(els);
    assertEquals(granted(rpcs), [[{ id: "invite", writable: false }]]);
    assertEquals(creations(rpcs).length, 1);
  });
});

Deno.test("Premier calendrier : partage ou accord en échec, le nouvel essai ne recrée rien", async () => {
  for (const failure of ["offline", 503, 403] as const) {
    await runPage({ rpcPlan: { agent_grant: [failure, 200] } }, async ({ els, rpcs, assigned, calendars }) => {
      uncheckWriting(els);
      await press(els);
      assertEquals(els["consent-error"].hidden, false);
      assertEquals([checkedIds(els), assigned], [["neuf-1"], []]);
      await press(els);
      assertEquals([creations(rpcs).length, calendars.length], [1, 1]);
      assertEquals(granted(rpcs), Array(2).fill([{ id: "neuf-1", writable: false }]));
      assertEquals(assigned, [AGENT]);
    });
  }
  const options: { consentStatus?: number } = { consentStatus: 503 };
  await runPage(options, async ({ els, rpcs, assigned }) => {
    await press(els);
    assertEquals([els["consent-error"].hidden, assigned], [false, []]);
    options.consentStatus = 200;
    await press(els);
    assertEquals(creations(rpcs).length, 1);
    assertEquals(granted(rpcs), Array(2).fill([{ id: "neuf-1", writable: true }]));
    assertEquals(assigned, [AGENT]);
  });
});

Deno.test("Premier calendrier : créé puis supprimé ailleurs, un nouvel essai le recrée", async () => {
  await runPage({
    createPlan: ["lost", "ok"],
    beforeList: { 1: (c) => void c.splice(0) },
  }, async ({ els, rpcs, assigned }) => {
    await press(els);
    await press(els);
    assertEquals([els["consent-error"].textContent, els.login.hidden], [FAILURE, true], "session gardée");
    await press(els);
    const ids = creations(rpcs).map((c) => c.request_id);
    assertEquals([ids[0] === ids[1], ids[1] === ids[2]], [true, false]);
    assertEquals(assigned, [AGENT]);
  });
});

Deno.test("Premier calendrier : liste illisible, pas de champ ; refus, rien de créé", async () => {
  await runPage({ rpcPlan: { calendars_list: [503, 200] } }, async ({ els, rpcs }) => {
    assertEquals([els.retry.hidden, els.consent.hidden], [false, true]);
    assertEquals(field(els, "first-name"), undefined);
    await press(els, "retry-button");
    assertEquals(field(els, "first-name")!.value, "Menus du foyer");
    await press(els, "deny");
    assertEquals([creations(rpcs), granted(rpcs)], [[], []]);
  });
});

Deno.test("Premier calendrier : session perdue pendant la création, retour à l’identification", async () => {
  await runPage({ createPlan: [401] }, async ({ els, rpcs, assigned }) => {
    await press(els);
    assertEquals([els.login.hidden, els.consent.hidden], [false, true]);
    assertEquals([granted(rpcs), assigned], [[], []]);
  });
});

Deno.test("Premier calendrier : autre compte, rien de la saisie de l’ancien", async () => {
  await runPage(
    { verifyBody: { access_token: "j", refresh_token: "r", user: { email: "autre@example.invalid" } } },
    async ({ els, el }) => {
      typeName(els, "Nom privé");
      uncheckWriting(els);
      await press(els, "logout");
      el("email").value = "autre@example.invalid";
      await press(els, "send");
      await press(els, "check");
      assertEquals([field(els, "first-name")!.value, field(els, "first-write")!.checked], ["Menus du foyer", true]);
    },
  );
});

Deno.test("Premier calendrier : délai de l’agent dépassé, rien de créé", async () => {
  await runPage({}, async ({ els, rpcs, tick }) => {
    tick(300000);
    typeName(els, "Vacances");
    assertEquals(els.approve.disabled, true);
    await press(els);
    assertEquals(creations(rpcs), []);
  });
});

Deno.test("Premier calendrier : agent déjà autorisé, créé puis droits écrits et départ", async () => {
  await runPage({ review: [known([])], detailsBody: BACK }, async ({ els, rpcs, calls, assigned }) => {
    await press(els);
    assertEquals(creations(rpcs).length, 1);
    assertEquals(granted(rpcs), [[{ id: "neuf-1", writable: true }]]);
    assertEquals([readsOfAuth(calls), assigned], [1, [RETURN]]);
  });
  // Demande expirée après la création : la page ne dit pas qu'elle n'a rien modifié.
  await runPage({ review: [known([])], authorizationStatus: 404 }, async ({ els, rpcs }) => {
    await press(els);
    assertEquals(granted(rpcs), []);
    assertEquals(
      els["refused-text"].textContent,
      "Votre calendrier a été créé, mais les accès de votre agent n’ont pas changé. Relancez la connexion depuis votre agent.",
    );
  });
  // Accord révoqué pendant l'affichage : écran d'une première connexion, droit choisi gardé.
  await runPage({ review: [known([])] }, async ({ els, rpcs }) => {
    await press(els);
    assertEquals([checkedIds(els), granted(rpcs)], [["neuf-1"], []]);
    assertEquals((rows(els)[0].querySelector("select") as Node).value, "write");
  });
});

Deno.test("Compte avec calendriers : ni champ ni création", async () => {
  await runPage({ calendars: CALENDARS.slice(0, 1) }, async ({ els, rpcs }) => {
    assertEquals(field(els, "first-name"), undefined);
    assertEquals((rows(els)[0].querySelector("select") as Node).value, "read");
    await press(els);
    assertEquals(creations(rpcs), []);
    assertEquals(granted(rpcs), [[{ id: "cal-famille", writable: false }]]);
  });
});

// Page /oauth/, approbation dans l'app (#158, lot 2) : pairing.js dans un DOM minimal, sans réseau.
import { assert, assertEquals } from "jsr:@std/assert@1";

type El = {
  hidden: boolean;
  textContent: string;
  href: string;
  listeners: Record<string, () => unknown>;
  focus(): void;
  addEventListener(type: string, fn: () => unknown): void;
  setAttribute(): void;
  append(): void;
  replaceChildren(): void;
};
const element = (): El => {
  const el: El = {
    hidden: true,
    textContent: "",
    href: "",
    listeners: {},
    focus() {},
    addEventListener(type, fn) {
      el.listeners[type] = fn;
    },
    setAttribute() {},
    append() {},
    replaceChildren() {},
  };
  return el;
};

import "../site/oauth/pairing.js";

type Fetch = (url: string, init: { body: string; signal: AbortSignal; keepalive?: boolean }) => Promise<Response>;
async function open(answers: Record<string, unknown>[], phone = true, over: { fetch?: Fetch; qrcode?: undefined } = {}) {
  const elements: Record<string, El> = {};
  const calls: string[] = [], kept: string[] = [], status: string[] = [], redirects: string[] = [];
  let leaves = 0;
  const scope = {
    PARCOURSES_OAUTH: { url: "https://x.test", key: "k" },
    document: {
      getElementById: (id: string) => elements[id] ??= element(),
      createElementNS: element,
    },
    sessionStorage: { getItem: () => null, setItem() {}, removeItem() {} },
    matchMedia: () => ({ matches: phone }),
    qrcode: () => ({ addData() {}, make() {}, getModuleCount: () => 1, isDark: () => true }),
    navigator: { clipboard: { writeText: () => Promise.resolve() } },
    fetch: (_url: string, init: { body: string; keepalive?: boolean }) => {
      calls.push(JSON.parse(init.body).action);
      if (init.keepalive) kept.push(calls.at(-1)!);
      const next = answers.shift() ?? { state: "pending" };
      return Promise.resolve(Response.json(next, { status: next.error ? 404 : 200 }));
    },
    // Sondage immédiat : le test n'attend pas les deux secondes.
    setTimeout: (fn: () => void) => setTimeout(fn, 1),
    clearTimeout,
    PAIRING_TIMEOUT_MS: 20,
    ...over,
  };
  const target = globalThis as typeof globalThis & {
    ParcoursesPairing: { start(page: unknown, env: typeof scope): Promise<void> };
  };
  await target.ParcoursesPairing.start({
    authorizationId: "a",
    enter() {},
    leave() {
      leaves++;
    },
    status: (text: string) => status.push(text),
    announce() {},
    redirect: (url: string) => redirects.push(url),
  }, scope);
  await new Promise((r) => setTimeout(r, 30));
  return { elements, calls, kept, status, redirects, left: () => leaves > 0, leaves: () => leaves };
}
const started = { claim_secret: "s".repeat(43), code: "7K3M9QXZ", expires_in: 200, loopback: false };

Deno.test("Fonction absente : retour au code e-mail", async () => {
  const page = await open([{ error: "not_found" }]);
  assert(page.left());
  assertEquals(page.calls, ["start"]);
});

Deno.test("Accord : code affiché, accusé de réception puis retour vers l'agent", async () => {
  const page = await open([started, { state: "claimed" }, {
    state: "approved",
    redirect_url: "https://claude.ai/cb?code=1",
  }, { state: "delivered" }]);
  assertEquals(page.elements["pairing-code"].textContent, "7K3M-9QXZ");
  assertEquals(page.elements["pairing-open"].href, `parcourses://oauth-pairing#${"s".repeat(43)}.7K3M9QXZ`);
  assertEquals(page.redirects, ["https://claude.ai/cb?code=1"]);
  assertEquals(page.calls, ["start", "poll", "poll", "ack"]);
  // Seul l'accusé doit survivre au départ de la page (#335) ; voir aussi oauth_pairing_browser_test.ts.
  assertEquals(page.kept, ["ack"]);
});

Deno.test("Ordinateur : QR, pas de bouton d'ouverture", async () => {
  const page = await open([started, { state: "expired" }], false);
  assertEquals(page.elements["pairing-qr"].hidden, false);
  assertEquals(page.elements["pairing-open"].hidden, true);
});

Deno.test("Expiration : arrêt du sondage et message", async () => {
  const page = await open([started, { state: "expired" }]);
  assertEquals(page.calls, ["start", "poll"]);
  assert(page.status.at(-1)!.includes("expiré"));
  assert(!page.left());
});

Deno.test("Pannes de start : toutes ramènent au code e-mail", async () => {
  const failures: Record<string, Fetch> = {
    "réseau ou CORS": () => Promise.reject(new TypeError("Failed to fetch")),
    "corps HTML": () => Promise.resolve(new Response("<html>", { status: 502 })),
    "requête sans réponse": (_url, { signal }) =>
      new Promise((_, reject) => signal.addEventListener("abort", () => reject(signal.reason))),
  };
  for (const [name, fetch] of Object.entries(failures)) {
    assert((await open([], true, { fetch })).left(), name);
  }
});

Deno.test("QR indisponible : le code court reste affiché", async () => {
  const page = await open([started, { state: "expired" }], false, { qrcode: undefined });
  assertEquals(page.elements["pairing-qr"].hidden, true);
  assertEquals(page.elements["pairing-code"].textContent, "7K3M-9QXZ");
  assert(page.elements["pairing-hint"].textContent.startsWith("Saisissez le code"));
});

/** Page ouverte dont le serveur répond selon l'action ; le sondage attend `poll`. */
async function choosingEmail(cancel: () => Promise<Response>, poll: () => Record<string, unknown>, expires_in = 200) {
  const page = await open([], true, {
    fetch: (_url, { body }) => {
      const { action } = JSON.parse(body);
      if (action === "start") return Promise.resolve(Response.json({ ...started, expires_in }));
      if (action === "cancel") return cancel();
      return Promise.resolve(Response.json(action === "poll" ? poll() : {}));
    },
  });
  await page.elements["pairing-email"].listeners.click();
  return page;
}
const lost = () => Promise.reject(new TypeError("Failed to fetch"));
const settle = () => new Promise((r) => setTimeout(r, 30));

Deno.test("Réponse à cancel perdue, puis expired : la page revient au code e-mail", async () => {
  let state = "pending";
  const page = await choosingEmail(() => {
    state = "expired";
    return lost();
  }, () => ({ state }));
  await settle();
  assert(page.left());
  assertEquals(page.elements["pairing"].hidden, true);
  assert(!page.status.some((text) => text.includes("expiré")));
});

Deno.test("Réponse à cancel perdue, décision prise dans l'app : elle l'emporte", async () => {
  let answer: Record<string, unknown> = { state: "pending" };
  const page = await choosingEmail(() => {
    answer = { state: "approved", redirect_url: "https://claude.ai/cb?code=1" };
    return lost();
  }, () => answer);
  await settle();
  assert(!page.left());
  assertEquals(page.redirects, ["https://claude.ai/cb?code=1"]);
});

Deno.test("Expired reçu pendant que cancel attend : un seul retour au code e-mail", async () => {
  let state = "pending";
  const page = await choosingEmail(async () => {
    state = "expired";
    await new Promise((r) => setTimeout(r, 15));
    return Response.json({ state: "cancelled" });
  }, () => ({ state }));
  await settle();
  assertEquals(page.leaves(), 1);
});

Deno.test("Échéance locale après le choix de l'e-mail : retour au code e-mail", async () => {
  const page = await choosingEmail(lost, () => ({ state: "pending" }), 0.2);
  assert(!page.left());
  await new Promise((r) => setTimeout(r, 300));
  assertEquals(page.leaves(), 1);
  assert(!page.status.some((text) => text.includes("a expiré")));
});

Deno.test("cancel échoue après l'accord : le message d'accord reste", async () => {
  let answer: Record<string, unknown> = { state: "pending" };
  const page = await choosingEmail(async () => {
    answer = { state: "approved", redirect_url: "https://claude.ai/cb?code=1" };
    await new Promise((r) => setTimeout(r, 15));
    return lost();
  }, () => answer);
  await settle();
  assert(page.status.at(-1)!.startsWith("Accès autorisé"));
});

Deno.test("Réponse incomplète de start : retour au code e-mail", async () => {
  for (const missing of ["claim_secret", "code", "expires_in"]) {
    const page = await open([{ ...started, [missing]: undefined }]);
    assert(page.left(), missing);
    assertEquals(page.calls, ["start"], missing);
  }
});

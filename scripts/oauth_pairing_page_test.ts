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

const source = await Deno.readTextFile(new URL("../site/oauth/pairing.js", import.meta.url));

async function open(answers: Record<string, unknown>[], phone = true) {
  const elements: Record<string, El> = {};
  const calls: string[] = [], status: string[] = [], redirects: string[] = [];
  let left = false;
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
    fetch: (_url: string, init: { body: string }) => {
      calls.push(JSON.parse(init.body).action);
      const next = answers.shift() ?? { state: "pending" };
      return Promise.resolve(Response.json(next, { status: next.error ? 404 : 200 }));
    },
    // Sondage immédiat : le test n'attend pas les deux secondes.
    setTimeout: (fn: () => void) => setTimeout(fn, 1),
    clearTimeout,
  };
  const target = {} as { ParcoursesPairing: { start(page: unknown): Promise<void> } };
  new Function("globalThis", ...Object.keys(scope), source)(target, ...Object.values(scope));
  await target.ParcoursesPairing.start({
    authorizationId: "a",
    enter() {},
    leave() {
      left = true;
    },
    status: (text: string) => status.push(text),
    announce() {},
    redirect: (url: string) => redirects.push(url),
  });
  await new Promise((r) => setTimeout(r, 30));
  return { elements, calls, status, redirects, left: () => left };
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
});

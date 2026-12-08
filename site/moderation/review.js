"use strict";
// Règles de la page /moderation/ (#173 §8 et §12), sans DOM, testées par scripts/moderation_page_test.ts.
// Le jeton (32 octets en base64url, 43 caractères) vient du fragment de l'URL : l'hébergeur ne le voit jamais. Il ne
// part que dans le corps d'un POST vers Supabase, sans Referer ni cookie, jamais dans une URL. L'aperçu
// (moderation_preview) ne change rien ; seul le clic sur « Réapprouver » appelle approve_product.
(() => {
  const TOKEN = /^[A-Za-z0-9_-]{43}$/;

  // Fragment sans « # » ; nul s'il n'a pas la forme d'un jeton (lien tronqué au copier-coller).
  function tokenFrom(hash) {
    const token = String(hash || "").replace(/^#/, "");
    return TOKEN.test(token) ? token : null;
  }

  // Appel d'une RPC : { kind: "ok", name, status } | { kind: "invalid" } | { kind: "network" }.
  async function call(config, fetchImpl, rpc, token) {
    let response;
    try {
      response = await fetchImpl(`${config.url}/rest/v1/rpc/${rpc}`, {
        method: "POST",
        headers: { apikey: config.key, "Content-Type": "application/json" },
        body: JSON.stringify({ p_token: token }),
        credentials: "omit",
        referrerPolicy: "no-referrer",
        cache: "no-store",
      });
    } catch {
      return { kind: "network" };
    }
    const data = await response.json().catch(() => null);
    if (response.ok && data && typeof data.name === "string" && typeof data.status === "string") {
      return { kind: "ok", name: data.name, status: data.status };
    }
    // Jeton inconnu ou expiré : P0001 not_found (réponse identique dans les deux cas).
    if (data && data.message === "not_found") return { kind: "invalid" };
    return { kind: "network" };
  }

  const preview = (config, fetchImpl, token) => call(config, fetchImpl, "moderation_preview", token);
  const approve = (config, fetchImpl, token) => call(config, fetchImpl, "approve_product", token);

  // Ce que montre la page : { title, text, action } ; action : "approve" (bouton Réapprouver), "retry" ou null.
  // clicked : réponse au clic sur « Réapprouver » (sinon, à l'ouverture de la page).
  function view(result, clicked) {
    if (!result) return { title: "Lien invalide ou expiré.", text: "", action: null };
    if (result.kind === "invalid") {
      return {
        title: "Lien invalide ou expiré.",
        text: "Le lien a peut-être été tronqué, ou la quarantaine du mot est terminée.",
        action: null,
      };
    }
    if (result.kind === "network") {
      return {
        title: "Connexion impossible.",
        text: "Vérifiez votre connexion, puis réessayez. Rien n'a changé.",
        action: "retry",
      };
    }
    if (result.status === "quarantined") {
      return {
        title: `Réapprouver « ${result.name} » ?`,
        text: "Ce mot est masqué pour tous depuis son signalement. Réapprouvé, il est de nouveau proposé, et les " +
          "signalements suivants sont ignorés.",
        action: "approve",
      };
    }
    if (result.status === "approved") {
      return clicked
        ? { title: `« ${result.name} » est de nouveau proposé.`, text: "", action: null }
        : { title: "Ce mot a déjà été réapprouvé.", text: `« ${result.name} »`, action: null };
    }
    if (result.status === "banned") return { title: "Ce mot a été banni.", text: `« ${result.name} »`, action: null };
    return { title: "Connexion impossible.", text: "Réponse inattendue. Réessayez.", action: "retry" };
  }

  globalThis.ParcoursesModeration = { tokenFrom, preview, approve, view };
})();

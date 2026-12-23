"use strict";
// Approbation d'une connexion dans l'app (#158, lot 2) : la page ouvre un jumelage, montre QR, bouton et code court,
// puis attend la décision. Aucune session ici : seuls les secrets de ce jumelage, gardés dans l'onglet.
// Toute panne avant la prise en charge ramène au code e-mail (fonction pas encore déployée comprise).
function createPairing(env) {
  const POLL_MS = 2000;
  // Au-delà, l'appel est abandonné : la page revient au code e-mail ou reprend son sondage.
  const TIMEOUT_MS = env.PAIRING_TIMEOUT_MS ?? 10000;
  const PREFIX = "parcourses.oauth.pairing.";
  const q = (id) => env.document.getElementById(id);
  const random = () => btoa(String.fromCodePoint(...crypto.getRandomValues(new Uint8Array(32))))
    .replaceAll("+", "-").replaceAll("/", "_").replaceAll("=", "");
  const EXPIRED = "Cette demande a expiré. Relancez la connexion depuis votre agent.";

  async function call(body, options) {
    const { url, key } = env.PARCOURSES_OAUTH ?? PARCOURSES_OAUTH;
    const response = await env.fetch(url + "/functions/v1/oauth-pairing", {
      method: "POST",
      headers: { apikey: key, "Content-Type": "application/json" },
      body: JSON.stringify(body),
      signal: AbortSignal.timeout(TIMEOUT_MS),
      ...options,
    });
    const data = await response.json();
    if (!response.ok || data.error) throw new Error(data.error || "unavailable");
    return data;
  }
  function stored(key) {
    try {
      return JSON.parse(env.sessionStorage.getItem(key) || "null");
    } catch {
      return null;
    }
  }
  function keep(key, value) {
    // Stockage indisponible : la mémoire de l'onglet suffit, sans survivre à un rechargement.
    try {
      if (value) env.sessionStorage.setItem(key, JSON.stringify(value));
      else env.sessionStorage.removeItem(key);
    } catch { /* rien */ }
  }
  function drawQR(container, text) {
    const code = env.qrcode(0, "M");
    code.addData(text);
    code.make();
    const size = code.getModuleCount(), ns = "http://www.w3.org/2000/svg";
    let path = "";
    for (let y = 0; y < size; y++) {
      for (let x = 0; x < size; x++) if (code.isDark(y, x)) path += `M${x} ${y}h1v1h-1z`;
    }
    const svg = env.document.createElementNS(ns, "svg"), shape = env.document.createElementNS(ns, "path");
    svg.setAttribute("viewBox", `0 0 ${size} ${size}`);
    svg.setAttribute("role", "img");
    svg.setAttribute("aria-label", "QR code à scanner avec l’appareil photo de votre téléphone");
    shape.setAttribute("d", path);
    svg.append(shape);
    container.replaceChildren(svg);
  }

  async function start(page) {
    const key = PREFIX + page.authorizationId;
    const browser = stored(key) || { id: crypto.randomUUID(), poll_secret: random() };
    keep(key, browser);
    let pairing;
    page.enter();
    page.status("Préparation de la demande…");
    try {
      pairing = await call({ action: "start", ...browser, authorization_id: page.authorizationId });
      if (!pairing.claim_secret || !pairing.code || !Number.isFinite(pairing.expires_in)) throw new Error("incomplete");
    } catch {
      keep(key, null);
      page.leave();
      return;
    }
    let stopped = false, timer = 0, state = "pending";
    const deadline = Date.now() + pairing.expires_in * 1000;
    const stop = () => {
      stopped = true;
      env.clearTimeout(timer);
    };
    const end = (message) => {
      stop();
      keep(key, null);
      q("pairing").hidden = true;
      page.status(message);
      page.announce(message);
    };
    // Code par e-mail choisi : gardé même si la réponse à `cancel` se perd, le sondage dira si la demande est fermée.
    let emailChosen = false;
    const toEmail = () => {
      stop();
      keep(key, null);
      q("pairing").hidden = true;
      page.leave();
    };
    const link = `${pairing.claim_secret}.${pairing.code}`;
    const phone = env.matchMedia("(pointer: coarse)").matches;
    q("pairing-open").href = "parcourses://oauth-pairing#" + link;
    q("pairing-open").hidden = !phone;
    q("pairing-qr").hidden = phone;
    let drawn = !phone;
    if (!phone) {
      try {
        drawQR(q("pairing-qr"), "https://parcourses.hadrien.eu/p/#" + link);
      } catch {
        // Script du QR code non chargé : le code court suffit.
        drawn = false;
        q("pairing-qr").hidden = true;
      }
    }
    const computerHint = drawn
      ? "Scannez ce code avec l’appareil photo de votre téléphone, où Parcourses est installé."
      : "Saisissez le code ci-dessous dans Parcourses, sur votre téléphone.";
    q("pairing-hint").textContent = (phone
      ? "Ouvrez Parcourses sur ce téléphone pour choisir les calendriers."
      : computerHint) +
      (pairing.loopback ? " Gardez cette page ouverte sur la machine où tourne votre agent." : "");
    q("pairing-code").textContent = pairing.code.slice(0, 4) + "-" + pairing.code.slice(4);
    q("pairing").hidden = false;
    page.status("En attente de votre accord dans l’app. La demande expire dans moins de 5 minutes.");
    q("pairing-title").focus();

    q("pairing-copy").addEventListener("click", async () => {
      try {
        await env.navigator.clipboard.writeText(q("pairing-code").textContent);
        page.announce("Code copié.");
      } catch {
        page.announce("Copie impossible : sélectionnez le code.");
      }
    });
    q("pairing-email").addEventListener("click", async () => {
      // Le jumelage est fermé côté serveur avant l'identification par e-mail : une seule voie peut décider.
      emailChosen = true;
      let answer;
      try {
        answer = await call({ action: "cancel", ...browser });
      } catch {
        if (stopped) return;
        page.status("Le service Parcourses est injoignable. Réessayez.");
        return;
      }
      // Le sondage a conclu entre-temps : décision de l'app ou retour au code e-mail déjà fait.
      if (stopped) return;
      if (answer.state !== "cancelled" && answer.state !== "expired") {
        page.status("Une décision est déjà en cours dans l’app. Patientez.");
        return;
      }
      toEmail();
    });

    const poll = async () => {
      if (stopped) return;
      let answer;
      try {
        answer = await call({ action: "poll", ...browser });
      } catch {
        answer = null;
      }
      if (stopped) return;
      if (answer?.redirect_url) {
        stop();
        // Accusé sans attente : le retour vers l'agent ne dépend pas de lui. `keepalive` : il aboutit même si la page
        // est déjà partie, sinon l'app ne saurait pas que le retour a été remis (#335).
        void call({ action: "ack", ...browser }, { keepalive: true }).catch(() => {});
        keep(key, null);
        q("pairing").hidden = true;
        page.status(answer.state === "denied" ? "Demande refusée. Retour vers votre agent…" : "Accès autorisé. Retour vers votre agent…");
        try {
          page.redirect(answer.redirect_url);
        } catch {
          page.status("Adresse de retour non prise en charge. Relancez la connexion depuis votre agent.");
        }
        return;
      }
      if (answer?.state === "denied") return end("Demande refusée dans l’app. Vous pouvez fermer cette page.");
      if (answer?.state === "failed") return end("La connexion n’a pas abouti. Relancez-la depuis votre agent.");
      if (answer?.state === "delivered") return end("Cette demande est terminée. Vous pouvez fermer cette page.");
      if (answer?.state === "expired" || Date.now() >= deadline) return emailChosen ? toEmail() : end(EXPIRED);
      if (answer && answer.state !== state) {
        state = answer.state;
        if (state === "claimed") page.status("Demande ouverte dans l’app : choisissez les calendriers.");
        if (state === "deciding") page.status("Décision en cours…");
        if (state === "pending") page.status("En attente de votre accord dans l’app.");
        q("pairing-email").hidden = state === "deciding";
      }
      timer = env.setTimeout(poll, POLL_MS);
    };
    timer = env.setTimeout(poll, POLL_MS);
  }

  return { start };
}

globalThis.ParcoursesPairing = {
  start: (page, env = globalThis) => createPairing(env).start(page),
};

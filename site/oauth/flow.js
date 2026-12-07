"use strict";
// Règles de la page de consentement, sans DOM, testées par scripts/oauth_flow_test.ts.
// Les clients natifs (Codex CLI, app Codex) reçoivent le code sur un récepteur 127.0.0.1 qu'ils ferment
// 300 s après avoir ouvert l'autorisation ; au-delà, le retour tombe sur une page morte. Ce récepteur n'est
// joignable que depuis un navigateur de la même machine (RFC 8252) : pas depuis une VM ou un autre appareil.
(() => {
  const LOOPBACK_HOSTS = new Set(["127.0.0.1", "localhost", "[::1]"]);
  // Marge sous les 300 s de Codex : la page s'ouvre une ou deux secondes après le lancement du client.
  const LOOPBACK_WINDOW_MS = 285000;
  // Le jeton de rafraîchissement conservé est celui d'une session complète : il ne sert qu'à relancer
  // rapidement une connexion d'agent, pas à rester connecté durablement sur cette page.
  const SESSION_MAX_AGE_MS = 30 * 60000;
  const SESSION_KEY = "parcourses.oauth.session";
  const START_PREFIX = "parcourses.oauth.start.";

  function isLoopback(value) {
    try {
      const url = new URL(value);
      return url.protocol === "http:" && LOOPBACK_HOSTS.has(url.hostname);
    } catch {
      return false;
    }
  }
  function isAllowedRedirect(value) {
    try {
      return new URL(value).protocol === "https:" || isLoopback(value);
    } catch {
      return false;
    }
  }
  // Hôte de retour affiché à l'utilisateur : le nom du client est libre, l'hôte ne l'est pas.
  function redirectHost(value) {
    try {
      return new URL(value).host;
    } catch {
      return "";
    }
  }
  // Temps restant avant la fermeture probable du récepteur local ; null pour un retour HTTPS (pas de délai connu).
  function loopbackRemainingMs(redirectUri, startedAt, now) {
    if (!isLoopback(redirectUri)) return null;
    return Math.max(0, startedAt + LOOPBACK_WINDOW_MS - now);
  }
  // Compteur illisible ou plus vieux que deux fenêtres : inutile.
  const isStale = (start, now) =>
    !Number.isFinite(start) || now - start >= 2 * LOOPBACK_WINDOW_MS;
  // Première ouverture de cette autorisation : un rechargement ne remet pas le compteur à zéro.
  // Les compteurs d'autorisations plus anciennes que la fenêtre sont purgés au passage.
  function authorizationStart(storage, authorizationId, now) {
    const key = START_PREFIX + authorizationId;
    try {
      for (let i = storage.length - 1; i >= 0; i--) {
        const k = storage.key(i);
        if (
          k?.startsWith(START_PREFIX) && k !== key &&
          isStale(Number(storage.getItem(k)), now)
        ) storage.removeItem(k);
      }
      const known = Number(storage.getItem(key));
      if (Number.isFinite(known) && known > 0 && known <= now) return known;
      storage.setItem(key, String(now));
    } catch {
      /* stockage indisponible : compteur depuis l'ouverture de la page */
    }
    return now;
  }
  // Session conservée entre deux tentatives : relancer la connexion d'un agent ne redemande pas de code e-mail.
  function saveSession(storage, session, now) {
    try {
      storage.setItem(
        SESSION_KEY,
        JSON.stringify({
          refresh_token: session.refresh_token,
          email: session.user?.email ?? session.email ?? "",
          saved_at: now,
        }),
      );
    } catch { /* stockage indisponible : session limitée à la page */ }
  }
  function loadSession(storage, now) {
    try {
      const value = JSON.parse(storage.getItem(SESSION_KEY) ?? "null");
      if (
        value && typeof value.refresh_token === "string" &&
        value.refresh_token &&
        now - Number(value.saved_at) < SESSION_MAX_AGE_MS
      ) return value;
      storage.removeItem(SESSION_KEY);
      return null;
    } catch {
      return null;
    }
  }
  function clearSession(storage) {
    try {
      storage.removeItem(SESSION_KEY);
    } catch { /* rien à effacer */ }
  }
  function formatRemaining(ms) {
    const seconds = Math.ceil(ms / 1000);
    return Math.floor(seconds / 60) + ":" +
      String(seconds % 60).padStart(2, "0");
  }
  // Message en français pour une réponse en erreur de Supabase (status 0 : réseau injoignable). Les codes GoTrue
  // sont ceux que traite l'app (AccountLink.swift) ; le message brut du serveur, en anglais, n'est jamais montré seul.
  function errorMessage(path, status, data) {
    const code = data?.error_code ?? data?.code ?? "";
    const sending = String(path).startsWith("/auth/v1/otp");
    if (status === 0) {
      return "Le service Parcourses est injoignable. Vérifiez votre connexion, puis réessayez.";
    }
    if (code === "otp_disabled" || code === "signup_disabled" || code === "user_not_found") {
      return "Aucun compte Parcourses n’utilise cette adresse. Vérifiez-la, ou ajoutez-la d’abord à votre compte dans l’app (Compte), puis réessayez.";
    }
    if (code === "email_address_invalid" || code === "validation_failed" || code === "email_address_not_authorized") {
      return "Cette adresse ne semble pas valide. Vérifiez-la, puis réessayez.";
    }
    if (status === 429 || String(code).startsWith("over_")) {
      return sending
        ? "Un code vient déjà d’être demandé. Patientez une minute avant d’en redemander un, ou utilisez le dernier reçu."
        : "Trop de tentatives. Patientez une minute, puis réessayez.";
    }
    if (String(path).startsWith("/auth/v1/oauth/authorizations/") && (status === 404 || status === 410)) {
      return "Cette demande d’autorisation a expiré ou a déjà servi. Relancez la connexion depuis votre agent (par exemple « codex mcp login parcourses »).";
    }
    if (code === "otp_expired" || String(path).startsWith("/auth/v1/verify")) {
      return "Code incorrect ou expiré. Vérifiez le dernier code reçu, ou demandez-en un nouveau.";
    }
    const detail = data?.msg || data?.message || data?.error_description || "";
    return (sending ? "Le code n’a pas pu être envoyé" : "La demande n’a pas abouti") +
      (detail ? " (" + detail + ")" : "") + ". Réessayez.";
  }
  globalThis.ParcoursesOAuthFlow = {
    errorMessage,
    LOOPBACK_WINDOW_MS,
    SESSION_MAX_AGE_MS,
    SESSION_KEY,
    isLoopback,
    isAllowedRedirect,
    redirectHost,
    loopbackRemainingMs,
    authorizationStart,
    saveSession,
    loadSession,
    clearSession,
    formatRemaining,
  };
})();

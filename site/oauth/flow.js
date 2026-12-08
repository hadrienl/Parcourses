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
  // Message d'une réponse en erreur de Supabase (status 0 : réseau injoignable). Pour l'envoi du code e-mail, message
  // en français par code GoTrue (comme l'app, AccountLink.swift) ; ailleurs, le message du serveur comme auparavant.
  function errorMessage(path, status, data) {
    const detail = data?.msg || data?.message || data?.error_description || "";
    if (!String(path).startsWith("/auth/v1/otp")) {
      return detail || "La demande n’a pas abouti. Réessayez.";
    }
    const code = data?.error_code ?? "";
    if (status === 0) {
      return "Le code n’a pas pu être envoyé : le service Parcourses est injoignable. Vérifiez votre connexion, puis réessayez.";
    }
    if (code === "otp_disabled" || code === "signup_disabled" || code === "user_not_found") {
      return "Aucun compte Parcourses n’utilise cette adresse. Vérifiez la saisie, puis réessayez.";
    }
    if (code === "email_address_invalid" || code === "validation_failed" || code === "email_address_not_authorized") {
      return "Cette adresse ne semble pas valide. Vérifiez la saisie, puis réessayez.";
    }
    if (status === 429 || String(code).startsWith("over_")) {
      return "Trop de demandes de code pour le moment. Réessayez un peu plus tard, ou utilisez le dernier code reçu.";
    }
    return "Le code n’a pas pu être envoyé" + (detail ? " (" + detail + ")" : "") + ". Réessayez.";
  }
  // Droits proposés pour un calendrier selon le rôle de l'utilisateur, le premier étant celui choisi par défaut.
  // L'écriture est proposée d'abord, mais seulement au propriétaire et aux éditeurs : un lecteur (ou un rôle inconnu)
  // ne peut accorder que la lecture. Le serveur recoupe de toute façon le consentement avec le rôle à chaque appel.
  // Libellé court (lisible dans le menu, même à 320 px) et phrase qui dit ce que l'assistant pourra faire.
  const CALENDAR_RIGHTS = {
    write: {
      label: "Lecture et écriture",
      effect: "L’assistant pourra consulter, ajouter, modifier et supprimer des menus.",
    },
    read: {
      label: "Lecture seule",
      effect: "L’assistant pourra seulement consulter les menus.",
    },
  };
  function calendarRights(role) {
    const keys = role === "owner" || role === "editor" ? ["write", "read"] : ["read"];
    return keys.map((value) => ({ value, ...CALENDAR_RIGHTS[value] }));
  }
  globalThis.ParcoursesOAuthFlow = {
    calendarRights,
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

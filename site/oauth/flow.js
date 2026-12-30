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
  // Erreur d'une réponse de Supabase (status 0 : réseau injoignable), toujours décrite en français : le texte du
  // serveur (anglais, technique) n'est jamais affiché. Le type dit à la page quoi faire :
  //  - "authorization" : la demande de l'agent (identifiant inconnu ou expiré, déjà traitée, origine refusée) est
  //    inutilisable : écran dédié, la personne est déjà connectée ;
  //  - "session" : la session n'est plus valable : retour à l'identification ;
  //  - "network" et "unavailable" (5xx, 429, réponse inattendue) : on peut réessayer tel quel ;
  //  - "code" : code e-mail faux ou expiré ; "other" : le reste.
  // Codes de Supabase Auth (supabase/auth) : oauth_authorization_not_found (introuvable, expirée, autre utilisateur,
  // client inconnu : 404) ; validation_failed (déjà traitée, origine « unauthorized request origin » : 400) ;
  // bad_jwt (403, « authentication required » : la session) ; user_banned (403, compte suspendu).
  const AUTHORIZATION_PATH = "/auth/v1/oauth/authorizations/";
  const UNREACHABLE = "Le service Parcourses est injoignable. Vérifiez votre connexion, puis réessayez.";
  const UNAVAILABLE = "Le service Parcourses est indisponible. Réessayez dans un instant.";
  const MALFORMED = "La réponse du service Parcourses est inattendue. Réessayez dans un instant.";
  const GENERIC = "La demande n’a pas abouti. Réessayez.";
  // Session disparue côté serveur (déconnexion, révocation, durée dépassée) : 403 avec l'un de ces codes.
  const SESSION_CODES = new Set(["session_not_found", "session_expired"]);
  const SESSION_LOST = "Votre session n’est plus valable. Recevez un nouveau code pour vous reconnecter.";
  const SUSPENDED = "Ce compte est suspendu : il ne peut pas se connecter pour le moment.";
  const GRANT_REFUSED = "Vous n’avez plus le droit de partager l’un des calendriers cochés. Décochez-le ou rechargez la page, puis réessayez.";
  // Seule source de ce texte : l'écran « Cette demande n'est plus valable » l'affiche tel quel.
  const AUTHORIZATION_REFUSED =
    "Elle a expiré ou a été refusée. Relancez la connexion depuis votre agent (ChatGPT ou Claude, par exemple) : une nouvelle page s’ouvrira, où vous pourrez autoriser l’accès.";
  // action : action de menus_execute quand le chemin est celui de l'appel de données (même chemin pour toutes).
  function describeError(path, status, data, action) {
    const where = String(path);
    const code = data?.error_code ?? "";
    if (code === "user_banned") return { kind: "suspended", message: SUSPENDED };
    if (where.startsWith("/auth/v1/otp")) {
      let message;
      if (status === 0) {
        message = "Le code n’a pas pu être envoyé : le service Parcourses est injoignable. Vérifiez votre connexion, puis réessayez.";
      } else if (code === "otp_disabled" || code === "signup_disabled" || code === "user_not_found") {
        message = "Aucun compte Parcourses n’utilise cette adresse. Vérifiez la saisie, puis réessayez.";
      } else if (code === "email_address_invalid" || code === "validation_failed" || code === "email_address_not_authorized") {
        message = "Cette adresse ne semble pas valide. Vérifiez la saisie, puis réessayez.";
      } else if (status === 429 || String(code).startsWith("over_")) {
        message = "Trop de demandes de code pour le moment. Réessayez un peu plus tard, ou utilisez le dernier code reçu.";
      } else {
        message = "Le code n’a pas pu être envoyé. Réessayez.";
      }
      return { kind: status === 0 ? "network" : "other", message };
    }
    if (status === 0) return { kind: "network", message: UNREACHABLE };
    if (status === 429) {
      return { kind: "unavailable", message: "Trop de tentatives pour le moment. Patientez un peu, puis réessayez." };
    }
    if (status >= 500) return { kind: "unavailable", message: UNAVAILABLE };
    const dataRoute = where.startsWith(AUTHORIZATION_PATH) || where.startsWith("/rest/v1/rpc/");
    if (dataRoute && SESSION_CODES.has(code)) return { kind: "session", message: SESSION_LOST };
    if (where.startsWith(AUTHORIZATION_PATH) && status >= 400) {
      if (status === 401 || code === "bad_jwt") return { kind: "session", message: SESSION_LOST };
      return { kind: "authorization", message: AUTHORIZATION_REFUSED };
    }
    if (where.startsWith("/auth/v1/verify")) {
      return { kind: "code", message: "Ce code est faux ou a expiré. Vérifiez-le, ou demandez un nouveau code." };
    }
    if (where.startsWith("/auth/v1/token")) {
      return { kind: "other", message: "Votre session a expiré. Recevez un nouveau code pour vous reconnecter." };
    }
    if (status === 401 || status === 403) {
      // Un 403 sur l'accord vient d'un droit retiré sur un calendrier, pas de la session.
      if (action === "agent_grant" && status === 403) return { kind: "other", message: GRANT_REFUSED };
      // Un 403 à la création vient du calendrier (déjà créé, puis supprimé ailleurs) : la relecture de la liste tranche.
      if (action === "calendar_create" && status === 403) return { kind: "other", message: GENERIC };
      return { kind: "session", message: SESSION_LOST };
    }
    return { kind: "other", message: GENERIC };
  }
  const errorMessage = (path, status, data, action) => describeError(path, status, data, action).message;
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
  // Lecture seule proposée d'abord, donc choisie par défaut (#158, lot 1) : l'écriture demande toujours un geste.
  function calendarRights(role) {
    const keys = role === "owner" || role === "editor" ? ["read", "write"] : ["read"];
    return keys.map((value) => ({ value, ...CALENDAR_RIGHTS[value] }));
  }
  // Calendrier coché d'office : le seul du compte, s'il n'y en a qu'un (en lecture seule, comme tout calendrier coché).
  // Plusieurs calendriers : aucun, l'utilisateur choisit.
  function preselectedCalendar(calendars) {
    return Array.isArray(calendars) && calendars.length === 1 ? calendars[0].id : null;
  }
  // Droits actuels d'un agent déjà autorisé (#237), par calendrier encore accessible ; mêmes règles que l'app
  // (PairingModel.initialRights) : l'écriture n'est reprise que si le rôle de l'utilisateur la permet toujours.
  function currentRights(grants, calendars) {
    const current = {};
    for (const { id, role } of calendars) {
      const grant = grants.find((g) => g?.calendar_id === id);
      if (grant) {
        const editable = calendarRights(role).some((right) => right.value === "write");
        current[id] = grant.writable === true && editable ? "write" : "read";
      }
    }
    return current;
  }
  globalThis.ParcoursesOAuthFlow = {
    currentRights,
    calendarRights,
    preselectedCalendar,
    errorMessage,
    describeError,
    MALFORMED,
    GENERIC,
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

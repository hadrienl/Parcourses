// Page /p/ (#158, lot 2) : lit le secret et le code dans le fragment. Même règle que pairingLink
// (shared/reference/agent_connection.ts). Aucun appel réseau.
"use strict";
(function () {
  var match = /^#([A-Za-z0-9_-]{43})\.([0-9A-HJKMNP-TV-Z]{8})$/.exec(window.location.hash);
  // Rien de secret ne reste dans l'adresse affichée ni dans l'historique.
  if (window.history && window.history.replaceState) {
    window.history.replaceState(null, "", window.location.pathname);
  }
  if (!match) {
    document.getElementById("pairing").hidden = true;
    document.getElementById("broken").hidden = false;
    return;
  }
  var open = document.getElementById("open");
  open.href = "parcourses://oauth-pairing#" + match[1] + "." + match[2];
  open.hidden = false;
  document.getElementById("code").textContent = match[2].slice(0, 4) + "-" + match[2].slice(4);
})();

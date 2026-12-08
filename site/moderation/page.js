"use strict";
// Page /moderation/ (#173 §8) : lit le jeton, montre le mot, et ne réapprouve qu'au clic. Le jeton est retiré de
// l'adresse affichée et de l'historique dès l'ouverture ; il ne reste qu'en mémoire.
(() => {
  if (top !== self) {
    document.body.textContent = "Ouvrez cette page dans un onglet.";
    return;
  }
  const m = ParcoursesModeration;
  const config = PARCOURSES_MODERATION;
  const q = (id) => document.getElementById(id);
  const token = m.tokenFrom(location.hash);
  history.replaceState(null, "", location.pathname);

  const preview = () => m.preview(config, fetch, token);
  const approve = () => m.approve(config, fetch, token);
  // « Réessayer » rejoue la dernière demande : l'aperçu, ou la réapprobation si elle a échoué.
  let last = preview;
  let busy = false;

  function show(result) {
    const v = m.view(result, last === approve);
    q("title").textContent = v.title;
    q("text").textContent = v.text;
    q("text").hidden = !v.text;
    q("approve").hidden = v.action !== "approve";
    q("retry").hidden = v.action !== "retry";
  }

  async function run(action) {
    if (busy) return;
    busy = true;
    last = action;
    q("approve").disabled = q("retry").disabled = true;
    try {
      show(await action());
    } finally {
      busy = false;
      q("approve").disabled = q("retry").disabled = false;
    }
  }

  if (!token) {
    show(null);
    return;
  }
  q("approve").addEventListener("click", () => void run(approve));
  q("retry").addEventListener("click", () => void run(last));
  void run(preview);
})();

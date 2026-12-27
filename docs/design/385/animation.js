// Moteur commun des vidéos d'aide (#385). Rendu image par image par render.mjs (window.seek) ; ouverte seule, la page se joue en boucle.
// Plans : <section data-d="durée" data-n="étape" data-c="légende">. Instants en secondes depuis le début du plan :
//   data-tap="t" : cadre orange, puis toucher · data-on="t" : interrupteur ou case, activé au toucher
//   data-in / data-out="t" : apparaît, disparaît · data-dim="t" : grisé jusque-là · data-type="début,fin" : texte saisi peu à peu
const $$ = (q, e = document) => [...e.querySelectorAll(q)], clamp = (x) => Math.max(0, Math.min(1, x));
document.body.insertAdjacentHTML("beforeend", '<div class="cap"><b></b><p></p><span class="prog"></span></div>');
const [num, text, prog] = $$(".cap > *");
const scenes = $$("section").map((el) => ({ el, d: +el.dataset.d, n: el.dataset.n, c: el.dataset.c
  // Espaces insécables : ni guillemet ni deux-points seul en bout de ligne.
  .replace(/« /g, "«\u00a0").replace(/ (?=[»:?])/g, "\u00a0") }));
window.DURATION = Math.round(scenes.reduce((a, s) => a + s.d, 0) * 10) / 10;
for (const el of $$(".sw,.ck")) el.innerHTML = el.className === "sw" ? "<u></u><b></b>" : "<u>✓</u>";
for (const el of $$("[data-tap],[data-on]")) el.insertAdjacentHTML("beforeend", '<span class="halo"></span><span class="tap"></span>');
for (const el of $$("[data-type]")) el.full = el.textContent;
// Faux QR code : motif décoratif, il ne mène nulle part.
for (const svg of $$("svg.qr")) {
  svg.innerHTML = [0x7f, 0x41, 0x5d, 0x36, 0x5d, 0x41, 0x7f].map((r, y) => [...Array(7).keys()].map((x) =>
    r >> x & 1 ? `<rect x="${x}" y="${y}" width="1.02" height="1.02" fill="#2a1f17"/>` : "").join("")).join("");
}
function draw(el, t) {
  const v = el.dataset, at = +(v.tap ?? v.on);
  if (v.tap || v.on) {
    const k = t - at;
    el.querySelector(".halo").style.opacity = clamp((t - Math.max(at - 1.3, +(v.dim ?? v.in ?? 0))) / .25) * clamp((.45 - k) / .2);
    el.querySelector(".tap").style.opacity = clamp((k + .3) / .15) * clamp((.4 - k) / .2);
    el.querySelector(".tap").style.transform = `scale(${k < 0 ? 1 : .82})`;
  }
  if (el.matches(".sw,.ck")) {
    const k = v.on === undefined ? 1 : clamp((t - at) / .18);
    el.querySelector("u").style.opacity = k;
    if (el.matches(".sw")) el.querySelector("b").style.left = 4 + 34 * k + "px";
  }
  if (v.type) {
    const [a, b] = v.type.split(",").map(Number);
    el.textContent = el.full.slice(0, Math.round(el.full.length * clamp((t - a) / (b - a)))) + (t > a - .5 && t < b + .3 ? "|" : "");
  }
  if (v.in || v.out || v.dim) {
    el.style.opacity = (v.in ? clamp((t - v.in) / .25) : 1) * (v.out ? clamp((v.out - t) / .2) : 1) * (v.dim && t < v.dim ? .4 : 1);
  }
}
window.seek = (T) => {
  let a = 0;
  for (const [i, s] of scenes.entries()) {
    const t = T - a, on = t >= -1e-6 && t < s.d - 1e-6;
    // Fondus seulement : aucun déplacement de plan.
    s.el.style.opacity = on ? Math.min(i ? clamp(t / .25) : 1, i < scenes.length - 1 ? clamp((s.d - t) / .2) : 1) : 0;
    if (on) {
      num.textContent = s.n ?? ""; num.style.display = s.n ? "" : "none"; text.textContent = s.c;
      for (const el of $$("[data-tap],[data-on],[data-type],[data-in],[data-out],[data-dim],.sw,.ck", s.el)) draw(el, t);
    }
    a += s.d;
  }
  prog.style.width = 100 * T / DURATION + "%";
};
seek(0);
if (!location.hash.includes("render")) {
  const z = performance.now();
  (function f() { seek(((performance.now() - z) / 1000) % DURATION); requestAnimationFrame(f); })();
}

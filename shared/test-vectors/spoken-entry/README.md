# Vecteurs du découpage d'une phrase dictée (#166, lot 1)

`SpokenEntrySplitter.split(text, knownLabels)` transforme une phrase dictée en saisies, comme on les taperait au
clavier : « Il me faut du lait, trois yaourts nature et un kilo de pommes » → `lait`, `3 yaourts nature`,
`1 kg pommes`. Chaque saisie passe ensuite par `QuickEntryParser`, qui ne change pas. Règles déterministes, sans IA,
issues de `docs/design/166-ajout-vocal.md` (§6).

- Référence : `shared/reference/spoken_entry.ts`. Ports : `SpokenEntrySplitter` (paquet Swift `Domain`, module Kotlin
  `:core:categorizer`).
- Listes de mots : `shared/categories/spoken-entry.fr.json`, embarquées par les `sync-categories.sh` des deux apps.
- `knownLabels` : libellés des articles de la liste et de ses suggestions. Une expression connue n'est jamais coupée.

Même format que `quantity/` : chaque fichier `NNN-*.json` décrit une fonction (`splitSpokenEntry`) et ses cas
(`input: { text, knownLabels }` → `expected`, la liste des saisies). Les tests lisent **tous** les fichiers et échouent
sur une fonction inconnue. Les vecteurs sont écrits à la main.

## Règles, dans l'ordre

1. **Mots.** On coupe sur `,` `;` `.` `!` `?` `:` `…`, les puces et les retours à la ligne, sauf dans un nombre
   décimal (« 1,5 »). La comparaison se fait sur `normalizeText` ; le libellé garde la casse et les accents dictés.
2. **Hésitations** (« euh ») retirées. Un morceau resté sans nom (« trois, euh, yaourts ») se rattache au suivant.
3. **Expressions connues** repérées, au singulier près : leurs mots ne sont ni coupés, ni retirés.
4. **Coupe** sur « et », « puis », « ensuite », et devant une formule répétée (« il faut aussi… »).
   « Vingt et un » et « un kilo et demi » ne sont pas coupés.
5. **Sans virgule ni « et »** : coupe devant un article (`du`, `de la`, `des`, `un`…), une quantité ou après une
   hésitation, seulement si le dictionnaire reconnaît un produit **des deux côtés**.
6. **Tête et queue** retirées : formules, « aussi », « avec », articles.
7. **Quantité** : nombres en lettres, douzaines, demis, unités abrégées ; les contenants (« paquets ») restent dits.
8. **Doublons** de la phrase fusionnés.

## Lectures retenues quand il y en a deux

| Phrase | Lecture | Raison |
| --- | --- | --- |
| « pain et beurre », « sel et poivre », « crème fraîche et ciboulette » | deux articles ; un seul si le libellé est déjà connu | §6.1, règle 2 : le dictionnaire n'a aucune expression avec « et » |
| « deux ou trois pommes » | `pommes 2 ou 3`, sans quantité | aucun mot perdu ; en tête, la saisie rapide lirait « 2 » et le libellé « ou 3 pommes » |
| « une demi-baguette » | `demi-baguette` | §6.1 : « demi » vaut 0,5 devant une unité seulement |
| « un kilo et demi de tomates » | `1,5 kg tomates` | « et demi » suit une unité |
| « une baguette » / « un paquet de pâtes » | `baguette` / `1 paquet pâtes` | « un » est un nombre devant une unité seulement |
| « une boîte à œufs », « un pack familial » | un nom, sans quantité | un contenant ne compte que suivi de « de » |
| « lait pain œufs » | un seul morceau | aucun repère sûr ; la relecture permet de corriger |
| « pizza quatre fromages », « jus trois fruits » | un seul article | liste `blends` |
| « deux yaourts et trois yaourts » | `5 yaourts` | même unité : on additionne ; le document dit seulement de fusionner |
| « un kilo de pommes et trois pommes » | deux saisies | unités différentes : additionner serait faux |
| « deux kilos » | `deux kilos` | pas de nom : gardé tel quel |

Limites connues : « jus, euh, orange » donne deux articles ; « la vache qui rit » perd son « la » si le libellé n'est
pas connu ; « deux-trois pommes », avec un trait d'union, reste tel quel.

## Points d'attention des ports

- Travailler sur les scalaires Unicode (Swift) ou les `Char` (Kotlin), jamais sur les graphèmes.
- Les blancs sont ceux de `\s` en JavaScript (espaces insécables comprises) : liste écrite en dur dans les ports.
- Nombres en **millièmes**, en entiers, jamais en flottants.

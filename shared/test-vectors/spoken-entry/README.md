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
sur une fonction inconnue.

- `0xx` : écrits à la main, attendus compris. Ce sont eux qui disent ce qui est juste.
- `1xx` : générés par `shared/generator/spoken_entry_cases.ts` (`deno task generate`) et figés, attendus tirés de la
  référence : chaque mot des listes (`101`), bornes des règles (`102`), phrases aléatoires (`103`, et `104`
  surtout faites de quantités). Ils servent à
  comparer les versions ; certaines phrases n'ont pas de sens. Un changement de leurs attendus se relit dans la PR.

Un test de la référence retire chaque mot des listes, un par un, et échoue si aucun vecteur ne le voit.

**Principe** : dans le doute, garder deux articles plutôt qu'en perdre un.

## Règles, dans l'ordre

1. **Mots.** On coupe sur `,` `;` `.` `!` `?` `:` `…`, les puces et les retours à la ligne, sauf dans un nombre
   décimal (« 1,5 »). La comparaison se fait sur `normalizeText` ; le libellé garde la casse et les accents dictés.
   « Dés » n'est pas « des » ; « l' » est un article, « l » ou « L » seul un litre. « La » ou « Merci » avec une majuscule en cours de phrase font partie d'un nom.
2. **Hésitations** (« euh ») retirées. Un morceau resté sans nom (« trois, euh, yaourts ») se rattache au suivant.
3. **Expressions connues** repérées, au singulier près : leurs mots ne sont ni coupés, ni retirés.
   Un libellé réduit à une quantité (« deux kilos ») est ignoré.
4. **Coupe** sur « et », « puis », « ensuite », et devant une nouvelle demande (« il faut aussi… »), sauf après un
   article (« du mets chinois »), une préposition (« du lait à prendre ») ou « que ».
   « Vingt et un » et « un kilo et demi » ne sont pas coupés.
5. **Sans virgule ni « et »** : coupe devant un article (`du`, `de la`, `des`, `un`, `le`…), une quantité ou après une
   hésitation, seulement si le dictionnaire reconnaît un produit **des deux côtés**. Une quantité suivie d'un article
   (`du`, `de la`, `de l'`) va avec ce qui précède ; suivie de `de` ou d'un nom, avec ce qui suit, sauf si chaque
   quantité est dite après son nom jusqu'au bout (« pommes 1 kg poires 2 kg ») ou si un adjectif la suit
   (liste `modifiers` : « lait 2 l écrémé » → `2 l lait écrémé`).
6. **Tête et queue** retirées : demandes, articles, « aussi », « s'il te plaît »… Une demande est un besoin (« il me
   faut », « on a besoin ») ou un verbe avec ce qui l'entoure (« tu peux m'ajouter », « achète-moi »).
7. **Quantité** en tête, ou en queue si elle a une unité (« lait deux litres ») : nombres en lettres jusqu'à 999 999,
   « 1 000 », douzaines, demis, quarts devant une mesure, unités abrégées. Les contenants (« paquets ») restent dits,
   accordés : pluriel à partir de 2. Après une unité, « de », « de la » et « de l' » sont retirés. Une mesure après un
   nom de la liste `capacities` (« sacs poubelle 50 litres ») est une contenance : elle reste dans le nom.
8. **Doublons** de la phrase fusionnés si le nom est le même à la casse et au pluriel près, **accents compris** :
   « pâtes » et « pâté » restent deux articles.

## Lectures retenues quand il y en a deux

| Phrase | Lecture | Raison |
| --- | --- | --- |
| « pain et beurre », « sel et poivre », « crème fraîche et ciboulette » | deux articles ; un seul si le libellé est déjà connu | §6.1, règle 2 : le dictionnaire n'a aucune expression avec « et » |
| « deux ou trois pommes » | `pommes 2 ou 3`, sans quantité | aucun mot perdu ; en tête, la saisie rapide lirait « 2 » et le libellé « ou 3 pommes » |
| « quatre ou cinq cents grammes de farine » | `farine 400 ou 500 g` | « cents » vaut pour les deux nombres |
| « une demi-baguette » | `demi-baguette` | §6.1 : « demi » vaut 0,5 devant une unité seulement |
| « un kilo et demi de tomates » | `1,5 kg tomates` | « et demi » suit une unité |
| « une baguette » / « un paquet de pâtes » | `baguette` / `1 paquet pâtes` | « un » est un nombre devant une unité seulement |
| « une boîte à œufs », « un pack familial » | un nom, sans quantité | un contenant ne compte que suivi de « de » |
| « lait pain œufs » | un seul morceau | aucun repère sûr ; la relecture permet de corriger |
| « pizza quatre fromages », « jus trois fruits » | un seul article | liste `blends` |
| « deux yaourts et trois yaourts » | `5 yaourts` | même unité : on additionne ; le document dit seulement de fusionner |
| « un kilo de pommes et trois pommes » | deux saisies | unités différentes : additionner serait faux |
| « deux kilos » | `deux kilos` | pas de nom : gardé tel quel |
| « du lait deux litres du pain », « du lait deux litres de la crème » | `2 l lait`, puis `pain` ou `crème` | la quantité est suivie d'un article, pas de « de » |
| « pommes 1 kg poires 2 kg » / « pommes 1 kg poires » | `1 kg pommes`, `2 kg poires` / `pommes`, `1 kg poires` | la dernière quantité, sans nom après elle, montre l'ordre |
| « il ne faut pas de lait », « faut pas de lait » | gardé tel quel | une négation n'est pas une demande |
| « trois quarts de baguette » | `trois quarts de baguette` | un quart ne se calcule que devant une mesure |
| « du lait et du pain merci » / « des chocolats Merci » | formule retirée / marque gardée | la majuscule en cours de phrase |

Limites connues : un adjectif employé comme produit (« pâtes 500 g râpé ») rejoint le nom qui précède ;
« du pain faut pas de lait » et « du post-it note du lait » donnent un seul article ; « œufs 12 lait 2 l » donne `œufs` et `12 lait 2 l`, car un nombre sans unité peut aussi ouvrir
l'article suivant (« pain 3 yaourts 500 g ») ; « jus, euh, orange » donne deux articles ; « la vache qui rit », sans majuscule ou en début
de phrase, perd son « la » si le libellé n'est pas connu ; « 1 664 bière », avec une espace, sera lu « 1 » par la
saisie rapide ; « deux-trois pommes », avec un trait d'union, reste tel quel.

## Points d'attention des ports

- Travailler sur les scalaires Unicode (Swift) ou les `Char` (Kotlin), jamais sur les graphèmes.
- Les blancs sont ceux de `\s` en JavaScript (espaces insécables comprises) : liste écrite en dur dans les ports.
- Nombres en **millièmes**, en entiers de 64 bits (`Long` en Kotlin), jamais en flottants.

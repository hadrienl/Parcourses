# #182 · Génération des photos standard

Suivi de reprise. Total prévu : **395 photos** du catalogue `shared/catalog/photos.fr.json`, dont 22 validées au lot d'essai et 373 à générer (371 nouvelles + 2 refaites : blancs de poulet, petits pois surgelés).

Méthode (identique au lot d'essai) : `codex exec --skip-git-repo-check -s read-only -o out-<clé>.txt "<promptTemplate avec {subject}>"`, 6 en parallèle, 600 s maximum par image. Le PNG produit (carré, ~1254 px) est copié en `design/182-photos/<clé>.png`. Contrôle par `sips` uniquement (carré, ≥ 1024 px).

Génération terminée le 10 décembre 2026 vers 22 h 40 : les 6 images qui avaient dépassé deux fois le délai sont passées à la nouvelle tentative, sans changer leur sujet. Pour reprendre : relancer la génération sur les lignes « à faire » ou « à refaire ».

État : faite : 395

## Détourage (11 décembre 2026)

Variante A retenue : masque de premier plan de Vision (`VNGenerateForegroundInstanceMaskRequest`), sans ombre de contact. Script `scripts/cut-photos.swift` (couleurs d'origine gardées, seul l'alpha change), puis `cwebp -m 6 -metadata none -alpha_q 100 -alpha_filter best` en 512 px (q80) et 256 px (q75). Les PNG détourés pleine taille ne sont pas conservés : ils se refont à partir des PNG d'origine (branche locale `design/182-photos`), environ 0,3 s par image pour Vision.

Contrôles : 395 fichiers par taille, dimensions exactes, canal alpha partout (`scripts/check-photos.ts`), quatre coins à alpha 0, aucun objet ne touche le bord. Poids : 512 px 3,8 → 6,6 Mo. Vignettes 256 px (embarquées par l'app iOS) avec alpha avec perte `-alpha_q 75` : 2,04 Mo (sans perte : 2,28 Mo ; écart d'alpha moyen 0,03/255, 0,86/255 sur les pixels de bord, max 4/255). Le plafond de 1,5 Mo n'est pas atteignable sans dégrader : alpha 60 donne 1,86 Mo (max 16/255), et même couleur q50 + alpha 75 donne 1,70 Mo.

À regarder : `saucisson` (Vision trouve 2 instances : le saucisson et sa tranche) ; `apple` et `banana` (masque vide au premier passage, corrigé par une nouvelle tentative) ; part opaque basse pour `toothbrush`, `carrot`, `cornstarch` (formes fines) ; parties fines ou ombres denses vues à l'essai sur `rosemary`, `chives`, `dark-chocolate`, `plain-yogurt`.

| Clé | Nom | État | Fichier (sous `design/`) |
| --- | --- | --- | --- |
| `apple` | Pommes | faite | 182-photos/apple.png |
| `banana` | Bananes | faite | 182-photos/banana.png |
| `orange` | Oranges | faite | 182-photos/orange.png |
| `lemon` | Citrons | faite | 182-photos/lemon.png |
| `clementine` | Clémentines | faite | 182-photos/clementine.png |
| `pear` | Poires | faite | 182-photos/pear.png |
| `grape` | Raisin | faite | 182-photos/grape.png |
| `strawberry` | Fraises | faite | 182-photos/strawberry.png |
| `kiwi` | Kiwis | faite | 182-photos/kiwi.png |
| `avocado` | Avocats | faite | 182-photos/avocado.png |
| `melon` | Melon | faite | 182-photos/melon.png |
| `tomato` | Tomates | faite | 182-photos/tomato.png |
| `carrot` | Carottes | faite | 182-photos/carrot.png |
| `potato` | Pommes de terre | faite | 182-photos/potato.png |
| `yellow-onion` | Oignons | faite | 182-photos/yellow-onion.png |
| `garlic` | Ail | faite | 182-photos/garlic.png |
| `shallot` | Échalotes | faite | 182-photos/shallot.png |
| `lettuce` | Salade | faite | 182-photos/lettuce.png |
| `cucumber` | Concombre | faite | 182-photos/cucumber.png |
| `zucchini` | Courgettes | faite | 182-photos/zucchini.png |
| `bell-pepper` | Poivrons | faite | 182-photos/bell-pepper.png |
| `eggplant` | Aubergines | faite | 182-photos/eggplant.png |
| `button-mushroom` | Champignons | faite | 182-photos/button-mushroom.png |
| `broccoli` | Brocoli | faite | 182-photos/broccoli.png |
| `green-bean` | Haricots verts | faite | 182-photos/green-bean.png |
| `leek` | Poireaux | faite | 182-photos/leek.png |
| `spinach` | Épinards | faite | 182-photos/spinach.png |
| `flat-parsley` | Persil | faite (lot d’essai) | 182-lot-essai/flat-parsley.png |
| `baguette` | Baguette | faite | 182-photos/baguette.png |
| `country-bread` | Pain | faite | 182-photos/country-bread.png |
| `sandwich-bread` | Pain de mie | faite | 182-photos/sandwich-bread.png |
| `croissant` | Croissants | faite | 182-photos/croissant.png |
| `pain-au-chocolat` | Pains au chocolat | faite | 182-photos/pain-au-chocolat.png |
| `brioche` | Brioche | faite | 182-photos/brioche.png |
| `whole-chicken` | Poulet | faite (lot d’essai) | 182-lot-essai/whole-chicken.png |
| `chicken-breast` | Blancs de poulet | faite (refaite : réserve du lot d’essai) | 182-photos/chicken-breast.png |
| `beef-patty` | Steak haché | faite | 182-photos/beef-patty.png |
| `minced-meat` | Viande hachée | faite | 182-photos/minced-meat.png |
| `pork-chop` | Côtes de porc | faite (lot d’essai) | 182-lot-essai/pork-chop.png |
| `pork-roast` | Rôti de porc | faite | 182-photos/pork-roast.png |
| `turkey-cutlet` | Escalopes de dinde | faite | 182-photos/turkey-cutlet.png |
| `sausage` | Saucisses | faite | 182-photos/sausage.png |
| `merguez` | Merguez | faite | 182-photos/merguez.png |
| `cooked-ham` | Jambon blanc | faite | 182-photos/cooked-ham.png |
| `cured-ham` | Jambon cru | faite | 182-photos/cured-ham.png |
| `saucisson` | Saucisson | faite | 182-photos/saucisson.png |
| `lardons` | Lardons | faite (lot d’essai) | 182-lot-essai/lardons.png |
| `chorizo` | Chorizo | faite | 182-photos/chorizo.png |
| `puff-pastry` | Pâte feuilletée | faite | 182-photos/puff-pastry.png |
| `shortcrust-pastry` | Pâte brisée | faite | 182-photos/shortcrust-pastry.png |
| `tabbouleh` | Taboulé | faite | 182-photos/tabbouleh.png |
| `salmon-fillet` | Saumon | faite | 182-photos/salmon-fillet.png |
| `smoked-salmon` | Saumon fumé | faite (lot d’essai) | 182-lot-essai/smoked-salmon.png |
| `cod-fillet` | Cabillaud | faite | 182-photos/cod-fillet.png |
| `cooked-prawn` | Crevettes | faite | 182-photos/cooked-prawn.png |
| `mussel` | Moules | faite | 182-photos/mussel.png |
| `grated-emmental` | Emmental râpé | faite | 182-photos/grated-emmental.png |
| `camembert` | Camembert | faite | 182-photos/camembert.png |
| `comte` | Comté | faite | 182-photos/comte.png |
| `mozzarella` | Mozzarella | faite (lot d’essai) | 182-lot-essai/mozzarella.png |
| `parmesan` | Parmesan | faite | 182-photos/parmesan.png |
| `goat-cheese-log` | Chèvre | faite | 182-photos/goat-cheese-log.png |
| `raclette-cheese` | Raclette | faite | 182-photos/raclette-cheese.png |
| `milk` | Lait | faite (lot d’essai) | 182-lot-essai/milk.png |
| `butter` | Beurre | faite | 182-photos/butter.png |
| `plain-yogurt` | Yaourts | faite | 182-photos/plain-yogurt.png |
| `egg` | Œufs | faite | 182-photos/egg.png |
| `creme-fraiche` | Crème fraîche | faite (lot d’essai) | 182-lot-essai/creme-fraiche.png |
| `liquid-cream` | Crème liquide | faite (lot d’essai) | 182-lot-essai/liquid-cream.png |
| `fromage-blanc` | Fromage blanc | faite | 182-photos/fromage-blanc.png |
| `applesauce` | Compote | faite | 182-photos/applesauce.png |
| `dry-pasta` | Pâtes | faite | 182-photos/dry-pasta.png |
| `spaghetti` | Spaghettis | faite | 182-photos/spaghetti.png |
| `white-rice` | Riz | faite | 182-photos/white-rice.png |
| `olive-oil` | Huile d'olive | faite (lot d’essai) | 182-lot-essai/olive-oil.png |
| `sunflower-oil` | Huile de tournesol | faite | 182-photos/sunflower-oil.png |
| `vinegar` | Vinaigre | faite | 182-photos/vinegar.png |
| `salt` | Sel | faite (lot d’essai) | 182-lot-essai/salt.png |
| `black-pepper` | Poivre | faite | 182-photos/black-pepper.png |
| `mustard` | Moutarde | faite | 182-photos/mustard.png |
| `mayonnaise` | Mayonnaise | faite | 182-photos/mayonnaise.png |
| `ketchup` | Ketchup | faite | 182-photos/ketchup.png |
| `tomato-sauce` | Sauce tomate | faite | 182-photos/tomato-sauce.png |
| `tomato-paste` | Concentré de tomate | faite (lot d’essai) | 182-lot-essai/tomato-paste.png |
| `canned-tuna` | Thon en boîte | faite (lot d’essai) | 182-lot-essai/canned-tuna.png |
| `dry-lentil` | Lentilles | faite | 182-photos/dry-lentil.png |
| `canned-chickpea` | Pois chiches | faite | 182-photos/canned-chickpea.png |
| `couscous-semolina` | Semoule | faite | 182-photos/couscous-semolina.png |
| `stock-cube` | Bouillon | faite | 182-photos/stock-cube.png |
| `canned-corn` | Maïs | faite | 182-photos/canned-corn.png |
| `gherkin` | Cornichons | faite | 182-photos/gherkin.png |
| `soy-sauce` | Sauce soja | faite (lot d’essai) | 182-lot-essai/soy-sauce.png |
| `tortilla` | Tortillas | faite | 182-photos/tortilla.png |
| `coconut-milk` | Lait de coco | faite (lot d’essai) | 182-lot-essai/coconut-milk.png |
| `ground-coffee` | Café | faite | 182-photos/ground-coffee.png |
| `tea` | Thé | faite | 182-photos/tea.png |
| `jam` | Confiture | faite | 182-photos/jam.png |
| `cereal` | Céréales | faite | 182-photos/cereal.png |
| `honey` | Miel | faite | 182-photos/honey.png |
| `cocoa-powder` | Chocolat en poudre | faite | 182-photos/cocoa-powder.png |
| `chocolate-spread` | Pâte à tartiner | faite | 182-photos/chocolate-spread.png |
| `rusk` | Biscottes | faite | 182-photos/rusk.png |
| `wheat-flour` | Farine | faite (lot d’essai) | 182-lot-essai/wheat-flour.png |
| `caster-sugar` | Sucre | faite (lot d’essai) | 182-lot-essai/caster-sugar.png |
| `dark-chocolate` | Chocolat | faite | 182-photos/dark-chocolate.png |
| `biscuits` | Biscuits | faite | 182-photos/biscuits.png |
| `baking-powder` | Levure | faite | 182-photos/baking-powder.png |
| `crisps` | Chips | faite | 182-photos/crisps.png |
| `peanuts` | Cacahuètes | faite | 182-photos/peanuts.png |
| `candy` | Bonbons | faite | 182-photos/candy.png |
| `still-water` | Eau minérale | faite | 182-photos/still-water.png |
| `sparkling-water` | Eau gazeuse | faite | 182-photos/sparkling-water.png |
| `orange-juice` | Jus d'orange | faite | 182-photos/orange-juice.png |
| `syrup` | Sirop | faite | 182-photos/syrup.png |
| `lemonade` | Limonade | faite | 182-photos/lemonade.png |
| `red-wine` | Vin rouge | faite | 182-photos/red-wine.png |
| `white-wine` | Vin blanc | faite | 182-photos/white-wine.png |
| `rose-wine` | Rosé | faite | 182-photos/rose-wine.png |
| `beer` | Bière | faite | 182-photos/beer.png |
| `champagne` | Champagne | faite | 182-photos/champagne.png |
| `frozen-peas` | Petits pois surgelés | faite (refaite : réserve du lot d’essai) | 182-photos/frozen-peas.png |
| `vanilla-ice-cream` | Glace vanille | faite | 182-photos/vanilla-ice-cream.png |
| `frozen-pizza` | Pizza surgelée | faite | 182-photos/frozen-pizza.png |
| `frozen-fries` | Frites surgelées | faite | 182-photos/frozen-fries.png |
| `breaded-fish` | Poisson pané | faite | 182-photos/breaded-fish.png |
| `diapers` | Couches | faite | 182-photos/diapers.png |
| `infant-formula` | Lait infantile | faite | 182-photos/infant-formula.png |
| `baby-food-jar` | Petits pots | faite | 182-photos/baby-food-jar.png |
| `toothpaste` | Dentifrice | faite | 182-photos/toothpaste.png |
| `toothbrush` | Brosse à dents | faite | 182-photos/toothbrush.png |
| `shampoo` | Shampoing | faite | 182-photos/shampoo.png |
| `shower-gel` | Gel douche | faite | 182-photos/shower-gel.png |
| `soap` | Savon | faite | 182-photos/soap.png |
| `deodorant` | Déodorant | faite | 182-photos/deodorant.png |
| `toilet-paper` | Papier toilette | faite | 182-photos/toilet-paper.png |
| `tissues` | Mouchoirs | faite | 182-photos/tissues.png |
| `cotton-pads` | Coton | faite | 182-photos/cotton-pads.png |
| `dish-soap` | Liquide vaisselle | faite | 182-photos/dish-soap.png |
| `dishwasher-tablets` | Pastilles lave-vaisselle | faite | 182-photos/dishwasher-tablets.png |
| `laundry-detergent` | Lessive | faite | 182-photos/laundry-detergent.png |
| `sponge` | Éponges | faite | 182-photos/sponge.png |
| `trash-bags` | Sacs poubelle | faite | 182-photos/trash-bags.png |
| `paper-towel` | Essuie-tout | faite | 182-photos/paper-towel.png |
| `aluminium-foil` | Papier aluminium | faite | 182-photos/aluminium-foil.png |
| `cling-film` | Film alimentaire | faite | 182-photos/cling-film.png |
| `bleach` | Javel | faite | 182-photos/bleach.png |
| `dry-cat-food` | Croquettes | faite | 182-photos/dry-cat-food.png |
| `wet-cat-food` | Pâtée pour chat | faite | 182-photos/wet-cat-food.png |
| `cat-litter` | Litière | faite | 182-photos/cat-litter.png |
| `red-onion` | Oignon rouge | faite | 182-photos/red-onion.png |
| `white-onion` | Oignon blanc | faite | 182-photos/white-onion.png |
| `spring-onion` | Ciboule | faite | 182-photos/spring-onion.png |
| `cherry-tomato` | Tomates cerises | faite | 182-photos/cherry-tomato.png |
| `sweet-potato` | Patate douce | faite | 182-photos/sweet-potato.png |
| `waxy-potato` | Pommes de terre à chair ferme | faite | 182-photos/waxy-potato.png |
| `cauliflower` | Chou-fleur | faite | 182-photos/cauliflower.png |
| `white-cabbage` | Chou blanc | faite | 182-photos/white-cabbage.png |
| `savoy-cabbage` | Chou vert | faite | 182-photos/savoy-cabbage.png |
| `red-cabbage` | Chou rouge | faite | 182-photos/red-cabbage.png |
| `brussels-sprout` | Choux de Bruxelles | faite | 182-photos/brussels-sprout.png |
| `kale` | Chou kale | faite | 182-photos/kale.png |
| `fennel` | Fenouil | faite | 182-photos/fennel.png |
| `celery-stalk` | Céleri branche | faite | 182-photos/celery-stalk.png |
| `celeriac` | Céleri-rave | faite | 182-photos/celeriac.png |
| `turnip` | Navet | faite | 182-photos/turnip.png |
| `parsnip` | Panais | faite | 182-photos/parsnip.png |
| `beetroot-cooked` | Betterave cuite | faite | 182-photos/beetroot-cooked.png |
| `radish` | Radis | faite | 182-photos/radish.png |
| `butternut` | Courge butternut | faite | 182-photos/butternut.png |
| `pumpkin` | Potiron | faite | 182-photos/pumpkin.png |
| `asparagus-green` | Asperges vertes | faite | 182-photos/asparagus-green.png |
| `artichoke` | Artichaut | faite | 182-photos/artichoke.png |
| `corn-cob` | Épi de maïs | faite | 182-photos/corn-cob.png |
| `pea-fresh` | Petits pois frais | faite | 182-photos/pea-fresh.png |
| `snow-pea` | Pois gourmands | faite | 182-photos/snow-pea.png |
| `mushroom-mix` | Champignons de saison | faite | 182-photos/mushroom-mix.png |
| `shiitake` | Shiitakés | faite | 182-photos/shiitake.png |
| `ginger` | Gingembre frais | faite | 182-photos/ginger.png |
| `red-chili` | Piment rouge | faite | 182-photos/red-chili.png |
| `lime` | Citron vert | faite | 182-photos/lime.png |
| `arugula` | Roquette | faite | 182-photos/arugula.png |
| `lambs-lettuce` | Mâche | faite | 182-photos/lambs-lettuce.png |
| `endive` | Endives | faite | 182-photos/endive.png |
| `romaine` | Laitue romaine | faite | 182-photos/romaine.png |
| `swiss-chard` | Blettes | faite | 182-photos/swiss-chard.png |
| `pineapple` | Ananas | faite | 182-photos/pineapple.png |
| `mango` | Mangue | faite | 182-photos/mango.png |
| `peach` | Pêches | faite | 182-photos/peach.png |
| `apricot` | Abricots | faite | 182-photos/apricot.png |
| `cherry` | Cerises | faite | 182-photos/cherry.png |
| `raspberry` | Framboises | faite | 182-photos/raspberry.png |
| `blueberry` | Myrtilles | faite | 182-photos/blueberry.png |
| `pomegranate` | Grenade | faite | 182-photos/pomegranate.png |
| `fig` | Figues | faite | 182-photos/fig.png |
| `plum` | Prunes | faite | 182-photos/plum.png |
| `rhubarb` | Rhubarbe | faite | 182-photos/rhubarb.png |
| `passion-fruit` | Fruit de la passion | faite | 182-photos/passion-fruit.png |
| `curly-parsley` | Persil frisé | faite | 182-photos/curly-parsley.png |
| `coriander` | Coriandre fraîche | faite | 182-photos/coriander.png |
| `basil` | Basilic | faite | 182-photos/basil.png |
| `mint` | Menthe fraîche | faite | 182-photos/mint.png |
| `chives` | Ciboulette | faite | 182-photos/chives.png |
| `dill` | Aneth | faite | 182-photos/dill.png |
| `tarragon` | Estragon | faite | 182-photos/tarragon.png |
| `thyme` | Thym | faite | 182-photos/thyme.png |
| `rosemary` | Romarin | faite | 182-photos/rosemary.png |
| `bay-leaf` | Laurier | faite | 182-photos/bay-leaf.png |
| `sage` | Sauge | faite | 182-photos/sage.png |
| `lemongrass` | Citronnelle | faite | 182-photos/lemongrass.png |
| `beef-steak` | Steak de bœuf | faite (lot d’essai) | 182-lot-essai/beef-steak.png |
| `stewing-beef` | Bœuf à braiser | faite | 182-photos/stewing-beef.png |
| `beef-roast` | Rôti de bœuf | faite | 182-photos/beef-roast.png |
| `veal-cutlet` | Escalope de veau | faite | 182-photos/veal-cutlet.png |
| `veal-stew` | Veau à braiser | faite | 182-photos/veal-stew.png |
| `pork-tenderloin` | Filet mignon de porc | faite | 182-photos/pork-tenderloin.png |
| `pork-belly` | Poitrine de porc | faite | 182-photos/pork-belly.png |
| `pork-shoulder` | Échine de porc | faite | 182-photos/pork-shoulder.png |
| `ground-pork` | Porc haché | faite (lot d’essai) | 182-lot-essai/ground-pork.png |
| `ground-veal` | Veau haché | faite | 182-photos/ground-veal.png |
| `lamb-leg` | Gigot d'agneau | faite | 182-photos/lamb-leg.png |
| `lamb-chop` | Côtelettes d'agneau | faite | 182-photos/lamb-chop.png |
| `lamb-shoulder` | Épaule d'agneau | faite | 182-photos/lamb-shoulder.png |
| `ground-lamb` | Agneau haché | faite | 182-photos/ground-lamb.png |
| `chicken-thigh` | Cuisses de poulet | faite | 182-photos/chicken-thigh.png |
| `chicken-wing` | Ailes de poulet | faite | 182-photos/chicken-wing.png |
| `ground-chicken` | Poulet haché | faite | 182-photos/ground-chicken.png |
| `duck-breast` | Magret de canard | faite | 182-photos/duck-breast.png |
| `duck-leg` | Cuisse de canard | faite | 182-photos/duck-leg.png |
| `turkey-roast` | Rôti de dinde | faite | 182-photos/turkey-roast.png |
| `rabbit` | Lapin | faite | 182-photos/rabbit.png |
| `bacon` | Bacon | faite | 182-photos/bacon.png |
| `strasbourg-sausage` | Saucisses de Strasbourg | faite | 182-photos/strasbourg-sausage.png |
| `blood-sausage` | Boudin noir | faite | 182-photos/blood-sausage.png |
| `andouillette` | Andouillette | faite | 182-photos/andouillette.png |
| `chicken-liver` | Foies de volaille | faite | 182-photos/chicken-liver.png |
| `meatballs` | Boulettes de viande | faite | 182-photos/meatballs.png |
| `smoked-diced-bacon` | Lardons fumés | faite | 182-photos/smoked-diced-bacon.png |
| `pancetta` | Pancetta | faite | 182-photos/pancetta.png |
| `prosciutto-dice` | Dés de jambon | faite | 182-photos/prosciutto-dice.png |
| `chicken-ham` | Blanc de volaille | faite | 182-photos/chicken-ham.png |
| `fresh-pasta` | Pâtes fraîches | faite | 182-photos/fresh-pasta.png |
| `ravioli-fresh` | Ravioles fraîches | faite | 182-photos/ravioli-fresh.png |
| `pizza-dough` | Pâte à pizza | faite | 182-photos/pizza-dough.png |
| `hummus` | Houmous | faite | 182-photos/hummus.png |
| `white-fish-fillet` | Filet de poisson blanc | faite | 182-photos/white-fish-fillet.png |
| `sea-bream` | Dorade | faite | 182-photos/sea-bream.png |
| `trout-fillet` | Truite | faite | 182-photos/trout-fillet.png |
| `tuna-steak` | Thon frais | faite | 182-photos/tuna-steak.png |
| `raw-prawn` | Crevettes crues | faite (lot d’essai) | 182-lot-essai/raw-prawn.png |
| `scallop` | Noix de Saint-Jacques | faite | 182-photos/scallop.png |
| `squid` | Calamars | faite | 182-photos/squid.png |
| `clam` | Palourdes | faite | 182-photos/clam.png |
| `anchovy` | Anchois | faite | 182-photos/anchovy.png |
| `canned-sardine` | Sardines en boîte | faite | 182-photos/canned-sardine.png |
| `canned-mackerel` | Maquereaux en boîte | faite | 182-photos/canned-mackerel.png |
| `surimi` | Surimi | faite | 182-photos/surimi.png |
| `fresh-sardine` | Sardines fraîches | faite | 182-photos/fresh-sardine.png |
| `mackerel` | Maquereau frais | faite | 182-photos/mackerel.png |
| `grated-parmesan` | Parmesan râpé | faite | 182-photos/grated-parmesan.png |
| `feta` | Feta | faite | 182-photos/feta.png |
| `ricotta` | Ricotta | faite | 182-photos/ricotta.png |
| `mascarpone` | Mascarpone | faite | 182-photos/mascarpone.png |
| `cream-cheese` | Fromage frais à tartiner | faite | 182-photos/cream-cheese.png |
| `roquefort` | Roquefort | faite | 182-photos/roquefort.png |
| `brie` | Brie | faite | 182-photos/brie.png |
| `reblochon` | Reblochon | faite | 182-photos/reblochon.png |
| `gruyere-block` | Emmental en bloc | faite | 182-photos/gruyere-block.png |
| `mozzarella-grated` | Mozzarella râpée | faite | 182-photos/mozzarella-grated.png |
| `cheddar` | Cheddar | faite | 182-photos/cheddar.png |
| `halloumi` | Halloumi | faite | 182-photos/halloumi.png |
| `burrata` | Burrata | faite | 182-photos/burrata.png |
| `greek-yogurt` | Yaourt grec | faite | 182-photos/greek-yogurt.png |
| `whipping-cream-sweet` | Crème chantilly | faite | 182-photos/whipping-cream-sweet.png |
| `salted-butter` | Beurre demi-sel | faite | 182-photos/salted-butter.png |
| `quail-egg` | Œufs de caille | faite | 182-photos/quail-egg.png |
| `plant-milk` | Lait végétal | faite | 182-photos/plant-milk.png |
| `tofu` | Tofu | faite | 182-photos/tofu.png |
| `canned-crushed-tomato` | Tomates concassées en conserve | faite | 182-photos/canned-crushed-tomato.png |
| `canned-peeled-tomato` | Tomates pelées en conserve | faite | 182-photos/canned-peeled-tomato.png |
| `sun-dried-tomato` | Tomates séchées | faite | 182-photos/sun-dried-tomato.png |
| `canned-red-kidney-bean` | Haricots rouges en conserve | faite | 182-photos/canned-red-kidney-bean.png |
| `canned-white-bean` | Haricots blancs en conserve | faite | 182-photos/canned-white-bean.png |
| `canned-green-bean` | Haricots verts en conserve | faite | 182-photos/canned-green-bean.png |
| `canned-lentil` | Lentilles en conserve | faite | 182-photos/canned-lentil.png |
| `canned-mushroom` | Champignons en conserve | faite | 182-photos/canned-mushroom.png |
| `canned-peas-carrots` | Petits pois carottes en conserve | faite | 182-photos/canned-peas-carrots.png |
| `olives-green` | Olives vertes | faite | 182-photos/olives-green.png |
| `olives-black` | Olives noires | faite | 182-photos/olives-black.png |
| `capers` | Câpres | faite | 182-photos/capers.png |
| `red-lentil` | Lentilles corail | faite | 182-photos/red-lentil.png |
| `dry-split-pea` | Pois cassés | faite | 182-photos/dry-split-pea.png |
| `dry-white-bean` | Haricots blancs secs | faite | 182-photos/dry-white-bean.png |
| `basmati-rice` | Riz basmati | faite (lot d’essai) | 182-lot-essai/basmati-rice.png |
| `risotto-rice` | Riz à risotto | faite | 182-photos/risotto-rice.png |
| `thai-rice` | Riz thaï | faite | 182-photos/thai-rice.png |
| `brown-rice` | Riz complet | faite | 182-photos/brown-rice.png |
| `wild-rice` | Riz sauvage | faite | 182-photos/wild-rice.png |
| `quinoa` | Quinoa | faite | 182-photos/quinoa.png |
| `bulgur` | Boulgour | faite | 182-photos/bulgur.png |
| `polenta` | Polenta | faite | 182-photos/polenta.png |
| `rice-noodle` | Nouilles de riz | faite | 182-photos/rice-noodle.png |
| `egg-noodle` | Nouilles aux œufs | faite | 182-photos/egg-noodle.png |
| `lasagna-sheet` | Feuilles de lasagne | faite | 182-photos/lasagna-sheet.png |
| `tagliatelle-dry` | Tagliatelles | faite | 182-photos/tagliatelle-dry.png |
| `macaroni` | Macaronis | faite | 182-photos/macaroni.png |
| `orzo` | Pâtes à soupe | faite | 182-photos/orzo.png |
| `breadcrumbs` | Chapelure | faite | 182-photos/breadcrumbs.png |
| `vegetable-stock` | Bouillon de légumes | faite | 182-photos/vegetable-stock.png |
| `chicken-stock` | Fond de volaille | faite | 182-photos/chicken-stock.png |
| `dijon-mustard-grain` | Moutarde à l'ancienne | faite | 182-photos/dijon-mustard-grain.png |
| `balsamic-vinegar` | Vinaigre balsamique | faite | 182-photos/balsamic-vinegar.png |
| `cider-vinegar` | Vinaigre de cidre | faite | 182-photos/cider-vinegar.png |
| `sesame-oil` | Huile de sésame | faite | 182-photos/sesame-oil.png |
| `rapeseed-oil` | Huile de colza | faite | 182-photos/rapeseed-oil.png |
| `pesto` | Pesto | faite | 182-photos/pesto.png |
| `harissa` | Harissa | faite | 182-photos/harissa.png |
| `tabasco` | Sauce piquante | faite | 182-photos/tabasco.png |
| `worcestershire` | Sauce Worcestershire | faite | 182-photos/worcestershire.png |
| `tapenade` | Tapenade | faite | 182-photos/tapenade.png |
| `vinaigrette` | Vinaigrette | faite | 182-photos/vinaigrette.png |
| `croutons` | Croûtons | faite | 182-photos/croutons.png |
| `ground-cumin` | Cumin en poudre | faite (lot d’essai) | 182-lot-essai/ground-cumin.png |
| `cumin-seed` | Graines de cumin | faite | 182-photos/cumin-seed.png |
| `paprika` | Paprika | faite | 182-photos/paprika.png |
| `curry-powder` | Curry en poudre | faite | 182-photos/curry-powder.png |
| `turmeric` | Curcuma | faite | 182-photos/turmeric.png |
| `cinnamon` | Cannelle | faite | 182-photos/cinnamon.png |
| `nutmeg` | Noix de muscade | faite | 182-photos/nutmeg.png |
| `chili-flakes` | Piment en poudre | faite | 182-photos/chili-flakes.png |
| `herbes-de-provence` | Herbes de Provence | faite | 182-photos/herbes-de-provence.png |
| `dried-oregano` | Origan séché | faite | 182-photos/dried-oregano.png |
| `ras-el-hanout` | Ras el hanout | faite | 182-photos/ras-el-hanout.png |
| `ground-ginger` | Gingembre en poudre | faite | 182-photos/ground-ginger.png |
| `star-anise` | Badiane | faite | 182-photos/star-anise.png |
| `clove` | Clous de girofle | faite | 182-photos/clove.png |
| `vanilla-pod` | Gousse de vanille | faite | 182-photos/vanilla-pod.png |
| `saffron` | Safran | faite | 182-photos/saffron.png |
| `sesame-seed` | Graines de sésame | faite | 182-photos/sesame-seed.png |
| `garlic-powder` | Ail en poudre | faite | 182-photos/garlic-powder.png |
| `fleur-de-sel` | Fleur de sel | faite | 182-photos/fleur-de-sel.png |
| `curry-paste` | Pâte de curry | faite | 182-photos/curry-paste.png |
| `fish-sauce` | Sauce nuoc-mâm | faite | 182-photos/fish-sauce.png |
| `oyster-sauce` | Sauce d'huître | faite | 182-photos/oyster-sauce.png |
| `teriyaki` | Sauce teriyaki | faite | 182-photos/teriyaki.png |
| `rice-vinegar` | Vinaigre de riz | faite | 182-photos/rice-vinegar.png |
| `miso` | Miso | faite | 182-photos/miso.png |
| `tahini` | Tahin | faite | 182-photos/tahini.png |
| `rice-paper` | Galettes de riz | faite | 182-photos/rice-paper.png |
| `nori` | Feuilles de nori | faite | 182-photos/nori.png |
| `sushi-rice` | Riz à sushi | faite | 182-photos/sushi-rice.png |
| `corn-tortilla-chips` | Tortilla chips | faite | 182-photos/corn-tortilla-chips.png |
| `canned-black-bean` | Haricots noirs | faite | 182-photos/canned-black-bean.png |
| `naan` | Pain naan | faite | 182-photos/naan.png |
| `pita` | Pain pita | faite | 182-photos/pita.png |
| `coconut-cream` | Crème de coco | faite | 182-photos/coconut-cream.png |
| `brown-sugar` | Sucre roux | faite | 182-photos/brown-sugar.png |
| `icing-sugar` | Sucre glace | faite | 182-photos/icing-sugar.png |
| `vanilla-sugar` | Sucre vanillé | faite | 182-photos/vanilla-sugar.png |
| `sugar-cubes` | Sucre en morceaux | faite | 182-photos/sugar-cubes.png |
| `dry-yeast` | Levure de boulanger | faite | 182-photos/dry-yeast.png |
| `cornstarch` | Fécule de maïs | faite | 182-photos/cornstarch.png |
| `milk-chocolate` | Chocolat au lait | faite | 182-photos/milk-chocolate.png |
| `white-chocolate` | Chocolat blanc | faite | 182-photos/white-chocolate.png |
| `chocolate-chips` | Pépites de chocolat | faite | 182-photos/chocolate-chips.png |
| `ground-almond` | Poudre d'amande | faite | 182-photos/ground-almond.png |
| `almond` | Amandes | faite | 182-photos/almond.png |
| `hazelnut` | Noisettes | faite | 182-photos/hazelnut.png |
| `walnut` | Noix | faite | 182-photos/walnut.png |
| `pine-nut` | Pignons de pin | faite | 182-photos/pine-nut.png |
| `cashew` | Noix de cajou | faite | 182-photos/cashew.png |
| `pistachio` | Pistaches | faite | 182-photos/pistachio.png |
| `raisin-dry` | Raisins secs | faite | 182-photos/raisin-dry.png |
| `dried-apricot` | Abricots secs | faite | 182-photos/dried-apricot.png |
| `dates` | Dattes | faite | 182-photos/dates.png |
| `oat-flakes` | Flocons d'avoine | faite | 182-photos/oat-flakes.png |
| `desiccated-coconut` | Noix de coco râpée | faite | 182-photos/desiccated-coconut.png |
| `maple-syrup` | Sirop d'érable | faite | 182-photos/maple-syrup.png |
| `condensed-milk` | Lait concentré sucré | faite | 182-photos/condensed-milk.png |
| `gelatin` | Gélatine | faite | 182-photos/gelatin.png |
| `ladyfinger` | Biscuits à la cuillère | faite | 182-photos/ladyfinger.png |
| `speculoos` | Spéculoos | faite | 182-photos/speculoos.png |
| `caramel-sauce` | Caramel | faite | 182-photos/caramel-sauce.png |
| `vanilla-extract` | Arôme vanille | faite | 182-photos/vanilla-extract.png |
| `frozen-spinach` | Épinards surgelés | faite | 182-photos/frozen-spinach.png |
| `frozen-green-bean` | Haricots verts surgelés | faite | 182-photos/frozen-green-bean.png |
| `frozen-mixed-veg` | Poêlée de légumes surgelée | faite | 182-photos/frozen-mixed-veg.png |
| `frozen-fish` | Poisson surgelé | faite | 182-photos/frozen-fish.png |
| `frozen-prawns` | Crevettes surgelées | faite | 182-photos/frozen-prawns.png |
| `frozen-berries` | Fruits rouges surgelés | faite | 182-photos/frozen-berries.png |
| `frozen-herbs` | Herbes surgelées | faite | 182-photos/frozen-herbs.png |
| `frozen-puff` | Pâte feuilletée surgelée | faite | 182-photos/frozen-puff.png |
| `cider` | Cidre | faite | 182-photos/cider.png |
| `port` | Porto | faite | 182-photos/port.png |
| `cooking-white-wine` | Vin blanc sec | faite | 182-photos/cooking-white-wine.png |
| `rum` | Rhum | faite | 182-photos/rum.png |

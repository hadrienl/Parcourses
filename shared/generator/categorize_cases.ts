// Cas de normalisation et de classification (#7 §6). Chaque cas porte l'intention écrite
// à la main : forme normalisée attendue (`n`) et/ou catégorie attendue (`c`). Le générateur
// échoue si l'implémentation de référence s'en écarte.

export interface CategorizeCase {
  input: string;
  n?: string;
  c?: string;
  /** Nature de la correspondance attendue. */
  m?: string;
  /** Indicateur « bio » attendu. */
  o?: boolean;
}

export interface CategorizeGroup {
  id: string;
  description: string;
  cases: CategorizeCase[];
}

const N = (input: string, n: string): CategorizeCase => ({ input, n });
const C = (input: string, c: string): CategorizeCase => ({ input, c });
/** Faute de frappe : catégorie et nature de correspondance attendues (`fuzzy` par défaut). */
const T = (input: string, c: string, m = "fuzzy"): CategorizeCase => ({ input, c, m });

/** Raccourci : « saisie => catégorie » par ligne. */
const lines = (s: string): CategorizeCase[] =>
  s.trim().split("\n").map((l) => {
    const [input, c] = l.split("=>").map((x) => x.trim());
    return C(input, c);
  });

export function categorizeGroups(): CategorizeGroup[] {
  return [
    {
      id: "001-normalize-accents-ligatures",
      description: "Minuscules, diacritiques (NFD), ligatures, ponctuation.",
      cases: [
        N("Lait", "lait"),
        N("CRÈME FRAÎCHE", "creme fraiche"),
        N("crème fraîche", "creme fraiche"),
        N("Œufs", "oeuf"),
        N("bœuf", "boeuf"),
        // « œ » suivi d'un accent combinant : la ligature se remplace quand même (U+0153 U+0301).
        N("\u0153\u0301uf", "oeuf"),
        N("Cœur de laitue", "coeur laitue"),
        N("ex æquo", "ex aequo"),
        N("pâtes/riz", "pate riz"),
        N("jus d'orange", "jus orange"),
        N("jus d’orange", "jus orange"),
        N("chou-fleur", "chou fleur"),
        N("  beaucoup   d'espaces  ", "beaucoup espace"),
        N("é è ê ë", "e e e e"),
        N("à â", ""),
        N("î ï ô ù û ü", "i i o u u u"),
        N("ç ÿ", "c y"),
        N("Noël", "noel"),
        N("maïs", "mais"),
        N("Gruyère râpé", "gruyere rape"),
        N("pain au chocolat !!!", "pain chocolat"),
        N("thé", "the"),
        N("pâté", "pate"),
        N("Häagen-Dazs", "haagen daz"),
        N("crèmé", "creme"),
        N("", ""),
        N("???", ""),
      ],
    },
    {
      id: "002-normalize-quantities-units",
      description: "Retrait des nombres, unités et mots vides.",
      cases: [
        N("2 kg de pommes", "pomme"),
        N("2kg pommes", "pomme"),
        N("1 l de lait", "lait"),
        N("1L lait", "lait"),
        N("6 x 1,5 l eau", "eau"),
        N("eau x6", "eau"),
        N("500 g de farine", "farine"),
        N("500g farine", "farine"),
        N("33 cl coca", "coca"),
        N("un paquet de pâtes", "pate"),
        N("2 paquets de pâtes Barilla", "pate barilla"),
        N("une boîte de thon", "thon"),
        N("3 bouteilles de vin", "vin"),
        N("1 lot de 4 yaourts", "yaourt"),
        N("pack de bière", "biere"),
        N("des œufs", "oeuf"),
        N("du pain", "pain"),
        N("de la crème", "creme"),
        N("le beurre et la confiture", "beurre confiture"),
        N("pomme de terre", "pomme terre"),
        N("crème pour le change", "creme change"),
        N("1 douzaine d'œufs", "oeuf"),
        N("12 œufs", "oeuf"),
        N("lait 1er âge", "lait 1er age"),
        N("10", ""),
        N("6x33cl coca", "coca"),
        N("4x125g yaourts", "yaourt"),
        N("eau x12", "eau"),
        N("pain sans gluten", "pain sans gluten"),
      ],
    },
    {
      id: "003-normalize-plurals",
      description: "Singulier par règles simples et exceptions.",
      cases: [
        N("pommes", "pomme"),
        N("choux", "chou"),
        N("gâteaux", "gateau"),
        N("poireaux", "poireau"),
        N("cheveux", "cheveu"),
        N("journaux", "journal"),
        N("animaux", "animal"),
        N("bocaux", "bocal"),
        N("ananas", "ananas"),
        N("radis", "radis"),
        N("petits pois", "petit pois"),
        N("jus", "jus"),
        N("riz", "riz"),
        N("maïs", "mais"),
        N("cassis", "cassis"),
        N("anchois", "anchois"),
        N("frais", "frais"),
        N("gras", "gras"),
        N("noix", "noix"),
        N("bus", "bus"),
        N("ail", "ail"),
        N("céréales", "cereale"),
        N("lentilles", "lentille"),
        N("frites", "frite"),
        N("chips", "chip"),
        N("couscous", "couscous"),
        N("tournedos", "tournedos"),
      ],
    },
    {
      id: "101-classify-common",
      description: "Saisies courantes, une par catégorie au moins.",
      cases: lines(`
        pommes => produce
        2 kg de pommes de terre => produce
        Tomates cerises => produce
        salade => produce
        Courgettes bio => produce
        bananes => produce
        persil => produce
        baguette => bakery
        2 baguettes tradition => bakery
        Croissants => bakery
        pain de mie => bakery
        steak haché => butcher
        Poulet => butcher
        escalopes de dinde => butcher
        merguez => butcher
        jambon => deli
        lardons => deli
        taboulé => deli
        pizza => deli
        saumon => seafood
        crevettes => seafood
        moules => seafood
        emmental râpé => cheese
        camembert => cheese
        mozzarella => cheese
        lait => dairy
        beurre doux => dairy
        yaourts nature => dairy
        12 œufs => dairy
        crème fraîche épaisse => dairy
        pâtes => savory-grocery
        riz basmati => savory-grocery
        huile d'olive => savory-grocery
        moutarde => savory-grocery
        thon => savory-grocery
        sauce soja => world-food
        tortillas => world-food
        lait de coco => world-food
        café => breakfast
        thé vert => breakfast
        céréales => breakfast
        confiture de fraises => breakfast
        sucre => sweet-grocery
        farine => sweet-grocery
        chocolat noir => sweet-grocery
        biscuits => sweet-grocery
        chips => snacks
        bonbons => snacks
        cacahuètes => snacks
        eau gazeuse => beverages
        6 x 1,5 l eau => beverages
        jus de pomme => beverages
        sirop de menthe => beverages
        bières => alcohol
        vin rouge => alcohol
        champagne => alcohol
        glace vanille => frozen
        frites => frozen
        couches => baby
        petits pots => baby
        dentifrice => hygiene
        gel douche => hygiene
        papier toilette => hygiene
        lessive => household
        liquide vaisselle => household
        sacs poubelle => household
        éponges => household
        croquettes => pets
        litière => pets
      `),
    },
    {
      id: "102-classify-collisions",
      description:
        "Collisions et expressions multi-mots prioritaires (pâtes/pâté, jus d'orange…). « bouquet de roses » → alcohol est une collision connue et assumée (rosé).",
      cases: lines(`
        pâtes => savory-grocery
        pâté => savory-grocery
        pâté de campagne => deli
        pâté en croûte => deli
        pâte feuilletée => deli
        pâte à tartiner => breakfast
        jus d'orange => beverages
        oranges => produce
        crème => dairy
        crème fraîche => dairy
        crème solaire => hygiene
        crème de marrons => sweet-grocery
        lait => dairy
        lait de coco => world-food
        lait bébé => baby
        lait d'amande => dairy
        petits pois => savory-grocery
        noix de coco => produce
        noix => sweet-grocery
        thon frais => seafood
        thon => savory-grocery
        pomme de terre => produce
        pomme => produce
        rosé => alcohol
        eau de javel => household
        eau micellaire => hygiene
        eau => beverages
        sauce tomate => savory-grocery
        tomate => produce
        brosse à dents => hygiene
        papier aluminium => household
        poisson pané => frozen
        poisson => seafood
        pain au chocolat => bakery
        chocolat => sweet-grocery
        chocolat en poudre => breakfast
        fromage blanc => dairy
        fromage => cheese
        jus => beverages
        2 paquets de pâtes Barilla => savory-grocery
        beurre de cacahuète => breakfast
        beurre => dairy
        pâte à tarte => deli
        lingettes => household
        lingettes bébé => baby
        bouquet de roses => alcohol
      `),
    },
    {
      id: "103-classify-overrides",
      description: "Modificateurs qui l'emportent sur la tête (surgelé, congelé, en conserve).",
      cases: lines(`
        petits pois surgelés => frozen
        épinards surgelés => frozen
        haricots verts surgelés => frozen
        framboises congelées => frozen
        pizza surgelée => frozen
        surgelés => frozen
        champignons en conserve => savory-grocery
        haricots verts => produce
        conserve de tomates => savory-grocery
        frites => frozen
      `),
    },
    {
      id: "104-classify-brands",
      description: "Marques : utiles seules, mais moins prioritaires qu'un nom de produit.",
      cases: lines(`
        Nutella => breakfast
        coca => beverages
        Coca-Cola => beverages
        pampers => baby
        whiskas => pets
        sopalin => household
        Evian => beverages
        Kinder Bueno => snacks
        Babybel => cheese
        Ricard => alcohol
        Danette => dairy
        Pringles => snacks
        Nesquik => breakfast
        Colgate => hygiene
        Ariel => household
        Haribo => snacks
        Felix => pets
        biscuits Oreo => sweet-grocery
        Oreo => sweet-grocery
        chips Pringles => snacks
        Evian eau gazeuse => beverages
        dentifrice Signal => hygiene
        Picard => frozen
      `),
    },
    {
      id: "105-classify-head-word-first",
      description: "Plusieurs mots simples de catégories différentes : le premier mot l'emporte.",
      cases: lines(`
        yaourt fraise => dairy
        fraise yaourt => produce
        compote pomme => dairy
        biscuit chocolat => sweet-grocery
        glace chocolat => frozen
        saucisse lentilles => butcher
        thon tomate => savory-grocery
        tarte pomme => bakery
        jambon fromage => deli
      `),
    },
    {
      id: "107-classify-organic",
      description:
        "Le mot « bio » est retiré avant la recherche de mots-clés et devient un indicateur (#28). " +
        "Il reste dans la forme normalisée : « lait » et « lait bio » sont deux produits distincts.",
      cases: [
        { input: "lait", n: "lait", c: "dairy", o: false },
        { input: "lait bio", n: "lait bio", c: "dairy", o: true },
        { input: "Lait BIO", n: "lait bio", c: "dairy", o: true },
        { input: "bio lait", n: "bio lait", c: "dairy", o: true },
        { input: "2 l de lait bio", n: "lait bio", c: "dairy", o: true },
        { input: "œufs bio", n: "oeuf bio", c: "dairy", o: true },
        // Le mot retiré ne coupe pas une expression du dictionnaire.
        { input: "crème bio fraîche", n: "creme bio fraiche", c: "dairy", o: true },
        // Un modificateur l'emporte toujours sur la tête.
        { input: "petits pois bio surgelés", c: "frozen", o: true },
        // Seul, le mot ne classe rien.
        { input: "bio", n: "bio", c: "other", o: true },
        { input: "truc bio", n: "truc bio", c: "other", o: true },
        // Correspondance sur le mot entier uniquement.
        { input: "biscuit", n: "biscuit", c: "sweet-grocery", o: false },
        { input: "biologie", n: "biologie", c: "other", o: false },
        // Variantes reconnues : le pluriel est ramené au singulier par la normalisation.
        { input: "lait biologique", n: "lait biologique", c: "dairy", o: true },
        { input: "œufs biologiques", n: "oeuf biologique", c: "dairy", o: true },
        { input: "biologique", n: "biologique", c: "other", o: true },
        // « AB » n'est pas reconnu.
        { input: "lait AB", n: "lait ab", c: "dairy", o: false },
        // Non alimentaire : même indicateur.
        { input: "lessive bio", n: "lessive bio", c: "household", o: true },
      ],
    },
    {
      id: "106-classify-other",
      description: "Saisies non reconnues : catégorie « other ».",
      cases: lines(`
        truc => other
        cadeau mamie => other
        ??? => other
        2 kg => other
        xyzzy => other
        piles de journaux => household
        rendez-vous dentiste => other
      `),
    },
    {
      id: "108-classify-field-gaps",
      description:
        "Saisies ratées lors d'un test en magasin (#98) et mots courants voisins : variantes " +
        "d'orthographe, plats préparés, céréales, pâtes à tartiner. « croque » ne déborde pas sur " +
        "« croquette ».",
      cases: lines(`
        Nesquick => breakfast
        Nesquik => breakfast
        Nesquick 1 kg => breakfast
        Spéculos => sweet-grocery
        Spéculoos => sweet-grocery
        Lotus spéculos => sweet-grocery
        biscuits spéculos Lotus => sweet-grocery
        pâte de spéculoos => breakfast
        pâte de spéculos => breakfast
        pâte à tartiner spéculoos => breakfast
        Croque monsieur => deli
        Croque-madame => deli
        croque-en-bouche => bakery
        2 croques => deli
        croque monsieur surgelé => frozen
        pain croque monsieur => bakery
        croquettes => pets
        croquettes chien => pets
        croquettes de pommes de terre => frozen
        Feuilleté fromage => deli
        feuilletés apéritif => snacks
        feuilletés apéro => snacks
        friands à la viande => deli
        bouchées à la reine => deli
        gratin dauphinois => deli
        plat à gratin => household
        parmentier de canard => deli
        tartiflette => deli
        fromage à tartiflette => cheese
        brandade de morue => deli
        paëlla => deli
        moussaka => deli
        gnocchis => deli
        hummus => deli
        salade de pâtes => deli
        salade de riz => deli
        plats préparés => deli
        quenelles => deli
        samosas => deli
        accras de morue => deli
        blinis => deli
        tarte flambée => deli
        tourte => deli
        Chocapic => breakfast
        Kellogg's Special K => breakfast
        barres Special K => sweet-grocery
        Trésor => breakfast
        Miel Pops => breakfast
        miel => breakfast
        cornflakes => breakfast
        Weetabix => breakfast
        flocons d'avoine => breakfast
        avoine => breakfast
        lait d'avoine => dairy
        boisson à l'avoine => dairy
        boisson soja => dairy
        boisson riz => dairy
        pain d'épices => breakfast
        Nocciolata => breakfast
        Poulain => breakfast
        tablette Poulain => sweet-grocery
        chocolat Poulain => sweet-grocery
        crêpes dentelle => sweet-grocery
        crêpes => breakfast
        palets bretons => sweet-grocery
        langues de chat => sweet-grocery
        meringues => sweet-grocery
        Pépito => sweet-grocery
        Pim's => sweet-grocery
        Pim's orange => sweet-grocery
        Pims => sweet-grocery
        yoghourt => dairy
        yogourt => dairy
        mayo => savory-grocery
        apéro => snacks
        biscuits apéro => snacks
        PQ => hygiene
        papier WC => hygiene
        iced tea => beverages
        Fuze Tea => beverages
      `),
    },
    {
      id: "109-classify-typos",
      description:
        "Fautes de frappe (#98), en repli seulement quand rien ne correspond exactement : un mot " +
        "inconnu de 5 lettres ou plus, à une opération d'un seul mot-clé de même initiale (à 5 " +
        "lettres, seulement une lettre manquante), est corrigé avant de reclasser.",
      cases: [
        // Corrigés.
        T("Nesqick", "breakfast"),
        // Deux candidats de même catégorie : le premier dans l'ordre alphabétique.
        T("nesquic", "breakfast"),
        T("yahourt", "dairy"),
        T("yahourts natures", "dairy"),
        T("salde", "produce"),
        T("beure", "dairy"),
        T("tomat", "produce"),
        T("carote", "produce"),
        T("courgete", "produce"),
        T("aubergnie", "produce"),
        T("mozarella", "cheese"),
        T("croisant", "bakery"),
        T("saucison", "deli"),
        T("lessiv", "household"),
        T("dentifrise", "hygiene"),
        T("wisky", "alcohol"),
        T("musli", "breakfast"),
        T("pringels", "snacks"),
        T("lazagne", "deli"),
        T("spéculoss", "sweet-grocery"),
        T("croquete", "pets"),
        // La correction rejoint une expression de deux mots.
        T("saumn fumé", "seafood"),
        T("bananne bio", "produce"),
        // Non corrigés : un mot exact suffit, la correction n'a pas lieu.
        T("croque", "deli", "keyword"),
        T("croquette", "pets", "keyword"),
        T("croquettes", "pets", "keyword"),
        T("pâte à tartinner", "savory-grocery", "keyword"),
        T("coques", "seafood", "keyword"),
        T("poêle", "household", "keyword"),
        T("pinces", "household", "keyword"),
        T("muscade moulue", "savory-grocery", "keyword"),
        T("macarons", "sweet-grocery", "keyword"),
        T("filet de perche", "seafood", "keyword"),
        T("pastilles anti-tartre", "household", "keyword"),
        T("graines pour canari", "pets", "keyword"),
        T("pince à épiler", "hygiene", "keyword"),
        // « rognon » n'a pas la même initiale : seul « oignon » est candidat.
        T("ognon", "produce"),
        // 5 lettres : une lettre manquante.
        T("poivr", "savory-grocery"),
        // Non corrigés : ambigu entre deux catégories (crème, crêpe).
        T("crepme", "other", "none"),
        // Non corrigés : 5 lettres sans lettre manquante, ou moins de 5 lettres après le singulier.
        T("melpn", "other", "none"),
        T("pomes de terre", "other", "none"),
        T("porte", "other", "none"),
        T("radio", "other", "none"),
        T("tante", "other", "none"),
        T("salon", "other", "none"),
        T("pomm", "other", "none"),
        T("croc monsieur", "other", "none"),
        // Non corrigés : mot présent dans une clé (« mousse chocolat »), qui sinon irait vers « mousseu ».
        T("mousse", "other", "none"),
        T("carte cadeau", "other", "none"),
        // Non corrigés : initiale différente (« fromage »), chiffres, aucun candidat.
        T("vromage", "other", "none"),
        T("câble", "other", "none"),
        T("beurre2", "other", "none"),
        T("biologie", "other", "none"),
        // Faux positifs assumés : de vrais mots à une faute d'un mot-clé.
        T("poison", "seafood"),
        T("raquette", "produce"),
      ],
    },
    {
      id: "110-classify-recipe-ingredients",
      description:
        "Noms d'ingrédients précis écrits par les agents de recettes (#180) : coupe, forme, " +
        "variété, conditionnement. « en boîte » est retiré comme unité : les tomates concassées, " +
        "entières pelées et la pulpe sont donc des expressions d'épicerie salée.",
      cases: lines(`
        tomates concassées en boîte => savory-grocery
        tomates concassées en conserve => savory-grocery
        tomates concassées => savory-grocery
        tomates entières pelées => savory-grocery
        pulpe de tomate => savory-grocery
        pois chiches en boîte => savory-grocery
        tomates cerises => produce
        bœuf haché 5 % MG => butcher
        paleron de bœuf => butcher
        blanc de poulet => butcher
        cuisse de poulet => butcher
        filet de cabillaud => seafood
        lardons fumés => deli
        épinards surgelés => frozen
        crème fraîche épaisse => dairy
        crème liquide 30 % MG => dairy
        lait de coco => world-food
        riz basmati => savory-grocery
        parmesan râpé => cheese
        gousse d'ail => produce
        oignon jaune => produce
        huile d'olive => savory-grocery
        beurre doux => dairy
        poivre noir moulu => savory-grocery
        champignons de Paris => produce
        pommes de terre à chair ferme => produce
        farine de blé T55 => sweet-grocery
        sucre en poudre => sweet-grocery
        lentilles vertes => savory-grocery
        pâte feuilletée => deli
      `),
    },
  ];
}

export interface EffectiveCategoryCase {
  /** Libellé d'origine : `category_id` et `organic` en sont déduits par le classifieur. */
  label?: string;
  category_id?: string;
  organic?: boolean;
  store_organic_aisle: boolean;
  /** Intention écrite à la main. */
  expect: string;
}

export interface EffectiveCategoryGroup {
  id: string;
  description: string;
  cases: EffectiveCategoryCase[];
}

export function effectiveCategoryGroups(): EffectiveCategoryGroup[] {
  const table = (category_id: string, organic: boolean, store: boolean, expect: string) => ({
    category_id,
    organic,
    store_organic_aisle: store,
    expect,
  });
  const label = (label: string, store: boolean, expect: string) => ({
    label,
    store_organic_aisle: store,
    expect,
  });
  return [
    {
      id: "001-truth-table",
      description:
        "Rayon bio si l'article est bio ET le magasin a un rayon bio à part, sauf les surgelés.",
      cases: [
        table("dairy", false, false, "dairy"),
        table("dairy", false, true, "dairy"),
        table("dairy", true, false, "dairy"),
        table("dairy", true, true, "bio"),
        table("other", true, true, "bio"),
        table("other", true, false, "other"),
        table("household", true, true, "bio"),
        // Exception : un surgelé bio reste en surgelés.
        table("frozen", true, true, "frozen"),
        table("frozen", true, false, "frozen"),
        table("frozen", false, true, "frozen"),
      ],
    },
    {
      id: "002-from-labels",
      description:
        "Du libellé au rayon. Sans magasin choisi (mode liste), l'app passe false : l'article reste " +
        "dans son rayon habituel.",
      cases: [
        label("lait", true, "dairy"),
        label("lait", false, "dairy"),
        label("lait bio", true, "bio"),
        label("lait bio", false, "dairy"),
        label("Courgettes bio", true, "bio"),
        label("Courgettes bio", false, "produce"),
        label("bio", true, "bio"),
        label("bio", false, "other"),
        label("lait biologique", true, "bio"),
        label("œufs biologiques", true, "bio"),
        label("lessive bio", true, "bio"),
        label("petits pois bio surgelés", true, "frozen"),
        label("petits pois bio surgelés", false, "frozen"),
      ],
    },
  ];
}

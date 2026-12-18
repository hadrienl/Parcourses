package fr.parcourses.core.categorizer

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Listes de mots du découpage d'une phrase dictée (`spoken-entry.fr.json`, #166), déjà normalisées. */
data class SpokenEntryRules(
    /** Hésitations (« euh »), retirées. */
    val fillers: Set<String>,
    /** Mots qui séparent deux articles (« et », « puis »). */
    val connectors: Set<String>,
    /** Besoins qui ouvrent une demande (« il me faut »), retirés en tête. */
    val needs: List<String>,
    /** Verbes qui ouvrent une demande (« ajoute »), retirés en tête. */
    val verbs: List<String>,
    /** Mots placés avant un verbe (« tu », « peux »), retirés avec lui. */
    val verbPrefixes: List<String>,
    /** Mots placés après un verbe (« achète-moi »), retirés avec lui. */
    val verbSuffixes: List<String>,
    /** Autres mots retirés en tête (« avec », « alors »). */
    val headWords: List<String>,
    /** Formules retirées en queue (« à la liste »). */
    val closers: List<String>,
    /** Articles retirés en tête. */
    val articles: List<String>,
    /** Articles qui ouvrent un nouvel article de la liste, sans virgule ni « et ». */
    val cutArticles: List<String>,
    /** Mots qui, avec une majuscule en cours de phrase, font partie d'un nom (« La Laitière », « Merci »). */
    val titleNames: Set<String>,
    /** Mots après lesquels on ne coupe jamais. */
    val prepositions: Set<String>,
    /** Noms qui complètent le précédent (« de la marque… »). */
    val complements: Set<String>,
    /** Noms de mélanges (« quatre fromages »), au singulier. */
    val blends: Set<String>,
    /** Objets dont la mesure est une contenance (« sacs poubelle 50 litres »), au singulier. */
    val capacities: Set<String>,
    /** Adjectifs qui, juste après une quantité, vont avec le nom qui précède (« lait 2 l écrémé »). */
    val modifiers: List<String>,
    /** Mots qui, juste après une demande, en font une négation (« faut pas de lait »). */
    val negations: Set<String>,
    /** Expressions jamais coupées. */
    val expressions: List<String>,
    val half: Set<String>,
    val quarter: Set<String>,
    val numbers: Map<String, Int>,
    val tens: Map<String, Int>,
    val collectives: Map<String, Int>,
    /** Unité de mesure → abréviation. */
    val measures: Map<String, String>,
    /** Contenants gardés tels que dits dans la quantité. */
    val containers: Set<String>,
)

/** Lecture de `spoken-entry.fr.json`. */
internal fun JsonObject.toSpokenEntryRules(): SpokenEntryRules =
    SpokenEntryRules(
        fillers = stringSet("fillers"),
        connectors = stringSet("connectors"),
        needs = stringList("needs"),
        verbs = stringList("verbs"),
        verbPrefixes = stringList("verb_prefixes"),
        verbSuffixes = stringList("verb_suffixes"),
        headWords = stringList("head_words"),
        closers = stringList("closers"),
        articles = stringList("articles"),
        cutArticles = stringList("cut_articles"),
        titleNames = stringSet("title_names"),
        prepositions = stringSet("prepositions"),
        complements = stringSet("complements"),
        blends = stringSet("blends"),
        capacities = stringSet("capacities"),
        modifiers = stringList("modifiers"),
        negations = stringSet("negations"),
        expressions = stringList("expressions"),
        half = stringSet("half"),
        quarter = stringSet("quarter"),
        numbers = intMap("numbers"),
        tens = intMap("tens"),
        collectives = intMap("collectives"),
        measures = getValue("measures").jsonObject.mapValues { it.value.jsonPrimitive.content },
        containers = stringSet("containers"),
    )

private fun JsonObject.stringList(key: String) = getValue(key).jsonArray.map { it.jsonPrimitive.content }

private fun JsonObject.stringSet(key: String) = stringList(key).toSet()

private fun JsonObject.intMap(key: String) = getValue(key).jsonObject.mapValues { it.value.jsonPrimitive.int }

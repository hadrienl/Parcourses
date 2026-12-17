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
    /** Formules qui ouvrent une demande (« il me faut »), retirées en tête. */
    val openers: List<String>,
    /** Autres mots retirés en tête (« aussi », « avec »). */
    val headWords: List<String>,
    /** Formules retirées en queue (« à la liste »). */
    val closers: List<String>,
    /** Articles retirés en tête. */
    val articles: List<String>,
    /** Articles qui ouvrent un nouvel article de la liste, sans virgule ni « et ». */
    val cutArticles: List<String>,
    /** Mots après lesquels on ne coupe jamais. */
    val prepositions: Set<String>,
    /** Noms qui complètent le précédent (« de la marque… »). */
    val complements: Set<String>,
    /** Noms de mélanges (« quatre fromages »), au singulier. */
    val blends: Set<String>,
    /** Expressions jamais coupées. */
    val expressions: List<String>,
    val half: Set<String>,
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
        openers = stringList("openers"),
        headWords = stringList("head_words"),
        closers = stringList("closers"),
        articles = stringList("articles"),
        cutArticles = stringList("cut_articles"),
        prepositions = stringSet("prepositions"),
        complements = stringSet("complements"),
        blends = stringSet("blends"),
        expressions = stringList("expressions"),
        half = stringSet("half"),
        numbers = intMap("numbers"),
        tens = intMap("tens"),
        collectives = intMap("collectives"),
        measures = getValue("measures").jsonObject.mapValues { it.value.jsonPrimitive.content },
        containers = stringSet("containers"),
    )

private fun JsonObject.stringList(key: String) = getValue(key).jsonArray.map { it.jsonPrimitive.content }

private fun JsonObject.stringSet(key: String) = stringList(key).toSet()

private fun JsonObject.intMap(key: String) = getValue(key).jsonObject.mapValues { it.value.jsonPrimitive.int }

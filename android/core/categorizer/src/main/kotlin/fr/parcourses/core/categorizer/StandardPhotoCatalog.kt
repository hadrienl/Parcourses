package fr.parcourses.core.categorizer

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Une photo du catalogue (`shared/catalog/photos.fr.json`, #182) : sa clé et les expressions qui la désignent. */
data class PhotoEntry(
    val key: String,
    val name: String,
    val match: List<String>,
)

/**
 * Photos standard (#182) : associe un libellé d'article ou d'ingrédient à une photo du catalogue embarqué. Même règle
 * que `shared/reference/photos.ts` et que `StandardPhotoCatalog` d'iOS, vérifiée par `shared/test-vectors/photos/` :
 * libellé normalisé, expression la plus longue puis la plus à gauche ; une forme d'achat (`formModifiers`) écrite dans
 * le libellé mais absente de l'expression trouvée annule la photo ; une expression qui commence par un mot vide est
 * ignorée (« Dés de jambon » se réduirait à « jambon »).
 */
class StandardPhotoCatalog(
    photos: List<PhotoEntry>,
    formModifiers: List<String>,
    private val normalizer: LabelNormalizer = LabelNormalizer(),
    stopwords: Set<String> = CategoryResources.normalizationRules().stopwords,
) {
    private class Expression(
        val key: String,
        val forms: MutableSet<String>,
    )

    private class Form(
        val id: String,
        val words: List<String>,
    )

    private val forms = formModifiers.map { Form(it, normalizer.normalizeText(it).split(' ')) }

    /** Expression normalisée → clé de photo et formes écrites dans ses expressions d'origine. */
    private val expressions = HashMap<String, Expression>()
    private val maxWords: Int

    init {
        var longest = 1
        for (photo in photos) {
            for (raw in listOf(photo.name) + photo.match) {
                val normalized = normalizer.normalize(raw)
                if (normalized.isEmpty() || normalizer.normalizeText(raw).split(' ').first() in stopwords) continue
                // Première entrée gagnante : une expression partagée par deux photos reste à la première du fichier.
                val found = expressions[normalized]
                if (found != null && found.key != photo.key) continue
                val entry = found ?: Expression(photo.key, mutableSetOf())
                entry.forms += formsIn(raw)
                expressions[normalized] = entry
                longest = maxOf(longest, normalized.split(' ').size)
            }
        }
        maxWords = longest
    }

    /** Clé de la photo standard d'un libellé, ou `null`. */
    fun match(label: String): String? {
        val normalized = normalizer.normalize(label)
        if (normalized.isEmpty()) return null
        val tokens = normalized.split(' ')
        for (n in minOf(maxWords, tokens.size) downTo 1) {
            for (start in 0..tokens.size - n) {
                val found = expressions[tokens.subList(start, start + n).joinToString(" ")] ?: continue
                // La forme du libellé doit être celle de l'expression : sinon, pas de photo.
                return found.key.takeIf { formsIn(label).all { it in found.forms } }
            }
        }
        return null
    }

    private fun formsIn(raw: String): List<String> {
        val words = normalizer.normalizeText(raw).split(' ')
        return forms.filter { hasForm(words, it.words) }.map { it.id }
    }

    /** Une forme est-elle écrite dans ce texte ? Mot à mot, au pluriel ou au féminin près (« hachées » → « haché »). */
    private fun hasForm(
        words: List<String>,
        form: List<String>,
    ): Boolean {
        fun same(
            word: String,
            expected: String,
        ) = word == expected ||
            word == expected + "s" ||
            word == expected + "e" ||
            word == expected + "es" ||
            normalizer.singularize(word) == expected
        return (0..words.size - form.size).any { start -> form.indices.all { same(words[start + it], form[it]) } }
    }

    companion object {
        private const val RESOURCE = "fr/parcourses/core/categorizer/photos.fr.json"

        /** Catalogue français embarqué, lu une seule fois par processus. */
        val default: StandardPhotoCatalog by lazy { load() }

        private fun load(): StandardPhotoCatalog {
            val stream =
                StandardPhotoCatalog::class.java.classLoader?.getResourceAsStream(RESOURCE)
                    ?: throw CategoryResourceError.MissingResource("photos.fr")
            val root = Json.parseToJsonElement(stream.use { it.readBytes().decodeToString() }).jsonObject
            val modifiers =
                root
                    .getValue("matching")
                    .jsonObject
                    .getValue("formModifiers")
                    .jsonArray
                    .map { it.jsonPrimitive.content }
            val photos = root.getValue("photos").jsonArray.map { entry(it.jsonObject) }
            return StandardPhotoCatalog(photos, modifiers)
        }

        private fun entry(o: JsonObject) =
            PhotoEntry(
                key = o.getValue("key").jsonPrimitive.content,
                name = o.getValue("name").jsonPrimitive.content,
                match = o["match"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty(),
            )
    }
}

/** Mémo des correspondances : les lignes sont redessinées souvent, le libellé change peu. */
private val photoMemo = java.util.concurrent.ConcurrentHashMap<String, Any>()
private val noPhoto = Any()

/** Clé de la photo standard d'un libellé (catalogue français embarqué), ou `null`. Mêmes noms qu'iOS et Deno. */
fun matchStandardPhoto(label: String): String? {
    val known = photoMemo.getOrPut(label) { StandardPhotoCatalog.default.match(label) ?: noPhoto }
    return known as? String
}

package fr.parcourses.app

import fr.parcourses.core.designsystem.MenuImageCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.io.IOException
import java.nio.file.Files

/** Recette illustrée de la maquette #182, la même que la démonstration d'iOS, et ses photos. */
internal object IllustratedRecipeFixture {
    const val ACCOUNT = "aaaaaaaa-0000-4000-8000-000000000001"
    val dish = "a".repeat(64)
    val tomatoes = "b".repeat(64)
    val pan = "c".repeat(64)
    private val files = mapOf(dish to "plat", tomatoes to "tomates", pan to "cuisson")

    fun bytes(hash: String): ByteArray =
        File(checkNotNull(System.getProperty("parcourses.recipePhotos")), "${files.getValue(hash)}.webp").readBytes()

    private fun image(
        hash: String,
        caption: String,
        side: Int = 640,
    ) = """{"@type":"ImageObject","identifier":"sha256:$hash","width":960,"height":$side,
        "creditText":"Exemple généré pour Parcourses","caption":"$caption"}"""

    val recipe =
        """
        {"name":"Spaghetti aux tomates cerises et au basilic","prepTime":"PT5M","cookTime":"PT20M",
        "image":${image(dish, "Spaghetti nappés de tomates cerises")},
        "recipeIngredient":[{"name":"Spaghetti","value":100,"unitCode":"GRM"},
          {"name":"Tomates cerises","value":150,"unitCode":"GRM","image":${image(tomatoes, "Tomates cerises", 960)}},
          {"name":"Ail","value":1,"unitCode":"C62"},
          {"name":"Huile d’olive","value":10,"unitCode":"MLT"},
          {"name":"Basilic","value":5,"unitCode":"GRM"}],
        "recipeInstructions":[
          {"text":"Faites revenir l’ail dans l’huile. Ajoutez les tomates coupées en deux et laissez cuire.",
            "timeRequired":"PT15M","ingredientRefs":[1,2,3],
            "image":${image(pan, "Tomates cerises fondantes dans la poêle")}},
          {"text":"Faites cuire les spaghetti puis mélangez-les aux tomates."},
          {"text":"Ajoutez les feuilles de basilic et servez."}]}
        """.trimIndent()

    val entry =
        json("""{"id":"e1","calendar_id":"cal","revision":1,"date":"2026-12-19","servings":2,"recipe":$recipe}""")

    fun json(text: String) = Json.parseToJsonElement(text) as JsonObject

    /** Cache qui répond sur place, compte [account] ouvert. [offline] : aucune photo n'arrive ; [missing] : refusées. */
    fun cache(
        offline: () -> Boolean = { false },
        missing: Set<String> = emptySet(),
        account: String? = ACCOUNT,
        root: File = Files.createTempDirectory("menu-images").toFile(),
    ): MenuImageCache {
        val cache =
            MenuImageCache(root, CoroutineScope(Dispatchers.Unconfined), io = Dispatchers.Unconfined) { path, _ ->
                if (offline()) throw IOException("hors ligne")
                path.split("/")[1].takeIf { it !in missing }?.let(::bytes)
            }
        account?.let { runBlocking { cache.activate(it) } }
        return cache
    }
}

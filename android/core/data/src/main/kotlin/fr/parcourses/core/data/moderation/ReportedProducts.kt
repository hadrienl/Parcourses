package fr.parcourses.core.data.moderation

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Produits du catalogue signalés depuis cet appareil (#173 §4, `reportedProductIds`) : masqués des suggestions, même
 * après un redémarrage. Rien sur le serveur. Effacé par `LocalDataPurge`.
 */
interface ReportedProducts {
    val reportedProductIds: StateFlow<Set<String>>

    fun add(productId: String)

    fun clear()
}

/** Préférences `moderation`, écrites de façon synchrone. */
class SharedPreferencesReportedProducts(
    context: Context,
) : ReportedProducts {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private val current = MutableStateFlow(prefs.getStringSet(KEY, null).orEmpty().toSet())

    override val reportedProductIds: StateFlow<Set<String>> = current.asStateFlow()

    override fun add(productId: String) {
        val next = current.value + productId
        check(prefs.edit().putStringSet(KEY, next).commit()) { "Produit signalé non écrit" }
        current.value = next
    }

    override fun clear() {
        check(prefs.edit().remove(KEY).commit()) { "Produits signalés non effacés" }
        current.value = emptySet()
    }

    companion object {
        const val FILE = "moderation"
        const val KEY = "moderation.reportedProductIds"
    }
}

/** En mémoire, pour les tests et les aperçus. */
class InMemoryReportedProducts(
    initial: Set<String> = emptySet(),
) : ReportedProducts {
    private val current = MutableStateFlow(initial)

    override val reportedProductIds: StateFlow<Set<String>> = current.asStateFlow()

    override fun add(productId: String) = current.update { it + productId }

    override fun clear() {
        current.value = emptySet()
    }
}

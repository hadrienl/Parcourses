package fr.parcourses.feature.shopping.recipes

import android.content.Context
import androidx.core.content.edit

/**
 * Astuce unique du mode courses (#181) : « Un doute sur un ingrédient ? Appui long dessus pour ouvrir sa recette. »
 * Montrée quand une liste avec recettes passe en mode courses ; retirée pour toujours quand on la ferme ou qu'on
 * ouvre une recette. Même règle que l'astuce de la quantité (#110).
 */
interface RecipeTipMemory {
    val isDismissed: Boolean

    fun dismiss()
}

/** En mémoire : pour les tests, et pour une app sans stockage. */
class InMemoryRecipeTipMemory(
    dismissed: Boolean = false,
) : RecipeTipMemory {
    override var isDismissed: Boolean = dismissed
        private set

    override fun dismiss() {
        isDismissed = true
    }
}

/** Préférences de l'app : survit à la mort du processus. */
class SharedPreferencesRecipeTipMemory(
    context: Context,
) : RecipeTipMemory {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override val isDismissed: Boolean get() = prefs.getBoolean(KEY_DISMISSED, false)

    override fun dismiss() {
        if (!isDismissed) prefs.edit { putBoolean(KEY_DISMISSED, true) }
    }

    companion object {
        const val FILE = "recipe_tip"
        private const val KEY_DISMISSED = "dismissed"
    }
}

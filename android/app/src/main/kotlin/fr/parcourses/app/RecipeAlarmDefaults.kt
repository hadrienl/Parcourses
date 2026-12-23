package fr.parcourses.app

import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.annotation.RawRes
import androidx.annotation.StringRes
import androidx.core.content.edit
import java.time.Duration

/**
 * Sonneries des minuteurs (#308), dans l'ordre du réglage ; mêmes noms qu'iOS. Boucles de 4 s synthétisées par
 * `design/308/generer_sons.py`, sans droit de tiers. En WAV : le raccord est exact, sans le silence d'un codec.
 */
internal enum class RecipeAlarmSound(
    @param:StringRes val title: Int,
    @param:RawRes val file: Int,
) {
    Minuterie(R.string.recipe_sound_minuterie, R.raw.minuterie),
    Clochette(R.string.recipe_sound_clochette, R.raw.clochette),
    Triangle(R.string.recipe_sound_triangle, R.raw.triangle),
    Bouilloire(R.string.recipe_sound_bouilloire, R.raw.bouilloire),
    Casserole(R.string.recipe_sound_casserole, R.raw.casserole),
    Verres(R.string.recipe_sound_verres, R.raw.verres),
}

/** Choix de l'alarme des minuteurs (#308), validés le 22 décembre 2026 ; mêmes noms que sur iOS. */
internal object RecipeAlarmDefaults {
    val sound = RecipeAlarmSound.Minuterie

    /** La sonnerie s'arrête d'elle-même, puis une notification silencieuse dit l'heure de fin. */
    val autoStop: Duration = Duration.ofMinutes(5)

    /** Fin passée téléphone éteint : signalée au redémarrage si elle date de moins que cela. */
    val missedWithin: Duration = Duration.ofHours(1)

    /** Minuteur fini, encore montré par le widget s'il n'a pas été arrêté. */
    val finishedFor: Duration = Duration.ofMinutes(10)

    /** Plein écran téléphone verrouillé : une option, à activer dans les réglages. */
    const val FULL_SCREEN = false
}

/** Réglages de cet appareil, gardés à la déconnexion : ils ne disent rien du compte. */
internal class RecipeAlarmSettings(
    private val context: Context,
) {
    private val prefs get() = context.getSharedPreferences("recipe_alarm_settings", Context.MODE_PRIVATE)

    /** Lue quand l'alarme sonne : un changement vaut aussi pour les minuteurs en cours. */
    var sound: RecipeAlarmSound
        get() =
            prefs.getString(SOUND, null)?.let { name -> RecipeAlarmSound.entries.find { it.name == name } }
                ?: RecipeAlarmDefaults.sound
        set(value) = prefs.edit { putString(SOUND, value.name) }

    var fullScreen: Boolean
        get() = prefs.getBoolean(FULL_SCREEN, RecipeAlarmDefaults.FULL_SCREEN)
        set(value) = prefs.edit { putBoolean(FULL_SCREEN, value) }

    /** Accordé d'office avant Android 14 ; ensuite, par la personne pour une app qui n'est pas un réveil. */
    val fullScreenAllowed: Boolean get() = fullScreenCheck(context)

    internal companion object {
        private const val SOUND = "sound"
        private const val FULL_SCREEN = "full_screen"

        /** Remplacé dans les tests : Robolectric ne simule pas cet accès. */
        var fullScreenCheck: (Context) -> Boolean = ::canUseFullScreen

        fun canUseFullScreen(context: Context) =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
                context.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()
    }
}

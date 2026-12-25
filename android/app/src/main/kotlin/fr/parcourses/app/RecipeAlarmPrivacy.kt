package fr.parcourses.app

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.provider.Settings

/**
 * Ce que l'alarme en plein écran peut montrer téléphone verrouillé (#308). Pour une notification, le système choisit
 * lui-même entre le contenu et sa version publique ; un écran posé sur le verrouillage doit appliquer la même règle.
 */
internal object RecipeAlarmPrivacy {
    /** Noms des réglages du système, absents du SDK public mais ouverts en lecture aux apps. */
    internal const val ALLOW_PRIVATE = "lock_screen_allow_private_notifications"
    internal const val SHOW = "lock_screen_show_notifications"

    /** Verrou sécurisé et contenus sensibles masqués. Un simple balayage ne protège rien : tout reste visible. */
    fun hidesDetails(context: Context): Boolean {
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        val isLocked = keyguard.isDeviceLocked || (keyguard.isKeyguardSecure && keyguard.isKeyguardLocked)
        return isLocked && hidesSensitiveContent(context)
    }

    /** Réglage général, réglage du canal de l'alarme, ou règle d'une entreprise. Illisible : masqué. */
    fun hidesSensitiveContent(context: Context): Boolean =
        runCatching {
            val resolver = context.contentResolver
            // Mêmes valeurs par défaut que le système.
            val general =
                Settings.Secure.getInt(resolver, ALLOW_PRIVATE, 0) == 0 ||
                    Settings.Secure.getInt(resolver, SHOW, 1) == 0
            val channel =
                context
                    .getSystemService(NotificationManager::class.java)
                    .getNotificationChannel(RecipeStepNotifications.ALARM_CHANNEL_ID)
                    ?.lockscreenVisibility
            val policy = context.getSystemService(DevicePolicyManager::class.java)
            general || channel in HIDING_CHANNELS || policy.getKeyguardDisabledFeatures(null) and HIDING_POLICIES != 0
        }.getOrDefault(true)

    private val HIDING_CHANNELS = setOf(Notification.VISIBILITY_PRIVATE, Notification.VISIBILITY_SECRET)
    private const val HIDING_POLICIES =
        DevicePolicyManager.KEYGUARD_DISABLE_UNREDACTED_NOTIFICATIONS or
            DevicePolicyManager.KEYGUARD_DISABLE_SECURE_NOTIFICATIONS
}

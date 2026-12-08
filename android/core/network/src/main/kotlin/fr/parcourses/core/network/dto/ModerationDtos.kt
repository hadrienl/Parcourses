@file:UseSerializers(UuidSerializer::class)

package fr.parcourses.core.network.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers
import kotlin.uuid.Uuid

// Signalement et blocage (#173, App Review 1.2). Mêmes noms qu'iOS : contrat de l'issue #173 §4, entrée de `SYNC.md`.

/**
 * Ce que l'on signale (`report_content.p_kind`). Déclaré en entier pour garder les mêmes noms sur les deux apps :
 * [Calendar] n'est utilisé par aucun écran de la v0.1.x (sans Menus).
 */
enum class ContentReportKind(
    val wireName: String,
) {
    List("list"),
    Calendar("calendar"),
    Invitation("invitation"),
    Member("member"),
    Product("product"),
}

/**
 * Réponse 200 de l'Edge Function `report-content`. [notified] : toujours vrai depuis le §12 de #173 (récapitulatif
 * horaire) ; l'app ne s'en sert pas.
 */
@Serializable
data class ContentReportResult(
    @SerialName("report_id") val reportId: Uuid,
    val notified: Boolean = false,
)

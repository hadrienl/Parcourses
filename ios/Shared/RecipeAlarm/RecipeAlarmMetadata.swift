import AlarmKit
import Foundation

/// Ce que le décompte affiche d'un minuteur de recette (#308), partagé avec l'extension.
@available(iOS 26.0, *)
nonisolated struct RecipeAlarmMetadata: AlarmMetadata {
  let accountId: UUID
  let recipe: String
  /// Numéro affiché, à partir de 1 ; `nil` si l'étape est inconnue.
  let stepNumber: Int?
  /// Début du minuteur : l'alarme posée de nouveau en cours de route ne remet pas la barre à zéro.
  let startedAt: Date
}

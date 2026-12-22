package fr.parcourses.core.model

/**
 * Photo privée d'une recette, d'un ingrédient ou d'une étape (#182, contrat `menu-recipe-v2`). Mêmes noms qu'iOS. Les
 * octets se lisent dans le bucket privé `menu-images`, jamais à une adresse tierce.
 */
data class MenuImage(
    /** `sha256:` suivi de l'empreinte de la photo. */
    val identifier: String,
    val width: Int,
    val height: Int,
    /** Provenance, montrée sous la photo agrandie. */
    val creditText: String = "",
    /** Ce que montre la photo, lu par TalkBack. */
    val caption: String? = null,
) {
    /** Empreinte en hexadécimal, ou `null` si l'identifiant n'a pas la forme attendue : elle sert de nom de fichier. */
    val hash: String?
        get() =
            identifier
                .takeIf { it.startsWith(PREFIX) }
                ?.removePrefix(PREFIX)
                ?.takeIf { value -> value.length == HASH_LENGTH && value.all { it in '0'..'9' || it in 'a'..'f' } }

    private companion object {
        const val PREFIX = "sha256:"
        const val HASH_LENGTH = 64
    }
}

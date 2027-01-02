package fr.parcourses.app

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow

/** Plus petit côté du cadre, en part du petit côté de la photo. */
private const val MINIMUM_SHARE = 0.1

/** Retenue au-delà des bornes : zoom, puis déplacement. */
private const val ZOOM_RESISTANCE = 0.3
private const val MOVE_RESISTANCE = 0.55
private const val MINIMUM_SCALE = 0.0001

internal data class RecipePhotoSize(
    val width: Double,
    val height: Double,
)

/** Bords du cadre tenus par le doigt : un coin en tient deux. */
internal enum class RecipePhotoCropEdge { Left, Top, Right, Bottom }

/**
 * Partie gardée de la photo (#423), en pixels de la photo. Mêmes calculs sur iOS, vérifiés par les vecteurs partagés
 * `recipe-photo/crop.json`.
 */
internal data class RecipePhotoCropArea(
    val x: Double,
    val y: Double,
    val width: Double,
    val height: Double,
) {
    val right get() = x + width
    val bottom get() = y + height

    fun moved(
        dx: Double,
        dy: Double,
    ) = copy(x = x + dx, y = y + dy)

    /** Agrandit la photo de [factor] autour d'un point du cadre, de 0 à 1 dans chaque sens : ce point ne bouge pas. */
    fun zoomed(
        factor: Double,
        anchorX: Double = CENTER,
        anchorY: Double = CENTER,
    ): RecipePhotoCropArea {
        val newWidth = width / factor
        val newHeight = height / factor
        return RecipePhotoCropArea(
            x + (width - newWidth) * anchorX,
            y + (height - newHeight) * anchorY,
            newWidth,
            newHeight,
        )
    }

    /** Tire les bords tenus, sans sortir de la photo ni croiser le bord opposé. */
    fun resized(
        edges: Set<RecipePhotoCropEdge>,
        dx: Double,
        dy: Double,
        photo: RecipePhotoSize,
    ): RecipePhotoCropArea {
        val least = minimumSide(photo)
        var left = x
        var top = y
        var right = right
        var bottom = bottom
        if (RecipePhotoCropEdge.Left in edges) left = maxOf(0.0, minOf(left + dx, right - least))
        if (RecipePhotoCropEdge.Right in edges) right = minOf(photo.width, maxOf(right + dx, left + least))
        if (RecipePhotoCropEdge.Top in edges) top = maxOf(0.0, minOf(top + dy, bottom - least))
        if (RecipePhotoCropEdge.Bottom in edges) bottom = minOf(photo.height, maxOf(bottom + dy, top + least))
        return RecipePhotoCropArea(left, top, right - left, bottom - top)
    }

    /** Cadre au repos : mêmes proportions, entièrement couvert par la photo, zoom borné. */
    fun settled(photo: RecipePhotoSize): RecipePhotoCropArea {
        val least = minimumSide(photo)
        val scale = minOf(maxOf(1.0, least / width, least / height), photo.width / width, photo.height / height)
        val newWidth = width * scale
        val newHeight = height * scale
        return RecipePhotoCropArea(
            maxOf(0.0, minOf(x + (width - newWidth) / 2, photo.width - newWidth)),
            maxOf(0.0, minOf(y + (height - newHeight) / 2, photo.height - newHeight)),
            newWidth,
            newHeight,
        )
    }

    /** Cadre montré pendant le geste : au-delà des bornes, il suit le doigt de moins en moins. */
    fun stretched(photo: RecipePhotoSize): RecipePhotoCropArea {
        val rest = settled(photo)
        if (rest == this) return this
        val scale = (width / rest.width).pow(ZOOM_RESISTANCE)
        val newWidth = rest.width * scale
        val newHeight = rest.height * scale
        val centerX = rest.x + rest.width / 2
        val centerY = rest.y + rest.height / 2
        return RecipePhotoCropArea(
            centerX + resisted(x + width / 2 - centerX, rest.width) - newWidth / 2,
            centerY + resisted(y + height / 2 - centerY, rest.height) - newHeight / 2,
            newWidth,
            newHeight,
        )
    }

    /** Pixels entiers à garder, toujours dans la photo. */
    fun pixels(photo: RecipePhotoSize): RecipePhotoCropArea {
        val left = minOf(nearest(x), photo.width - 1)
        val top = minOf(nearest(y), photo.height - 1)
        val right = minOf(photo.width, maxOf(nearest(right), left + 1))
        val bottom = minOf(photo.height, maxOf(nearest(bottom), top + 1))
        return RecipePhotoCropArea(left, top, right - left, bottom - top)
    }

    companion object {
        private const val CENTER = 0.5

        fun whole(photo: RecipePhotoSize) = RecipePhotoCropArea(0.0, 0.0, photo.width, photo.height)

        private fun minimumSide(photo: RecipePhotoSize) = maxOf(1.0, minOf(photo.width, photo.height) * MINIMUM_SHARE)

        private fun nearest(value: Double) = floor(value + CENTER)

        private fun resisted(
            distance: Double,
            length: Double,
        ): Double {
            val pulled = (1 - 1 / (abs(distance) * MOVE_RESISTANCE / length + 1)) * length
            return if (distance < 0) -pulled else pulled
        }
    }
}

/** Place de la photo à l'écran : points par pixel, puis position de son coin en haut à gauche. */
internal data class RecipePhotoCropLayout(
    val scale: Double,
    val x: Double,
    val y: Double,
) {
    fun frame(area: RecipePhotoCropArea) =
        RecipePhotoCropArea(x + area.x * scale, y + area.y * scale, area.width * scale, area.height * scale)

    companion object {
        /** Part du cadre, de chaque côté, où un bord est pris : le centre reste libre, même petit. */
        private const val INSIDE_SHARE = 4

        /** Le cadre au centre de la vue, aussi grand que la marge le permet. */
        fun fitting(
            area: RecipePhotoCropArea,
            view: RecipePhotoSize,
            margin: Double,
        ): RecipePhotoCropLayout {
            val fitted = minOf((view.width - 2 * margin) / area.width, (view.height - 2 * margin) / area.height)
            val scale = maxOf(MINIMUM_SCALE, fitted)
            return RecipePhotoCropLayout(
                scale,
                (view.width - area.width * scale) / 2 - area.x * scale,
                (view.height - area.height * scale) / 2 - area.y * scale,
            )
        }

        /** Bords pris par un doigt posé en ([x], [y]). */
        fun edges(
            x: Double,
            y: Double,
            frame: RecipePhotoCropArea,
            reach: Double,
        ): Set<RecipePhotoCropEdge> {
            val inWidth = x in frame.x - reach..frame.right + reach
            val inHeight = y in frame.y - reach..frame.bottom + reach
            if (!inWidth || !inHeight) return emptySet()
            val insideX = minOf(reach, frame.width / INSIDE_SHARE)
            val insideY = minOf(reach, frame.height / INSIDE_SHARE)
            return buildSet {
                if (x <= frame.x + insideX) add(RecipePhotoCropEdge.Left)
                if (x >= frame.right - insideX) add(RecipePhotoCropEdge.Right)
                if (y <= frame.y + insideY) add(RecipePhotoCropEdge.Top)
                if (y >= frame.bottom - insideY) add(RecipePhotoCropEdge.Bottom)
            }
        }
    }
}

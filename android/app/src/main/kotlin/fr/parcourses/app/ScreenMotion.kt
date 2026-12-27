package fr.parcourses.app

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
import androidx.compose.animation.unveilIn
import androidx.compose.animation.veilOut
import androidx.compose.ui.graphics.Color
import androidx.navigation3.runtime.NavKey

/**
 * Comment un écran arrive et repart, d'après sa présentation sur iOS. Jamais de fondu : il laisserait voir la fenêtre
 * derrière les deux écrans.
 */
internal enum class ScreenMotion {
    /** Poussé dans la pile : il arrive du côté de la fin de ligne, l'autre recule un peu (RTL : sens inversé). */
    Push,

    /** Feuille ou plein écran sur iOS : il monte du bas et redescend, l'autre ne bouge pas. */
    Cover,

    /** Remplacé sur place : onglets, bilan des courses, animations réduites. */
    None,
}

/** Écrans posés par-dessus les onglets : feuilles et plein écran sur iOS. La barre d'onglets est dessous. */
internal val NavKey.coversTabs: Boolean
    get() =
        when (this) {
            is Route.ShareList, is Route.StorePicker, is Route.Shopping, is Route.ShoppingSummary -> true
            is Route.SignIn, is Route.Invitation, Route.Account, is Route.AgentVideo -> true
            else -> isAccountPage
        }

/** Pages ouvertes depuis la vue Compte, poussées dans la même pile. */
private val NavKey.isAccountPage: Boolean
    get() =
        when (this) {
            is Route.UserConnection, Route.Agents, is Route.AgentSteps, is Route.AgentToken, Route.AgentCode -> true
            Route.RecipeTimers, Route.About -> true
            else -> false
        }

internal val NavKey.motion: ScreenMotion
    get() =
        when {
            isAccountPage -> ScreenMotion.Push
            coversTabs -> ScreenMotion.Cover
            else -> ScreenMotion.Push
        }

/** Un écran s'ouvre par-dessus l'autre. */
@OptIn(ExperimentalAnimationApi::class)
internal fun AnimatedContentTransitionScope<*>.open(motion: ScreenMotion): ContentTransform =
    when (motion) {
        ScreenMotion.Push -> {
            slideIntoContainer(SlideDirection.Start, spec()) togetherWith
                slideOutOfContainer(SlideDirection.Start, spec()) { it / PARALLAX } + veilOut(spec(), VEIL)
        }

        ScreenMotion.Cover -> {
            slideIntoContainer(SlideDirection.Up, spec()) togetherWith
                ExitTransition.KeepUntilTransitionsFinished + veilOut(spec(), VEIL)
        }

        ScreenMotion.None -> {
            instant
        }
    }

/** L'écran du dessus part et découvre l'autre. [followsFinger] : geste de retour, qui commande l'avancement. */
@OptIn(ExperimentalAnimationApi::class)
internal fun AnimatedContentTransitionScope<*>.close(
    motion: ScreenMotion,
    followsFinger: Boolean = false,
): ContentTransform =
    when (motion) {
        ScreenMotion.Push -> {
            slideIntoContainer(SlideDirection.End, spec(followsFinger)) { it / PARALLAX } +
                unveilIn(spec(followsFinger), VEIL) togetherWith
                slideOutOfContainer(SlideDirection.End, spec(followsFinger))
        }

        ScreenMotion.Cover -> {
            unveilIn(spec(followsFinger), VEIL) togetherWith
                slideOutOfContainer(SlideDirection.Down, spec(followsFinger))
        }

        ScreenMotion.None -> {
            instant
        }
    }

/** Linéaire sous le doigt, pour ne pas le devancer ; sinon, départ vif et arrivée douce, comme iOS. */
private fun <T> spec(followsFinger: Boolean = false): FiniteAnimationSpec<T> =
    tween(MOTION_MS, easing = if (followsFinger) LinearEasing else SLIDE)

private val instant get() = EnterTransition.None togetherWith ExitTransition.None

private const val MOTION_MS = 380
private val SLIDE = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)

/** Recul de l'écran du dessous : un quart de sa largeur. */
private const val PARALLAX = 4

/** Voile sur l'écran du dessous : il détache le bord de celui qui glisse, de même couleur. */
private val VEIL = Color.Black.copy(alpha = 0.12f)

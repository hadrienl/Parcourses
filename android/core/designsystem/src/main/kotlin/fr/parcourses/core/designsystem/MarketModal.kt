package fr.parcourses.core.designsystem

import androidx.compose.runtime.Composable

/**
 * Modale au thème Marché (#226) : boîte de dialogue, feuille, menu. Une modale Material hérite du thème de l'endroit
 * où elle est appelée ; hors d'une surface Marché, elle gardait le ticket (police à chasse fixe, couleurs du ticket).
 * Posée autour d'elle, cette enveloppe lui donne les couleurs, la typographie et les formes de Marché, comme les
 * alertes et les feuilles d'iOS, teintées par l'accent de l'app.
 */
@Composable
fun MarketModal(content: @Composable () -> Unit) = KitchenTheme(content = content)

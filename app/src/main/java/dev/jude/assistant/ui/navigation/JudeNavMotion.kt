package dev.jude.assistant.ui.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import dev.jude.assistant.theme.MotionEasing
import dev.jude.assistant.ui.theme.JudeMotion

/**
 * The navigation motion shared by every route, driven by the active theme's [JudeMotion].
 *
 * Child destinations push and pop along the horizontal shared axis. Moving between the top-level
 * roots (conversation, history, settings) uses a fade-through with a barely perceptible scale so
 * the change has no false back-stack direction.
 */
internal fun AnimatedContentTransitionScope<NavBackStackEntry>.judeEnterTransition(
    motion: JudeMotion,
): EnterTransition = if (isTopLevelTransition()) {
    fadeThroughEnter(motion)
} else {
    slideIntoContainer(
        towards = SlideDirection.Start,
        animationSpec = tween(motion.pushDurationMs, easing = motion.easing.asEasing()),
        initialOffset = { it / 4 },
    ) + fadeIn(tween(motion.fadeDurationMs, easing = motion.easing.asEasing()))
}

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.judeExitTransition(
    motion: JudeMotion,
): ExitTransition = if (isTopLevelTransition()) {
    fadeThroughExit(motion)
} else {
    slideOutOfContainer(
        towards = SlideDirection.Start,
        animationSpec = tween(motion.pushDurationMs, easing = motion.easing.asEasing()),
        targetOffset = { it / 4 },
    ) + fadeOut(tween(motion.fadeDurationMs, easing = motion.easing.asEasing()))
}

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.judePopEnterTransition(
    motion: JudeMotion,
): EnterTransition = if (isTopLevelTransition()) {
    fadeThroughEnter(motion)
} else {
    slideIntoContainer(
        towards = SlideDirection.End,
        animationSpec = tween(motion.popDurationMs, easing = motion.easing.asEasing()),
        initialOffset = { it / 4 },
    ) + fadeIn(tween(motion.fadeDurationMs, easing = motion.easing.asEasing()))
}

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.judePopExitTransition(
    motion: JudeMotion,
): ExitTransition = if (isTopLevelTransition()) {
    fadeThroughExit(motion)
} else {
    slideOutOfContainer(
        towards = SlideDirection.End,
        animationSpec = tween(motion.popDurationMs, easing = motion.easing.asEasing()),
        targetOffset = { it / 4 },
    ) + fadeOut(tween(motion.fadeDurationMs, easing = motion.easing.asEasing()))
}

/**
 * Classifies the transition as flat only when both ends are roots. Drilling into Settings from a
 * root stays a directional push, and returning from it stays a reverse pop.
 */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.isTopLevelTransition(): Boolean =
    initialState.isTopLevelRoute() && targetState.isTopLevelRoute()

private fun NavBackStackEntry.isTopLevelRoute(): Boolean =
    destination.hasRoute(JudeRoute.Conversation::class) ||
        destination.hasRoute(JudeRoute.Conversations::class) ||
        destination.hasRoute(JudeRoute.Settings::class)

private fun fadeThroughEnter(motion: JudeMotion): EnterTransition {
    val spec = tween<Float>(motion.fadeDurationMs, easing = motion.easing.asEasing())
    return fadeIn(spec) + scaleIn(spec, initialScale = 0.985f)
}

private fun fadeThroughExit(motion: JudeMotion): ExitTransition {
    val spec = tween<Float>(motion.fadeDurationMs, easing = motion.easing.asEasing())
    return fadeOut(spec) + scaleOut(spec, targetScale = 0.985f)
}

private fun MotionEasing.asEasing(): Easing = when (this) {
    MotionEasing.EMPHASIZED -> CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    MotionEasing.SPRING -> CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)
    MotionEasing.SNAPPY -> CubicBezierEasing(0.4f, 0f, 0.2f, 1f)
}

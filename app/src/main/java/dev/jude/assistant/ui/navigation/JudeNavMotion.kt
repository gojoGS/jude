package dev.jude.assistant.ui.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.navigation.NavBackStackEntry
import dev.jude.assistant.theme.MotionEasing
import dev.jude.assistant.ui.theme.JudeMotion

/**
 * Full-page horizontal page slides driven by the shared [JudeMotion] tokens.
 *
 * Forward navigation slides the new page in from the end while the old page slides out to the
 * start; popping reverses both. The full-width travel keeps the transition readable as a page
 * change instead of a faint cross-fade.
 */
internal fun AnimatedContentTransitionScope<NavBackStackEntry>.judeEnterTransition(
    motion: JudeMotion,
): EnterTransition = slideInHorizontally(
    animationSpec = tween(motion.pushDurationMs, easing = motion.easing.asEasing()),
    initialOffsetX = { it },
) + fadeIn(tween(motion.fadeDurationMs, easing = motion.easing.asEasing()))

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.judeExitTransition(
    motion: JudeMotion,
): ExitTransition = slideOutHorizontally(
    animationSpec = tween(motion.pushDurationMs, easing = motion.easing.asEasing()),
    targetOffsetX = { -it },
) + fadeOut(tween(motion.fadeDurationMs, easing = motion.easing.asEasing()))

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.judePopEnterTransition(
    motion: JudeMotion,
): EnterTransition = slideInHorizontally(
    animationSpec = tween(motion.popDurationMs, easing = motion.easing.asEasing()),
    initialOffsetX = { -it },
) + fadeIn(tween(motion.fadeDurationMs, easing = motion.easing.asEasing()))

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.judePopExitTransition(
    motion: JudeMotion,
): ExitTransition = slideOutHorizontally(
    animationSpec = tween(motion.popDurationMs, easing = motion.easing.asEasing()),
    targetOffsetX = { it },
) + fadeOut(tween(motion.fadeDurationMs, easing = motion.easing.asEasing()))

private fun MotionEasing.asEasing(): Easing = when (this) {
    MotionEasing.EMPHASIZED -> CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    MotionEasing.SPRING -> CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)
    MotionEasing.SNAPPY -> CubicBezierEasing(0.4f, 0f, 0.2f, 1f)
}

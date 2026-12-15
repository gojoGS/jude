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
import androidx.navigation.NavDestination.Companion.hasRoute
import dev.jude.assistant.theme.MotionEasing
import dev.jude.assistant.ui.theme.JudeMotion

/**
 * Full-page horizontal page slides driven by the shared [JudeMotion] tokens.
 *
 * Forward navigation slides the new page in from the end while the old page slides out to the
 * start; popping reverses both. The conversation history is the one exception: it sits one step
 * left of the conversation, so it reveals from the left and closes back to the left.
 */
internal fun AnimatedContentTransitionScope<NavBackStackEntry>.judeEnterTransition(
    motion: JudeMotion,
): EnterTransition {
    val plan = slidePlan(
        initial = initialState.routeKind(),
        target = targetState.routeKind(),
        isPop = false,
    )
    return slideInHorizontally(
        animationSpec = tween(motion.pushDurationMs, easing = motion.easing.asEasing()),
        initialOffsetX = { plan.enterSign * it },
    ) + fadeIn(tween(motion.fadeDurationMs, easing = motion.easing.asEasing()))
}

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.judeExitTransition(
    motion: JudeMotion,
): ExitTransition {
    val plan = slidePlan(
        initial = initialState.routeKind(),
        target = targetState.routeKind(),
        isPop = false,
    )
    return slideOutHorizontally(
        animationSpec = tween(motion.pushDurationMs, easing = motion.easing.asEasing()),
        targetOffsetX = { plan.exitSign * it },
    ) + fadeOut(tween(motion.fadeDurationMs, easing = motion.easing.asEasing()))
}

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.judePopEnterTransition(
    motion: JudeMotion,
): EnterTransition {
    val plan = slidePlan(
        initial = initialState.routeKind(),
        target = targetState.routeKind(),
        isPop = true,
    )
    return slideInHorizontally(
        animationSpec = tween(motion.popDurationMs, easing = motion.easing.asEasing()),
        initialOffsetX = { plan.enterSign * it },
    ) + fadeIn(tween(motion.fadeDurationMs, easing = motion.easing.asEasing()))
}

internal fun AnimatedContentTransitionScope<NavBackStackEntry>.judePopExitTransition(
    motion: JudeMotion,
): ExitTransition {
    val plan = slidePlan(
        initial = initialState.routeKind(),
        target = targetState.routeKind(),
        isPop = true,
    )
    return slideOutHorizontally(
        animationSpec = tween(motion.popDurationMs, easing = motion.easing.asEasing()),
        targetOffsetX = { plan.exitSign * it },
    ) + fadeOut(tween(motion.fadeDurationMs, easing = motion.easing.asEasing()))
}

/**
 * Signed offsets for one transition: `enterSign` is the incoming page's starting side and
 * `exitSign` is the outgoing page's destination side, both relative to full width.
 */
internal data class JudeSlidePlan(
    val enterSign: Int,
    val exitSign: Int,
)

/**
 * Standard pushes enter from the end (+1) and exit to the start (-1). The history list reverses
 * those because it lives to the left of the conversation; selecting a conversation from the list
 * stays standard, sliding the list out to the left while the conversation enters from the right.
 */
internal fun slidePlan(initial: JudeRoute?, target: JudeRoute?, isPop: Boolean): JudeSlidePlan {
    val reversesForHistory = if (isPop) {
        initial is JudeRoute.Conversations && target is JudeRoute.Conversation
    } else {
        initial is JudeRoute.Conversation && target is JudeRoute.Conversations
    }
    val enterSign = if (isPop) -1 else 1
    val exitSign = -enterSign
    return if (reversesForHistory) {
        JudeSlidePlan(enterSign = -enterSign, exitSign = -exitSign)
    } else {
        JudeSlidePlan(enterSign = enterSign, exitSign = exitSign)
    }
}

private fun NavBackStackEntry.routeKind(): JudeRoute? = when {
    destination.hasRoute(JudeRoute.Conversation::class) -> JudeRoute.Conversation()
    destination.hasRoute(JudeRoute.Conversations::class) -> JudeRoute.Conversations
    else -> null
}

private fun MotionEasing.asEasing(): Easing = when (this) {
    MotionEasing.EMPHASIZED -> CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    MotionEasing.SPRING -> CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)
    MotionEasing.SNAPPY -> CubicBezierEasing(0.4f, 0f, 0.2f, 1f)
}

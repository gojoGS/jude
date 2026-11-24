package dev.jude.assistant

import android.content.Context

internal fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

internal fun Context.dp(value: Float): Float = value * resources.displayMetrics.density

package dev.jude.assistant.ui

import android.content.Context

internal fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

internal fun Context.dp(value: Float): Float = value * resources.displayMetrics.density

/** Reads a layout dimension and snaps it like [dp] so both paths round the same way. */
internal fun Context.dimen(id: Int): Int = resources.getDimension(id).toInt()

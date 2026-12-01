package io.github.helterfall.ramen.runtime.systemnnn

/** Scales wall-clock waits for the temporary player-only debug speed selector. */
internal fun systemNnnScaledPlaybackDelayMillis(
    baseDelayMillis: Long,
    speedMultiplier: Int
): Long {
    val base = baseDelayMillis.coerceAtLeast(1L)
    val multiplier = when {
        speedMultiplier >= 16 -> 16L
        speedMultiplier >= 4 -> 4L
        else -> 1L
    }
    return (base + multiplier - 1L) / multiplier
}

package com.msa.lola.roast

/** Offline, deterministic fallback. No usage data leaves the device. */
object RoastPolicy {
    const val INTERVAL_MS = 10 * 60 * 1000L

    fun message(minutes: Int, launches: Int): String {
        require(minutes >= 0 && launches >= 0)
        return when {
            minutes >= 8 -> "Eight minutes of scrolling in ten? Your thumb deserves a diploma."
            launches >= 5 -> "Five app launches in ten minutes? Your home screen is getting a workout."
            minutes >= 4 -> "Four minutes disappeared into apps. Any discoveries worth sharing?"
            else -> "Looks like a balanced ten minutes. My roast material is running low."
        }
    }
}

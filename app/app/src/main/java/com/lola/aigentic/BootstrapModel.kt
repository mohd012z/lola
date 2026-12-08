package com.lola.aigentic

/** Pinned upstream starter, not retrained LOLA weights. First launch requires user consent. */
object BootstrapModel {
    const val ID = "lola-starter-upstream"
    const val REPO = "tensorblock/SmolLM2-135M-Instruct-GGUF"
    const val REVISION = "eff97cae2d230a70090d14d7fc4989ed285518c7"
    const val FILE = "SmolLM2-135M-Instruct-Q2_K.gguf"
    const val BYTES = 88202816L
    const val SHA256 = "478cca924101ed67bb2751f597be41532b2f4817ee2ab1b0d7cc379c76e79faf"
    const val REQUIRED_SPACE = BYTES * 2 + 128L * 1024 * 1024
    enum class Decision { KEEP_EXISTING, LOCKED, BUSY, DECLINED, NO_CONSENT, WAIT_NETWORK, WAIT_WIFI, WAIT_SPACE, DOWNLOAD }
    fun decide(existing: Boolean, locked: Boolean, busy: Boolean, choice: String,
               connected: Boolean, unmetered: Boolean, available: Long): Decision = when {
        existing -> Decision.KEEP_EXISTING
        locked -> Decision.LOCKED
        busy -> Decision.BUSY
        choice == "declined" -> Decision.DECLINED
        choice !in setOf("wifi", "any") -> Decision.NO_CONSENT
        !connected -> Decision.WAIT_NETWORK
        choice == "wifi" && !unmetered -> Decision.WAIT_WIFI
        available < REQUIRED_SPACE -> Decision.WAIT_SPACE
        else -> Decision.DOWNLOAD
    }
    fun verified(size: Long, sha: String): Boolean = size == BYTES && sha.equals(SHA256, ignoreCase = true)
}

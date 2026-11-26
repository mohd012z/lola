package com.msa.lola.database

/** Pure destination and protocol policy; no Android, JSON, network or credentials. */
object TelegramBackupRules {
    fun requireGroupId(id: Long) { require(id < 0) { "Use the negative group chat ID" } }
    fun requireBot(username: String, isBot: Boolean) {
        require(isBot && username.equals("Loladbbot", ignoreCase=true)) { "Unexpected bot; use the dedicated LOLA bot" }
    }
    fun requireDestination(expected: Long, actual: Long, type: String, title: String, username: String, activeUsernames: Int) {
        requireGroupId(expected)
        require(actual == expected && type in setOf("group","supergroup") && title == "Myloladb" && username.isBlank() && activeUsernames == 0) {
            "Target is not the expected non-public Myloladb group"
        }
    }
    fun requireAdmin(status: String, actualBot: Long, expectedBot: Long) {
        require(actualBot == expectedBot && expectedBot > 0 && status in setOf("administrator","creator")) { "Bot is not an administrator" }
    }
    fun pairingCommand(text: String): Boolean = text == "/lola_pair" || text.equals("/lola_pair@Loladbbot", ignoreCase=true)
    fun requireEnvelope(bytes: ByteArray) {
        require(bytes.size in 52..BackupCipher.MAX_ENVELOPE &&
            bytes.copyOfRange(0,8).contentEquals("LOLABK01".toByteArray(Charsets.US_ASCII))) { "Only encrypted backup envelopes allowed" }
    }
    fun requireReceipt(expected: Long, actual: Long, messageId: Long, fileId: String) {
        require(expected == actual && messageId > 0 && fileId.isNotBlank()) { "Backup receipt invalid; check Telegram before retrying" }
    }
}

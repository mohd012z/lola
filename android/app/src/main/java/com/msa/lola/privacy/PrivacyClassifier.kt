package com.msa.lola.privacy

import java.util.regex.Pattern

/**
 * P44 — the AUTO privacy classifier (architecture §3.4).
 *
 * Deterministic sensitivity classification — NO AI, reviewable in source. Decides
 * whether a prompt is local-preferred:
 *
 *   local file contents, device paths, credential-shaped strings, private
 *   documents, local DB contents → local-preferred
 *   (CEE → GGUF → cloud only if all local unavailable).
 *   Everything else → normal AUTO.
 *
 * The categories are a DATA-DRIVEN list of [PrivacyRule]s, each a named regex —
 * adding/tuning a rule is a one-line change, and every matched reason is reported
 * so the UI can say WHY a prompt was kept local. This is the policy that makes
 * "local-first" real: a sensitive prompt never reaches a cloud provider in AUTO
 * while any local engine is available, and when none is, it's a controlled
 * `LocalPreferred` outcome (not a silent upload).
 */
sealed class PrivacySensitivity {
    /** Not local-preferred; normal AUTO routing (local-first, cloud allowed). */
    data object Normal : PrivacySensitivity()
    /** Local-preferred; [reasons] are the matched rule ids (shown to the user). */
    data class Sensitive(val reasons: List<String>) : PrivacySensitivity()
}

/** One deterministic rule: a stable id + a regex. The set is data (reviewable). */
data class PrivacyRule(
    val id: String,
    val pattern: Pattern,
) {
    fun matches(text: String): Boolean = pattern.matcher(text).find()
}

class PrivacyClassifier(
    private val rules: List<PrivacyRule> = defaultRules(),
) {
    /** Every rule whose pattern appears in [prompt]; the ids, in rule order. */
    fun matchedRules(prompt: String): List<String> =
        rules.filter { it.matches(prompt) }.map { it.id }

    /** The classification a prompt gets for AUTO routing. */
    fun classify(prompt: String): PrivacySensitivity {
        val hits = matchedRules(prompt)
        return if (hits.isEmpty()) PrivacySensitivity.Normal
        else PrivacySensitivity.Sensitive(hits)
    }

    companion object {
        /** The v1 default rule set (architecture §3.4 categories). */
        fun defaultRules(): List<PrivacyRule> = listOf(
            // credential-shaped strings
            PrivacyRule(
                "credential-api-key",
                Pattern.compile("(?i)(api[_\\- ]?key|access[_\\- ]?token|secret[_\\- ]?key|\\bbearer\\s+[a-z0-9_\\-\\.]{8,})"),
            ),
            PrivacyRule(
                "credential-password",
                Pattern.compile("(?i)(password|passwd|passphrase|private[_\\- ]?key)"),
            ),
            // device paths
            PrivacyRule(
                "device-path",
                Pattern.compile(
                    "(/storage/emulated/\\d+/|/data/data/[\\w./]+|/Users/[^\\s]+(?=\\\\|\\\\s|$)|" +
                        "C:\\\\Users\\\\|/home/[^\\s]+(?=\\\\|\\\\s|$)|/System/[A-Za-z]+)",
                ),
            ),
            // local DB contents
            PrivacyRule(
                "local-db",
                Pattern.compile("(?i)(\\.(db|sqlite)\\b|database\\s+contains|table\\s+\\w+\\s+contains|local\\s+database\\b)"),
            ),
            // local file contents (explicit file references)
            PrivacyRule(
                "local-file",
                Pattern.compile("(?i)(\\.lcf\\b|file\\s+(named|at|contents?)\\b|\\.csv\\b|\\.xlsx\\b|\\.docx\\b)"),
            ),
            // private documents
            PrivacyRule(
                "private-medical",
                Pattern.compile("(?i)(diagnos|medical|prescription|patient|blood\\s+test|therapy)"),
            ),
            PrivacyRule(
                "private-financial",
                Pattern.compile("(?i)(bank\\s+account|\\biban\\b|\\bswift\\b|account\\s+number|\\bsalary\\b|\\binvoice\\b|\\bcredit\\s+card\\b)"),
            ),
            PrivacyRule(
                "private-identity",
                Pattern.compile("(?i)(national\\s+(id|identity)|\\bpassport|\\bsocial\\s+security|\\bnric\\b|\\bkp\\s*card)"),
            ),
        )
    }
}

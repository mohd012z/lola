package com.msa.lola.coding

/**
 * A draft handed off from the Editor page to the Review page. Carries exactly
 * what the Review page needs to pre-fill and auto-preview a proposal: the
 * workspace-relative path and the proposed complete replacement source.
 * `sentAt` is the (injectable) clock so tests are deterministic.
 */
data class CodeDraft(
    val path: String,
    val replacement: String,
    val sentAt: Long,
) {
    init {
        require(path.isNotBlank()) { "draft path must not be blank" }
        require(replacement.isNotEmpty()) { "draft replacement must not be empty" }
    }
}

/**
 * Shared Editor → Review draft handoff, owned at the workspace level (NOT the
 * page level) so a draft survives a page switch. The Editor page stashes a
 * draft here; the Review page pre-fills from it and auto-previews — so a user
 * never has to manually copy source between the two pages.
 *
 * Consume-once semantics: the Review page calls [clear] after it has applied a
 * draft, so returning to Review later starts fresh rather than re-applying a
 * stale draft. Thread-safe via @Synchronized (the codebase convention — see
 * ConversationMemory / SafeCodePatch), though in practice it is only touched on
 * the UI thread. No Compose dependency, no Android, no network: pure JVM.
 */
class CodeDraftStore(private val now: () -> Long = System::currentTimeMillis) {
    private var draft: CodeDraft? = null

    /** Record a draft and return it. Replaces any previous draft. */
    @Synchronized
    fun submit(path: String, replacement: String): CodeDraft {
        val d = CodeDraft(path, replacement, now())
        draft = d
        return d
    }

    /** The current draft, or null when none is pending. */
    @Synchronized
    fun current(): CodeDraft? = draft

    @Synchronized
    fun has(): Boolean = draft != null

    /** Clear the draft (called by Review after it has consumed it). */
    @Synchronized
    fun clear() {
        draft = null
    }
}

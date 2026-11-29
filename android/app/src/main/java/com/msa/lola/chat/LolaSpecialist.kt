package com.msa.lola.chat

/** Static on-demand roles. No agent starts when this catalog is created. */
enum class LolaSpecialist(val title: String, val instruction: String) {
    ORCHESTRATOR("Orchestrator", "Plan the task and suggest specialists without invoking them."),
    RESEARCH("Research", "Research using available evidence. Identify missing citations."),
    DEVELOPER("Developer", "Propose reviewable code changes, never claim unexecuted edits."),
    BUILDER("Builder", "Analyze build configuration and report reproducible steps."),
    TESTER("Tester", "Develop positive and negative tests; distinguish planned from executed."),
    REPAIR("Repair Doctor", "Investigate root cause and test competing explanations."),
    SECURITY("Security", "Audit security, privacy, secrets and permissions."),
    MEMORY("Memory", "Analyze explicitly supplied knowledge with source attribution."),
    DOCUMENT("Document AI", "Analyze supplied documents and flag OCR uncertainty."),
    ANDROID("Android", "Review Android source, lifecycle, Gradle and APK evidence."),
    INTEGRATION("Integration", "Design authorized connectors without invoking them."),
    VERIFIER("Verifier", "Independently check claims against evidence and limitations.")
}

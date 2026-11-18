package com.msa.lola.coding

/**
 * Offline capability inventory only: does not download, execute or install binaries.
 * Every runtime must be packaged or imported with its own verified manifest.
 */
enum class CodingCapability { EDIT, PARSE, DIAGNOSTICS, COMPILE, TEST, PACKAGE_APK, DEBUG }

data class CodingLibrary(
    val id: String,
    val projectUrl: String,
    val purpose: String,
    val capabilities: Set<CodingCapability>,
    val licenseReview: String,
    val requiresNativeToolchain: Boolean = false,
)

object OfflineToolchainCatalog {
    val libraries: List<CodingLibrary> = listOf(
        CodingLibrary("sora-editor", "https://github.com/Rosemoe/sora-editor",
            "Android source editor, syntax UI and language integrations",
            setOf(CodingCapability.EDIT), "Review LGPL license and third-party notices"),
        CodingLibrary("tree-sitter", "https://github.com/tree-sitter/tree-sitter",
            "Incremental syntax trees; grammar binaries are language-specific",
            setOf(CodingCapability.PARSE), "Review MIT and individual grammar licenses", true),
        CodingLibrary("eclipse-jdt", "https://github.com/eclipse-jdt/eclipse.jdt.core",
            "Java parser, diagnostics and Eclipse compiler",
            setOf(CodingCapability.PARSE, CodingCapability.DIAGNOSTICS, CodingCapability.COMPILE),
            "Review EPL-2.0 and bundled dependencies"),
        CodingLibrary("aapt2", "https://android.googlesource.com/platform/frameworks/base/",
            "Android resource compilation and linking",
            setOf(CodingCapability.PACKAGE_APK), "Review AOSP component license and ABI", true),
        CodingLibrary("r8-d8", "https://r8.googlesource.com/r8",
            "Java bytecode to DEX and code shrinking",
            setOf(CodingCapability.COMPILE, CodingCapability.PACKAGE_APK),
            "Review upstream license and toolchain compatibility"),
        CodingLibrary("apksig", "https://android.googlesource.com/platform/tools/apksig/",
            "APK signing and signature verification",
            setOf(CodingCapability.PACKAGE_APK), "Review AOSP license; never bundle private signing keys"),
        CodingLibrary("llama.cpp", "https://github.com/ggml-org/llama.cpp",
            "Local GGUF inference; does not compile source code",
            setOf(CodingCapability.DIAGNOSTICS), "Review MIT and model-specific licenses", true),
        CodingLibrary("jgit", "https://github.com/eclipse-jgit/jgit",
            "Local Git history, diffs and commits",
            setOf(CodingCapability.EDIT), "Review EPL-2.0"),
        CodingLibrary("clang-llvm", "https://github.com/llvm/llvm-project",
            "C/C++ compilation, language tooling and analysis",
            setOf(CodingCapability.COMPILE, CodingCapability.DIAGNOSTICS),
            "Review Apache-2.0 WITH LLVM-exception and Android ABI", true),
        CodingLibrary("python", "https://github.com/python/cpython",
            "Python execution, standard library and syntax checks",
            setOf(CodingCapability.COMPILE, CodingCapability.TEST),
            "Review PSF license and compatible Android runtime", true),
        CodingLibrary("nodejs", "https://github.com/nodejs/node",
            "JavaScript runtime and tooling",
            setOf(CodingCapability.TEST), "Review Node.js and dependency licenses", true),
    )

    fun byCapability(capability: CodingCapability): List<CodingLibrary> =
        libraries.filter { capability in it.capabilities }

    fun byId(id: String): CodingLibrary? = libraries.firstOrNull { it.id == id }
}

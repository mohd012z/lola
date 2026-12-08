package com.msa.lola.knowledge

import com.msa.lola.engine.GenerateResult
import java.util.Locale

/** A source-backed fact, not a model-generated claim. Imported sources are unverified. */
data class EntityFact(
    val entity: String,
    val question: String,
    val answer: String,
    val source: String,
    val curated: Boolean = false,
)

object KnowledgeQuery {
    // Do not remove words, negations, or numbers. Exact normalized aliases only.
    fun key(question: String): String = question.trim()
        .lowercase(Locale.ROOT)
        .trimEnd('?', '.', '!', ' ')
        .replace(Regex("\\s+"), " ")
}

interface EntityKnowledge {
    fun find(question: String): EntityFact?
}

object ResponseComposer {
    fun compose(fact: EntityFact): GenerateResult {
        val label = if (fact.curated) "Reference" else "Imported reference (not independently verified)"
        return GenerateResult(
            text = fact.answer + "\n\n" + label + ": " + fact.source,
            provider = "local-knowledge",
            local = true,
            evidenceState = if (fact.curated) "SOURCE_BACKED" else "USER_SUPPLIED",
            provenance = listOf(fact.source),
            needsRecheck = !fact.curated,
        )
    }
}

/** FrugalGPT-inspired first-stage gate: exact facts avoid all model calls.
 * A miss does not guess, rewrite a question, or automatically authorize cloud.
 */
class KnowledgeCascade(private val knowledge: EntityKnowledge) {
    fun answer(question: String): GenerateResult? =
        knowledge.find(question)?.let(ResponseComposer::compose)
}

/** Initial curated, bilingual reference aliases. Never learn directly from a model response. */
object StarterKnowledge {
    val facts: List<EntityFact> = buildList {
        fun addFact(entity: String, answer: String, source: String, vararg questions: String) {
            questions.forEach { add(EntityFact(entity, it, answer, source, true)) }
        }
        val water = "https://pubchem.ncbi.nlm.nih.gov/compound/962"
        addFact("water", "Water has the molecular formula H2O.", water, "what is the chemical formula of water", "chemical formula of water")
        addFact("water", "Formula molekul air ialah H2O.", water, "apa formula kimia air", "apakah formula kimia air", "formula kimia air")
        val si = "https://www.nist.gov/pml/special-publication-811/nist-guide-si-chapter-4-two-classes-si-units-and-si-prefixes"
        addFact("pressure", "The SI unit of pressure is the pascal (Pa), equal to one newton per square metre.", si, "what is the si unit of pressure", "si unit of pressure")
        addFact("pressure", "Unit SI bagi tekanan ialah pascal (Pa), bersamaan satu newton per meter persegi.", si, "apa unit si tekanan", "apakah unit si bagi tekanan", "unit si tekanan")
        val gguf = "https://github.com/ggml-org/ggml/blob/master/docs/gguf.md"
        addFact("gguf", "GGUF is a binary model storage format designed for inference with GGML-compatible runtimes.", gguf, "what is gguf", "define gguf")
        addFact("gguf", "GGUF ialah format fail binari untuk menyimpan model bagi inferens dengan runtime yang serasi dengan GGML.", gguf, "apa itu gguf", "apakah gguf")
        val frugal = "https://arxiv.org/abs/2305.05176"
        addFact("frugalgpt", "FrugalGPT studies model cascades and other techniques to reduce language-model inference cost while maintaining or improving performance.", frugal, "what is frugalgpt")
        addFact("frugalgpt", "FrugalGPT mengkaji penggunaan model secara bertingkat dan teknik lain untuk mengurangkan kos inferens tanpa mengabaikan kualiti jawapan.", frugal, "apa itu frugalgpt")
    }
}

package com.msa.lola.knowledge

object KnowledgePack {
    fun parse(text: String): List<EntityFact> {
        val rows = text.removePrefix("\uFEFF").lineSequence().filter { it.isNotBlank() }.toList()
        require(rows.firstOrNull() == "entity\tquestion\tanswer\tsource") { "Expected TSV header: entity, question, answer, source" }
        require(rows.size in 2..5001) { "Knowledge pack must have 1–5000 rows" }
        val seen = HashSet<String>()
        return rows.drop(1).mapIndexed { index, row ->
            val fields = row.split('\t')
            require(fields.size == 4) { "Invalid TSV row ${index + 2}" }
            val (entity, question, answer, source) = fields.map { it.trim() }
            require(entity.length in 1..120 && question.length in 1..300 &&
                answer.length in 1..3000 && source.length in 1..500 &&
                fields.none { '\u0000' in it }) { "Invalid knowledge fields at row ${index + 2}" }
            val key = KnowledgeQuery.key(question)
            require(key.isNotBlank() && seen.add(key)) { "Duplicate or empty alias at row ${index + 2}" }
            EntityFact(entity, question, answer, source, curated = false)
        }
    }
}

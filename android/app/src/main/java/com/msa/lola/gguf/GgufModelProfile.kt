package com.msa.lola.gguf

data class GgufModelProfile(
    val name: String?,
    val architecture: String?,
    val tokenizerModel: String?,
    val chatTemplate: String?,
    val contextLength: Long?,
    val alignment: Long
) {
    companion object {
        private const val DEFAULT_ALIGNMENT = 32L

        fun from(values: Map<String, Any>): GgufModelProfile {
            val architecture = values["general.architecture"] as? String
            val contextLength = architecture
                ?.let { values["$it.context_length"] }
                .asLongOrNull()

            return GgufModelProfile(
                name = values["general.name"] as? String,
                architecture = architecture,
                tokenizerModel = values["tokenizer.ggml.model"] as? String,
                chatTemplate = values["tokenizer.chat_template"] as? String,
                contextLength = contextLength,
                alignment = values["general.alignment"].asLongOrNull() ?: DEFAULT_ALIGNMENT
            )
        }

        private fun Any?.asLongOrNull(): Long? = when (this) {
            is Long -> this
            is Int -> toLong()
            is Short -> toLong()
            is Byte -> toLong()
            else -> null
        }
    }
}

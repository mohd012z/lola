package com.lola.aigentic

/** Strict, dependency-free JSON decoding for non-streaming chat completions. */
internal object ChatCompletionJson {
    const val MAX_RESPONSE_BYTES = 1_048_576

    /** Decode the contents of a JSON string captured without its quotes. */
    fun decodeStringBody(body: String): String {
        require(body.toByteArray(Charsets.UTF_8).size <= MAX_RESPONSE_BYTES) { "JSON string too large" }
        return Reader("\"" + body + "\"").parse() as? String
            ?: throw IllegalArgumentException("expected JSON string")
    }

    /** Strict bounded decoder for structured agent plans and metadata. */
    fun parseValue(json: String): Any? {
        require(json.toByteArray(Charsets.UTF_8).size <= MAX_RESPONSE_BYTES) {
            "JSON exceeds size limit"
        }
        return Reader(json).parse()
    }

    fun extract(response: String): String {
        require(response.toByteArray(Charsets.UTF_8).size <= MAX_RESPONSE_BYTES) { "response too large" }
        val root = Reader(response).parse() as? Map<*, *>
            ?: throw IllegalArgumentException("expected response object")
        val choice = (root["choices"] as? List<*>)?.firstOrNull() as? Map<*, *>
            ?: throw IllegalArgumentException("missing choice")
        val message = choice["message"] as? Map<*, *>
            ?: throw IllegalArgumentException("missing message")
        val content = when (val value = message["content"]) {
            is String -> value
            is List<*> -> value.joinToString("") { part ->
                val item = part as? Map<*, *>
                    ?: throw IllegalArgumentException("invalid content part")
                if (item["type"] != "text") "" else item["text"] as? String
                    ?: throw IllegalArgumentException("invalid text part")
            }
            else -> throw IllegalArgumentException("missing response content")
        }
        require(content.isNotBlank()) { "empty response content" }
        return content
    }

    private class Reader(private val s: String) {
        private var i = 0
        fun parse(): Any? {
            whitespace()
            val result = value(0)
            whitespace()
            require(i == s.length) { "trailing JSON" }
            return result
        }
        private fun whitespace() {
            while (i < s.length && s[i] in " \n\r\t") i++
        }
        private fun take(c: Char): Boolean {
            whitespace()
            if (i >= s.length || s[i] != c) return false
            i++
            return true
        }
        private fun expect(c: Char) {
            require(take(c)) { "expected JSON delimiter" }
        }
        private fun value(depth: Int): Any? {
            require(depth <= 32) { "JSON nesting limit" }
            whitespace()
            require(i < s.length) { "incomplete JSON" }
            return when (s[i]) {
                '{' -> objectValue(depth + 1)
                '[' -> arrayValue(depth + 1)
                '"' -> stringValue()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> {
                    require(s[i] == '-' || s[i] in '0'..'9') { "unexpected JSON value" }
                    numberValue()
                }
            }
        }
        private fun literal(token: String, result: Any?): Any? {
            require(s.regionMatches(i, token, 0, token.length)) { "invalid JSON literal" }
            i += token.length
            return result
        }
        private fun objectValue(depth: Int): Map<String, Any?> {
            expect('{')
            val result = linkedMapOf<String, Any?>()
            if (take('}')) return result
            do {
                whitespace()
                require(i < s.length && s[i] == '"') { "expected object key" }
                val key = stringValue()
                expect(':')
                require(!result.containsKey(key)) { "duplicate JSON key" }
                result[key] = value(depth)
                if (take('}')) return result
                expect(',')
            } while (true)
        }
        private fun arrayValue(depth: Int): List<Any?> {
            expect('[')
            val result = ArrayList<Any?>()
            if (take(']')) return result
            do {
                result.add(value(depth))
                if (take(']')) return result
                expect(',')
            } while (true)
        }
        private fun stringValue(): String {
            expect('"')
            val out = StringBuilder()
            while (i < s.length) {
                val ch = s[i++]
                if (ch == '"') return out.toString()
                if (ch != '\\') {
                    require(ch >= ' ') { "unescaped JSON control character" }
                    out.append(ch)
                    continue
                }
                require(i < s.length) { "incomplete JSON escape" }
                when (val escaped = s[i++]) {
                    '"', '\\', '/' -> out.append(escaped)
                    'b' -> out.append('\b')
                    'f' -> out.append('\u000C')
                    'n' -> out.append('\n')
                    'r' -> out.append('\r')
                    't' -> out.append('\t')
                    'u' -> {
                        require(i + 4 <= s.length) { "incomplete unicode escape" }
                        val hex = s.substring(i, i + 4)
                        val point = hex.toIntOrNull(16)
                            ?: throw IllegalArgumentException("invalid unicode escape")
                        out.append(point.toChar())
                        i += 4
                    }
                    else -> throw IllegalArgumentException("invalid JSON escape")
                }
            }
            throw IllegalArgumentException("unterminated JSON string")
        }
        private fun numberValue(): java.math.BigDecimal {
            val start = i
            if (s[i] == '-') i++
            require(i < s.length) { "invalid JSON number" }
            if (s[i] == '0') {
                i++
            } else {
                require(s[i] in '1'..'9') { "invalid JSON number" }
                while (i < s.length && s[i] in '0'..'9') i++
            }
            if (i < s.length && s[i] == '.') {
                i++
                val digits = i
                while (i < s.length && s[i] in '0'..'9') i++
                require(i > digits) { "invalid JSON fraction" }
            }
            if (i < s.length && (s[i] == 'e' || s[i] == 'E')) {
                i++
                if (i < s.length && (s[i] == '+' || s[i] == '-')) i++
                val digits = i
                while (i < s.length && s[i] in '0'..'9') i++
                require(i > digits) { "invalid JSON exponent" }
            }
            return java.math.BigDecimal(s.substring(start, i))
        }
    }
}

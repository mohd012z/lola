package com.lola.aigentic

import org.junit.Assert.*
import org.junit.Test

class ChatCompletionJsonTest {
    @Test
    fun `extracts first choice message rather than unrelated content`() {
        val body = """{"content":"wrong","choices":[{"message":{"role":"assistant","content":"correct"}}]}"""
        assertEquals("correct", ChatCompletionJson.extract(body))
    }

    @Test
    fun `decodes escaped newline unicode and backslash`() {
        val body = """{"choices":[{"message":{"content":"A\nB\u263A\\end"}}]}"""
        assertEquals("A\nB☺\\end", ChatCompletionJson.extract(body))
    }

    @Test
    fun `joins only text content parts`() {
        val body = """{"choices":[{"message":{"content":[{"type":"text","text":"one"},{"type":"metadata","text":"ignored"},{"type":"text","text":"two"}]}}]}"""
        assertEquals("onetwo", ChatCompletionJson.extract(body))
    }

    @Test
    fun `rejects unrelated error objects and empty responses`() {
        for (body in listOf(
            """{"error":{"content":"not an assistant response"}}""",
            """{"choices":[]}""",
            """{"choices":[{"message":{"content":null}}]}""",
            """{"choices":[{"message":{"content":""}}]}""",
        )) assertTrue(runCatching { ChatCompletionJson.extract(body) }.isFailure)
    }

    @Test
    fun `rejects malformed escapes trailing data and duplicate keys`() {
        for (body in listOf(
            """{"choices":[{"message":{"content":"bad\x"}}]}""",
            """{"choices":[{"message":{"content":"ok","content":"spoof"}}]}""",
            """{"choices":[{"message":{"content":"ok"}}]} rubbish""",
            """{"choices":[{"message":{"content":"ok"}}],"usage":01}""",
        )) assertTrue(runCatching { ChatCompletionJson.extract(body) }.isFailure)
    }

    @Test
    fun `rejects oversized payload and excessive nesting`() {
        assertTrue(runCatching {
            ChatCompletionJson.extract(" ".repeat(ChatCompletionJson.MAX_RESPONSE_BYTES + 1))
        }.isFailure)
        assertTrue(runCatching {
            ChatCompletionJson.extract("[".repeat(40) + "null" + "]".repeat(40))
        }.isFailure)
    }

    @Test
    fun `ignores fake content in a different choice`() {
        val body = """{"choices":[{"message":{"content":"first"}},{"message":{"content":"second"}}]}"""
        assertEquals("first", ChatCompletionJson.extract(body))
    }

    @Test
    fun `JSON numeric tokens remain numbers, not strings`() {
        val parsed = ChatCompletionJson.parseValue("""{"numeric":42,"text":"42"}""") as Map<*, *>
        assertTrue(parsed["numeric"] is Number)
        assertEquals("42", parsed["text"])
    }
}

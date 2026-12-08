package com.lola.aigentic

import org.junit.Assert.*
import org.junit.Test

class ChatResponseReaderTest {
    @Test fun streamsOnlyAnswerAndKeepsNewlines() {
        val wire = """
            data: {"choices":[{"delta":{"reasoning_content":"private internal text"}}]}
            data: {"choices":[{"delta":{"content":"def f():\n"}}]}
            data: {"choices":[{"delta":{"content":"    return 2"}}]}
            data: {"choices":[{"delta":{},"finish_reason":"stop"}]}
            data: [DONE]
        """.trimIndent()
        val progress=mutableListOf<String>()
        val text=ChatResponseReader.sse(wire.reader().buffered()){progress.add(it)}
        assertEquals("def f():\n    return 2",text)
        assertEquals(2,progress.size)
        assertEquals("def f():\n",progress.first())
    }
    @Test fun jsonUsesActualAssistantContent() {
        assertEquals("hello\nworld",ChatResponseReader.json("""{"choices":[{"message":{"reasoning_content":"ignore","content":"hello\nworld"}}]}"""))
    }
    @Test(expected=ChatClient.ChatError::class) fun incompleteStreamNotReportedAsComplete() {
        ChatResponseReader.sse("""data: {"choices":[{"delta":{"content":"partial"}}]}""".reader().buffered()){}
    }
}

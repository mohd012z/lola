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
    @Test fun knownCpuSpacePreservesCurrentRequestAndFitsServerContract(){
        val client=ChatClient()
        val p=Provider("hf","CPU","https://mohd012z-msa-ai-hub.hf.space/v1","","auto",true)
        val messages=listOf(ChatMessage("system","system"))+
            (1..30).map{ChatMessage(if(it%2==0)"assistant" else "user","x".repeat(500))}+
            ChatMessage("user","current exact request")
        val actual=client.prepareMessages(p,messages)
        assertTrue(client.msaCpuSpace(p))
        assertEquals(messages.first(),actual.first())
        assertEquals(messages.last(),actual.last())
        assertTrue(actual.size<=24)
        assertTrue(actual.sumOf{it.content.length}<=6000)
        assertFalse(client.msaCpuSpace(p.copy(baseUrl="https://mohd012z-msa-ai-hub.hf.space.example.org")))
        assertTrue(runCatching{client.prepareMessages(p,listOf(ChatMessage("user","x".repeat(6001))))}.isFailure)
    }

}

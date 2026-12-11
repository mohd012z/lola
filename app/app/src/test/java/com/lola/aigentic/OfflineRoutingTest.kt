package com.lola.aigentic
import org.junit.Test
import org.junit.Assert.*
import java.nio.file.Files
import java.io.File

class OfflineRoutingTest {
    @Test fun localOnlyNeverCallsCloudEvenWithBoundProvider() {
        val root = Files.createTempDirectory("lola-offline").toFile()
        try {
            val store = ProviderStore(File(root, "providers"))
            store.save(Provider("cloud","cloud","https://example.test","key","model",true))
            val sessions = ChatSessions(File(root,"chat"))
            var calls = 0
            val client = object: ChatClient() {
                override fun complete(p: Provider, messages: List<ChatMessage>): String {
                    calls++
                    error("cloud must not be called")
                }
            }
            val runner = ChatRunner(store, sessions, client, { error("agent must not run") },
                {"system"}, {"work"}, {""}, localOnly={true}, localSelected={true},
                localAnswer={_,_,_->"local test answer"})
            val sid = runner.ensureSession()
            sessions.bindProvider(sid,"cloud")
            runner.run("Explain photosynthesis",false)
            assertEquals(0,calls)
            assertEquals("local test answer",sessions.load(sid).last().content)
            runner.run("hi",false)
            assertEquals(0,calls)
            assertEquals("Hello! How can I help?",sessions.load(sid).last().content)
        } finally { root.deleteRecursively() }
    }

    @Test fun localOnlyWorkNeverCallsSessionBoundCloudEvenWhenLocalPlanningFails() {
        val root = Files.createTempDirectory("lola-offline-agent").toFile()
        try {
            val store = ProviderStore(File(root, "providers"))
            store.save(Provider("cloud", "cloud", "https://example.test", "key", "model", true))
            val sessions = ChatSessions(File(root, "chat"))
            var cloudCalls = 0
            var localCalls = 0
            var agentCalls = 0
            val client = object : ChatClient() {
                override fun complete(p: Provider, messages: List<ChatMessage>): String {
                    cloudCalls++
                    error("cloud must not be called")
                }
            }
            val tools = AgentTools(
                models = { "models" }, works = { "works" }, sessions = { "sessions" },
                status = { "E1 observed: local" }, readFile = { "" },
                listFolder = { "" }, readFolderFile = { _, _ -> "" })
            val runner = ChatRunner(store, sessions, client,
                { agentCalls++; ChatAgent(client, tools) }, {"system"}, {"work"}, {""},
                localOnly = { true }, localSelected = { true },
                localAnswer = { _, _, _ ->
                    localCalls++
                    when (localCalls) {
                        1 -> """[{"tool":"status","args":{},"rationale":"check"}]"""
                        2 -> "local answer"
                        else -> error("simulated local inference deadline exceeded")
                    }
                })
            val sid = runner.ensureSession()
            sessions.bindProvider(sid, "cloud")
            runner.run("audit source", true)
            assertEquals(1, agentCalls)
            assertEquals(2, localCalls)
            assertEquals(0, cloudCalls)
            assertEquals("(GGUF:local) local answer", sessions.load(sid).last().content)
            runner.run("audit source again", true)
            assertEquals(2, agentCalls)
            assertEquals(3, localCalls)
            assertEquals(0, cloudCalls)
            assertTrue(sessions.load(sid).last().content.contains("local planning failed"))
            assertFalse(runner.busy)
        } finally { root.deleteRecursively() }
    }
}

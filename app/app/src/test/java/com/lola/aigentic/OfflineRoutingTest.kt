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
            runner.run("hello",true)
            assertEquals(0,calls)
            assertEquals("local test answer",sessions.load(sid).last().content)
        } finally { root.deleteRecursively() }
    }
}

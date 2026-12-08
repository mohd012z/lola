package com.lola.aigentic

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Known-answer regressions; no model is called and no provider claims are made. */
class EngineeringTaskTest {
    @Test fun locateDefinitionBeyondOldTwentyFourFileLimit() {
        val noise=(0 until 40).map { i -> FastContext.Candidate("A$i.kt"){ "fun irrelevant$i() = 1" } }
        val goal=FastContext.Candidate("ZBilling.kt"){ "fun calculateInvoice() = 9" }
        val result=FastContext.search("fix function calculateInvoice",noise+goal)
        assertEquals("ZBilling.kt",result.hits.first().path)
        assertEquals("calculateInvoice",result.hits.first().symbol)
        assertEquals(41,result.scanned)
        assertFalse(result.incomplete)
    }
    @Test fun boundedSearchDoesNotClaimFullCoverage() {
        val result=FastContext.search("find function absentSymbol",(0 until 110).map { i -> FastContext.Candidate("N$i.kt"){ "fun other$i() = 0" } })
        assertEquals(96,result.scanned)
        assertEquals(110,result.eligible)
        assertTrue(result.incomplete)
        assertTrue(result.hits.isEmpty())
    }
    @Test fun knownBugPatchProducesExactExpectedCopyAndOriginalUntouched() {
        val root=Files.createTempDirectory("lola-task").toFile()
        try {
            val src=File(root,"Calculator.py").apply { writeText("def add(a, b):\n    return a - b\n") }
            val snapshot=PatchPreview.snapshot("Calculator.py",src)
            val p=PatchPreview.parse("""{"path":"Calculator.py","before":"    return a - b","after":"    return a + b"}""")
            val modified=PatchPreview.applyToText(snapshot,p)
            assertEquals("def add(a, b):\n    return a + b\n",modified)
            val (id,copy)=WorksStore(File(root,"works")).createPatchedCopy(snapshot.path,modified)
            assertEquals(modified,File(copy.path).readText())
            assertEquals("Calculator.py",WorksStore(File(root,"works")).files(id).single().filename)
            assertEquals(snapshot.text,src.readText())
        } finally { root.deleteRecursively() }
    }
    @Test fun deletionKeepsOtherLinesUnchanged() {
        val s=PatchPreview.Snapshot("A.kt","a\nremove\nb\n","hash")
        assertEquals("a\nb\n",PatchPreview.applyToText(s,PatchPreview.Proposal("A.kt","remove","")))
    }
    @Test(expected=IllegalArgumentException::class) fun invalidJsonTypesRejected() {
        PatchPreview.parse("""{"path":"A.kt","before":23,"after":"x"}""")
    }
    @Test(expected=IllegalArgumentException::class) fun unexpectedFieldsRejected() {
        PatchPreview.parse("""{"path":"A.kt","before":"x","after":"y","command":"run"}""")
    }
    /** Execute only a hard-coded, trusted test fixture on the Linux JVM CI runner.
     *  No generated or user-provided source is executed by the APK. */
    @Test fun repairedJavaFixtureCompilesAndPassesWhileOriginalFails() {
        val root=Files.createTempDirectory("lola-executable-fixture").toFile()
        try {
            val original=File(root,"Calculator.java").apply {
                writeText("public class Calculator {\n    static int add(int a,int b) { return a-b; }\n    public static void main(String[] args) { if(add(4,3)!=7 || add(-2,5)!=3 || add(0,0)!=0) throw new AssertionError(\"wrong sum\"); }\n}\n")
            }
            val snapshot=PatchPreview.snapshot("Calculator.java",original)
            val proposal=PatchPreview.Proposal("Calculator.java","    static int add(int a,int b) { return a-b; }","    static int add(int a,int b) { return a+b; }")
            val corrected=PatchPreview.applyToText(snapshot,proposal)
            val beforeOut=File(root,"before").apply { mkdirs() }
            val afterOut=File(root,"after").apply { mkdirs() }
            val fixedSource=File(afterOut,"Calculator.java").apply { writeText(corrected) }
            val javaHome=File(System.getProperty("java.home"))
            val javac=File(javaHome,"bin/javac")
            check(javac.isFile) { "JDK javac executable missing" }
            val javaBin=File(javaHome,"bin/java").absolutePath
            fun execute(args:List<String>):Int {
                val log=File(root,"process-"+java.util.UUID.randomUUID()+".log")
                val proc=ProcessBuilder(args).redirectErrorStream(true).redirectOutput(log).start()
                if(!proc.waitFor(20,java.util.concurrent.TimeUnit.SECONDS)) {
                    proc.destroyForcibly()
                    error("Fixture execution timed out")
                }
                if(proc.exitValue()!=0)println(log.readText())
                return proc.exitValue()
            }
            assertEquals(0,execute(listOf(javac.absolutePath,"-d",beforeOut.absolutePath,original.absolutePath)))
            assertEquals(0,execute(listOf(javac.absolutePath,"-d",afterOut.absolutePath,fixedSource.absolutePath)))
            fun run(dir:File):Int=execute(listOf(javaBin,"-cp",dir.absolutePath,"Calculator"))
            assertNotEquals("Buggy fixture must fail actual assertion",0,run(beforeOut))
            assertEquals("Corrected fixture must pass actual assertions",0,run(afterOut))
            assertEquals(snapshot.text,original.readText())
        } finally { root.deleteRecursively() }
    }
    @Test fun onlineContextExcludesInternalLogsAndErrors() {
        val history=listOf(ChatMessage("user","question"),ChatMessage("tool","internal source"),ChatMessage("assistant","[LOCAL error] timeout"),ChatMessage("assistant","answer"))
        assertEquals(listOf(ChatMessage("user","question"),ChatMessage("assistant","answer")),ConversationContext.history(history))
        assertTrue(ConversationContext.history(listOf(ChatMessage("user","x".repeat(13000)))).isEmpty())
    }
    @Test fun overlaySimpleAgentRequestMakesExactlyOneModelCall() {
        val root=Files.createTempDirectory("lola-fast-overlay").toFile()
        try {
            val store=ProviderStore(File(root,"providers"))
            val sessions=ChatSessions(File(root,"sessions"))
            val client=object:ChatClient(){override fun complete(p:Provider,messages:List<ChatMessage>):String=error("cloud must not be called")}
            var calls=0
            val runner=ChatRunner(store,sessions,client,{error("planner must not run")},{"system"},{"work"},{""},localOnly={true},localSelected={true},localAnswer={_,_,_->calls++;"direct answer"})
            runner.run("Apa itu Kotlin?",true)
            assertEquals(1,calls)
            assertEquals("direct answer",sessions.load(runner.activeSession!!).last().content)
        } finally { root.deleteRecursively() }
    }
    @Test fun saveIsExplicit() {
        assertFalse(PatchPreview.wantsCopy("preview patch A.kt"))
        assertTrue(PatchPreview.wantsCopy("create patched copy A.kt"))
        assertFalse(PatchPreview.wantsCopy("explain create patched copy A.kt"))
    }
}

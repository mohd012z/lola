package com.lola.aigentic

import org.junit.Assert.*
import org.junit.Test

class CodeIndexTest {
    @Test fun definitionsBeatReferencesAndImportsAreLabeled() {
        val r=FastContext.search("fix function calculateTotal",listOf(
            FastContext.Candidate("Call.kt") { "fun caller() { calculateTotal() }" },
            FastContext.Candidate("Engine.kt") { "import sample.Price\n\nfun calculateTotal() = 42" }))
        assertEquals("Engine.kt",r.hits.first().path)
        assertEquals("calculateTotal",r.hits.first().symbol)
        assertTrue(r.context().contains("SYMBOL calculateTotal"))
        assertTrue(r.context().contains("IMPORT HINTS sample.Price"))
    }
    @Test fun unchangedRevisionReusesIndexAndChangedRevisionReloads() {
        var reads=0
        val key=java.util.UUID.randomUUID().toString()
        val a=CodeIndex.get(key+":1"){ reads++; "def first():\n    pass" }
        val b=CodeIndex.get(key+":1"){ reads++; "def wrong(): pass" }
        val c=CodeIndex.get(key+":2"){ reads++; "def second(): pass" }
        assertEquals(2,reads)
        assertSame(a,b)
        assertEquals("second",c.symbols.single().name)
    }
    @Test fun uncachedSourceReadsFresh() {
        var reads=0
        repeat(2) { CodeIndex.get(null){ reads++; "class Demo {}" } }
        assertEquals(2,reads)
    }
    @Test fun commonLanguagesAreLexicallyIndexed() {
        val d=CodeIndex.parse("class Demo {\npublic int compute(int n) {\n}\n}\nexport function render() {}\ndef greet():\n    pass")
        assertTrue(d.symbols.map{it.name}.containsAll(listOf("Demo","compute","render","greet")))
    }
}

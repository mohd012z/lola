package com.lola.aigentic
import org.junit.Assert.*
import org.junit.Test
class LocalCognitionTest {
    @Test fun boundedLocalLevels() {
        assertEquals("L0",LocalCognition.answer("hi",emptyList()){error("status")}!!.level)
        assertEquals("L1",LocalCognition.answer("berapa saat dalam satu minit",emptyList()){""}!!.level)
        assertNull(LocalCognition.answer("Who is the current president?",emptyList()){""})
        val q="2 km ke m"
        val r=LocalCognition.answer(q,emptyList()){""}!!
        assertEquals("L3",r.level)
        assertTrue(r.text.contains("2000 m"))
        val h=listOf(ChatMessage("user",q),ChatMessage("assistant",LocalCognition.format(r)))
        assertTrue(LocalCognition.answer("/recall "+q,h){""}!!.text.contains("Recomputed"))
        assertTrue(LocalCognition.answer("/recall "+q,emptyList()){""}!!.text.contains("No matching"))
        assertTrue(LocalCognition.answer("/hypothesis slow | queue | later output",emptyList()){""}!!.text.contains("UNVERIFIED"))
    }
    @Test fun webPrivacyAndParser() {
        assertFalse(PublicWebSearch.allowed(true,false,true))
        assertFalse(PublicWebSearch.allowed(false,true,true))
        assertFalse(PublicWebSearch.allowed(false,false,false))
        assertTrue(PublicWebSearch.allowed(false,false,true))
        assertNull(PublicWebSearch.query("search my files"))
        assertEquals("public topic",PublicWebSearch.query("/search public topic"))
        assertTrue(PublicWebSearch.url("a & b").contains("a+%26+b"))
        val html="""<a class="result__a" href="https://example.org/">A &amp; B</a><a class="result__a" href="javascript:alert(1)">Bad</a>"""
        val hit=PublicWebSearch.parse(html).single()
        assertEquals("A & B",hit.title)
        assertEquals("https://example.org/",hit.url)
    }
}

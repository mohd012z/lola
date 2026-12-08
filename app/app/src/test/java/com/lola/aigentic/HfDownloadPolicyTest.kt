package com.lola.aigentic

import org.junit.Test
import org.junit.Assert.*
import java.net.URL
import java.net.HttpURLConnection

class HfDownloadPolicyTest {
    private class Stub(url: URL, val status: Int, val loc: List<String> = emptyList()): HttpURLConnection(url) {
        var closed=false
        override fun connect() {}
        override fun disconnect(){closed=true}
        override fun usingProxy()=false
        override fun getResponseCode()=status
        override fun getHeaderFields(): MutableMap<String,MutableList<String>> =
            if(loc.isEmpty()) mutableMapOf() else mutableMapOf("Location" to loc.toMutableList())
    }
    private val start="https://huggingface.co/org/model/resolve/rev/model.gguf"
    private val cdn="https://cas-bridge.xethub.hf.co/file?signature=a%2Bb"
    @Test fun invalidTargetsRejected() {
        for(url in listOf("http://huggingface.co/x","https://huggingface.co.evil.test/x","https://user@huggingface.co/x","https://huggingface.co:444/x","https://127.0.0.1/x","file:///etc/passwd","https://evil.hf.co/x","https://huggingface.co/x#f")) {
            assertTrue(url,runCatching{HfDownloadPolicy.validate(url)}.isFailure)
        }
    }
    @Test fun allowedRedirectClosesIntermediateConnection() {
        val opened=mutableListOf<Stub>()
        val result=HfDownloadPolicy.open(start){url -> Stub(url,if(opened.isEmpty())302 else 200,if(opened.isEmpty())listOf(cdn) else emptyList()).also{opened.add(it)}}
        assertEquals(2,opened.size)
        assertTrue(opened.first().closed)
        assertFalse(opened.last().closed)
        assertTrue(opened.all{!it.instanceFollowRedirects && it.getRequestProperty("Authorization")==null})
        result.disconnect()
    }
    @Test fun noConnectionToUntrustedRedirect() {
        var count=0
        assertTrue(runCatching{HfDownloadPolicy.open(start){url -> count++;Stub(url,302,listOf("https://evil.test/file"))}}.isFailure)
        assertEquals(1,count)
    }
    @Test fun boundedRedirects() {
        var count=0
        assertTrue(runCatching{HfDownloadPolicy.open(start){url -> count++;Stub(url,302,listOf("https://huggingface.co/hop$count"))}}.isFailure)
        assertEquals(6,count)
    }
}

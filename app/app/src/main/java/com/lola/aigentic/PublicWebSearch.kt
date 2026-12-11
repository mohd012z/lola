package com.lola.aigentic

import java.net.HttpURLConnection
import java.net.URL
import java.net.URI
import java.net.URLEncoder
import java.net.URLDecoder
import java.io.ByteArrayOutputStream
import java.util.Locale

/** Explicit single-request public HTML search. No key, redirects, retries, or challenge bypass. */
internal object PublicWebSearch {
    data class Hit(val title:String,val url:String)
    private const val HOST="html.duckduckgo.com"
    fun query(text:String):String? {
        val s=text.trim()
        if(!s.startsWith("/search ",true) && !s.startsWith("/web ",true))return null
        return s.substringAfter(' ').trim()
    }
    fun allowed(privateSession:Boolean,offline:Boolean,online:Boolean)=!privateSession && !offline && online
    fun url(query:String):String {
        require(query.length in 1..200 && query.none{it.isISOControl()}){"Use a public search query of 1–200 characters."}
        return "https://"+HOST+"/html/?q="+URLEncoder.encode(query,"UTF-8")
    }
    private val anchor=Regex("""<a\b([^>]*)>([\s\S]*?)</a>""",RegexOption.IGNORE_CASE)
    private val attr=Regex("""([A-Za-z_:-]+)\s*=\s*["']([^"']*)["']""")
    private fun clean(s:String)=s.replace(Regex("<[^>]*>"),"").replace("&amp;","&").replace("&quot;","\"").replace("&#39;","'").replace("&lt;","<").replace("&gt;",">").replace(Regex("\\s+")," ").trim().take(200)
    private fun target(raw:String):String? = runCatching {
        val href=raw.replace("&amp;","&")
        val u=URI(if(href.startsWith("//"))"https:"+href else if(href.startsWith("/"))"https://"+HOST+href else href)
        val host=u.host?.lowercase(Locale.ROOT)
        val dest=if(host in setOf("duckduckgo.com",HOST) && u.path.startsWith("/l/")) {
            val encoded=u.rawQuery.orEmpty().split('&').firstOrNull{it.startsWith("uddg=")}?.substringAfter('=') ?: return null
            URI(URLDecoder.decode(encoded,"UTF-8"))
        } else u
        if(dest.scheme !in setOf("https","http") || dest.host.isNullOrBlank() || dest.userInfo!=null || dest.toString().length>1000)null else dest.toASCIIString()
    }.getOrNull()
    fun parse(html:String):List<Hit> {
        val results=mutableListOf<Hit>()
        for(m in anchor.findAll(html)){
            val a=attr.findAll(m.groupValues[1]).associate{it.groupValues[1].lowercase(Locale.ROOT) to it.groupValues[2]}
            if("result__a" !in a["class"].orEmpty().split(Regex("\\s+")))continue
            val link=target(a["href"].orEmpty()) ?: continue
            val title=clean(m.groupValues[2])
            if(title.isNotBlank() && results.none{it.url==link})results.add(Hit(title,link))
            if(results.size>=5)break
        }
        return results
    }
    fun search(query:String,cancelled:()->Boolean):String {
        val address=url(query)
        val deadline=System.nanoTime()+20_000_000_000L
        check(!cancelled()){"Request cancelled"}
        val c=(URL(address).openConnection() as HttpURLConnection).apply{
            instanceFollowRedirects=false;connectTimeout=8000;readTimeout=8000
            requestMethod="GET";setRequestProperty("User-Agent","LOLA-Aigentic/0.3.7 (user initiated HTML search)")
            setRequestProperty("Accept","text/html");setRequestProperty("Accept-Encoding","identity")
        }
        return try{
            val code=c.responseCode
            if(code!=200)return "[L7] Search unavailable (HTTP "+code+"). No retry or bypass.\nOpen in browser: "+address
            if(!c.contentType.orEmpty().contains("text/html",true))return "[L7] Unexpected response format."
            val out=ByteArrayOutputStream()
            val buf=ByteArray(4096)
            c.inputStream.use{stream->
                while(out.size()<524288){
                    check(!cancelled()){"Request cancelled"}
                    check(System.nanoTime()<deadline){"Search deadline exceeded"}
                    val n=stream.read(buf,0,minOf(buf.size,524288-out.size()))
                    if(n<0)break
                    out.write(buf,0,n)
                }
            }
            val hits=parse(out.toString("UTF-8"))
            if(hits.isEmpty())"[L7] No readable results. Layout, rate limit or challenge may have changed. No bypass.\nOpen in browser: "+address
            else "[L7 · public search leads; not verified facts]\n"+hits.mapIndexed{i,h->(i+1).toString()+". "+h.title+"\n"+h.url}.joinToString("\n\n")
        }finally{c.disconnect()}
    }
}

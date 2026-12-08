package com.lola.aigentic

import java.util.Locale

/** Bounded lexical code index. Not a compiler or a full AST. */
object CodeIndex {
    data class Symbol(val name: String, val kind: String, val line: Int)
    data class Document(val lines: List<String>, val symbols: List<Symbol>, val imports: List<String>, val words: List<Set<String>>)
    private val declarations = Regex("""^\s*(?:(?:public|private|protected|internal|static|final|abstract|open|override|suspend|async|export|default|inline|data|sealed|pub|unsafe|virtual|constexpr)\s+)*(class|interface|object|enum|struct|trait|fun|function|def|fn|type)\s+([A-Za-z_][A-Za-z_0-9]*)""")
    private val cMethod = Regex("""^\s*(?:(?:public|private|protected|static|final|inline|virtual|constexpr|unsigned|const)\s+)*(?:[A-Za-z_][A-Za-z_0-9:<>,.*&?\[\]]*\s+)+([A-Za-z_][A-Za-z_0-9]*)\s*\([^;]*\)\s*(?:\{|$)""")
    private val importLine = Regex("""^\s*(?:import\s+|from\s+|#\s*include\s+|using\s+|use\s+)(.+)""")
    private val word = Regex("[A-Za-z_][A-Za-z_0-9]{2,}")
    private val cache = LinkedHashMap<String,Document>(64,0.75f,true)
    fun words(text:String): Set<String> = word.findAll(text.lowercase(Locale.ROOT)).map { it.value }.toSet()
    fun parse(text:String): Document {
        val lines=text.take(65536).lineSequence().take(1600).toList()
        val symbols=mutableListOf<Symbol>()
        val imports=mutableListOf<String>()
        lines.forEachIndexed { i,line ->
            val trimmed=line.trimStart()
            if(trimmed.startsWith("//") || trimmed.startsWith("/*") || trimmed.startsWith("*")) return@forEachIndexed
            val m=declarations.find(line)
            if(m!=null) symbols.add(Symbol(m.groupValues[2],m.groupValues[1],i+1))
            else cMethod.find(line)?.let { symbols.add(Symbol(it.groupValues[1],"method",i+1)) }
            importLine.find(line)?.groupValues?.get(1)?.trim()?.take(160)?.let { if(imports.size<32) imports.add(it) }
        }
        return Document(lines,symbols.take(256),imports,lines.map(::words))
    }
    // Only immutable/copied workspace files with a known revision get cached.
    // SAF documents are re-read on each request; their revision may be unavailable.
    fun get(revision:String?,read:()->String): Document {
        if(revision==null) return parse(read())
        synchronized(cache) { cache[revision]?.let { return it } }
        val value=parse(read())
        synchronized(cache) {
            cache[revision]=value
            while(cache.size>48) cache.remove(cache.keys.first())
        }
        return value
    }
}

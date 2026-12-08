package com.lola.aigentic

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.Locale

/**
 * Derived, rebuildable per-session index. The lossless log remains canonical.
 * A compact term catalog narrows reads to candidate messages; fixed-width
 * offsets provide seek-based pagination and exact retrieval. No count cap.
 * Callers hold the ChatSessions session lock while accessing this index.
 */
internal class ArchiveIndex(private val log:File,private val decode:(String)->ChatMessage?) {
    private val dir=log.parentFile!!
    private val offsets=File(dir,"brain-v1.offsets")
    private val terms=File(dir,"brain-v1.terms")
    private val manifest=File(dir,"brain-v1.state")
    private val temp=File(dir,"brain-v1.state.tmp")
    private val word=Regex("[A-Za-z_][A-Za-z_0-9]{1,}")
    private data class State(val bytes:Long,val modified:Long,val rows:Long,val valid:Long,val termBytes:Long,val ended:Boolean)
    private data class Sync(val state:State,val added:Long)
    data class Stats(val total:Long,val candidates:Long,val indexed:Boolean,val newRows:Long)
    private data class Row(val text:String,val bytes:Long,val ended:Boolean)

    private fun state():State?=runCatching {
        val p=manifest.readText(Charsets.UTF_8).trim().split('\t')
        require(p.size==7&&p[0]=="1")
        val s=State(p[1].toLong(),p[2].toLong(),p[3].toLong(),p[4].toLong(),p[5].toLong(),p[6]=="1")
        require(s.bytes>=0&&s.rows>=0&&s.valid in 0..s.rows&&s.valid<=Long.MAX_VALUE/16&&s.termBytes>=0&&p[6] in setOf("0","1"))
        s
    }.getOrNull()

    private fun validFiles(s:State):Boolean=offsets.isFile&&terms.isFile&&offsets.length()>=s.valid*16&&terms.length()>=s.termBytes
    fun knownCount():Long? {
        if(!log.isFile)return 0
        val s=state()?:return null
        return s.valid.takeIf { s.bytes==log.length()&&s.modified==log.lastModified()&&validFiles(s)&&offsets.length()==s.valid*16&&terms.length()==s.termBytes }
    }

    private fun readRow(input:BufferedInputStream):Row? {
        val out=ByteArrayOutputStream()
        var bytes=0L
        var ended=false
        while(true){
            val b=input.read()
            if(b<0)break
            bytes++
            if(b==10){ended=true;break}
            out.write(b)
        }
        if(bytes==0L)return null
        val raw=out.toByteArray()
        val size=if(raw.isNotEmpty()&&raw.last().toInt()==13)raw.size-1 else raw.size
        return Row(String(raw,0,size,Charsets.UTF_8),bytes,ended)
    }
    private fun persist(s:State) {
        val text=listOf(1,s.bytes,s.modified,s.rows,s.valid,s.termBytes,if(s.ended)1 else 0).joinToString("\t")+"\n"
        FileOutputStream(temp).use { it.write(text.toByteArray(Charsets.UTF_8));it.fd.sync() }
        check(temp.renameTo(manifest)) { "Archive index manifest commit failed" }
    }
    private fun sync():Sync {
        if(!log.isFile)return Sync(State(0,0,0,0,0,true),0)
        val length=log.length()
        val modified=log.lastModified()
        val previous=state()
        // Canonical logs are append-only. Same-length modification or an
        // unterminated old final row requires a rebuild, not blind reuse.
        val base=previous?.takeIf { validFiles(it)&&it.bytes<=length&&
            (it.bytes<length&&it.ended||it.bytes==length&&it.modified==modified) }
            ?:State(0,0,0,0,0,true)
        if(previous==base&&base.bytes==length&&offsets.length()==base.valid*16&&terms.length()==base.termBytes)
            return Sync(base,0)
        var row=base.rows
        var valid=base.valid
        var position=base.bytes
        var ended=base.ended
        RandomAccessFile(offsets,"rw").use { off ->
            RandomAccessFile(terms,"rw").use { vocabulary ->
                // Discard incomplete sidecar writes left by a prior crash.
                off.setLength(base.valid*16);off.seek(off.length())
                vocabulary.setLength(base.termBytes);vocabulary.seek(vocabulary.length())
                FileInputStream(log).use { file ->
                    file.channel.position(base.bytes)
                    BufferedInputStream(file,65536).use { input ->
                        while(true){
                            val record=readRow(input)?:break
                            row++
                            val start=position
                            position+=record.bytes
                            ended=record.ended
                            val m=decode(record.text)?:continue
                            val tokens=word.findAll(m.content.lowercase(Locale.ROOT)).map{it.value}.toSet().joinToString(" ")
                            off.writeLong(row);off.writeLong(start)
                            vocabulary.write((row.toString()+"\t"+start+"\t"+tokens+"\n").toByteArray(Charsets.UTF_8))
                            valid++
                        }
                    }
                }
                check(position==length&&log.length()==length&&log.lastModified()==modified) { "Archive changed during indexing" }
                off.fd.sync();vocabulary.fd.sync()
                val next=State(length,modified,row,valid,vocabulary.length(),ended)
                persist(next)
                return Sync(next,row-base.rows)
            }
        }
    }
    private fun lowerBound(file:RandomAccessFile,count:Long,row:Long):Long {
        var low=0L
        var high=count
        while(low<high){
            val mid=low+(high-low)/2
            file.seek(mid*16)
            if(file.readLong()<row)low=mid+1 else high=mid
        }
        return low
    }
    private fun readAt(offset:Long):ChatMessage {
        require(offset>=0&&offset<log.length()){"Invalid archive offset"}
        return FileInputStream(log).use { file ->
            file.channel.position(offset)
            BufferedInputStream(file,16384).use { input ->
                decode(readRow(input)?.text.orEmpty())?:error("Indexed source row unreadable")
            }
        }
    }
    fun count():Long=sync().state.valid
    fun page(before:Long,limit:Int):ChatSessions.Page {
        val s=sync().state
        if(s.valid==0L)return ChatSessions.Page(emptyList(),0,false)
        return RandomAccessFile(offsets,"r").use { file ->
            val end=if(before==Long.MAX_VALUE)s.valid else lowerBound(file,s.valid,before)
            val start=(end-limit).coerceAtLeast(0)
            file.seek(start*16)
            val out=mutableListOf<ChatSessions.Entry>()
            var i=start
            while(i<end){
                val row=file.readLong()
                val offset=file.readLong()
                out.add(ChatSessions.Entry(row,readAt(offset)))
                i++
            }
            ChatSessions.Page(out,s.valid,start>0)
        }
    }
    fun at(row:Long):ChatMessage? {
        val s=sync().state
        if(s.valid==0L)return null
        return RandomAccessFile(offsets,"r").use { file ->
            val n=lowerBound(file,s.valid,row)
            if(n>=s.valid)return@use null
            file.seek(n*16)
            if(file.readLong()!=row)null else readAt(file.readLong())
        }
    }
    fun matching(query:Set<String>,explicit:Set<Long>,visitor:(Long,ChatMessage)->Unit):Stats {
        val result=sync()
        val s=result.state
        if(s.valid==0L)return Stats(0,0,true,result.added)
        var matches=0L
        var rows=0L
        terms.bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.forEach { line ->
                val parts=line.split('\t',limit=3)
                require(parts.size==3){"Corrupt archive term index"}
                val row=parts[0].toLong()
                val offset=parts[1].toLong()
                rows++
                if(row in explicit||query.any{parts[2].contains(it)}){
                    visitor(row,readAt(offset))
                    matches++
                }
            }
        }
        check(rows==s.valid){"Archive term count mismatch"}
        return Stats(s.valid,matches,true,result.added)
    }
    fun invalidate() { manifest.delete();offsets.delete();terms.delete();temp.delete() }
}

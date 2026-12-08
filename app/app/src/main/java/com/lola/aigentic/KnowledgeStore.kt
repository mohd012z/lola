package com.lola.aigentic

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.Locale

/** User-curated knowledge. Original chat archive is unchanged. */
class KnowledgeStore(context:Context,dbName:String="lola-knowledge.db"):
    SQLiteOpenHelper(context.applicationContext,dbName,null,2),KnowledgeAccess {
    data class Note(val id:Long,val title:String,val body:String,val scope:String)
    init { setWriteAheadLoggingEnabled(true) }
    override fun onCreate(db:SQLiteDatabase){
        db.execSQL("CREATE TABLE notes (id INTEGER PRIMARY KEY AUTOINCREMENT, scope TEXT NOT NULL, title TEXT NOT NULL, body TEXT NOT NULL)")
        db.execSQL("CREATE INDEX notes_scope ON notes(scope,id)")
        db.execSQL("CREATE VIRTUAL TABLE notes_fts USING fts4(title,body,tokenize=unicode61)")
        db.execSQL("CREATE TABLE agents (name TEXT PRIMARY KEY COLLATE NOCASE, instructions TEXT NOT NULL)")
        createSkillTables(db)
    }
    private fun createSkillTables(db:SQLiteDatabase){
        db.execSQL("CREATE TABLE skill_versions (name TEXT NOT NULL, revision INTEGER NOT NULL, instruction TEXT NOT NULL, PRIMARY KEY(name,revision))")
        db.execSQL("CREATE TABLE agent_skills (agent TEXT NOT NULL, skill TEXT NOT NULL, revision INTEGER NOT NULL, position INTEGER NOT NULL, PRIMARY KEY(agent,skill))")
        db.execSQL("CREATE TABLE skill_outcomes (scope TEXT NOT NULL, outcome TEXT NOT NULL, count INTEGER NOT NULL, PRIMARY KEY(scope,outcome))")
    }
    override fun onUpgrade(db:SQLiteDatabase,oldVersion:Int,newVersion:Int){
        if(oldVersion==1&&newVersion==2)createSkillTables(db)
        else error("Unsupported knowledge migration")
    }
    fun saveSkill(skillName:String,instruction:String):Int{
        val id=name(skillName)
        require(SkillPolicy.get(id)==null){"Built-in skill names are reserved"}
        require(instruction.isNotBlank()&&instruction.length<=220){"Skill instructions: 1–220 characters"}
        val db=writableDatabase
        db.beginTransaction()
        try{
            val last=db.rawQuery("SELECT COALESCE(MAX(revision),0) FROM skill_versions WHERE name=?",arrayOf(id)).use{it.moveToFirst();it.getInt(0)}
            val next=last+1
            db.insertOrThrow("skill_versions",null,ContentValues().apply{put("name",id);put("revision",next);put("instruction",instruction)})
            db.setTransactionSuccessful();return next
        }finally{db.endTransaction()}
    }
    private fun skillVersion(id:String,revision:Int?=null):Pair<Int,String>?{
        SkillPolicy.get(id)?.let{return if(revision==null||it.version==revision)it.version to it.instruction else null}
        val selection=if(revision==null)"name=?" else "name=? AND revision=?"
        val args=if(revision==null)arrayOf(id)else arrayOf(id,revision.toString())
        return readableDatabase.query("skill_versions",arrayOf("revision","instruction"),selection,args,null,null,"revision DESC","1").use{
            if(it.moveToFirst())it.getInt(0) to it.getString(1) else null
        }
    }
    fun bindSkills(agentName:String,ids:List<String>){
        val id=name(agentName)
        require(agent(id)!=null){"Unknown agent"}
        val clean=ids.map(::name).distinct()
        require(clean.size<=2){"Choose at most two skills per compact agent"}
        val versions=clean.map{skill->skill to (skillVersion(skill)?:error("Unknown skill: "+skill)).first}
        val db=writableDatabase;db.beginTransaction()
        try{
            db.delete("agent_skills","agent=?",arrayOf(id))
            versions.forEachIndexed{pos,(skill,rev)->db.insertOrThrow("agent_skills",null,ContentValues().apply{
                put("agent",id);put("skill",skill);put("revision",rev);put("position",pos)
            })}
            db.setTransactionSuccessful()
        }finally{db.endTransaction()}
    }
    fun boundSkills(agentName:String):List<String> {
        val ids=readableDatabase.query("agent_skills",arrayOf("skill","revision"),"agent=?",arrayOf(name(agentName)),null,null,"position ASC").use{c->
            buildList{while(c.moveToNext())add(c.getString(0) to c.getInt(1))}
        }
        return ids.map{(id,revision)->id+"@"+revision+": "+(skillVersion(id,revision)?.second?:error("Missing pinned skill"))}
    }
    fun recordPatchOutcome(scope:String?,outcome:String){
        require(outcome in setOf("invalid_contract","anchor_verified"))
        val db=writableDatabase;db.beginTransaction()
        try{
            db.execSQL("INSERT OR IGNORE INTO skill_outcomes(scope,outcome,count) VALUES(?,?,0)",arrayOf(scope.orEmpty(),outcome))
            db.execSQL("UPDATE skill_outcomes SET count=count+1 WHERE scope=? AND outcome=?",arrayOf(scope.orEmpty(),outcome))
            db.setTransactionSuccessful()
        }finally{db.endTransaction()}
    }
    private fun outcomeCounts(scope:String?):Map<String,Int> =
        readableDatabase.query("skill_outcomes",arrayOf("outcome","count"),"scope=?",arrayOf(scope.orEmpty()),null,null,"outcome").use{c->
            buildMap<String,Int>{while(c.moveToNext())put(c.getString(0),c.getInt(1))}
        }
    private fun candidateReport(scope:String?):String {
        val counts=outcomeCounts(scope)
        val candidates=SkillCandidatePolicy.suggest(counts["invalid_contract"]?:0,counts["anchor_verified"]?:0)
        if(candidates.isEmpty())return "No evidence-derived candidates in this workspace yet."
        return candidates.joinToString("\n\n"){c->
            "UNVALIDATED CANDIDATE: "+c.name+"\nEvidence: "+c.evidence+"\nReview command: /skill create "+c.name+" | "+c.instruction
        }+"\nReview and evaluate before binding. No skill was created or activated."
    }
    fun lessons(scope:String?):String{
        val counts=outcomeCounts(scope)
        return "Patch contract failures: "+(counts["invalid_contract"]?:0)+
            "; source anchors verified: "+(counts["anchor_verified"]?:0)+
            ". These are validation outcomes, not functional test results."+
            if((counts["invalid_contract"]?:0)>0)" Suggested skill: coding; require exact source anchor and JSON contract. Review before adding instructions." else ""
    }
    private fun skillList():String {
        val built=SkillPolicy.cards.joinToString(", "){it.id+"@"+it.version}
        val custom=readableDatabase.rawQuery("SELECT name,MAX(revision) FROM skill_versions GROUP BY name ORDER BY name",null).use{c->
            buildList{while(c.moveToNext())add(c.getString(0)+"@"+c.getInt(1))}
        }
        return "Built-in: "+built+"\nCustom: "+custom.ifEmpty{listOf("none")}.joinToString(", ")
    }
    fun add(scope:String?,title:String,body:String):Long {
        require(title.isNotBlank()&&title.length<=160){"Note title: 1–160 characters"}
        require(body.isNotBlank()&&body.length<=65536){"Note body: 1–65536 characters"}
        val db=writableDatabase;db.beginTransaction()
        try{
            val id=db.insertOrThrow("notes",null,ContentValues().apply{put("scope",scope.orEmpty());put("title",title);put("body",body)})
            db.insertOrThrow("notes_fts",null,ContentValues().apply{put("docid",id);put("title",title);put("body",body)})
            db.setTransactionSuccessful();return id
        }finally{db.endTransaction()}
    }
    fun delete(scope:String?,id:Long):Boolean {
        val db=writableDatabase;db.beginTransaction()
        try{
            val n=db.delete("notes","id=? AND scope=?",arrayOf(id.toString(),scope.orEmpty()))
            if(n==1)db.delete("notes_fts","docid=?",arrayOf(id.toString()))
            db.setTransactionSuccessful();return n==1
        }finally{db.endTransaction()}
    }
    fun search(query:String,scope:String?):List<Note> {
        val tokens=Regex("[A-Za-z0-9]{2,}").findAll(query.lowercase(Locale.ROOT)).map{it.value}
            .filter{it !in setOf("the","and","for","with","please","apa","yang","dan","untuk","semak","guna","reuse","recall","how","what","fix")}.distinct().take(12).toList()
        if(tokens.isEmpty())return emptyList()
        val match=tokens.joinToString(" OR "){"\""+it+"\""}
        // Rank all scoped matches; retain only the top twelve complete notes.
        val best=java.util.PriorityQueue<Pair<FtsRelevance.Rank,Note>>(compareBy{it.first})
        return readableDatabase.rawQuery("SELECT n.id,n.title,n.body,n.scope,matchinfo(notes_fts,'pcx') FROM notes_fts JOIN notes n ON n.id=notes_fts.docid WHERE notes_fts MATCH ? AND (n.scope=? OR n.scope='')",arrayOf(match,scope.orEmpty())).use{c->
            while(c.moveToNext()){
                val rank=FtsRelevance.rank(c.getBlob(4),c.getLong(0))
                if(best.size<12||rank>best.peek().first){
                    if(best.size==12)best.poll()
                    best.add(rank to Note(c.getLong(0),c.getString(1),c.getString(2),c.getString(3)))
                }
            }
            best.toList().sortedByDescending{it.first}.map{it.second}
        }
    }
    fun list(scope:String?):List<Note> = readableDatabase.query("notes",arrayOf("id","title","body","scope"),"scope=? OR scope=''",arrayOf(scope.orEmpty()),null,null,"id DESC","50").use{c->
        buildList{while(c.moveToNext())add(Note(c.getLong(0),c.getString(1),c.getString(2),c.getString(3)))}
    }
    fun note(scope:String?,id:Long):Note?=readableDatabase.query("notes",arrayOf("id","title","body","scope"),"id=? AND (scope=? OR scope='')",arrayOf(id.toString(),scope.orEmpty()),null,null,null,"1").use{c->
        if(c.moveToFirst())Note(c.getLong(0),c.getString(1),c.getString(2),c.getString(3))else null
    }
    private fun name(value:String):String=value.trim().lowercase(Locale.ROOT).also{require(it.matches(Regex("[a-z0-9_-]{1,32}"))){"Agent name: 1–32 letters, digits, underscores or hyphens"}}
    fun saveAgent(agentName:String,instructions:String){
        require(instructions.isNotBlank()&&instructions.length<=350){"Agent instructions: 1–350 characters"}
        writableDatabase.insertWithOnConflict("agents",null,ContentValues().apply{put("name",name(agentName));put("instructions",instructions)},SQLiteDatabase.CONFLICT_REPLACE).also{check(it!=-1L){"Agent save failed"}}
    }
    fun agent(agentName:String):String?=readableDatabase.query("agents",arrayOf("instructions"),"name=?",arrayOf(name(agentName)),null,null,null,"1").use{if(it.moveToFirst())it.getString(0)else null}
    fun agents():List<String> = readableDatabase.query("agents",arrayOf("name"),null,null,null,null,"name ASC").use{c->buildList{while(c.moveToNext())add(c.getString(0))}}
    override fun invocation(text:String):KnowledgeAccess.Invocation?{
        if(!text.trim().startsWith("/agent run "))return null
        val a=text.trim().removePrefix("/agent run ").split('|',limit=2)
        require(a.size==2&&a[1].isNotBlank()){"Usage: /agent run NAME | request"}
        val id=name(a[0]);return KnowledgeAccess.Invocation(id,agent(id)?:error("Agent not found: "+id),a[1].trim(),boundSkills(id))
    }
    override fun context(query:String,scope:String?):String {
        val found=search(query,scope).take(3)
        if(found.isEmpty())return ""
        return buildString{
            append("User knowledge notes, unverified. Recheck current evidence.\n")
            for(n in found){
                val prefix="[KB#"+n.id+" "+n.title.take(80)+"] "
                val left=520-length-prefix.length-1
                if(left<40)break
                append(prefix).append(BrainMemory.excerpt(n.body,BrainMemory.terms(query),minOf(300,left))).append('\n')
            }
        }
    }
    override fun command(text:String,scope:String?):String? {
        val t=text.trim()
        if(!KnowledgeRouting.isCommand(t)||t.startsWith("/agent run "))return null
        return try{
            when {
                t=="/skill"||t=="/skill list"->"[KNOWLEDGE] "+skillList()+"\n/skill create NAME | instructions; /skill lessons; /skill candidates; /agent skills NAME | skill1,skill2"
                t.startsWith("/skill create ")->{
                    val a=t.removePrefix("/skill create ").split('|',limit=2);require(a.size==2){"Usage: /skill create NAME | instructions"}
                    "[KNOWLEDGE] Saved skill "+name(a[0])+"@"+saveSkill(a[0],a[1].trim())+". Existing agent bindings stay pinned."
                }
                t=="/skill lessons"->"[KNOWLEDGE] "+lessons(scope)
                t=="/skill candidates"->"[KNOWLEDGE] "+candidateReport(scope)
                t.startsWith("/agent skills ")->{
                    val a=t.removePrefix("/agent skills ").split('|',limit=2);require(a.size==2){"Usage: /agent skills NAME | skill1,skill2"}
                    bindSkills(a[0],a[1].split(',').map{it.trim()}.filter{it.isNotEmpty()})
                    "[AGENT PROFILE] Pinned skills: "+boundSkills(a[0]).joinToString("; ")
                }
                t=="/kb"->"[KNOWLEDGE] /kb add TITLE | body, /kb search keywords, /kb list, /kb read ID, /kb delete ID"
                t.startsWith("/kb add ")->{
                    val a=t.removePrefix("/kb add ").split('|',limit=2);require(a.size==2){"Usage: /kb add TITLE | body"}
                    "[KNOWLEDGE] Saved user note KB#"+add(scope,a[0].trim(),a[1].trim())+". Local, unverified."
                }
                t=="/kb list"||t.startsWith("/kb search ")->{
                    val notes=if(t=="/kb list")list(scope)else search(t.removePrefix("/kb search "),scope)
                    "[KNOWLEDGE] "+if(notes.isEmpty())"No matching notes." else notes.joinToString("\n\n"){"KB#"+it.id+" "+it.title+"\n"+it.body.take(300)}
                }
                t.startsWith("/kb read ")->{
                    val n=note(scope,t.removePrefix("/kb read ").trim().toLong())?:error("Note not found in scope")
                    "[KNOWLEDGE] KB#"+n.id+" "+n.title+"\n"+n.body
                }
                t.startsWith("/kb delete ")->"[KNOWLEDGE] "+if(delete(scope,t.removePrefix("/kb delete ").trim().toLong()))"Note deleted from KB." else "Note not found in current scope."
                t=="/agent"->"[AGENT PROFILE] /agent create NAME | instructions, /agent list, /agent run NAME | request, /agent delete NAME"
                t.startsWith("/agent create ")->{
                    val a=t.removePrefix("/agent create ").split('|',limit=2);require(a.size==2){"Usage: /agent create NAME | instructions"}
                    saveAgent(a[0],a[1].trim());"[AGENT PROFILE] Saved "+name(a[0])+". Run explicitly using /agent run NAME | request."
                }
                t=="/agent list"->"[AGENT PROFILE] "+agents().ifEmpty{listOf("No profiles yet")}.joinToString(", ")
                t.startsWith("/agent delete ")->{
                    val id=name(t.removePrefix("/agent delete "))
                    val db=writableDatabase;db.beginTransaction()
                    try{
                        db.delete("agent_skills","agent=?",arrayOf(id))
                        val removed=db.delete("agents","name=?",arrayOf(id))
                        db.setTransactionSuccessful()
                        "[AGENT PROFILE] "+if(removed==1)"Deleted." else "Not found."
                    }finally{db.endTransaction()}
                }
                else->"[KNOWLEDGE] Unknown local command. Use /kb or /agent."
            }
        }catch(e:Exception){"[KNOWLEDGE] "+(e.message?:"Operation failed")}
    }
}

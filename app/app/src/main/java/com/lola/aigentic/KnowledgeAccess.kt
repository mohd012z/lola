package com.lola.aigentic
interface KnowledgeAccess {
    data class Invocation(val name:String,val instructions:String,val request:String)
    fun command(text:String,scope:String?):String?
    fun invocation(text:String):Invocation?
    fun context(query:String,scope:String?):String
}
object KnowledgeRouting {
    fun isCommand(text:String):Boolean {
        val t=text.trim()
        return t=="/kb"||t.startsWith("/kb ")||t=="/agent"||t.startsWith("/agent ")
    }
    fun privateMessage(m:ChatMessage)=isCommand(m.content)||m.content.startsWith("[KNOWLEDGE]")||m.content.startsWith("[AGENT PROFILE]")
    fun template(base:String,agent:KnowledgeAccess.Invocation):String {
        val t=base.ifBlank{Preferences.DEFAULT_TEMPLATE}+"\nUser-selected agent "+agent.name+": "+agent.instructions+"\nNo unapproved tools or invented execution."
        require(t.length<=1200){"Agent instructions and template exceed local context limit"}
        return t
    }
    fun merge(history:String,knowledge:String):String {
        if(knowledge.isBlank())return history
        if(history.isBlank())return knowledge
        return knowledge.take(520)+"\n"+history.take(580)
    }
}

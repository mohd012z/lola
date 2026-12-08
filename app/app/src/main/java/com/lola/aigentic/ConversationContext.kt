package com.lola.aigentic

/** Bounded context for online chat. Retain complete recent messages; never include tool logs or known failure replies. */
object ConversationContext {
    private val errors=listOf("[LOCAL","[L0","[L7 attempt failed]","[AI error]","[agent failed]")
    fun history(messages:List<ChatMessage>, budget:Int=12000):List<ChatMessage> {
        var left=budget.coerceIn(0,12000)
        val out=mutableListOf<ChatMessage>()
        for(m in messages.asReversed()) {
            if(m.role!="user" && m.role!="assistant") continue
            if(m.role=="assistant" && errors.any { m.content.startsWith(it) }) continue
            if(out.size>=12) break
            val cost=m.content.length+16
            if(cost>left) break
            out.add(m)
            left-=cost
        }
        return out.asReversed()
    }
}

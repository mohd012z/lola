package com.lola.aigentic

/** Bounded context for online chat. Retain complete recent messages; never include tool logs or known failure replies. */
object ConversationContext {
    fun history(messages:List<ChatMessage>, budget:Int=12000):List<ChatMessage> {
        var left=budget.coerceIn(0,12000)
        val out=mutableListOf<ChatMessage>()
        for(m in messages.asReversed()) {
            if(!BrainMemory.safeForOnline(m)) continue
            if(out.size>=24) break
            val cost=m.content.length+16
            if(cost>left) continue
            out.add(m)
            left-=cost
        }
        return out.asReversed()
    }
}

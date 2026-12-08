package com.lola.aigentic

/** Small trusted procedural cards, selected on demand. No code execution or network. */
object SkillPolicy {
    data class Card(val id:String,val version:Int,val instruction:String,val tokens:Int,val temperature:Float)
    val cards=listOf(
        Card("coding",1,"Locate the exact source. Preserve interfaces; give a focused complete change and tests. Never claim tests ran unless observed.",384,0.2f),
        Card("analysis",1,"Separate facts, evidence, hypotheses and unknowns. Cite actual source paths/lines; do not invent offsets or results.",256,0.25f),
        Card("research",1,"Use supplied sources, compare claims and state missing evidence. Do not invent citations or claim live research.",256,0.3f),
        Card("database",1,"Check schema, migrations, transactions, indexes and parameterized SQL. Preserve data; propose verification.",384,0.2f),
        Card("design",1,"Prioritize usable layout, responsive states, accessibility and concrete implementation. Distinguish design from tested behavior.",320,0.4f),
        Card("chat",1,"Answer the user directly in their language; give useful detail and label uncertainty.",64,0.7f),
        Card("structured",1,"Follow the requested JSON contract exactly. Return JSON only; no prose or extra fields.",384,0.1f)
    )
    fun get(id:String)=cards.firstOrNull{it.id==id}
    fun select(prompt:String,role:String?=null):Card {
        val t=prompt.lowercase(java.util.Locale.ROOT)
        fun has(pattern:String)=Regex(pattern).containsMatchIn(t)
        val id=when {
            t.startsWith("propose one small source replacement. return only a json object") ||
            (t.startsWith("you are the planning head of lola aigentic")&&t.contains("reply with only a json array")) -> "structured"
            has("""\b(sqlite|sql|database|migration|schema)\b""")->"database"
            has("""\b(research|kajian|literature|compare sources|sources)\b""")->"research"
            has("""\b(ui|ux|layout|design|responsive|accessibility)\b""")&&role!="CODE"->"design"
            role=="ANALYSIS"||ModelRoles.classify(prompt)=="ANALYSIS"->"analysis"
            role=="CODE"||ModelRoles.classify(prompt)=="CODE"->"coding"
            else->"chat"
        }
        return get(id)!!
    }
}

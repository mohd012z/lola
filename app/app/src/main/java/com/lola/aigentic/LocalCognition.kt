package com.lola.aigentic

import java.math.BigDecimal
import java.math.MathContext
import java.util.Locale

/** Bounded local cognition; misses fall through, model prose is never learned as fact. */
internal object LocalCognition {
    data class Result(val level: String, val text: String)
    private const val SI = "https://www.bipm.org/en/publications/si-brochure"
    private val facts = mapOf(
        "berapa meter dalam satu kilometer" to "1 km = 1000 m.",
        "how many meters in a kilometer" to "1 km = 1000 m.",
        "berapa saat dalam satu minit" to "1 min = 60 s.",
        "how many seconds in a minute" to "1 min = 60 s.",
        "berapa gram dalam satu kilogram" to "1 kg = 1000 g.",
        "how many grams in a kilogram" to "1 kg = 1000 g.")
    private data class UnitDef(val dimension: String, val factor: BigDecimal)
    private val units = mapOf("mm" to UnitDef("length",BigDecimal("0.001")), "cm" to UnitDef("length",BigDecimal("0.01")),
        "m" to UnitDef("length",BigDecimal.ONE), "km" to UnitDef("length",BigDecimal("1000")),
        "mg" to UnitDef("mass",BigDecimal("0.001")), "g" to UnitDef("mass",BigDecimal.ONE),
        "kg" to UnitDef("mass",BigDecimal("1000")), "s" to UnitDef("time",BigDecimal.ONE),
        "min" to UnitDef("time",BigDecimal("60")), "h" to UnitDef("time",BigDecimal("3600")))
    private val conversion = Regex("""^(?:convert\s+|tukar\s+)?(-?\d{1,18}(?:\.\d{1,10})?)\s*(mm|cm|m|km|mg|g|kg|s|min|h)\s*(?:to|ke|dalam|=)\s*(mm|cm|m|km|mg|g|kg|s|min|h)$""")
    private fun norm(s:String)=s.trim().lowercase(Locale.ROOT).trimEnd('?','!','.',' ').replace(Regex("\\s+")," ")
    private fun fact(q:String)=facts[q]?.let{Result("L1",it+"\nReference: "+SI)}
    private val percentage=Regex("""^(-?\d{1,18}(?:\.\d{1,10})?)\s*%\s*(?:of|daripada|dari)\s*(-?\d{1,18}(?:\.\d{1,10})?)$""")
    private fun derive(q:String):Result? {
        percentage.matchEntire(q)?.let { m ->
            val rate=BigDecimal(m.groupValues[1]); val base=BigDecimal(m.groupValues[2])
            val output=rate.multiply(base).movePointLeft(2).stripTrailingZeros().toPlainString()
            return Result("L3",output+"\nDerivation: "+rate.toPlainString()+" ÷ 100 × "+base.toPlainString())
        }
        val m=conversion.matchEntire(q) ?: return null
        val a=units.getValue(m.groupValues[2]); val b=units.getValue(m.groupValues[3])
        if(a.dimension!=b.dimension) return Result("L3","Unit dimensions differ; conversion is not defined.")
        val input=BigDecimal(m.groupValues[1])
        val output=input.multiply(a.factor).divide(b.factor,MathContext.DECIMAL128).stripTrailingZeros().toPlainString()
        return Result("L3",input.toPlainString()+" "+m.groupValues[2]+" = "+output+" "+m.groupValues[3]+"\nDerivation: value × "+a.factor+" ÷ "+b.factor+".\nReference: "+SI)
    }
    internal fun reproducible(text:String):Result? = fact(norm(text)) ?: derive(norm(text))
    fun answer(text:String,history:List<ChatMessage>,status:()->String):Result? {
        val q=norm(text)
        FastLocal.answer(text,status)?.let{return Result("L0",it)}
        fact(q)?.let{return it}
        if(q.startsWith("/recall ")) {
            val target=norm(text.trim().substringAfter(' '))
            val previous=history.zipWithNext().lastOrNull{(u,a)->u.role=="user" && a.role=="assistant" && norm(u.content)==target}
            val verified=fact(target) ?: derive(target)
            if(previous!=null && verified!=null && previous.second.content==format(verified))
                return Result("L2","Recomputed same-session result:\n"+verified.text)
            return Result("L2","No matching reproducible result in this session.")
        }
        derive(q)?.let{return it}
        if(q.startsWith("/hypothesis ")) {
            val p=text.trim().substringAfter(' ').split('|').map{it.trim()}
            if(p.size!=3 || p.any{it.isBlank() || it.length>300}) return Result("L4","Use /hypothesis observation | possible cause | expected test result")
            return Result("L4","UNVERIFIED CANDIDATE\nObservation supplied: "+p[0]+"\nHypothesis: "+p[1]+"\nPrediction: "+p[2]+"\nTest independently; record counterexamples. Do not promote without reproduction, falsification, transfer and regression evidence.")
        }
        return null
    }
    fun format(r:Result)=if(r.level=="L0")r.text else "["+r.level+"] "+r.text
}

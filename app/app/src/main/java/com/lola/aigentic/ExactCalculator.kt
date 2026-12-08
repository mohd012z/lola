package com.lola.aigentic

import java.math.BigDecimal

/** Narrow exact arithmetic route. No eval, scripts or network. */
object ExactCalculator {
    private const val number="[+-]?[0-9]{1,18}(?:\\.[0-9]{1,12})?"
    private val explicit=Regex("""^/calc\s+($number)\s*([+*/×÷−-])\s*($number)\s*$""",RegexOption.IGNORE_CASE)
    private val question=Regex("""^(?:what is|calculate|kira|berapa)\s+($number)\s*([+*/×÷−-])\s*($number)\s*[?=]?\s*$""",RegexOption.IGNORE_CASE)
    fun answer(request:String):String? {
        val input=request.trim()
        val match=explicit.matchEntire(input)?:question.matchEntire(input)
        if(match==null)return if(input.startsWith("/calc "))"Calculator: use /calc 12.5 * 4 (one operation)." else null
        val (x,op,y)=match.destructured
        val a=BigDecimal(x);val b=BigDecimal(y)
        fun plain(v:BigDecimal)=v.stripTrailingZeros().toPlainString()
        if(op in listOf("/","÷")&&b.signum()==0)return "Calculator: division by zero is undefined."
        val value=try{
            when(op){
                "+"->a.add(b)
                "-","−"->a.subtract(b)
                "*","×"->a.multiply(b)
                else->a.divide(b)
            }
        }catch(_:ArithmeticException){
            return "$x $op $y = "+plain(a.divide(b,12,java.math.RoundingMode.HALF_UP))+" (rounded to 12 decimal places; local calculator)"
        }
        return "$x $op $y = "+plain(value)+" (local calculator)"
    }
}

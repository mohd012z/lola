package com.lola.aigentic

import java.math.BigDecimal
import java.math.MathContext
import java.util.Locale

/** Exact, bounded L0 operations. Unrecognised input must reach the model, never a fake answer. */
internal object FastLocal {
    private val greetings = setOf("hi","hello","hey","hai","helo","salam","assalamualaikum","hai apa khabar","apa khabar")
    private val status = setOf("test","test jadi tak","test boleh tak","test jalan tak","lola berfungsi tak","model ready","status model","/status","test daily chat","test chat bubble","test chat assistant","test chat asisstan","test layla","test chat without gguf")
    private val math = Regex("""^(?:kira\s+|calculate\s+)?(-?\d{1,18}(?:\.\d{1,10})?)\s*([+×x*÷/-])\s*(-?\d{1,18}(?:\.\d{1,10})?)$""")
    fun isModelProbe(text:String):Boolean = text.trim().lowercase(Locale.ROOT).trimEnd('?','!','.',' ') in setOf("/model-test","test after load gguf","test chat with gguf")
    fun answer(text: String, observedStatus: () -> String): String? {
        val q = text.trim().lowercase(Locale.ROOT).trimEnd('?','!','.',' ')
        if (q in greetings) return if (q in setOf("hi","hello","hey")) "Hello! How can I help?" else if(q == "assalamualaikum" || q == "salam") "Waalaikumussalam. Apa yang boleh saya bantu?" else "Hai! Apa yang boleh saya bantu?"
        if (q in status) return observedStatus()
        if(q=="/test-local") {
            val checks=listOf(
                "Greeting" to (answer("hi"){""}=="Hello! How can I help?"),
                "Arithmetic" to (answer("125 × 32"){""}=="4000"),
                "L1 seed fact" to (LocalCognition.reproducible("berapa saat dalam satu minit")?.level=="L1"),
                "L3 conversion" to (LocalCognition.reproducible("2 km ke m")?.text?.contains("2000 m")==true),
                "Unknown query fallthrough" to (answer("Explain photosynthesis"){""}==null)
            )
            return "[L0 · local logic self-test]\n"+checks.joinToString("\n"){it.first+": "+if(it.second)"PASS" else "FAIL"}+"\n"+checks.count{it.second}+"/"+checks.size+" checks passed. No GGUF or web calls. This does not test native model execution, SQLite persistence or every cognition level."
        }
        val m = math.matchEntire(q) ?: return null
        val a = BigDecimal(m.groupValues[1])
        val b = BigDecimal(m.groupValues[3])
        val result = when(m.groupValues[2]) {
            "+" -> a.add(b)
            "-" -> a.subtract(b)
            "*","x","×" -> a.multiply(b)
            else -> if (b.signum() == 0) return "Division by zero is undefined / Pembahagian dengan sifar tidak ditakrifkan." else a.divide(b, MathContext.DECIMAL128)
        }
        return result.stripTrailingZeros().toPlainString()
    }
}

package com.lola.aigentic

import java.io.File
import java.util.Locale

/** One optional larger local retry. This is a structural gate, NOT factual verification. */
internal object FrugalChat {
    data class Candidate(val id:String,val params:Long?,val bytes:Long)
    data class Outcome(val text:String,val modelId:String,val attempts:Int,val quality:String)
    private val think=Regex("""<think>[\s\S]*?</think>""",RegexOption.IGNORE_CASE)
    internal fun visible(raw:String):String {
        val text=think.replace(raw,"").trim()
        val open=text.indexOf("<think>",ignoreCase=true)
        return if(open>=0)text.substring(0,open).trim() else text
    }
    internal fun issue(raw:String):String? {
        val text=visible(raw)
        if(text.isBlank())return "empty or reasoning-only output"
        if(text.startsWith("[LOCAL error]",true) || text.startsWith("[AI error]",true))return "error output"
        val lines=text.lines().map{it.trim()}.filter{it.length>=12}
        if(lines.size>=4 && lines.groupingBy{it.lowercase(Locale.ROOT)}.eachCount().values.any{it>=4 && it*2>=lines.size})return "repeated lines"
        val words=text.lowercase(Locale.ROOT).split(Regex("\\s+")).filter{it.isNotBlank()}
        if(words.size>=24 && words.toSet().size<=3)return "repeated tokens"
        return null
    }
    internal fun larger(primary:Candidate, models:List<Candidate>, maxBytes:Long):Candidate? {
        val params=primary.params ?: return null
        return models.filter{it.id!=primary.id && it.params!=null && it.params>params && it.bytes>0 && it.bytes<=maxBytes}
            .sortedWith(compareBy<Candidate>{it.params}.thenBy{it.bytes}.thenBy{it.id}).firstOrNull()
    }
    internal fun execute(primary:Candidate, models:List<Candidate>, maxBytes:Long, cancelled:()->Boolean,
                         infer:(Candidate)->String):Outcome {
        check(!cancelled()){"Request cancelled"}
        val first=infer(primary)
        check(!cancelled()){"Request cancelled"}
        val reason=issue(first)
        if(reason==null)return Outcome(visible(first),primary.id,1,"structural pass; facts unverified")
        val next=larger(primary,models,maxBytes)
        if(next!=null) {
            // Do not retry exceptions (timeout, native incompatibility, cancellation, OOM).
            val second=infer(next)
            check(!cancelled()){"Request cancelled"}
            if(issue(second)==null)return Outcome(visible(second),next.id,2,"structural pass after retry; facts unverified")
            return Outcome("Model output was incomplete or repetitive after two local attempts. Try a narrower question or another instruction GGUF.",next.id,2,"unresolved")
        }
        return Outcome("Model output was incomplete or repetitive ("+reason+"). Try a narrower question or a compatible instruction GGUF.",primary.id,1,"unresolved")
    }
    private fun available(root:File):List<Candidate> = ModelStore(root).listModels().mapNotNull{
        val f=File(it.path)
        if(it.sizeBytes<=0 || !f.isFile || f.length()!=it.sizeBytes)null else Candidate(it.modelId,it.totalParams,it.sizeBytes)
    }
    fun canAnswer(root:File,prompt:String):Boolean {
        val id=ModelRoles.resolve(root,ModelRoles.classify(prompt)) ?: return false
        return available(root).any{it.id==id} && LocalGguf.isAvailable()
    }
    fun answer(root:File,prompt:String,history:List<ChatMessage>,template:String,owner:String,maxBytes:Long,
               cancelled:()->Boolean={false}):String {
        if(FastLocal.isModelProbe(prompt)) return LocalGguf.probe(root,owner,cancelled)
        val role=ModelRoles.classify(prompt)
        val id=ModelRoles.resolve(root,role) ?: error("Select an imported instruction GGUF model")
        val models=available(root)
        val primary=models.firstOrNull{it.id==id} ?: error("Selected GGUF file is missing or incomplete")
        val result=execute(primary,models,maxBytes,cancelled){model->
            LocalGguf.answer(root,prompt,history,template,owner,timeoutSeconds=120,roleOverride=role,
                modelOverride=model.id,cancelled=cancelled,allowEmpty=true)
        }
        val model=models.firstOrNull{it.id==result.modelId}
        val level=if(model?.params==null)"LOCAL" else if(model.params<Envelope.TINY_PARAM_CUTOFF)"L5" else "L6"
        return if(result.quality=="unresolved") "[LOCAL unresolved] "+result.text else
            "["+level+" · "+result.modelId+" · "+result.attempts+" attempt(s)]\n"+result.text
    }
}

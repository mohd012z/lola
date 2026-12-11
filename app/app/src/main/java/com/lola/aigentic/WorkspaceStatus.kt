package com.lola.aigentic

import java.util.Locale

/** Inspect inventory only. No GGUF loading, binary parsing, or inferred source contents. */
internal object WorkspaceStatus {
    fun requested(text:String):Boolean = text.trim().lowercase(Locale.ROOT).trimEnd('?','!','.',' ') in
        setOf("/work-status","test work","test work after load folder gguf","test work with gguf folder","check workspace","semak workspace")
    fun report(paths:List<String>,unavailableFolders:Int):String {
        val source=paths.filter{FastContext.isReadableSourcePath(it)}
        val models=paths.count{it.endsWith(".gguf",true)}
        val docs=paths.count{it.substringAfterLast('.',"").lowercase(Locale.ROOT) in setOf("pdf","png","jpg","jpeg","docx")}
        return "[L0 · workspace inventory; bounded listing]\n"+
            "Entries listed: "+paths.size+"; source candidates: "+source.size+"; GGUF model files: "+models+"; PDF/image/document entries: "+docs+".\n"+
            "Folder access failures: "+unavailableFolders+". Listing does not prove that every file is readable.\n"+
            (if(models>0 && source.isEmpty())"GGUF files are model weights, not source code. Import/select the GGUF under Models; attach Kotlin/Python/MQL/etc. source files for code analysis.\n" else "")+
            (if(source.isNotEmpty())"Source sample: "+source.take(5).joinToString(", ")+"\n" else if(paths.isEmpty())"No entries listed. Check the selected workspace and Android folder permission.\n" else "")+
            "No GGUF inference was executed by this inventory."
    }
}

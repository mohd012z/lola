import com.lola.aigentic.WorkIndexBridge
import java.nio.file.Files
import java.io.File
fun main(){
    val root=Files.createTempDirectory("work-index-test").toFile()
    var failures=0
    fun test(name:String, f:()->Unit){try{f();println("PASS $name")}catch(e:Throwable){failures++;println("FAIL $name: ${e.message}")}}
    fun fixture(id:String,text:String){val dir=File(root,id);dir.mkdirs();File(dir,"a".repeat(64)+".txt").writeText("SOURCE: $id\nPAGE 1\n$text\n")}
    fun await(b:WorkIndexBridge,id:String){val limit=System.nanoTime()+5_000_000_000;while(b.state(id).phase=="INDEXING"&&System.nanoTime()<limit)Thread.sleep(5);check(b.state(id).phase=="READY")}
    try{
        fixture("alpha","alpha private text");fixture("beta","beta private text")
        WorkIndexBridge(root).use{b->
            test("independent Work index"){check(b.rebuild("alpha"));await(b,"alpha");check(b.rebuild("beta"));await(b,"beta");check(b.search("alpha","alpha").contains("Source: alpha"));check(b.search("alpha","beta").contains("No matches"))}
            test("path traversal rejected"){check(runCatching{b.rebuild("../alpha")}.isFailure)}
            b.close()
            test("closed ready index reports CLOSED"){check(b.state("alpha")==WorkIndexBridge.State("CLOSED",0,0)){b.state("alpha").toString()}}
            test("closed unknown Work reports CLOSED"){check(b.state("unknown").phase=="CLOSED")}
            test("closed rejects rebuild and search"){check(!b.rebuild("alpha"));check(b.search("alpha","alpha").contains("Index closed"))}
        }
    }finally{root.deleteRecursively()}
    check(failures==0){"$failures failed"}
}

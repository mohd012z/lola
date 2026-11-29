package com.msa.lola.database

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.msa.lola.chat.ChatBridgeState
import com.msa.lola.chat.LolaChatBridge
import com.msa.lola.chat.LolaSpecialist
import com.msa.lola.engine.RoutingMode
import kotlinx.coroutines.*

private fun <T> database(context: Context, action: (ChatDatabase)->T): T {
    val db=ChatDatabase(context)
    try{return action(db)}finally{db.close()}
}

@Composable
fun DatabasePanel(bridge: LolaChatBridge, enabled: Boolean) {
    val context=LocalContext.current.applicationContext
    val scope=rememberCoroutineScope()
    var visible by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var chats by remember { mutableStateOf<List<ChatDatabase.Chat>>(emptyList()) }
    var active by remember { mutableStateOf<String?>(null) }
    var messages by remember { mutableStateOf<List<ChatDatabase.Message>>(emptyList()) }
    var title by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var group by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var backupMode by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }
    var specialistMenu by remember { mutableStateOf(false) }
    suspend fun refresh(id: String?=active) {
        val rows=withContext(Dispatchers.IO){database(context){it.chats()}}
        val chosen=rows.firstOrNull{it.id==id} ?: rows.firstOrNull()
        chats=rows;active=chosen?.id;title=chosen?.title.orEmpty()
        messages=if(chosen==null) emptyList() else withContext(Dispatchers.IO){database(context){it.messages(chosen.id,50)}}
    }
    fun runTask(block: suspend ()->Unit) {
        if(busy)return
        busy=true;status="Working…"
        job=scope.launch {
            try{block()}catch(e:CancellationException){throw e}catch(e:Exception){status=e.message?.take(180) ?: "Operation failed"}
            finally{busy=false;job=null}
        }
    }
    val restorePicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){ uri ->
        if(uri!=null && visible && !busy) {
            val key=password.toCharArray()
            runTask {
                try {
                    val added=withContext(Dispatchers.IO) {
                        val envelope=context.contentResolver.openInputStream(uri)?.use{TelegramBackup.bounded(it,BackupCipher.MAX_ENVELOPE)} ?: error("Cannot read backup")
                        val plain=BackupCipher.open(envelope,key)
                        try{database(context){it.restore(plain)}}finally{plain.fill(0)}
                    }
                    refresh();status="Restored "+added+" new chats; identical chats skipped"
                } finally{key.fill('\u0000')}
            }
        }
    }
    val exportPicker=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")){ uri ->
        if(uri!=null && visible && !busy) {
            val key=password.toCharArray()
            runTask {
                try {
                    withContext(Dispatchers.IO){
                        val plain=database(context){it.snapshot()}
                        val envelope=try{BackupCipher.seal(plain,key)}finally{plain.fill(0)}
                        context.contentResolver.openOutputStream(uri,"wt")?.use{it.write(envelope)} ?: error("Cannot write backup")
                    }
                    status="Encrypted backup exported"
                }finally{key.fill('\u0000')}
            }
        }
    }
    OutlinedButton(enabled=enabled && !busy,onClick={visible=true;runTask{refresh();status="Local chats ready"}}){Text("Chats / Database")}
    if(visible) {
        fun close(){if(!busy){visible=false;token="";password="";confirm="";backupMode=false;specialistMenu=false}}
        AlertDialog(onDismissRequest={close()},title={Text(if(backupMode)"Telegram database backup" else "Offline conversations")},
            text={
                Column(Modifier.heightIn(max=480.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)){
                    Text(status,style=MaterialTheme.typography.bodySmall)
                    if(backupMode) {
                        Text("Chat text only; imported files, model files and the credential store are excluded. Secrets pasted into chats are included. Telegram uploads are manual. Keep the recovery password separately.")
                        OutlinedTextField(token,{token=it.trim().take(150)},label={Text("Replacement bot token")},visualTransformation=PasswordVisualTransformation(),keyboardOptions=androidx.compose.foundation.text.KeyboardOptions(keyboardType=androidx.compose.ui.text.input.KeyboardType.Password),enabled=!busy && confirm!="upload")
                        OutlinedTextField(group,{group=it.trim().take(24)},label={Text("Negative group ID")},enabled=!busy && confirm!="upload")
                        Text("To discover: send /lola_pair@Loladbbot in Myloladb, then tap Discover.")
                        Row {
                            TextButton(enabled=!busy && confirm!="upload" && token.isNotBlank(),onClick={val t=token;runTask{
                                val ids=withContext(Dispatchers.IO){TelegramBackup(t).discover()}
                                if(ids.size==1){group=ids.single().toString();status="Group found; verify before upload"}
                                else status="No unique matching group. Check pairing command or enter ID manually."
                            }}){Text("Discover")}
                            TextButton(enabled=!busy && confirm!="upload" && token.isNotBlank() && group.toLongOrNull()!=null,onClick={val t=token;val id=group.toLong();runTask{
                                val g=withContext(Dispatchers.IO){TelegramBackup(t).verify(id)}
                                status="Bot and Myloladb verified • forum="+g.forum+" • manage topics="+g.manageTopics
                            }}){Text("Verify")}
                        }
                        OutlinedTextField(password,{password=it.take(256)},label={Text("Recovery password (16+ characters)")},visualTransformation=PasswordVisualTransformation(),keyboardOptions=androidx.compose.foundation.text.KeyboardOptions(keyboardType=androidx.compose.ui.text.input.KeyboardType.Password),enabled=!busy && confirm!="upload")
                        TextButton(enabled=!busy && confirm!="upload" && password.length>=16,onClick={exportPicker.launch("lola-backup.lolabk")}){Text("Export encrypted backup")}
                        TextButton(enabled=!busy && confirm!="upload" && password.length>=16,onClick={restorePicker.launch(arrayOf("*/*"))}){Text("Restore downloaded backup")}
                        Button(enabled=!busy && confirm!="upload" && password.length>=16 && token.isNotBlank() && group.toLongOrNull()!=null,onClick={confirm="upload"}){Text("Back up to Myloladb")}
                        if(confirm=="upload") {
                            Text("Upload all saved chat text as one encrypted document to Myloladb ($group)? No automatic retries. If interrupted, check the group before retrying.")
                            Row{
                                TextButton(onClick={confirm=""}){Text("Cancel")}
                                Button(onClick={
                                    confirm="";val t=token;val id=group.toLong();val key=password.toCharArray()
                                    runTask{
                                        try {
                                            val receipt=withContext(Dispatchers.IO){
                                                val plain=database(context){it.snapshot()}
                                                val encrypted=try{BackupCipher.seal(plain,key)}finally{plain.fill(0)}
                                                TelegramBackup(t).upload(id,encrypted)
                                            }
                                            status="Backup acknowledged; Telegram message "+receipt.messageId
                                        }finally{key.fill('\u0000')}
                                    }
                                }){Text("Confirm upload")}
                            }
                        }
                    }else {
                        Row{
                            Button(enabled=!busy,onClick={confirm="";text="";runTask{val id=withContext(Dispatchers.IO){database(context){it.create("New chat")}};refresh(id);status="New chat"}}){Text("New chat")}
                            TextButton(enabled=!busy,onClick={backupMode=true;confirm=""}){Text("Backup")}
                        }
                        Text("Select a chat • local inference only")
                        for(chat in chats) {
                            TextButton(enabled=!busy,onClick={confirm="";text="";runTask{refresh(chat.id);status="Chat opened"}}){Text((if(chat.id==active)"● " else "")+chat.title)}
                        }
                        if(active!=null) {
                            OutlinedTextField(title,{title=it.take(120)},label={Text("Chat title")},enabled=!busy)
                            Row{
                                TextButton(enabled=!busy && confirm!="delete" && title.isNotBlank(),onClick={val id=active!!;val name=title;runTask{withContext(Dispatchers.IO){database(context){it.rename(id,name)}};refresh(id);status="Renamed"}}){Text("Rename")}
                                TextButton(enabled=!busy,onClick={confirm="delete"}){Text("Delete")}
                            }
                            if(confirm=="delete"){
                                Text("Delete this local conversation? Existing remote backups are unaffected.")
                                Row{
                                    TextButton(onClick={confirm=""}){Text("Cancel")}
                                    Button(onClick={confirm="";val id=active!!;runTask{withContext(Dispatchers.IO){database(context){it.deleteChat(id)}};refresh(null);status="Deleted"}}){Text("Confirm delete")}
                                }
                            }
                            SelectionContainer{Column{messages.forEach{Text(it.role.uppercase()+": "+it.text)}}}
                            Box {
                                TextButton(enabled=!busy && confirm!="delete",onClick={specialistMenu=true}){Text("Local specialist")}
                                DropdownMenu(expanded=specialistMenu,onDismissRequest={specialistMenu=false}){
                                    LolaSpecialist.entries.forEach{role->
                                        DropdownMenuItem(text={Text(role.title)},onClick={specialistMenu=false;text=role.command})
                                    }
                                }
                            }
                            OutlinedTextField(text,{text=it.take(4000)},label={Text("Message to local AI")},enabled=!busy)
                            Button(enabled=!busy && confirm!="delete" && text.isNotBlank(),onClick={
                                val id=active!!
                                val decision=PersistentChatPolicy.prepare(text)
                                if(decision is PersistentChatPolicy.Decision.Help) status=decision.message
                                else if(decision is PersistentChatPolicy.Decision.Ready) runTask {
                                    val previous=withContext(Dispatchers.IO){database(context){
                                        val history=it.messages(id,8);it.append(id,"user",decision.storedText);history
                                    }}
                                    text="";refresh(id)
                                    val answer=bridge.submit(ChatDatabase.context(previous,decision.modelText),RoutingMode.LOCAL_ONLY)
                                    if(answer is ChatBridgeState.Ready && answer.local && answer.response.answer.lead.isNotBlank()){
                                        withContext(Dispatchers.IO){database(context){it.append(id,"assistant",answer.response.answer.lead.take(12000))}}
                                        refresh(id);status="Local response saved (unverified AI output)"
                                    } else status="Local AI unavailable; your message is saved"
                                }
                            }){Text("Send offline")}
                        }
                    }
                }
            },confirmButton={TextButton(enabled=!busy,onClick={if(backupMode){backupMode=false;confirm="";token="";password=""}else close()}){Text(if(backupMode)"Back" else "Close")}},
            dismissButton={if(busy && !backupMode)TextButton(onClick={bridge.stopCurrent();job?.cancel()}){Text("Stop")}})
    }
}

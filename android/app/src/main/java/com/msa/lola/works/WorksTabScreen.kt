package com.msa.lola.works

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.msa.lola.chat.AndroidMlKitDocumentOcr
import com.msa.lola.chat.AndroidPdfDocumentText
import com.msa.lola.chat.AndroidPdfPageRenderer
import com.msa.lola.chat.OfflineDocumentReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The v2 "Works" tab (Anam: "how to import any document in folder?" + the old
 * LOLA Aigentic bottom-nav shell). Import a FOLDER (SAF OpenTree) and every
 * readable document in it — PDF (incl. scanned pages), images, txt/md/csv,
 * office docs — is read OFF-DEVICE (zero network) and indexed. "Ask about
 * these documents" hands the corpus to the chat tab so a question answers
 * about the imported folder.
 */
@Composable
fun WorksTabScreen(onAskAboutDocs: (DocumentWorks.Corpus) -> Unit) {
    val works = remember { DocumentWorks() }
    var corpus by remember { mutableStateOf<DocumentWorks.Corpus?>(null) }
    var status by remember { mutableStateOf("Pick a folder — every document in it is read offline (PDF, scanned pages, images, text, office).") }
    var busy by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val openTree = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        context.contentResolver.takePersistableUriPermission(
            uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
        )
        scope.launch {
            busy = true
            status = "Reading documents offline…"
            try {
                val dest = java.io.File(context.filesDir, "works_import")
                if (dest.exists()) dest.deleteRecursively()
                val copied = withContext(Dispatchers.IO) { works.copyTreeToDir(context, uri, dest) }
                val reader = OfflineDocumentReader(AndroidPdfDocumentText(), AndroidMlKitDocumentOcr(), AndroidPdfPageRenderer())
                val result = withContext(Dispatchers.IO) { works.importTree(dest, reader) }
                corpus = result
                status = "Imported $copied files from the folder. " + result.summary
            } catch (e: Exception) {
                status = "Import failed: ${e.javaClass.simpleName}"
            } finally {
                busy = false
            }
        }
    }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Works", style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { corpus = null; status = "Import cleared." }, enabled = corpus != null) {
                Text("Clear")
            }
        }
        Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

        OutlinedButton(onClick = { openTree.launch(null) }, enabled = !busy) {
            Text(if (busy) "Reading…" else "Import a folder")
        }

        corpus?.let { c ->
            Button(onClick = { onAskAboutDocs(c) }, enabled = c.readCount > 0) {
                Text("Ask about these documents")
            }
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                c.docs.forEach { d ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            if (d.ok) "• ${d.name}" else "○ ${d.name}",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (d.ok) MaterialTheme.colorScheme.onSurface
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            if (d.ok) "${d.chars} chars" else d.detail,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (d.ok) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }
}

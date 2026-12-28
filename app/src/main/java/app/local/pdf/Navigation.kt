package app.local.pdf

import androidx.compose.ui.res.stringResource

import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

internal val panelNames = listOf(R.string.outline, R.string.links, R.string.attachments, R.string.marks, R.string.notes)

@Composable
internal fun Navigation(doc: PdfSession, panel: Int, page: Int, uri: Uri, library: Library, close: () -> Unit, go: (Int) -> Unit) {
    val uiRes=androidx.compose.ui.platform.LocalResources.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var rows by remember { mutableStateOf<List<Pair<Int, String>>?>(null) }
    var payload by remember { mutableStateOf<ByteArray?>(null) }
    var selected by rememberSaveable { mutableIntStateOf(-1) }
    var external by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun inform(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { target ->
        if (target == null) payload=null else scope.launch {
            busy = true
            try {
                val data = payload ?: requireNotNull(doc.attachment(selected))
                withContext(Dispatchers.IO) {
                    saveAttachment(context.contentResolver,target,uri,data)
                }
                inform(uiRes.getString(R.string.attach_done))
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { inform(uiRes.getString(R.string.attach_error)) }
            finally { payload=null; busy = false }
        }
    }
    suspend fun bookmarks() = library.marks(uri).map { it to uiRes.getString(R.string.page_no, it + 1) }
    LaunchedEffect(doc, panel, page) {
        rows = when(panel) {
            3 -> bookmarks()
            1 -> doc.navigation(panel,page).map { (n,label) ->
                n to if(n>=0) uiRes.getString(R.string.page_no,n+1) else label
            }
            else -> doc.navigation(panel, page)
        }
    }
    AlertDialog(onDismissRequest = { if (!busy) close() },
        title = { Text(stringResource(panelNames[panel])) },
        text = {
            Column {
                if (panel == 3 && rows != null) {
                    val exists = rows.orEmpty().any { it.first == page }
                    TextButton({ scope.launch {
                        try {
                            library.mark(uri, page, !exists)
                            rows = bookmarks()
                        } catch (_: android.database.SQLException) { inform(uiRes.getString(R.string.mark_error)) }
                    } }) { Text(if (exists) uiRes.getString(R.string.remove_mark) else uiRes.getString(R.string.add_mark)) }
                }
                if (panel == 2) Text(uiRes.getString(R.string.attach_hint))
                if (rows == null || busy) LinearProgressIndicator()
                if (rows?.isEmpty() == true) Text(uiRes.getString(R.string.empty_items))
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(rows.orEmpty()) { (target, label) ->
                        TextButton({
                            when {
                                panel == 2 -> {
                                    selected = target
                                    busy=true
                                    scope.launch {
                                        try {
                                            payload=requireNotNull(doc.attachment(target))
                                            export.launch(label.substringAfterLast('/').substringAfterLast('\\').take(120).ifBlank { "attachment" })
                                        } catch (e:CancellationException) {throw e}
                                        catch (_:Exception) { payload=null; inform(uiRes.getString(R.string.attach_error)) }
                                        finally {busy=false}
                                    }
                                }
                                target >= 0 -> go(target)
                                else -> external = label
                            }
                        }, enabled = !busy) { Text(label.ifEmpty { uiRes.getString(R.string.untitled) }) }
                    }
                }
            }
        }, confirmButton = { TextButton(close, enabled = !busy) { Text(stringResource(R.string.close)) } })
    external?.let { url ->
        AlertDialog(onDismissRequest = { external = null }, title = { Text(uiRes.getString(R.string.browser_q)) },
            text = { Text(url) }, confirmButton = { TextButton({
                val uri = url.toUri()
                if (!uri.host.isNullOrEmpty() && uri.scheme in listOf("https", "http")) {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)) }
                        .onFailure { inform(uiRes.getString(R.string.no_browser)) }
                } else inform(uiRes.getString(R.string.bad_link))
                external = null
            }) { Text(stringResource(R.string.open)) } }, dismissButton = { TextButton({ external = null }) { Text(stringResource(R.string.cancel)) } })
    }
}


internal fun saveAttachment(resolver:android.content.ContentResolver,dest:Uri,source:Uri,data:ByteArray){
    require(data.size<=16*1024*1024)
    resolver.requireSeparateOutput(source,dest)
    requireNotNull(resolver.openOutputStream(dest,"wt")).use { it.write(data) }
}

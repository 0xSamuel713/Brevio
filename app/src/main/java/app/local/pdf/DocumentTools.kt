package app.local.pdf

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

private fun JSONArray.rows() = List(length()) { getJSONObject(it) }

internal fun problem(uiRes: android.content.res.Resources, e: Exception) = when (e.message) {
    "identity" -> uiRes.getString(R.string.wrong_doc)
    "protected", "locked" -> uiRes.getString(R.string.locked_doc)
    "limit" -> uiRes.getString(R.string.struct_limit)
    "changed" -> uiRes.getString(R.string.changed_doc)
    "replies" -> uiRes.getString(R.string.has_replies)
    "recover" -> uiRes.getString(R.string.rollback_failed)
    "unsupported" -> uiRes.getString(R.string.unsupported_pdf)
    else -> uiRes.getString(R.string.action_error)
}

@Composable
internal fun CommitDialog(doc: PdfSession, entry: Entry, page: Int, marks: List<Mark>,
                          action: JSONObject?, saved: (Uri)->Unit, cancel: ()->Unit) {
    val uiRes=androidx.compose.ui.platform.LocalResources.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var original by remember { mutableStateOf(false) }
    fun commit(uri: Uri) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                doc.commit(context,entry.uri,uri,action,page,marks)
                saved(uri)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = problem(uiRes,e) }
            finally { busy = false }
        }
    }
    val copy = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) {
        if (it != null && it != entry.uri) commit(it)
    }
    AlertDialog(onDismissRequest = { if (!busy) cancel() }, title = {
        Text(if (original) uiRes.getString(R.string.overwrite_q) else uiRes.getString(R.string.save_edits))
    }, text = {
        Column {
            Text(entry.name)
            if (action?.optString("op") == "merge") Text(uiRes.getString(R.string.merge_note))
            if (original) Text(uiRes.getString(R.string.overwrite_warn))
            else Text(uiRes.getString(R.string.save_hint))
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (error.isNotEmpty()) Text(error,color = MaterialTheme.colorScheme.error)
            if (!original) TextButton({ original = true; error = "" }, enabled = !busy) { Text(uiRes.getString(R.string.write_src)) }
        }
    }, confirmButton = {
        TextButton({
            if (original) commit(entry.uri) else copy.launch(entry.name.substringBeforeLast('.')+"-edited.pdf")
        }, enabled = !busy) { Text(if (original) uiRes.getString(R.string.overwrite_ok) else stringResource(R.string.save_copy)) }
    }, dismissButton = { TextButton({ if (original) { original = false; error = "" } else cancel() },
        enabled = !busy) { Text(stringResource(R.string.cancel)) } })
}

@Composable
internal fun DocumentTools(doc: PdfSession, entry: Entry, layerMode: Boolean, saved: (Uri)->Unit,
                           go: (Int)->Unit, close: ()->Unit) {
    val uiRes=androidx.compose.ui.platform.LocalResources.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var rows by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var busy by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var choice by remember { mutableStateOf<JSONObject?>(null) }
    var action by remember { mutableStateOf<JSONObject?>(null) }
    var visibility by remember { mutableStateOf<Map<String,Boolean>>(emptyMap()) }
    var mode by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    LaunchedEffect(doc,layerMode) {
        try {
            rows = withContext(Dispatchers.Default) {
                if (layerMode) JSONArray(doc.inspect("layers")).rows()
                else JSONObject(doc.inspect("comments")).getJSONArray("items").rows()
            }
            if (layerMode) visibility = rows.associate {
                val id = it.getString("id")
                id to doc.layers.optBoolean(id, it.getBoolean("visible"))
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = problem(uiRes,e) }
        finally { busy = false }
    }
    fun preview(states: JSONObject) {
        busy = true
        scope.launch {
            try { doc.preview(ctx,states); close() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = problem(uiRes,e) }
            finally { busy = false }
        }
    }
    val output = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            busy = true
            try {
                withContext(Dispatchers.IO) {
                    ctx.contentResolver.requireSeparateOutput(entry.uri,uri)
                    val data = doc.inspect("comments").toByteArray()
                    requireNotNull(ctx.contentResolver.openOutputStream(uri,"wt")).use { it.write(data) }
                }
                Toast.makeText(ctx,uiRes.getString(R.string.exported_notes),Toast.LENGTH_SHORT).show()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = problem(uiRes,e) }
            finally { busy = false }
        }
    }
    val input = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            try {
                action = withContext(Dispatchers.IO) {
                    val data = requireNotNull(ctx.contentResolver.openInputStream(uri)).use { it.readNBytes(8000001) }
                    require(data.size<=8000000) { "limit" }
                    val parsed = JSONObject(data.decodeToString())
                    require(parsed.getInt("version")==1 && parsed.getJSONArray("items").length()<=20000)
                    JSONObject().put("op","merge").put("data",parsed)
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = problem(uiRes,e) }
            finally { busy = false }
        }
    }
    AlertDialog(onDismissRequest = { if (!busy) close() }, title = {
        Text(if (layerMode) uiRes.getString(R.string.layers) else uiRes.getString(R.string.sync_notes))
    }, text = {
        Column {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
            if (!layerMode) {
                Text(uiRes.getString(R.string.sync_warn), style = MaterialTheme.typography.bodySmall)
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    TextButton({ output.launch("annotations.json") }, enabled = !busy && rows.isNotEmpty()) { Text(uiRes.getString(R.string.out_notes)) }
                    TextButton({ input.launch(arrayOf("application/json","text/plain")) },enabled = !busy) { Text(uiRes.getString(R.string.in_notes)) }
                }
            }
            if (rows.isEmpty() && !busy && error.isEmpty()) Text(uiRes.getString(R.string.empty_items))
            LazyColumn(Modifier.heightIn(max = 400.dp)) {
                items(rows) { row ->
                    if (layerMode) {
                        val id = row.getString("id")
                        Row {
                            Checkbox(visibility[id] == true, { visibility = visibility + (id to it) },
                                enabled = !busy && !row.optBoolean("locked"))
                            Text(row.getString("label").ifBlank { id }, Modifier.padding(top=12.dp))
                        }
                    } else {
                        val page = row.getInt("page")
                        val prefix = if (row.isNull("parent")) "" else "↳ "
                        TextButton({ choice = row; mode = "" },enabled = !busy) {
                            Text("$prefix${page+1} · ${row.getString("kind")}  ${row.optString("text").take(200)}")
                        }
                    }
                }
            }
            if (layerMode && rows.isNotEmpty()) TextButton({ preview(JSONObject()) },enabled = !busy) { Text(uiRes.getString(R.string.restore_layers)) }
        }
    }, confirmButton = {
        if (layerMode && rows.isNotEmpty()) TextButton({ preview(JSONObject(visibility)) },enabled = !busy) { Text(uiRes.getString(R.string.apply_now)) }
    }, dismissButton = { TextButton(close,enabled = !busy) { Text(stringResource(R.string.close)) } })
    choice?.let { row ->
        AlertDialog(onDismissRequest = { choice = null }, title = {
            Text(when(mode) { "edit" -> uiRes.getString(R.string.edit_note); "reply" -> uiRes.getString(R.string.reply_note); "delete" -> uiRes.getString(R.string.delete_q); else -> uiRes.getString(R.string.details_note) })
        }, text = {
            LazyColumn {
                item { Text(row.optString("text").ifBlank { row.getString("kind") }) }
                if (mode.isEmpty()) {
                    item { TextButton({ go(row.getInt("page")) }) { Text(uiRes.getString(R.string.go_page)) } }
                    if (!row.optBoolean("locked")) {
                        item { TextButton({ mode = "reply"; text = "" }) { Text(uiRes.getString(R.string.reply_now)) } }
                        item { TextButton({ mode = "edit"; text = row.optString("text") }) { Text(uiRes.getString(R.string.edit_note)) } }
                        item { TextButton({ mode = "delete" }) { Text(uiRes.getString(R.string.remove_note)) } }
                    }
                } else if (mode != "delete") {
                    item { OutlinedTextField(text, { text = it.take(4000) },maxLines = 6) }
                }
            }
        }, confirmButton = {
            if (mode.isNotEmpty()) TextButton({
                action = JSONObject().put("op",mode).put("key",row.getString("key")).put("page",row.getInt("page"))
                    .put("old",row.getString("text")).put("text",text)
                choice = null
            }, enabled = text.isNotBlank() || mode == "delete") { Text(uiRes.getString(R.string.proceed)) }
        }, dismissButton = { TextButton({ choice = null }) { Text(stringResource(R.string.cancel)) } })
    }
    action?.let { request ->
        CommitDialog(doc,entry,0,emptyList(),request,{ saved(it); close() },{ action = null })
    }
}

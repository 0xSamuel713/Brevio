package app.local.pdf

import androidx.compose.ui.res.stringResource

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

// Explicit portable snapshots. A file provider handles remote authentication and transport.
@Composable
internal fun Transfer(entry: Entry, page: Int, count: Int, library: Library, go: (Int) -> Unit, close: () -> Unit) {
    val uiRes=androidx.compose.ui.platform.LocalResources.current
    val context = LocalContext.current
    val resolver = context.contentResolver
    val scope = rememberCoroutineScope()
    var position by remember { mutableStateOf(true) }
    var bookmarks by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    fun runTask(task: suspend () -> Unit) {
        busy = true
        scope.launch {
            try {
                task()
                Toast.makeText(context, uiRes.getString(R.string.record_done), Toast.LENGTH_SHORT).show()
                close()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { message = uiRes.getString(R.string.record_error) }
            finally { busy = false }
        }
    }
    val pdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null && uri != entry.uri) runTask {
            withContext(Dispatchers.IO) {
                copyCompletePdf(resolver,entry.uri,uri)
            }
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) runTask {
            withContext(Dispatchers.IO) {
                saveReading(resolver,entry,uri,library,count,position,bookmarks,page)
            }
        }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) runTask {
            val next = withContext(Dispatchers.IO) {
                restoreReading(resolver,entry,uri,library,count,position,bookmarks)
            }
            if (next != null) go(next)
        }
    }
    AlertDialog(onDismissRequest = { if (!busy) close() }, title = { Text(stringResource(R.string.cloud)) },
        text = {
            Column {
                Text(uiRes.getString(R.string.cloud_hint))
                TextButton({ pdf.launch(entry.name) }, enabled = !busy) { Text(uiRes.getString(R.string.export_full)) }
                HorizontalDivider()
                Text(uiRes.getString(R.string.record_hint))
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    FilterChip(position, { position = !position }, { Text(stringResource(R.string.position)) }, enabled = !busy)
                    FilterChip(bookmarks, { bookmarks = !bookmarks }, { Text(stringResource(R.string.bookmarks)) }, enabled = !busy)
                }
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    TextButton({ export.launch("reading.json") }, enabled = !busy && (position || bookmarks)) { Text(uiRes.getString(R.string.out_reading)) }
                    TextButton({ import.launch(arrayOf("application/json", "text/plain")) },
                        enabled = !busy && (position || bookmarks)) { Text(uiRes.getString(R.string.in_reading)) }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (message.isNotEmpty()) Text(message)
            }
        }, confirmButton = { TextButton(close, enabled = !busy) { Text(stringResource(R.string.close)) } })
}

internal fun fingerprint(resolver:android.content.ContentResolver, uri:Uri):String {
        val hash=java.security.MessageDigest.getInstance("SHA-256")
        requireNotNull(resolver.openInputStream(uri)).use { input ->
            val buffer=ByteArray(65536)
            while(true) {
                val n=input.read(buffer)
                if(n<0) break
                hash.update(buffer,0,n)
            }
        }
        return android.util.Base64.encodeToString(hash.digest(),android.util.Base64.NO_WRAP)
    }


internal suspend fun saveReading(resolver:android.content.ContentResolver,entry:Entry,uri:Uri,library:Library,count:Int,position:Boolean,bookmarks:Boolean, page:Int) {
    resolver.requireSeparateOutput(entry.uri,uri)
    val json = JSONObject().put("version", 2).put("pages", count).put("sha256",fingerprint(resolver,entry.uri))
    if (position) json.put("page", page)
    if (bookmarks) json.put("marks", JSONArray(library.marks(entry.uri)))
    requireNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(json.toString().toByteArray()) }
}

internal suspend fun restoreReading(resolver:android.content.ContentResolver,entry:Entry,uri:Uri,library:Library,count:Int,position:Boolean,bookmarks:Boolean):Int? {
    require(uri!=entry.uri)
    val data = requireNotNull(resolver.openInputStream(uri)).use { it.readNBytes(1048577) }
    require(data.size <= 1048576)
    val json = JSONObject(data.decodeToString())
    require(json.getInt("pages") == count)
    when(json.getInt("version")) {
        2 -> require(json.getString("sha256")==fingerprint(resolver,entry.uri))
        1 -> {
            val bytes=json.getLong("bytes")
            require(entry.bytes<0 || bytes<0 || bytes==entry.bytes)
        }
        else -> error("version")
    }
    val p = if (position && json.has("page")) json.getInt("page") else null
    require(p == null || p in 0 until count)
    val marks = if (bookmarks) json.optJSONArray("marks") else null
    require(p != null || marks != null)
    if (marks != null) {
        require(marks.length() <= 50000)
        val pages = List(marks.length()) { marks.getInt(it).also { v -> require(v in 0 until count) } }
        library.mergeMarks(entry.uri, pages)
    }
    return p
}

internal fun copyCompletePdf(resolver:android.content.ContentResolver,source:Uri,dest:Uri){
    resolver.requireSeparateOutput(source,dest)
    val expected=runCatching {resolver.query(source,arrayOf(android.provider.OpenableColumns.SIZE),null,null,null)?.use { if(it.moveToFirst() && !it.isNull(0)) it.getLong(0) else -1L }}.getOrNull() ?: -1L
    requireNotNull(resolver.openInputStream(source)).use { input ->
        requireNotNull(resolver.openOutputStream(dest,"wt")).use { output ->
            val n=input.copyTo(output)
            check(n>0 && (expected<0 || expected==n))
        }
    }
}

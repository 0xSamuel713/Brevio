package app.local.pdf

import androidx.compose.ui.res.stringResource

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract as DC
import android.provider.DocumentsContract.Document as D
import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.util.Locale

internal data class Node(val uri: Uri, val name: String, val dir: Boolean, val size: Long,
                        val modified: Long, val flags: Int, val parent:Uri, val created:Long)
internal fun root(tree: Uri) = DC.buildDocumentUriUsingTree(tree, DC.getTreeDocumentId(tree))

internal suspend fun children(resolver: ContentResolver, folder: Uri) = withContext(Dispatchers.IO) {
    val listing = DC.buildChildDocumentsUriUsingTree(folder, DC.getDocumentId(folder))
    requireNotNull(resolver.query(listing, null, null, null, null)).use { cursor ->
        val id=cursor.getColumnIndexOrThrow(D.COLUMN_DOCUMENT_ID)
        val label=cursor.getColumnIndexOrThrow(D.COLUMN_DISPLAY_NAME)
        val mime=cursor.getColumnIndexOrThrow(D.COLUMN_MIME_TYPE)
        fun number(key:String)=cursor.getColumnIndex(key).let { if(it<0 || cursor.isNull(it)) -1L else cursor.getLong(it) }
        buildList {
            while (cursor.moveToNext()) {
                ensureActive()
                val name = cursor.getString(label) ?: continue
                val dir = cursor.getString(mime) == D.MIME_TYPE_DIR
                if (dir || cursor.getString(mime) == "application/pdf" || name.endsWith(".pdf", true)) {
                    val created = maxOf(number("date_created"),number("creation_time"),number("created"))
                    add(Node(DC.buildDocumentUriUsingTree(folder, cursor.getString(id)), name, dir,
                        number(D.COLUMN_SIZE),number(D.COLUMN_LAST_MODIFIED),number(D.COLUMN_FLAGS).coerceAtLeast(0).toInt(),
                        folder, creationMillis(created)))
                }
            }
        }.sortedWith(compareBy<Node> { !it.dir }.thenBy { it.name.lowercase() })
    }
}

@Composable
internal fun Folder(tree: Uri, library: Library, open: (Uri) -> Unit, exit: () -> Unit) {
    val uiRes=androidx.compose.ui.platform.LocalResources.current
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var trail by remember { mutableStateOf(listOf(root(tree))) }
    val folder = trail.last()
    var listing by remember(folder) { mutableStateOf<List<Node>?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var recursive by remember(folder) { mutableStateOf(false) }
    var sort by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var selected by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<Uri?>(null) }
    var action by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    fun back() {
        if (busy) return
        if (trail.size == 1) exit() else trail = trail.dropLast(1)
        query = ""
    }
    BackHandler { back() }
    LaunchedEffect(folder, revision,recursive) {
        listing=null
        try {
            if (!recursive) listing = children(resolver, folder)
            else {
                val (documents,limited)=scanFolder(resolver,folder)
                listing=documents
                if(limited) message=uiRes.getString(R.string.scan_limit)
            }
        }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { message = uiRes.getString(R.string.reauthorize); listing = emptyList() }
    }
    fun perform(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = ""
        scope.launch {
            try { withContext(Dispatchers.IO) { block() }; message = uiRes.getString(R.string.folder_done) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { message = uiRes.getString(R.string.folder_error) }
            finally { busy = false; selected = null; revision++ }
        }
    }
    val target = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { dest ->
        val node = listing?.find { it.uri == selected }
        val op = action
        if (dest != null && node != null) perform {
            transferFile(resolver,library,node,dest,op)
        }
        action = ""
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton({ back() }, enabled = !busy) { Text(stringResource(R.string.back)) }
            Text(DC.getDocumentId(folder).substringAfterLast('/'), maxLines = 1)
        }
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(uiRes.getString(R.string.find_folder)) })
        Row {
            FilterChip(recursive,{ recursive=!recursive; message="" },{Text(uiRes.getString(R.string.scan_sub))},enabled=!busy)
            TextButton({sort=(sort+1)%3}) { Text(listOf(uiRes.getString(R.string.by_name),uiRes.getString(R.string.by_date),uiRes.getString(R.string.by_size))[sort]) }
        }
        if (message.isNotEmpty()) Text(message, Modifier.padding(8.dp))
        if (listing == null || busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (listing?.isEmpty() == true) Text(uiRes.getString(R.string.folder_empty))
        val visible=remember(listing,query,sort) {
            sortedFolder(listing.orEmpty(),query,sort)
        }
        LazyColumn {
            items(visible) { node ->
                Row(Modifier.fillMaxWidth().clickable(enabled = !busy) {
                    if (node.dir) { trail = trail + node.uri; query = ""; message = "" } else {
                        runCatching { resolver.takePersistableUriPermission(tree,android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
                            .recoverCatching {resolver.takePersistableUriPermission(tree,android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)}
                        open(node.uri)
                    }
                }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (node.dir) "📁 "+node.name else node.name)
                        val date = if (node.modified > 0) DateFormat.format("yyyy-MM-dd HH:mm", node.modified) else ""
                        val size = if (node.dir || node.size < 0) "" else fileSize(node.size)
                        if (node.created>0) Text(uiRes.getString(R.string.created_on)+" "+DateFormat.format("yyyy-MM-dd HH:mm",node.created), style=MaterialTheme.typography.bodySmall)
                        Text((if (date.isNotEmpty()) uiRes.getString(R.string.modified_on)+" " else "")+"$date  $size", style = MaterialTheme.typography.bodySmall)
                    }
                    if (!node.dir) Box {
                        TextButton({ selected = node.uri; action = "menu"; name = node.name }, enabled = !busy) { Text(stringResource(R.string.more)) }
                        DropdownMenu(selected == node.uri && action == "menu", { action = "" }) {
                            DropdownMenuItem({ Text(uiRes.getString(R.string.copy_file)) }, { action = "copy"; target.launch(null) })
                            if (node.flags and D.FLAG_SUPPORTS_MOVE != 0)
                                DropdownMenuItem({ Text(uiRes.getString(R.string.move_file)) }, { action = "move"; target.launch(null) })
                            if (node.flags and D.FLAG_SUPPORTS_RENAME != 0)
                                DropdownMenuItem({ Text(stringResource(R.string.rename)) }, { action = "rename" })
                            if (node.flags and D.FLAG_SUPPORTS_DELETE != 0)
                                DropdownMenuItem({ Text(stringResource(R.string.delete)) }, { action = "delete" })
                        }
                    }
                }
            }
        }
    }
    if (action == "delete" || action == "rename") {
        val op = action
        val uri = selected ?: return
        AlertDialog(onDismissRequest = { action = "" }, title = { Text(stringResource(if(op=="delete") R.string.delete else R.string.rename)) },
            text = {
                if (op == "delete") Text(uiRes.getString(R.string.delete_src, name))
                else OutlinedTextField(name, { name = it }, singleLine = true, label = { Text(uiRes.getString(R.string.new_name)) })
            },
            confirmButton = { TextButton({
                val newName = name.trim()
                action = ""
                perform {
                    editFile(resolver,library,uri,op,newName)
                }
            }, enabled = op == "delete" || (name.trim().endsWith(".pdf", true) && '/' !in name)) { Text(stringResource(if(op=="delete") R.string.delete else R.string.rename)) } },
            dismissButton = { TextButton({ action = "" }) { Text(stringResource(R.string.cancel)) } })
    }
}

internal suspend fun transferFile(resolver:ContentResolver,library:Library,node:Node,dest:Uri,op:String) {
    require(op=="move" || op=="copy")
            val parent = root(dest)
            if (op == "move") {
                require(node.uri.authority == dest.authority)
                val result = requireNotNull(DC.moveDocument(resolver, node.uri, node.parent, parent))
                val relocated=DC.buildDocumentUriUsingTree(dest, DC.getDocumentId(result))
                runCatching { resolver.takePersistableUriPermission(dest,android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
                library.relocate(node.uri, relocated, node.name)
            } else if (op == "copy") {
                val out = requireNotNull(DC.createDocument(resolver, parent, "application/pdf", node.name))
                resolver.requireSeparateOutput(node.uri,out)
                try {
                    requireNotNull(resolver.openInputStream(node.uri)).use { src ->
                        requireNotNull(resolver.openOutputStream(out, "w")).use { sink ->
                            val written = src.copyTo(sink)
                            check(node.size < 0 || written == node.size)
                        }
                    }
                } catch (e: Exception) {
                    runCatching { DC.deleteDocument(resolver, out) }
                    throw e
                }
            }
}
internal suspend fun editFile(resolver:ContentResolver,library:Library,uri:Uri,op:String,newName:String) {
    require(op=="delete" || (op=="rename" && newName.endsWith(".pdf",true) && '/' !in newName))
                    if (op == "delete") {
                        check(DC.deleteDocument(resolver, uri))
                        library.relocate(uri, null, "")
                    } else {
                        val next = requireNotNull(DC.renameDocument(resolver, uri, newName))
                        library.relocate(uri, next, newName)
                    }
}

internal fun creationMillis(value:Long)=when {
    value<=0 -> -1L
    value<10000000000L -> value*1000
    else -> value
}
internal fun sortedFolder(nodes:List<Node>,query:String,sort:Int):List<Node> {
    val filtered=nodes.filter{it.name.contains(query,true)}
    val order=compareBy<Node>{!it.dir}.thenByDescending {
        when (sort) {1->it.modified; 2->it.size; else->0L}
    }.thenBy{it.name.lowercase()}.thenBy{it.uri.toString()}
    return filtered.sortedWith(order)
}
internal suspend fun scanFolder(resolver:ContentResolver,folder:Uri) = withContext(Dispatchers.IO) {
    val queue=ArrayDeque<Uri>()
    val visited=mutableSetOf<Uri>()
    val found=linkedMapOf<Uri,Node>()
    queue.add(folder)
    var limited=false
    scan@ while(queue.isNotEmpty()){
        ensureActive()
        val next=queue.removeFirst()
        if (!visited.add(next)) continue
        if (visited.size>2000){limited=true; break}
        for(child in children(resolver,next)){
            if(child.dir){
                if(queue.size<2000) queue.add(child.uri) else limited=true
            } else {
                if(found.size>=20000){limited=true;break@scan}
                found[child.uri]=child
            }
        }
    }
    found.values.toList() to limited
}

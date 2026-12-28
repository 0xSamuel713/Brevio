package app.local.pdf

import androidx.compose.ui.res.stringResource

import androidx.core.net.toUri
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

internal fun fileSize(bytes:Long):String = when {
    bytes<0 -> ""
    bytes<1000 -> "$bytes B"
    bytes<1000000 -> String.format(Locale.ROOT,"%.2f kB",bytes/1000.0)
    else -> String.format(Locale.ROOT,"%.2f MB",bytes/1000000.0)
}

internal data class Entry(val uri: Uri, val name: String, val bytes: Long, val page: Int, val star: Boolean)

class ReaderApplication : android.app.Application() {
    internal val library by lazy { Library(this) }
}

internal class Library(private val app: android.app.Application, databaseName:String?="library.db") : SQLiteOpenHelper(app, databaseName, null, 2) {
    override fun onConfigure(db: SQLiteDatabase) = db.setForeignKeyConstraintsEnabled(true)
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE files(uri TEXT PRIMARY KEY, name TEXT NOT NULL,
            bytes INTEGER, page INTEGER DEFAULT 0, star INTEGER DEFAULT 0, opened INTEGER)""")
        onUpgrade(db, 1, 2)
    }
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        if (old < 2) db.execSQL("""CREATE TABLE bookmarks(
            uri TEXT REFERENCES files(uri) ON UPDATE CASCADE ON DELETE CASCADE,
            page INTEGER NOT NULL, PRIMARY KEY(uri,page))""")
    }
    suspend fun marks(uri: Uri) = withContext(Dispatchers.IO) {
        readableDatabase.rawQuery("SELECT page FROM bookmarks WHERE uri=? ORDER BY page", arrayOf(uri.toString())).use {
            buildList { while (it.moveToNext()) add(it.getInt(0)) }
        }
    }
    suspend fun mark(uri: Uri, page: Int, add: Boolean) = withContext(Dispatchers.IO) {
        writableDatabase.execSQL(if (add) "INSERT OR IGNORE INTO bookmarks VALUES(?,?)"
            else "DELETE FROM bookmarks WHERE uri=? AND page=?", arrayOf<Any>(uri.toString(),page))
    }
    suspend fun mergeMarks(uri: Uri, pages: List<Int>) = withContext(Dispatchers.IO) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (page in pages) db.execSQL("INSERT OR IGNORE INTO bookmarks VALUES(?,?)", arrayOf<Any>(uri.toString(), page))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    suspend fun opened(uri: Uri): Entry = withContext(Dispatchers.IO) {
        val resolver = app.contentResolver
        val rw = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { resolver.takePersistableUriPermission(uri, rw) }
            .recoverCatching { resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "PDF"
        var size = if (uri.scheme=="file") java.io.File(requireNotNull(uri.path)).length() else -1L
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null, null, null)?.use {
                if (it.moveToFirst()) {
                    name = it.getString(0) ?: name
                    if (!it.isNull(1)) size = it.getLong(1)
                }
            }
        }
        writableDatabase.execSQL("""INSERT INTO files(uri,name,bytes,opened) VALUES(?,?,?,?)
            ON CONFLICT(uri) DO UPDATE SET name=excluded.name, bytes=excluded.bytes, opened=excluded.opened""",
            arrayOf<Any>(uri.toString(), name, size, System.currentTimeMillis()))
        readableDatabase.rawQuery("SELECT page,star FROM files WHERE uri=?", arrayOf(uri.toString())).use {
            it.moveToFirst()
            Entry(uri, name, size, it.getInt(0), it.getInt(1) == 1)
        }
    }

    suspend fun recent(): List<Entry> = withContext(Dispatchers.IO) {
        readableDatabase.rawQuery("SELECT uri,name,bytes,page,star FROM files ORDER BY opened DESC", null).use {
            buildList {
                while (it.moveToNext()) add(Entry(it.getString(0).toUri(), it.getString(1),
                    it.getLong(2), it.getInt(3), it.getInt(4) == 1))
            }
        }
    }
    suspend fun position(uri: Uri, page: Int) = withContext(Dispatchers.IO) {
        writableDatabase.execSQL("UPDATE files SET page=? WHERE uri=?", arrayOf<Any>(page, uri.toString()))
    }
    suspend fun relocate(uri: Uri, next: Uri?, name: String) = withContext(Dispatchers.IO) {
        if (next == null) {
            writableDatabase.delete("files", "uri=?", arrayOf(uri.toString()))
        } else {
            writableDatabase.execSQL("UPDATE OR REPLACE files SET uri=?,name=? WHERE uri=?",
                arrayOf(next.toString(), name, uri.toString()))
        }
        Unit
    }
    suspend fun star(entry: Entry) = withContext(Dispatchers.IO) {
        writableDatabase.execSQL("UPDATE files SET star=1-star WHERE uri=?", arrayOf(entry.uri.toString()))
    }
    private fun treeGrant(uri:Uri):Uri? {
        if(!android.provider.DocumentsContract.isTreeUri(uri)) return null
        return android.provider.DocumentsContract.buildTreeDocumentUri(uri.authority!!,android.provider.DocumentsContract.getTreeDocumentId(uri))
    }
    private fun releaseGrant(grant:Uri) {
        val permission=app.contentResolver.persistedUriPermissions.firstOrNull { it.uri==grant } ?: return
        val flags=(if(permission.isReadPermission) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
            (if(permission.isWritePermission) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
        runCatching { app.contentResolver.releasePersistableUriPermission(grant,flags) }
    }
    suspend fun forget(entries: List<Entry>) = withContext(Dispatchers.IO) {
        val db=writableDatabase
        db.beginTransaction()
        try {
            entries.forEach { db.delete("files","uri=?",arrayOf(it.uri.toString())) }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        entries.forEach { releaseGrant(it.uri) }
        val removed=entries.mapNotNull { treeGrant(it.uri) }.toSet()
        if (removed.isNotEmpty()) {
            val retained=recent().mapNotNull { treeGrant(it.uri) }.toSet()
            (removed-retained).forEach { releaseGrant(it) }
        }
    }
}

@Composable
internal fun Home(library: Library, pick: () -> Unit, open: (Uri) -> Unit) {
    val uiRes=androidx.compose.ui.platform.LocalResources.current
    val context = androidx.compose.ui.platform.LocalContext.current
    var settings by remember { mutableStateOf(false) }
    var languages by remember { mutableStateOf(false) }
    if (settings) Settings({ settings=false; languages=true },{ settings=false })
    if (languages) AlertDialog(onDismissRequest = { languages = false },
        title = { Text(stringResource(R.string.language)) },
        text = { Column {
            listOf("" to uiRes.getString(R.string.system_lang), "en" to "English", "zh-CN" to "简体中文", "zh-TW" to "繁體中文",
                "ms" to "Bahasa Melayu", "ja" to "日本語").forEach { (tag,name) ->
                TextButton({
                    languages = false
                    context.getSystemService(android.app.LocaleManager::class.java)
                        .applicationLocales = android.os.LocaleList.forLanguageTags(tag)
                }) { Text(name) }
            }
        } }, confirmButton = { TextButton({ languages = false }) { Text(stringResource(R.string.close)) } })
    var tree by rememberSaveable { mutableStateOf<Uri?>(null) }
    var showProviders by rememberSaveable { mutableStateOf(false) }
    val providers = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(open) }
    if(showProviders) AlertDialog(onDismissRequest={showProviders=false},
        title={Text(stringResource(R.string.cloud_files))},
        text={Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("Google Drive · Dropbox · OneDrive",style=MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.provider_help))
        }},
        confirmButton={ TextButton({showProviders=false;providers.launch(arrayOf("application/pdf"))}){
            Text(stringResource(R.string.choose_file_provider))
        } },
        dismissButton={TextButton({showProviders=false}){Text(stringResource(R.string.cancel))}})
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri!=null) {
            tree=uri
        }
    }
    tree?.let {
        Folder(it, library, open) { tree = null }
        return
    }
    var entries by remember { mutableStateOf(emptyList<Entry>()) }
    var query by rememberSaveable { mutableStateOf("") }
    var starred by rememberSaveable { mutableStateOf(false) }
    var byName by rememberSaveable { mutableStateOf(false) }
    var remove by remember { mutableStateOf(emptyList<Entry>()) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(library) { entries = library.recent() }
    if (tabletWindow()) {
        TabletLibrary(entries,query,{ query=it },starred,{ starred=it },byName,{ byName=!byName },
            pick,{ folder.launch(null) },{ showProviders=true },{ settings=true },
            { open(it.uri) },{ item -> scope.launch { library.star(item); entries=library.recent() } },
            { remove=it })
    } else Column(Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(R.drawable.brevio_logo), contentDescription = null,
                modifier = Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)))
            Spacer(Modifier.width(10.dp))
            Text(stringResource(R.string.app_name), Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
            Button(pick) { Text(stringResource(R.string.open_pdf)) }
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
            TextButton({ folder.launch(null) }) { Text(stringResource(R.string.all_files)) }
            TextButton({ showProviders=true }) { Text(stringResource(R.string.cloud_files)) }
            TextButton({ settings = true }) { Text(stringResource(R.string.settings)) }
        }
        if (entries.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                placeholder = { Text(stringResource(R.string.filename)) })
            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!starred, { starred = false }, { Text(stringResource(R.string.recent)) })
                FilterChip(starred, { starred = true }, { Text(stringResource(R.string.favorite)) })
                TextButton({ byName = !byName }) { Text(if (byName) stringResource(R.string.name_sort) else stringResource(R.string.time_sort)) }
            }
            val filtered = entries.filter { (!starred || it.star) && it.name.contains(query, true) }
            LazyColumn(Modifier.weight(1f)) {
                items(if (byName) filtered.sortedBy { it.name.lowercase() } else filtered, key = { it.uri.toString() }) { entry ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).clickable { open(entry.uri) }.heightIn(min=48.dp), verticalArrangement=Arrangement.Center) {
                            Text(entry.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            val bytes = if (entry.bytes < 0) "" else "   "+fileSize(entry.bytes)
                            Text(uiRes.getString(R.string.page_no, entry.page + 1)+bytes, style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton({ scope.launch {
                            library.star(entry)
                            entries = library.recent()
                        } }) { Text(if (entry.star) stringResource(R.string.unstar) else stringResource(R.string.favorite)) }
                        TextButton({ remove = listOf(entry) }) { Text(stringResource(R.string.remove)) }
                    }
                    HorizontalDivider()
                }
            }
            TextButton({ remove = entries }) { Text(stringResource(R.string.clear)) }
        }
    }
    if (remove.isNotEmpty()) AlertDialog(onDismissRequest = { remove = emptyList() },
        title = { Text(uiRes.getString(R.string.remove_entries, remove.size)) },
        text = { Text(uiRes.getString(R.string.forget_info)) },
        confirmButton = { TextButton({
            val pending = remove
            remove = emptyList()
            scope.launch { library.forget(pending); entries = library.recent() }
        }) { Text(stringResource(R.string.remove)) } },
        dismissButton = { TextButton({ remove = emptyList() }) { Text(stringResource(R.string.cancel)) } })
}

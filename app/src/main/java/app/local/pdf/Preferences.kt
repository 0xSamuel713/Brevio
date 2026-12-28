package app.local.pdf

import android.content.Context
import android.graphics.ImageDecoder
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.io.*
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.*

internal fun Context.prefs() = getSharedPreferences("local_options",Context.MODE_PRIVATE)

internal object SavedInk {
    private const val alias = "pdf.saved.signature.v1"
    private fun file(c: Context) = File(c.noBackupFilesDir,"ink.bin")
    fun exists(c: Context) = file(c).isFile
    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    fun remove(c: Context) {
        store().deleteEntry(alias)
        check(!file(c).exists() || file(c).delete())
    }
    fun write(c: Context, strokes: List<List<Offset>>) {
        require(strokes.size in 1..1024 && strokes.sumOf { it.size }<=40000)
        require(strokes.all { line -> line.size>=2 && line.all { it.x in 0f..1f && it.y in 0f..1f } })
        val raw = ByteArrayOutputStream()
        DataOutputStream(raw).use { out ->
            out.writeInt(strokes.size)
            strokes.forEach { line ->
                out.writeInt(line.size)
                line.forEach { p -> out.writeFloat(p.x); out.writeFloat(p.y) }
            }
        }
        val key = store().getKey(alias,null) as? SecretKey ?: KeyGenerator.getInstance("AES","AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
            generateKey()
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key)
        check(cipher.iv.size == 12)
        val tmp = File.createTempFile("ink-", ".bin",c.noBackupFilesDir)
        try {
            tmp.writeBytes(cipher.iv + cipher.doFinal(raw.toByteArray()))
            check(tmp.renameTo(file(c)))
        } finally { tmp.delete() }
    }
    fun read(c: Context): List<List<Offset>> {
        val bytes = file(c).readBytes()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,store().getKey(alias,null),GCMParameterSpec(128,bytes,0,12))
        return DataInputStream(cipher.doFinal(bytes,12,bytes.size-12).inputStream()).use { input ->
            List(input.readInt()) { List(input.readInt()) { Offset(input.readFloat(),input.readFloat()) } }
        }
    }

    // Trace opaque dark runs. Each row is exported as PDF ink, without the paper background.
    fun trace(c: Context, uri: Uri): List<List<Offset>> {
        val bmp = ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver,uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val ratio = minOf(300f/info.size.width,100f/info.size.height,1f)
            decoder.setTargetSize((info.size.width*ratio).toInt().coerceAtLeast(1),(info.size.height*ratio).toInt().coerceAtLeast(1))
        }
        try {
            val w = bmp.width
            val h = bmp.height
            val pixels = IntArray(w*h)
            bmp.getPixels(pixels,0,w,0,0,w,h)
            val d = maxOf(w,h*3).toFloat()
            fun pos(x: Int,y: Int) = Offset((x+(d-w)/2)/d, (3*y+1.5f+(d-3*h)/2)/d)
            val lines = mutableListOf<List<Offset>>()
            for (y in 0 until h) {
                var start = -1
                for (x in 0..w) {
                    val p = if (x==w) 0 else pixels[y*w+x]
                    val dark = (p ushr 24)>70 && ((p shr 16 and 255)*3+(p shr 8 and 255)*6+(p and 255))<1750
                    if (dark && start<0) start=x
                    if (!dark && start>=0) { lines.add(listOf(pos(start,y),pos(x,y))); start=-1 }
                }
            }
            require(lines.size in 1..950)
            return lines
        } finally { bmp.recycle() }
    }
}

@Composable
internal fun Settings(language: () -> Unit, close: () -> Unit) {
    val uiRes=androidx.compose.ui.platform.LocalResources.current
    val ctx = LocalContext.current
    val prefs = ctx.prefs()
    val scope = rememberCoroutineScope()
    var has by remember { mutableStateOf(SavedInk.exists(ctx)) }
    var message by remember { mutableStateOf("") }
    var delete by remember { mutableStateOf(false) }
    var recover by remember { mutableStateOf<File?>(null) }
    var backups by remember { mutableStateOf(ctx.noBackupFilesDir.listFiles().orEmpty().filter { it.name.startsWith("original-") }) }
    val target = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { dest ->
        val backup = recover
        if (backup!=null && dest!=null) scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    requireNotNull(ctx.contentResolver.openOutputStream(dest,"wt")).use { out ->
                        backup.inputStream().use { check(it.copyTo(out)==backup.length()) }
                    }
                }
            }.onSuccess { message=uiRes.getString(R.string.backup_done) }.onFailure { message=uiRes.getString(R.string.backup_fail) }
        }
    }
    AlertDialog(onDismissRequest=close,title={ Text(stringResource(R.string.settings)) },text={
        Column(Modifier.verticalScroll(rememberScrollState())) {
            val peers=LocalPeer.current
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TextButton(language) { Text(stringResource(R.string.language)) }
                TextButton({ close();peers.visible=true }) { Text(stringResource(R.string.peer_title)) }
            }
            listOf("index" to uiRes.getString(R.string.index_option), "resume" to uiRes.getString(R.string.resume_option), "dark" to uiRes.getString(R.string.dark_option), "keep" to uiRes.getString(R.string.awake_option)).forEach { (key,title) ->
                val default = key=="index" || key=="resume" || (key=="dark" && androidx.compose.foundation.isSystemInDarkTheme())
                var active by remember { mutableStateOf(prefs.getBoolean(key,default)) }
                Row(Modifier.fillMaxWidth(),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                    Text(title,Modifier.weight(1f))
                    Switch(active,{ active=it; prefs.edit().putBoolean(key,it).apply() },Modifier.semantics { contentDescription=title })
                }
            }
            if (has) TextButton({ delete=true }) { Text(uiRes.getString(R.string.remove_ink)) }
            for (file in backups) {
                TextButton({ recover=file; target.launch(file.name) }) { Text(uiRes.getString(R.string.backup_out)+" "+file.name) }
                TextButton({ if (file.delete()) backups=backups-file }) { Text(uiRes.getString(R.string.backup_delete)+" "+file.name) }
            }
            if (message.isNotEmpty()) Text(message)
            Text(uiRes.getString(R.string.prefs_hint),style=MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.app_full_name), style = MaterialTheme.typography.titleMedium)
            Text("${BuildConfig.VERSION_NAME} · Android 16 ARM64", style = MaterialTheme.typography.bodySmall)
        }
    },confirmButton={TextButton(close){Text(stringResource(R.string.done))}})
    if (delete) AlertDialog(onDismissRequest={delete=false},title={Text(uiRes.getString(R.string.delete_ink_q))},
        confirmButton={TextButton({scope.launch {
            runCatching { withContext(Dispatchers.IO){ SavedInk.remove(ctx) } }.onSuccess {has=false}.onFailure {message=uiRes.getString(R.string.delete_fail)}
            delete=false
        }}){Text(uiRes.getString(R.string.remove_ink))}},dismissButton={TextButton({delete=false}){Text(stringResource(R.string.cancel))}})
}

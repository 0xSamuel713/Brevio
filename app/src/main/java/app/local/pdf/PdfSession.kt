package app.local.pdf

import android.content.ContentResolver
import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import kotlinx.coroutines.*
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import androidx.compose.runtime.*
import android.os.ParcelFileDescriptor
import android.content.Context
import java.io.File
import java.security.MessageDigest
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.BitSet

private object NativeReader {
    init {
        System.loadLibrary("pdfium")
        System.loadLibrary("reader")
    }
    external fun open(id: Long, fd: Int, password: ByteArray): Int
    external fun size(id: Long, page: Int, width: Int, turn: Int): Long
    external fun render(id: Long, page: Int, turn: Int, bitmap: Bitmap): Boolean
    external fun close(id: Long)
    external fun navigation(id: Long, kind: Int, page: Int): String
    external fun attachment(id: Long, index: Int): ByteArray?
    external fun search(id: Long, page: Int, query: String, exact: Boolean, turn: Int): IntArray
    external fun export(id: Long, page: Int, records: String, fd: Int): Boolean
    external fun allowForms(id: Long): Boolean
    external fun printable(id: Long): Boolean
    external fun text(id: Long, index: Int): String
    external fun structure(id: Long, request: String, fd: Int): String?
}

// A serial dispatcher backed by a single OS thread, including during activity recreation.
private val owner = Executors.newSingleThreadExecutor { Thread(it, "PDFium") }.asCoroutineDispatcher()
private val ids = AtomicLong()
private data class Raster(val page: Int, val width: Int, val turn: Int)

internal class PdfSession {
    private val id = ids.incrementAndGet()
    private val previewId = ids.incrementAndGet()
    private var view = id
    var revision by mutableIntStateOf(0)
        private set
    var layers = JSONObject()
        private set
    private val index = ConcurrentHashMap<Int, BitSet>()
    var indexed by mutableIntStateOf(0)
        private set
    private var sourceStamp:android.system.StructTimespec? = null
    private var sourceLength = -1L
    private fun stamp(fd: ParcelFileDescriptor) {
        val stat = android.system.Os.fstat(fd.fileDescriptor)
        sourceStamp = stat.st_mtim
        sourceLength = stat.st_size
    }
    private val cache = object : LruCache<Raster, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 8).coerceAtMost(48L shl 20).toInt()
    ) {
        override fun sizeOf(key: Raster, value: Bitmap) = value.allocationByteCount
    }

    suspend fun open(resolver: ContentResolver, uri: Uri, password: ByteArray, cacheDir: File? = null): Int =
        withContext(Dispatchers.IO) {
            requireNotNull(resolver.openFileDescriptor(uri, "r")).use { fd ->
                stamp(fd)
                if (sourceLength > 0 || cacheDir == null) {
                    withContext(owner) { NativeReader.open(id, fd.fd, password) }
                } else {
                    // A cloud provider may only supply a pipe. Copy incrementally and unlink
                    // once PDFium owns a duplicate descriptor. Never retain a plaintext cache.
                    val temp=File.createTempFile("stream-", ".pdf",cacheDir)
                    try {
                        val limit=minOf(2147483647L,cacheDir.usableSpace-64L*1024*1024)
                        ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(fd.fileDescriptor)).use { input ->
                            temp.outputStream().use { out ->
                                val buffer=ByteArray(65536)
                                var nbytes=0L
                                while(true){
                                    currentCoroutineContext().ensureActive()
                                    val n=input.read(buffer)
                                    if(n<0)break
                                    nbytes+=n
                                    require(nbytes<=limit)
                                    out.write(buffer,0,n)
                                }
                            }
                        }
                        ParcelFileDescriptor.open(temp,ParcelFileDescriptor.MODE_READ_ONLY).use { staged ->
                            withContext(owner) { NativeReader.open(id,staged.fd,password) }
                        }
                    } finally { temp.delete() }
                }
            }
        }

    suspend fun page(index: Int, width: Int, turn: Int): Bitmap = withContext(owner) {
        val key = Raster(index, width, turn)
        cache.get(key)?.let { return@withContext it }
        val size = NativeReader.size(view, index, width, turn)
        require(size > 0)
        val bitmap = androidx.core.graphics.createBitmap((size ushr 32).toInt(), size.toInt(), Bitmap.Config.ARGB_8888)
        check(NativeReader.render(view, index, turn, bitmap))
        cache.put(key, bitmap)
        bitmap
    }

    fun trim() = cache.evictAll()
    private fun structureNow(request: JSONObject, output: File? = null): String {
        val result = if (output == null) NativeReader.structure(id,request.toString(),-1)
            else ParcelFileDescriptor.open(output,ParcelFileDescriptor.MODE_READ_WRITE).use {
                NativeReader.structure(id,request.toString(),it.fd)
            }
        requireNotNull(result)
        if (result.startsWith("{")) {
            val response = JSONObject(result)
            if (response.has("error")) throw IllegalArgumentException(response.getString("error"))
        }
        return result
    }
    suspend fun inspect(kind: String) = withContext(owner) { structureNow(JSONObject().put("op",kind)) }
    suspend fun preview(context: Context, states: JSONObject) = withContext(owner) {
        if (states.length() == 0) {
            NativeReader.close(previewId)
            view = id
        } else {
            val tmp = File.createTempFile("view-", ".pdf", context.cacheDir)
            try {
                structureNow(JSONObject().put("op","layers").put("states",states),tmp)
                ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY).use {
                    check(NativeReader.open(previewId,it.fd,byteArrayOf()) > 0)
                }
                view = previewId
            } finally { tmp.delete() }
        }
        layers = states
        trim()
        revision++
    }

    suspend fun commit(context: Context, source: Uri, dest: Uri, request: JSONObject? = null,
                       page: Int = 0, marks: List<Mark> = emptyList()) = withContext(owner) {
        val resolver = context.contentResolver
        val temp = File.createTempFile("write-", ".pdf", context.cacheDir)
        try {
            if (request != null) structureNow(request,temp)
            else ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_WRITE).use {
                check(NativeReader.export(id,page,marks.joinToString("\n") { mark -> mark.record() },it.fd))
            }
            if (source != dest) {
                resolver.requireSeparateOutput(source,dest)
                requireNotNull(resolver.openOutputStream(dest,"wt")).use { sink ->
                    temp.inputStream().use { check(it.copyTo(sink)==temp.length()) }
                }
            } else {
                check(NativeReader.allowForms(id)) { "protected" }
                requireNotNull(resolver.openFileDescriptor(source,"rw")).use { fd ->
                    val stat = android.system.Os.fstat(fd.fileDescriptor)
                    check(android.system.OsConstants.S_ISREG(stat.st_mode) && stat.st_size == sourceLength &&
                        stat.st_mtim == sourceStamp && sourceLength > 0) { "changed" }
                }
                currentCoroutineContext().ensureActive()
                withContext(NonCancellable) {
                    val backup = File.createTempFile("original-", ".pdf", context.noBackupFilesDir)
                    var retain = false
                    try {
                        val checksum = MessageDigest.getInstance("SHA-256")
                        requireNotNull(resolver.openInputStream(source)).use { src ->
                            backup.outputStream().use { out ->
                                java.security.DigestInputStream(src,checksum).use { check(it.copyTo(out)==sourceLength) }
                                out.fd.sync()
                            }
                        }
                        val previous = checksum.digest()
                        fun digest(input: java.io.InputStream): ByteArray = input.use {
                            val hash = MessageDigest.getInstance("SHA-256")
                            val bytes = ByteArray(65536)
                            while (true) {
                                val n=it.read(bytes)
                                if (n<0) break
                                hash.update(bytes,0,n)
                            }
                            hash.digest()
                        }
                        fun current() = digest(requireNotNull(resolver.openInputStream(source)))
                        fun replace(file: File, expected: ByteArray) {
                            requireNotNull(resolver.openOutputStream(source,"wt")).use { out ->
                                file.inputStream().use { check(it.copyTo(out)==file.length()) }
                            }
                            check(current().contentEquals(expected))
                            requireNotNull(resolver.openFileDescriptor(source,"r")).use {
                                check(NativeReader.open(id,it.fd,byteArrayOf()) > 0)
                                stamp(it)
                            }
                        }
                        val target = digest(temp.inputStream())
                        check(current().contentEquals(previous)) { "changed" }
                        withRollback({replace(temp,target)}, {replace(backup,previous)}, {retain=true})
                        view = id
                        NativeReader.close(previewId)
                        layers = JSONObject()
                        index.clear()
                        indexed = 0
                        trim()
                        revision++
                    } finally { if (!retain) backup.delete() }
                }
            }
        } finally { temp.delete() }
    }
    suspend fun buildIndex(count: Int) {
        // A bounded per-page character index. Unknown and truncated pages always fall back to PDFium.
        for (page in 0 until minOf(count, 12000)) {
            if (index.containsKey(page)) continue
            delay(12)
            val value = text(page)
            val bits = BitSet(4096)
            if (value.isEmpty() || value.length>=249999) bits.set(0,4096)
            else withContext(Dispatchers.Default) {
                for (ch in value) bits.set(ch.lowercaseChar().code and 4095)
            }
            currentCoroutineContext().ensureActive()
            index[page] = bits
            indexed = index.size
        }
    }
    suspend fun printable() = withContext(owner) { NativeReader.printable(id) }
    suspend fun text(index: Int) = withContext(owner) { NativeReader.text(id, index) }
    suspend fun allowForms() = withContext(owner) { NativeReader.allowForms(id) }
    suspend fun export(page: Int, records: String, fd: Int) = withContext(owner) {
        NativeReader.export(id, page, records, fd)
    }
    suspend fun search(page: Int, query: String, exact: Boolean, turn: Int) = withContext(owner) {
        val known = index[page]
        if (known != null && query.any { it.isLetterOrDigit() && !known[it.lowercaseChar().code and 4095] })
            intArrayOf() else NativeReader.search(id, page, query, exact, turn)
    }
    suspend fun navigation(kind: Int, page: Int) = withContext(owner) {
        NativeReader.navigation(if(kind in 10..13) view else id, kind, page).lineSequence().mapNotNull {
            val target = it.substringBefore('\t').toIntOrNull() ?: return@mapNotNull null
            target to it.substringAfter('\t')
        }.toList()
    }
    suspend fun attachment(index: Int) = withContext(owner) { NativeReader.attachment(id, index) }

    suspend fun close() = withContext(NonCancellable + owner) {
        trim()
        index.clear()
        NativeReader.close(previewId)
        NativeReader.close(id)
    }
}



internal fun withRollback(write:()->Unit,recover:()->Unit,retainBackup:()->Unit) {
    try {write()} catch (failure:Exception) {
        try {recover()} catch (rollback:Exception) {
            retainBackup()
            failure.addSuppressed(rollback)
            throw IllegalStateException("recover",failure)
        }
        throw failure
    }
}

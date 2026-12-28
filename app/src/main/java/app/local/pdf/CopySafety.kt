package app.local.pdf

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.system.Os
import android.system.OsConstants

// A tree grant and a single-file grant can point at the same document. Check before
// opening any truncating stream, including non-PDF exports and copy cleanup paths.
internal fun ContentResolver.requireSeparateOutput(source: Uri, target: Uri) {
    require(source != target)
    if (source.scheme == "content" && target.scheme == "content" && source.authority == target.authority) {
        fun id(uri: Uri) = try { DocumentsContract.getDocumentId(uri) }
            catch (_: IllegalArgumentException) { null }
        val original = id(source)
        require(original == null || original != id(target))
        require(source.path != target.path || source.encodedQuery != target.encodedQuery)
    }
    // Cross-provider aliases and filesystem hard links. A new or write-only target
    // might have no readable descriptor. Do not probe it by opening it for writing.
    fun identity(uri: Uri) = try {
        openFileDescriptor(uri, "r")?.use {
            val stat = Os.fstat(it.fileDescriptor)
            if (OsConstants.S_ISREG(stat.st_mode) && stat.st_ino != 0L) stat.st_dev to stat.st_ino else null
        }
    } catch (_: Exception) { null }
    val dest = identity(target)
    require(dest == null || dest != identity(source))
}

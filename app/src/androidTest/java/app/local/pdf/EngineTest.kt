package app.local.pdf

import android.graphics.Color
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.io.File

class EngineTest {
    @Test fun navigationSearchAndExport() = runBlocking {
        val test = InstrumentationRegistry.getInstrumentation()
        val context = test.targetContext
        val file = File.createTempFile("src", ".pdf", context.cacheDir)
        val output = File.createTempFile("dst", ".pdf", context.cacheDir)
        val doc = PdfSession()
        val saved = PdfSession()
        try {
            test.context.assets.open("navigation.pdf").use { input -> file.outputStream().use { input.copyTo(it) } }
            check(doc.open(context.contentResolver, Uri.fromFile(file), byteArrayOf()) == 2)
            check(doc.navigation(0,0).first() == (1 to "Chapter Two"))
            check(doc.attachment(0)?.decodeToString() == "Local PDF")
            check(doc.search(0,"reader",false,0).size == 10)
            check(doc.text(0).contains("Reader reader"))
            check(doc.allowForms() && doc.printable())
            android.os.ParcelFileDescriptor.open(output, android.os.ParcelFileDescriptor.MODE_READ_WRITE).use {
                check(doc.export(0,"1\t-65536\t2\t100,100\t本地批注",it.fd))
            }
            check(saved.open(context.contentResolver,Uri.fromFile(output),byteArrayOf()) == 2)
            check(saved.navigation(4,0).any { it.second.contains("本地批注") })
            check(doc.navigation(4,0).none { it.second.contains("本地批注") })
        } finally {
            doc.close()
            saved.close()
            file.delete()
            output.delete()
        }
        Unit
    }
    @Test fun renderAndRelease() = runBlocking {
        val test = InstrumentationRegistry.getInstrumentation()
        val context = test.targetContext
        val file = File.createTempFile("fixture", ".pdf", context.cacheDir)
        val uri = Uri.fromFile(file)
        val doc = PdfSession()
        try {
            test.context.assets.open("locked.pdf").use { input ->
                file.outputStream().use { input.copyTo(it) }
            }
            check(doc.open(context.contentResolver, uri, byteArrayOf()) == -4)
            check(doc.open(context.contentResolver, uri, "sample-password".toByteArray()) == 2)
            val first = doc.page(0, 200, 0)
            check(first.getPixel(25, 50) == Color.RED)
            check(first.getPixel(175, 50) == Color.WHITE)
            check(first === doc.page(0, 200, 0))
            check(doc.page(1, 200, 0).getPixel(25, 50) == Color.BLUE)
            check(doc.page(0, 200, 1).height == 400)
            doc.trim()
            check(doc.page(0, 200, 0) !== first)
        } finally {
            doc.close()
            file.delete()
        }
        check(runCatching { doc.page(0, 200, 0) }.isFailure)
    }
}

package app.local.pdf

import android.content.Context
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.*
import android.print.pdf.PrintedPdfDocument
import kotlinx.coroutines.*

internal class Printing(private val context: Context, private val session: PdfSession,
                        private val name: String, private val count: Int) : PrintDocumentAdapter() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var settings: PrintAttributes

    override fun onLayout(old: PrintAttributes?, next: PrintAttributes, cancel: CancellationSignal,
                          callback: LayoutResultCallback, extras: Bundle?) {
        if (cancel.isCanceled) return callback.onLayoutCancelled()
        settings = next
        callback.onLayoutFinished(PrintDocumentInfo.Builder(name).setPageCount(count)
            .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).build(), old != next)
    }

    override fun onWrite(ranges: Array<out PageRange>, destination: ParcelFileDescriptor,
                         cancel: CancellationSignal, callback: WriteResultCallback) {
        val current = settings
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    ParcelFileDescriptor.AutoCloseOutputStream(destination).use { out ->
                        writePages(current,ranges,cancel,out)
                    }
                }
                if (cancel.isCanceled) callback.onWriteCancelled()
                else callback.onWriteFinished(ranges)
            } catch (e: CancellationException) { callback.onWriteCancelled() }
            catch (_: Exception) { callback.onWriteFailed(context.getString(R.string.print_error)) }
        }
    }
    override fun onFinish() { scope.cancel() }
    internal suspend fun writePages(current:PrintAttributes,ranges:Array<out PageRange>,cancel:CancellationSignal,out:java.io.OutputStream) {
        require(session.printable())
        val pdf = PrintedPdfDocument(context, current)
        try {
            for (i in 0 until count) {
                if (ranges.none { i in it.start..it.end }) continue
                if (cancel.isCanceled) throw CancellationException()
                val bitmap = session.page(i, 1600, 0)
                val page = pdf.startPage(i)
                try {
                    val bounds = pdf.pageContentRect
                    val transform = Matrix()
                    transform.setRectToRect(RectF(0f,0f,bitmap.width.toFloat(),bitmap.height.toFloat()),
                        RectF(0f,0f,bounds.width().toFloat(),bounds.height().toFloat()), Matrix.ScaleToFit.CENTER)
                    page.canvas.drawBitmap(bitmap,transform,Paint(Paint.FILTER_BITMAP_FLAG))
                } finally { pdf.finishPage(page) }
            }
            if (cancel.isCanceled) throw CancellationException()
            pdf.writeTo(out)
        } finally { pdf.close() }
    }
}

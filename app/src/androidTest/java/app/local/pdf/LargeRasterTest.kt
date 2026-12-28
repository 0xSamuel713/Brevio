package app.local.pdf

import android.net.Uri
import android.graphics.Color
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.Locale
import kotlinx.coroutines.*
import org.junit.Test

class LargeRasterTest {
    @Test fun rasterSearchWhilePaging()=runBlocking {
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val f=File.createTempFile("raster-",".pdf",ctx.cacheDir)
        val doc=PdfSession()
        try {
            val n=60
            val offsets=mutableListOf<Long>()
            f.outputStream().use { stream ->
                fun raw(s:String) {stream.write(s.toByteArray())}
                fun obj(s:String){
                    offsets.add(stream.channel.position())
                    raw("${offsets.size} 0 obj\n$s\nendobj\n")
                }
                raw("%PDF-1.7\n")
                obj("<< /Type /Catalog /Pages 2 0 R >>")
                obj("<< /Type /Pages /Count $n /Kids ["+(0 until n).joinToString(" "){"${it*2+4} 0 R"}+"] >>")
                val paint="q 600 0 0 800 0 0 cm /Scan Do Q"
                obj("<< /Length ${paint.length} >>\nstream\n$paint\nendstream")
                val scan=ByteArray(1200*1600)
                repeat(n){i->
                    obj("<< /Type /Page /MediaBox [0 0 600 800] /Parent 2 0 R /Resources << /XObject << /Scan ${5+2*i} 0 R >> >> /Contents 3 0 R >>")
                    offsets.add(stream.channel.position())
                    raw("${offsets.size} 0 obj\n<< /Type /XObject /Subtype /Image /Width 1200 /Height 1600 /ColorSpace /DeviceGray /BitsPerComponent 8 /Length ${scan.size} >>\nstream\n")
                    scan.fill((25+3*i).toByte())
                    for(y in 20..1550 step 48)scan.fill(0,y*1200+90,y*1200+1060)
                    stream.write(scan)
                    raw("\nendstream\nendobj\n")
                }
                val xref=stream.channel.position()
                raw("xref\n0 ${1+offsets.size}\n0000000000 65535 f \n")
                offsets.forEach { raw(String.format(Locale.ROOT,"%010d 00000 n \n",it)) }
                raw("trailer\n<< /Root 1 0 R /Size ${1+offsets.size} >>\nstartxref\n$xref\n%%EOF\n")
            }
            check(f.length()>110000000)
            check(doc.open(ctx.contentResolver,Uri.fromFile(f),byteArrayOf())==n)
            val search=launch(Dispatchers.Default) {
                for(p in 0 until n) check(doc.search(p,"no text",false,0).isEmpty())
            }
            withTimeout(20000) {
                for(i in listOf(0,n/2,n-1,0)) {
                    val image=doc.page(i,600,0)
                    check(kotlin.math.abs(Color.red(image.getPixel(10,12))-(25+3*i))<=1)
                    withContext(Dispatchers.Main){yield()}
                }
            }
            search.join()
        } finally {doc.close();f.delete()}
    }
}

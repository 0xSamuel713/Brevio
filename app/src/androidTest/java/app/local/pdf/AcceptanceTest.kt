package app.local.pdf

import android.content.Intent
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.graphics.pdf.models.FormEditRecord as Edit
import android.graphics.pdf.models.FormWidgetInfo as Field
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import androidx.compose.ui.geometry.Offset
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.*
import org.junit.Test

class AcceptanceTest {
    private val test=InstrumentationRegistry.getInstrumentation()
    private val app=test.targetContext.applicationContext as ReaderApplication
    private val db=app.library
    private val cr=app.contentResolver
    private fun fixture(name:String)=File.createTempFile("accept-", ".pdf",app.cacheDir).also { f ->
        test.context.assets.open("$name.pdf").use { src -> f.outputStream().use { src.copyTo(it) } }
    }
    private suspend fun read(f:File,block:suspend(PdfSession,Int)->Unit) {
        val d=PdfSession()
        try {
            val pages=d.open(cr,Uri.fromFile(f),byteArrayOf())
            check(pages>0)
            block(d,pages)
        } finally { d.close() }
    }
    @Test fun libraryLifecycle()=runBlocking {
        val files=List(2){fixture("navigation")}
        val items=files.map{db.opened(Uri.fromFile(it))}
        try {
            val (a,b)=items
            check(a.bytes==files[0].length() && fileSize(a.bytes).contains("kB"))
            db.star(a)
            db.position(a.uri,1)
            db.mark(a.uri,1,true)
            db.mergeMarks(a.uri,listOf(0,1,1))
            check(db.marks(a.uri)==listOf(0,1))
            db.mark(a.uri,0,false)
            check(db.marks(a.uri)==listOf(1))
            check(db.opened(a.uri)==a.copy(star=true,page=1))
            db.star(a)
            check(!db.opened(a.uri).star)
            db.forget(listOf(a))
            check(db.marks(a.uri).isEmpty() && b in db.recent())
            db.opened(a.uri)
            db.forget(items)
            check(db.recent().none { r -> items.any { it.uri==r.uri } })
            check(files.all { it.length()>0 })
        } finally {db.forget(items);files.forEach {it.delete()} }
    }
    @Test fun unicodeAndSearch()=runBlocking {
        val file=fixture("unicode")
        try {read(file){d,n->
            repeat(2) {
                for ((p,q) in listOf(0 to "中文阅读",1 to "日本語",0 to "Café")) {
                    check(d.search(p,q,false,0).isNotEmpty()) { "$q page $p" }
                }
                check(d.search(0,"reader",true,0).size==5)
                check(d.search(0,"reader",false,1).size==10)
                d.buildIndex(n)
            }
        }}finally{file.delete()}
    }
    @Test fun longDocumentDuringSearch()=runBlocking {
        val f=fixture("long")
        try {read(f){d,n->
            check(n==1001)
            val job=launch(Dispatchers.Default) {for(p in 0 until n) check(d.search(p,"reader",false,0).isEmpty())}
            withTimeout(15000) {
                for (i in listOf(0,500,1000)) check(d.page(i,240,0).width>0)
                withContext(Dispatchers.Main) { yield() }
            }
            job.join()
        }}finally{f.delete()}
    }
    @Test fun signedAndTypedCopy()=runBlocking {
        val file=fixture("colors")
        val out=fixture("colors")
        try {
            val ink=listOf(Offset.Zero,Offset(.5f,.8f),Offset(1f,.3f))
            val strokes=mutableListOf<Mark>()
            for ((i,lines) in listOf(listOf(ink),outlines("AJ",false),outlines("2026-12-28",true),outlines("Ada",true)).withIndex()) {
                check(lines.isNotEmpty())
                val sig=Signature(lines,.25f)
                val result=sig.place(Offset(.8f,i*.2f),2f,Color.BLUE,2f)
                check(result.flatMap{it.points}.all{it.x in 0f..1f && it.y in 0f..1f})
                strokes.addAll(result)
            }
            val draft=Draft()
            draft.change(strokes)
            draft.change(emptyList())
            check(draft.undo.last()==strokes)
            read(file){d,_->d.commit(app,Uri.fromFile(file),Uri.fromFile(out),marks=strokes)}
            read(out){d,_->check(org.json.JSONObject(d.inspect("comments")).getJSONArray("items").length()==strokes.size) { "expected ${strokes.size} marks" }}
            check(file.length()<out.length())
        } finally { file.delete();out.delete() }
    }
    @Test fun numericAndClearForm()=runBlocking {
        val source=fixture("fields")
        val temp=fixture("fields")
        val result=fixture("fields")
        fun text(f:File)=PdfRenderer(ParcelFileDescriptor.open(f,ParcelFileDescriptor.MODE_READ_ONLY)).use { pdf ->
            pdf.openPage(0).use { p->p.formWidgetInfos.first { it.widgetType==Field.WIDGET_TYPE_TEXTFIELD } }
        }
        try {
            for((a,b,value) in listOf(Triple(source,temp,"-35.75"),Triple(temp,result,""))) {
                val edit=Edit.Builder(Edit.EDIT_TYPE_SET_TEXT,0,text(a).widgetIndex).setText(value).build()
                saveFields(cr,Entry(Uri.fromFile(a),a.name,a.length(),0,false),0,listOf(edit),app.cacheDir,Uri.fromFile(b))
                check(text(b).textValue.orEmpty()==value)
            }
            check(text(source).textValue=="Sample")
        } finally {source.delete();temp.delete();result.delete()}
    }
    @Test fun printPageRange()=runBlocking {
        val file=fixture("colors")
        val out=fixture("colors")
        val attrs=PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize.ISO_A4)
            .setResolution(PrintAttributes.Resolution("r","r",300,300))
            .setMinMargins(PrintAttributes.Margins.NO_MARGINS).setColorMode(PrintAttributes.COLOR_MODE_COLOR).build()
        try {
            read(file){d,n->
                val adapter=Printing(app,d,file.name,n)
                out.outputStream().use { adapter.writePages(attrs,arrayOf(PageRange(1,1)),CancellationSignal(),it) }
                val cancel=CancellationSignal().apply {cancel()}
                check(runCatching{adapter.writePages(attrs,arrayOf(PageRange.ALL_PAGES),cancel,java.io.ByteArrayOutputStream())}.exceptionOrNull() is CancellationException)
                adapter.onFinish()
            }
            read(out){d,n->
                check(n==1)
                val b=d.page(0,300,0)
                check(b.getPixel(75,b.height/2)==Color.BLUE)
            }
        } finally {file.delete();out.delete()}
    }
    @Test fun sharePayloads() {
        val uri=Uri.parse("content://app.local.pdf.qa/sample.pdf")
        val send=pdfShareIntent(uri)
        check(send.type=="application/pdf" && send.action==Intent.ACTION_SEND)
        check(send.getParcelableExtra(Intent.EXTRA_STREAM,Uri::class.java)==uri)
        check(send.clipData?.getItemAt(0)?.uri==uri && send.flags==Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val text=textShareIntent("日本語")
        check(text.type=="text/plain" && text.getStringExtra(Intent.EXTRA_TEXT)=="日本語")
        for(action in listOf(Intent.ACTION_SEND,Intent.ACTION_VIEW)) {
            val intent=Intent(action).setDataAndType(if(action==Intent.ACTION_VIEW) uri else null,"application/pdf").setPackage(app.packageName)
            check(app.packageManager.resolveActivity(intent,android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)!=null)
        }
    }

    @Test fun blankFormCopy()=runBlocking {
        val source=fixture("fields")
        val out=fixture("fields")
        val initial=source.readBytes()
        try {
            read(source){d,_->d.commit(app,Uri.fromFile(source),Uri.fromFile(out),request=org.json.JSONObject().put("op","clear_form"))}
            check(source.readBytes().contentEquals(initial))
            PdfRenderer(ParcelFileDescriptor.open(out,ParcelFileDescriptor.MODE_READ_ONLY)).use { pdf ->
                pdf.openPage(0).use { page ->
                    val fields=page.formWidgetInfos
                    check(fields.size==6)
                    for(field in fields) {
                        if(field.widgetType==Field.WIDGET_TYPE_TEXTFIELD) check(field.textValue.isNullOrEmpty())
                        if(field.widgetType==Field.WIDGET_TYPE_COMBOBOX) check(field.listItems.none { it.isSelected })
                    }
                }
            }
            check(!out.readBytes().toString(Charsets.ISO_8859_1).contains("/AS /A "))
        } finally { source.delete();out.delete() }
    }
    @Test fun recordsRoundTrip()=runBlocking {
        val a=fixture("navigation")
        val b=fixture("navigation")
        val record=File.createTempFile("bookmarks-", ".json",app.cacheDir)
        val uri=Uri.fromFile(record)
        val src=db.opened(Uri.fromFile(a))
        val dst=db.opened(Uri.fromFile(b))
        try {
            db.mark(src.uri,1,true)
            db.mark(dst.uri,0,true)
            saveReading(cr,src,uri,db,2,true,true,1)
            repeat(2){check(restoreReading(cr,dst,uri,db,2,true,true)==1)}
            check(db.marks(dst.uri)==listOf(0,1))
            check(restoreReading(cr,dst,uri,db,2,false,true)==null)
            b.writeBytes(b.readBytes().also { it[10]=(it[10].toInt() xor 1).toByte() })
            check(runCatching {restoreReading(cr,dst,uri,db,2,true,true)}.isFailure)
        } finally {db.forget(listOf(src,dst));a.delete();b.delete();record.delete()}
    }
}

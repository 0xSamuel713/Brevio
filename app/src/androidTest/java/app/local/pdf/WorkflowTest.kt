package app.local.pdf

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import android.graphics.pdf.PdfRenderer
import android.graphics.pdf.models.FormEditRecord as Edit
import android.graphics.pdf.models.FormWidgetInfo as Field
import android.os.ParcelFileDescriptor

class WorkflowTest {
    private val test = InstrumentationRegistry.getInstrumentation()
    private val ctx = test.targetContext
    private fun fixture(name: String) = File.createTempFile("test-",".pdf",ctx.cacheDir).also { target ->
        test.context.assets.open("$name.pdf").use { source -> target.outputStream().use { source.copyTo(it) } }
    }

    @Test fun sameSizeDifferentContent() {
        val a=fixture("colors")
        val b=fixture("colors")
        try {
            fun hash(file:File)=fingerprint(ctx.contentResolver,Uri.fromFile(file))
            check(hash(a)==hash(b))
            b.writeBytes(b.readBytes().also { it[it.lastIndex]=(it.last().toInt() xor 1).toByte() })
            check(a.length()==b.length() && hash(a)!=hash(b))
        } finally {a.delete();b.delete()}
    }
    @Test fun eraseStrokePrecisely() {
        val line=Mark(15,Color.BLACK,1f,listOf(Offset.Zero,Offset(1f,1f)),"")
        check(line.touches(Offset(.4f,.4f)))
        check(!line.touches(Offset(.2f,.8f)))
    }
    @Test fun toggleLayer() = runBlocking {
        val file=fixture("layers")
        val original=file.readBytes()
        val doc=PdfSession()
        try {
            check(doc.open(ctx.contentResolver,Uri.fromFile(file),byteArrayOf())==1)
            val layer=JSONArray(doc.inspect("layers")).getJSONObject(0)
            check(doc.page(0,200,0).getPixel(25,25)==Color.RED)
            doc.preview(ctx,JSONObject().put(layer.getString("id"),false))
            check(doc.page(0,200,0).getPixel(25,25)==Color.WHITE)
            doc.preview(ctx,JSONObject())
            check(doc.page(0,200,0).getPixel(25,25)==Color.RED)
            check(file.readBytes().contentEquals(original))
        } finally { doc.close();file.delete() }
        Unit
    }

    @Test fun overwriteReplyEditDeleteAndMerge() = runBlocking {
        val file=fixture("colors")
        val second=fixture("colors")
        val uri=Uri.fromFile(file)
        val doc=PdfSession()
        val other=PdfSession()
        try {
            check(doc.open(ctx.contentResolver,uri,byteArrayOf())==2)
            doc.commit(ctx,uri,uri,marks=listOf(Mark(1,Color.RED,1f,listOf(Offset(.3f,.4f)),"Review")))
            suspend fun notes(reader: PdfSession=doc) = JSONObject(reader.inspect("comments")).getJSONArray("items")
            suspend fun change(i:Int,op:String,text:String) {
                val row=notes().getJSONObject(i)
                val data=JSONObject().put("op",op).put("page",0).put("key",row.getString("key"))
                    .put("old",row.getString("text")).put("text",text)
                doc.commit(ctx,uri,uri,request=data)
            }
            change(0,"reply","Reply")
            check(notes().getJSONObject(1).getString("parent")==notes().getJSONObject(0).getString("key"))
            change(1,"edit","Reviewed")
            check(doc.navigation(4,0).any { "Reviewed" in it.second })
            check(runCatching { change(0,"delete","") }.isFailure)
            val sync=JSONObject().put("op","merge").put("data",JSONObject(doc.inspect("comments")))
            val next=Uri.fromFile(second)
            check(other.open(ctx.contentResolver,next,byteArrayOf())==2)
            repeat(2) { other.commit(ctx,next,next,request=sync) }
            check(notes(other).length()==2)
            change(1,"delete","")
            check(notes().length()==1)
            change(0,"delete","")
            check(notes().length()==0)
        } finally { doc.close();other.close();file.delete();second.delete() }
        Unit
    }

    @Test fun indexAndRejectDifferentDocument() = runBlocking {
        val file=fixture("navigation")
        val original=file.readBytes()
        val uri=Uri.fromFile(file)
        val doc=PdfSession()
        try {
            check(doc.open(ctx.contentResolver,uri,byteArrayOf())==2)
            val before=doc.search(0,"reader",false,0)
            doc.buildIndex(2)
            check(doc.indexed==2 && before.size==10 && doc.search(0,"reader",false,0).contentEquals(before))
            check(doc.search(1,"reader",false,0).isEmpty())
            val incompatible=JSONObject(doc.inspect("comments")).put("identity","other")
            val request=JSONObject().put("op","merge").put("data",incompatible)
            check(runCatching { doc.commit(ctx,uri,uri,request) }.isFailure)
            check(original.contentEquals(file.readBytes()))
        } finally { doc.close();file.delete() }
        Unit
    }

    @Test fun signatureTraceAndLocalStorage() {
        val file=File.createTempFile("strokes-",".png",ctx.cacheDir)
        // A non-personal swatch on a fresh test installation only.
        org.junit.Assume.assumeFalse(SavedInk.exists(ctx))
        try {
            val bitmap=androidx.core.graphics.createBitmap(100,30)
            bitmap.eraseColor(Color.WHITE)
            for (i in 0..20) bitmap.setPixel(i+5,i+3,Color.BLACK)
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
            val lines=SavedInk.trace(ctx,Uri.fromFile(file))
            check(lines.size==21)
            SavedInk.write(ctx,lines)
            check(SavedInk.read(ctx)==lines)
            bitmap.eraseColor(Color.TRANSPARENT)
            for(y in 2..8) for(x in 8..60) bitmap.setPixel(x,y,Color.BLUE)
            file.outputStream().use {bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
            val updated=SavedInk.trace(ctx,Uri.fromFile(file))
            check(updated.size==7)
            SavedInk.write(ctx,updated)
            check(SavedInk.read(ctx)==updated)
            bitmap.eraseColor(Color.WHITE)
            file.outputStream().use {bitmap.compress(Bitmap.CompressFormat.JPEG,95,it)}
            check(runCatching {SavedInk.trace(ctx,Uri.fromFile(file))}.isFailure)
            check(runCatching {SavedInk.write(ctx,listOf(listOf(Offset.Zero)))}.isFailure)
            check(SavedInk.read(ctx)==updated)
            check(Signature(lines,.3f).place(Offset(.7f,.8f),.7f,Color.BLACK,1f).size==21)
        } finally { SavedInk.remove(ctx);file.delete() }
        check(!SavedInk.exists(ctx))
    }
    @Test fun formRoundTrip() = runBlocking {
        val file=fixture("fields")
        val output=File.createTempFile("saved-", ".pdf",ctx.cacheDir)
        fun fields(src: File) = PdfRenderer(ParcelFileDescriptor.open(src,ParcelFileDescriptor.MODE_READ_ONLY)).use { pdf ->
            pdf.openPage(0).use { it.formWidgetInfos }
        }
        try {
            val source=fields(file)
            val changes=source.mapNotNull { field ->
                val id=field.widgetIndex
                when (field.widgetType) {
                    Field.WIDGET_TYPE_TEXTFIELD -> Edit.Builder(Edit.EDIT_TYPE_SET_TEXT,0,id).setText("2026-12-28").build()
                    Field.WIDGET_TYPE_COMBOBOX -> Edit.Builder(Edit.EDIT_TYPE_SET_INDICES,0,id).setSelectedIndices(intArrayOf(1)).build()
                    Field.WIDGET_TYPE_CHECKBOX,Field.WIDGET_TYPE_RADIOBUTTON -> {
                        val r=field.widgetRect
                        if (field.widgetType==Field.WIDGET_TYPE_RADIOBUTTON && r.left<50) null
                        else Edit.Builder(Edit.EDIT_TYPE_CLICK,0,id).setClickPoint(android.graphics.Point(r.centerX(),r.centerY())).build()
                    }
                    else -> null
                }
            }
            check(changes.size==5) { source.toString() }
            saveFields(ctx.contentResolver, Entry(Uri.fromFile(file),"fields",file.length(),0,false),
                0,changes,ctx.cacheDir,Uri.fromFile(output))
            fun controlPixels(src:File)=PdfRenderer(ParcelFileDescriptor.open(src,ParcelFileDescriptor.MODE_READ_ONLY)).use { pdf ->
                pdf.openPage(0).use { page ->
                    val bmp=androidx.core.graphics.createBitmap(page.width*2,page.height*2)
                    bmp.eraseColor(Color.WHITE)
                    page.render(bmp,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    page.formWidgetInfos.filter { it.widgetType==Field.WIDGET_TYPE_CHECKBOX || it.widgetType==Field.WIDGET_TYPE_RADIOBUTTON }.map {
                        val r=it.widgetRect
                        var dark=0
                        for(y in 2*r.top+5 until 2*r.bottom-5) for(x in 2*r.left+5 until 2*r.right-5)
                            if(Color.red(bmp.getPixel(x,y))<100) dark++
                        dark
                    }
                }
            }
            val originalPixels=controlPixels(file)
            val editedPixels=controlPixels(output)
            check(originalPixels.size==3 && editedPixels[0]>originalPixels[0] && editedPixels[1]<originalPixels[1] && editedPixels[2]>originalPixels[2]) {
                "Button states $originalPixels -> $editedPixels"
            }
            val result=fields(output)
            check(result.count { it.textValue=="2026-12-28" }==2) { result.toString() }
            check(result.first { it.widgetType==Field.WIDGET_TYPE_COMBOBOX }.listItems[1].isSelected)
            check(fields(file).any { it.textValue=="Sample" })
        } finally { file.delete();output.delete() }
        Unit
    }
}

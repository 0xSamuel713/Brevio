package app.local.pdf

import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.graphics.pdf.models.FormEditRecord as Edit
import android.net.Uri
import android.provider.DocumentsContract as DC
import androidx.compose.ui.geometry.Offset
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test

class BoundaryTest {
    private val test=InstrumentationRegistry.getInstrumentation()
    private val app=test.targetContext.applicationContext as ReaderApplication
    private val cr=app.contentResolver
    private fun uri(f:File)=Uri.fromFile(f)
    private suspend fun sample(name:String, action:suspend (PdfSession,File,File)->Unit) {
        val src=File.createTempFile("edge-", ".pdf",app.cacheDir)
        val out=File.createTempFile("edge-copy-", ".pdf",app.cacheDir)
        val d=PdfSession()
        try {
            test.context.assets.open("$name.pdf").use { input -> src.outputStream().use { input.copyTo(it) } }
            check(d.open(cr,uri(src),byteArrayOf())>0)
            action(d,src,out)
        }finally{d.close();src.delete();out.delete()}
    }
    @Test fun rejectCopyAliases()=runBlocking {
        val root=DC.buildTreeDocumentUri("com.android.externalstorage.documents","primary:Download")
        val source=DC.buildDocumentUriUsingTree(root,"primary:Download/original.pdf")
        val direct=DC.buildDocumentUri(root.authority!!,"primary:Download/original.pdf")
        check(runCatching {cr.requireSeparateOutput(source,direct)}.exceptionOrNull() is IllegalArgumentException)
        sample("navigation") {doc,file,output->
            val hash=fingerprint(cr,uri(file))
            // Two paths to a single inode without requesting hard-link privileges.
            val src=uri(file)
            val alias=Uri.fromFile(File(file.parentFile,"./"+file.name))
            check(src!=alias && fingerprint(cr,alias)==hash)
            check(runCatching {copyCompletePdf(cr,src,alias)}.exceptionOrNull() is IllegalArgumentException)
            check(runCatching {saveAttachment(cr,alias,src,byteArrayOf(33))}.exceptionOrNull() is IllegalArgumentException)
            val note=listOf(Mark(1,Color.BLACK,1f,listOf(Offset(.2f,.2f)),"Copy safety"))
            doc.commit(app,src,uri(output),marks=note)
            check(runCatching {doc.commit(app,src,alias,marks=note)}.exceptionOrNull() is IllegalArgumentException)
            check(hash==fingerprint(cr,src))
            copyCompletePdf(cr,src,uri(output))
            check(hash==fingerprint(cr,uri(output)))
        }
    }
    @Test fun aspectRatios()=runBlocking {
        sample("ratios"){d,_,_->
            for(i in 0..3) for(turn in 0..3){
                val bmp=d.page(i,1080,turn)
                check(bmp.width in 1..8192 && bmp.height in 1..8192 && bmp.width*bmp.height<=4194304)
                check((bmp.width>bmp.height)==((i+turn)%2==1))
            }
        }
    }
    @Test fun layeredVisibility()=runBlocking {
        sample("locked-layers"){d,src,_->
            val hash=fingerprint(cr,uri(src))
            val groups=JSONArray(d.inspect("layers"))
            val red=groups.getJSONObject(0)
            val blue=groups.getJSONObject(1)
            check(!red.getBoolean("visible") && blue.getBoolean("locked"))
            check(d.page(0,200,0).getPixel(40,40)==Color.WHITE)
            d.preview(app,JSONObject().put(red.getString("id"),true).put(blue.getString("id"),false))
            val after=d.page(0,200,0)
            check(after.getPixel(40,40)==Color.RED && after.getPixel(160,40)==Color.BLUE)
            d.preview(app,JSONObject())
            check(d.page(0,200,0).getPixel(40,40)==Color.WHITE && hash==fingerprint(cr,uri(src)))
        }
    }
    @Test fun linksAndAttachment()=runBlocking {
        sample("navigation"){d,src,out->
            for(turn in 0..3) {
                val links=d.navigation(10+turn,0)
                check(links.any{it.first==1} && links.any{it.first==-1 && it.second.endsWith("https://example.org/")})
                for((_,info) in links){
                    val r=info.substringBefore('\t').split(',').map(String::toInt)
                    check(r.size==4 && r[0]<r[2] && r[1]<r[3] && r.all{it in 0..10000})
                }
            }
            val data=requireNotNull(d.attachment(0))
            check(d.attachment(1)==null)
            saveAttachment(cr,uri(out),uri(src),data)
            check(out.readText()=="Local PDF")
            check(runCatching {saveAttachment(cr,uri(src),uri(src),data)}.isFailure)
        }
    }
    @Test fun stylesSurviveMerge()=runBlocking {
        sample("colors"){d,source,out->
            val marks=listOf(9,10,12,15,15).mapIndexed {i,kind->
                val y=if(i>=3) .75f else .1f+i*.2f
                Mark(kind,if(i==4) Color.BLUE else 0x7fff0000,if(i==4) 7f else 2f,
                    listOf(Offset(.54f,y),Offset(.88f,y+.1f)),"")
            }
            d.commit(app,uri(source),uri(out),marks=marks)
            val saved=PdfSession()
            try{
                check(saved.open(cr,uri(out),byteArrayOf())==2)
                val payload=JSONObject(saved.inspect("comments"))
                val entries=payload.getJSONArray("items")
                check((0..4).map{entries.getJSONObject(it).getString("kind")}==listOf("Highlight","Underline","StrikeOut","Ink","Ink"))
                val ink=entries.getJSONObject(4)
                check(ink.getJSONArray("C").getDouble(2)>.99)
                check((ink.optDouble("width",ink.optJSONArray("Border")?.optDouble(2) ?: 0.0))==7.0) {ink.toString()}
                check(entries.getJSONObject(3).getDouble("CA") in .48.. .52)
                val bmp=saved.page(0,800,0)
                for(i in 0..3){
                    val y=if(i==3) 300 else 40+i*80
                    check((y-5..y+45).any { row -> bmp.getPixel(565,row)!=Color.WHITE }) {"missing rendered type $i"}
                }
                repeat(2){
                    d.commit(app,uri(source),uri(source),request=JSONObject().put("op","merge").put("data",payload))
                    check(JSONObject(d.inspect("comments")).getJSONArray("items").length()==5)
                }
            }finally{saved.close()}
        }
    }
    @Test fun preserveChangedOriginalAndRestore()=runBlocking {
        sample("colors"){d,src,_->
            val original=src.readBytes()
            val draft=listOf(Mark(1,Color.BLACK,1f,listOf(Offset(.2f,.2f)),"Test"))
            check(src.setLastModified(src.lastModified()+5000))
            check(runCatching {d.commit(app,uri(src),uri(src),marks=draft)}.exceptionOrNull()?.message=="changed")
            check(src.readBytes().contentEquals(original))
            var keep=false
            check(runCatching{withRollback({src.writeText("partial");error("write")},{src.writeBytes(original)},{keep=true})}.isFailure)
            check(!keep && src.readBytes().contentEquals(original))
            check(runCatching{withRollback({error("write")},{error("rollback")},{keep=true})}.exceptionOrNull()?.message=="recover")
            check(keep)
        }
    }
    @Test fun multipageFields()=runBlocking {
        sample("multipage-form"){d,src,out->
            fun values(file:File)=PdfRenderer(cr.openFileDescriptor(uri(file),"r")!!).use { r ->
                (0 until r.pageCount).flatMap { page ->r.openPage(page).use {p->p.formWidgetInfos.map {it.textValue.orEmpty()} } }
            }
            val before=values(src)
            check(before==listOf("First page","Read only","Second page"))
            val edit=Edit.Builder(Edit.EDIT_TYPE_SET_TEXT,1,0).setText("Revised").build()
            saveFields(cr,Entry(uri(src),src.name,src.length(),0,false),1,listOf(edit),app.cacheDir,uri(out))
            check(values(out)==listOf("First page","Read only","Revised"))
            d.commit(app,uri(src),uri(out),request=JSONObject().put("op","clear_form"))
            check(values(out)==listOf("","Read only","") && values(src)==before)
        }
    }
    @Test fun signatureEdgeAndSpeech(){
        val ink=Signature(listOf(listOf(Offset.Zero,Offset(1f,1f))),.3f).place(Offset(.99f,.99f),1f,Color.BLACK,1f).map{it.copy(group=9)}
        val expanded=transformSignature(ink,9,0f,0f,1.5f)
        check(expanded.first().points.first().x<ink.first().points.first().x)
        check(expanded.first().points.last().x<=1f)
        val moved=transformSignature(expanded,9,-2f,-2f,1f)
        check(moved.first().points.first()==Offset.Zero)
        val input="abc😀中文。Bonjour ".repeat(100)
        val chunks=speechChunks(input,4)
        check(chunks.joinToString("")==input && chunks.all {it.length<=4 && !it.last().isHighSurrogate()})
    }
    @Test fun foldersAndCopy()=runBlocking {
        val tree=cr.persistedUriPermissions.firstOrNull {
            DC.isTreeUri(it.uri) && DC.getTreeDocumentId(it.uri)=="primary:Download/ReaderQA03"
        }?.uri
        org.junit.Assume.assumeTrue(tree!=null)
        val root=root(requireNotNull(tree))
        val (files,limited)=scanFolder(cr,root)
        check(!limited && files.any {it.name=="Long-check.pdf"})
        val seed=files.first{it.name=="Seed.pdf"}
        check(sortedFolder(files,"sEEd",0).single()==seed)
        check(sortedFolder(files,"",2).first().size>seed.size)
        check(sortedFolder(files,"",1).zipWithNext().all{it.first.modified>=it.second.modified})
        check(creationMillis(1750000000)==1750000000000L && creationMillis(-1)<0)
        val target=DC.createDocument(cr,root,"application/pdf","export-${java.util.UUID.randomUUID()}.pdf")!!
        try {
            copyCompletePdf(cr,seed.uri,target)
            val direct=DC.buildDocumentUri(requireNotNull(target.authority),DC.getDocumentId(target))
            check(target!=direct)
            check(runCatching {copyCompletePdf(cr,target,direct)}.exceptionOrNull() is IllegalArgumentException)
            check(fingerprint(cr,seed.uri)==fingerprint(cr,target))
        } finally {DC.deleteDocument(cr,target)}
    }
    @Test fun clearIsolatedLibrary()=runBlocking {
        val files=List(25) {File.createTempFile("hist-", ".pdf",app.cacheDir)}
        val lib=Library(app,null)
        try {
            for(f in files){
                val entry=lib.opened(uri(f))
                lib.mark(entry.uri,0,true)
                lib.star(entry)
            }
            check(lib.recent().size==files.size)
            lib.forget(lib.recent())
            check(lib.recent().isEmpty() && files.all {it.exists() && lib.marks(uri(it)).isEmpty()})
        } finally {lib.close();files.forEach {it.delete()}}
    }
}

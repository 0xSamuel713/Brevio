package app.local.pdf

import android.net.Uri
import android.speech.tts.TextToSpeech
import android.provider.DocumentsContract as DC
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.*
import org.junit.Test
import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import org.junit.Rule
import android.graphics.pdf.PdfRenderer
import android.graphics.pdf.models.FormEditRecord as Edit
import android.graphics.pdf.models.FormWidgetInfo as Field
import org.junit.Assume.assumeTrue

class ServicesTest {
    @get:Rule val ui=createEmptyComposeRule()
    private val test=InstrumentationRegistry.getInstrumentation()
    private val app=test.targetContext.applicationContext as ReaderApplication
    private val db=app.library
    private val cr=app.contentResolver
    @Test fun offlineVoice()=runBlocking {
        val initialized=CompletableDeferred<Int>()
        val spoken=CompletableDeferred<Boolean>()
        val tts=TextToSpeech(app) { initialized.complete(it) }
        val tmp=File.createTempFile("local-voice-", ".wav",app.cacheDir)
        try {
            assumeTrue("No speech engine",withTimeout(15000){initialized.await()}==TextToSpeech.SUCCESS)
            val voice=localVoice(tts,"en")
            assumeTrue("English offline voice unavailable",voice!=null)
            check(tts.setVoice(voice!!)==TextToSpeech.SUCCESS)
            tts.setOnUtteranceProgressListener(object:android.speech.tts.UtteranceProgressListener(){
                override fun onStart(id:String) {}
                override fun onDone(id:String) {spoken.complete(true)}
                @Deprecated("Platform callback")
                override fun onError(id:String) {spoken.complete(false)}
            })
            check(tts.synthesizeToFile("Local reading",android.os.Bundle(),tmp,"test")==TextToSpeech.SUCCESS)
            check(withTimeout(20000){spoken.await()} && tmp.length()>44)
            val started=CompletableDeferred<Unit>()
            val stopped=CompletableDeferred<Unit>()
            tts.setOnUtteranceProgressListener(object:android.speech.tts.UtteranceProgressListener(){
                override fun onStart(id:String) {started.complete(Unit)}
                override fun onStop(id:String,interrupted:Boolean) {stopped.complete(Unit)}
                override fun onDone(id:String) {}
                @Deprecated("Platform callback")
                override fun onError(id:String) {}
            })
            val params=android.os.Bundle().apply{putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME,0f)}
            check(tts.speak("Test document. ".repeat(30),TextToSpeech.QUEUE_FLUSH,params,"speak")==TextToSpeech.SUCCESS)
            withTimeout(15000){started.await()}
            check(tts.stop()==TextToSpeech.SUCCESS)
            withTimeout(10000){stopped.await()}
        } finally {tts.stop();tts.shutdown();tmp.delete()}
    }
    @Test fun authorizedFolder()=runBlocking {
        val tree=cr.persistedUriPermissions.firstOrNull {
            it.isReadPermission && it.isWritePermission && it.uri.authority=="com.android.externalstorage.documents" &&
                DC.isTreeUri(it.uri) && DC.getTreeDocumentId(it.uri)=="primary:Download/ReaderQA03"
        }?.uri
        assumeTrue("Open Seed.pdf via the dedicated QA tree first",tree!=null)
        val folder=root(requireNotNull(tree))
        val rows=children(cr,folder)
        val sub=rows.first { it.name=="Destination" && it.dir }
        val seed=rows.first {it.name=="Seed.pdf"}
        check(seed.modified>0 && seed.size>0 && rows.first().dir)
        val suffix=java.util.UUID.randomUUID()
        val name="copy-$suffix.pdf"
        val source=requireNotNull(DC.createDocument(cr,sub.uri,"application/pdf",name))
        var current=source
        var copy:Uri?=null
        try {
            cr.openInputStream(seed.uri)!!.use { input ->cr.openOutputStream(source)!!.use { input.copyTo(it) } }
            val node=children(cr,sub.uri).single{it.name==name}
            transferFile(cr,db,node,tree,"copy")
            copy=children(cr,folder).single{it.name==name}.uri
            check(fingerprint(cr,copy)==fingerprint(cr,seed.uri))
            val changed="renamed-$suffix.pdf"
            db.opened(source)
            db.mark(source,1,true)
            editFile(cr,db,source,"rename",changed)
            val renamed=children(cr,sub.uri).single{it.name==changed}
            current=renamed.uri
            check(db.marks(current)==listOf(1))
            transferFile(cr,db,renamed,tree,"move")
            current=children(cr,folder).single{it.name==changed}.uri
            check(children(cr,sub.uri).none{it.name==changed})
            check(db.marks(current)==listOf(1) && fingerprint(cr,current)==fingerprint(cr,seed.uri))
            editFile(cr,db,current,"delete","")
            check(children(cr,folder).none{it.name==changed} && db.marks(current).isEmpty())
        } finally {
            if(copy!=null) runCatching {DC.deleteDocument(cr,copy)}
            runCatching { DC.deleteDocument(cr,current) }
            db.relocate(current,null,"")
        }
    }

    @Test fun savedCopiesThroughIntents() {
        val tree=cr.persistedUriPermissions.firstOrNull {
            it.isReadPermission && it.isWritePermission && it.uri.authority=="com.android.externalstorage.documents" &&
                DC.isTreeUri(it.uri) && DC.getTreeDocumentId(it.uri)=="primary:Download/ReaderQA03"
        }?.uri
        assumeTrue("Open Seed.pdf in the test folder first",tree!=null)
        val folder=root(requireNotNull(tree))
        for(sample in listOf("fields","colors")){
            val dest=requireNotNull(DC.createDocument(cr,folder,"application/pdf","qa-${java.util.UUID.randomUUID()}.pdf"))
            val input=File.createTempFile("send-", ".pdf",app.cacheDir)
            try {
                test.context.assets.open("$sample.pdf").use { source ->input.outputStream().use { source.copyTo(it) } }
                val src=Uri.fromFile(input)
                runBlocking {
                    if(sample=="fields") {
                        fun firstText(uri:Uri)=PdfRenderer(cr.openFileDescriptor(uri,"r")!!).use { pdf ->
                            pdf.openPage(0).use { page->page.formWidgetInfos.first {it.widgetType==Field.WIDGET_TYPE_TEXTFIELD} }
                        }
                        val change=Edit.Builder(Edit.EDIT_TYPE_SET_TEXT,0,firstText(src).widgetIndex).setText("QA").build()
                        saveFields(cr,Entry(src,input.name,input.length(),0,false),0,listOf(change),app.cacheDir,dest)
                        check(firstText(dest).textValue=="QA")
                    } else {
                        val d=PdfSession()
                        try {
                            check(d.open(cr,src,byteArrayOf())==2)
                            val marks=Signature(outlines("AJ",false),.3f).place(androidx.compose.ui.geometry.Offset(.2f,.2f),2f,android.graphics.Color.BLACK,1f)
                            d.commit(app,src,dest,marks=marks)
                        } finally {d.close()}
                    }
                }
                val send=pdfShareIntent(dest).setClass(app,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val view=Intent(Intent.ACTION_VIEW).setDataAndType(dest,"application/pdf").setClass(app,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                for(intent in listOf(send,view)){
                    ActivityScenario.launch<MainActivity>(intent).use {
                        ui.waitUntil(15000) { ui.onAllNodesWithContentDescription(app.getString(R.string.page_no,1)).fetchSemanticsNodes().isNotEmpty() }
                        check(runBlocking {db.recent().first().uri}==dest)
                    }
                }
            } finally {
                dbCleanup(dest)
                input.delete()
            }
        }
    }
    private fun dbCleanup(uri:Uri) {
        runBlocking { db.relocate(uri,null,"") }
        DC.deleteDocument(cr,uri)
    }
}

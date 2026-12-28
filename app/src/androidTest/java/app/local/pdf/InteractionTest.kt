package app.local.pdf

import android.net.Uri
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsActions
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import java.io.File

class InteractionTest {
    @get:Rule val ui=createEmptyComposeRule()
    private val test=InstrumentationRegistry.getInstrumentation()
    private val app=test.targetContext.applicationContext as ReaderApplication
    private fun str(id:Int)=app.getString(id)
    private fun waitFor(m:SemanticsMatcher) {
        ui.waitUntil(12000){ui.onAllNodes(m).fetchSemanticsNodes().isNotEmpty()}
    }
    private fun hit(m:SemanticsMatcher) {
        waitFor(m)
        ui.onAllNodes(m).onLast().performClick()
    }
    private fun button(id:Int)=hit(hasText(str(id)))
    private fun mode(id:Int) {button(R.string.read_settings);button(id)}
    private fun page(i:Int)=hasContentDescription(app.getString(R.string.page_no,i))
    private fun run(name:String,body:(ActivityScenario<MainActivity>)->Unit) {
        val file=File.createTempFile("ui-", ".pdf", app.cacheDir)
        test.context.assets.open("$name.pdf").use { source -> file.outputStream().use { source.copyTo(it) } }
        val item=runBlocking {app.library.opened(Uri.fromFile(file))}
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                hit(hasText(item.name))
                waitFor(page(1))
                body(it)
                ui.waitForIdle()
            }
        } finally {runBlocking{app.library.forget(listOf(item))};file.delete()}
    }
    @Test fun layoutAndJump()=run("long") {
        mode(R.string.pair)
        waitFor(page(2))
        button(R.string.next_page)
        waitFor(page(3))
        hit(hasText("3 / 1001"))
        ui.onNode(hasSetTextAction()).performTextInput("1001")
        button(R.string.jump)
        waitFor(page(1001))
        ui.onNodeWithText(str(R.string.next_page)).assertIsNotEnabled()
        mode(R.string.grid)
        waitFor(hasText("1001"))
        hit(page(1001))
        waitFor(hasText("1001 / 1001"))
        button(R.string.previous)
        waitFor(page(1000))
    }
    @Test fun scrollAndSwipe()=run("long") {
        mode(R.string.scroll)
        waitFor(page(2))
        ui.onNode(page(1)).performTouchInput { swipeUp() }
        ui.waitForIdle()
        ui.waitUntil(10000){ ui.onAllNodesWithText("1 / 1001").fetchSemanticsNodes().isEmpty() }
        hit(hasText(" / 1001",substring=true))
        ui.onNode(hasSetTextAction()).performTextInput("1")
        button(R.string.jump)
        mode(R.string.horizontal)
        waitFor(page(1))
        ui.onNode(page(1)).performTouchInput {swipeLeft()}
        waitFor(hasText("2 / 1001"))
        ui.onNode(page(2)).performTouchInput {swipeRight()}
        waitFor(hasText("1 / 1001"))
    }
    @Test fun gesturesAndFullScreen()=run("colors") {
        val frame=hasClickAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription)
        waitFor(frame)
        val view=ui.onNode(frame)
        view.performTouchInput {doubleClick(center)}
        ui.waitUntil(5000){view.fetchSemanticsNode().config[SemanticsProperties.StateDescription]!="100%"}
        view.performTouchInput {advanceEventTime(600); doubleClick(center)}
        waitFor(hasStateDescription("100%"))
        view.performTouchInput {
            advanceEventTime(600)
            down(0,center-Offset(60f,0f));down(1,center+Offset(60f,0f))
            for(i in 1..10) {
                updatePointerTo(0,center-Offset(60f+18*i,0f))
                updatePointerTo(1,center+Offset(60f+18*i,0f))
                move()
            }
            up(1); up(0)
        }
        ui.waitUntil(5000){ view.fetchSemanticsNode().config[SemanticsProperties.StateDescription]!="100%" }
        view.performClick()
        ui.waitUntil(6000){ui.onAllNodesWithText(str(R.string.find)).fetchSemanticsNodes().isEmpty()}
        view.performClick()
        waitFor(hasText(str(R.string.find)))
    }
    @Test fun drawingAndHistory()=run("colors") {
        button(R.string.ink)
        val surface=hasContentDescription(str(R.string.editor))
        waitFor(surface)
        ui.onNode(surface).performTouchInput {swipe(topLeft+Offset(60f,60f),center)}
        ui.onNodeWithText(str(R.string.undo)).assertIsEnabled()
        button(R.string.undo)
        ui.onNodeWithText(str(R.string.save_edits)).assertIsNotEnabled()
        button(R.string.redo)
        ui.onNodeWithText(str(R.string.save_edits)).assertIsEnabled()
        ui.onNodeWithText(str(R.string.style)).performScrollTo().performClick()
        hit(hasContentDescription(str(R.string.red_ink)))
        ui.onNodeWithContentDescription(str(R.string.red_ink)).assertIsSelected()
        val sliders=ui.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
        sliders[0].performSemanticsAction(SemanticsActions.SetProgress){it(7f)}
        sliders[1].performSemanticsAction(SemanticsActions.SetProgress){it(.5f)}
        waitFor(hasText("50%",substring=true))
        button(R.string.done)
        button(R.string.save_edits)
        waitFor(hasText(str(R.string.write_src)))
    }
    @Test fun signaturePadAndPlacement()=run("colors") {
        button(R.string.sign)
        val pad=hasContentDescription(str(R.string.signature_pad))
        waitFor(pad)
        ui.onNode(pad).performTouchInput {swipe(topLeft+Offset(24f,24f),center)}
        button(R.string.place_now)
        val surface=hasContentDescription(str(R.string.editor))
        waitFor(surface)
        ui.onNode(surface).performTouchInput {click(center)}
        for (label in listOf("←","↑","−","+","×")) hit(hasText(label))
        ui.onNodeWithText(str(R.string.save_edits)).assertIsNotEnabled()
        ui.onNode(surface).performTouchInput {click(center)}
        ui.onNodeWithText(str(R.string.save_edits)).assertIsEnabled()
    }
    @Test fun selectionAndClipboard()=run("navigation") {
        mode(R.string.reflow)
        val text=hasText("Reader reader",substring=true)
        waitFor(text)
        ui.onNode(text).performSemanticsAction(SemanticsActions.SetSelection) {check(it(0,6,false))}
        ui.onNodeWithText(str(R.string.share_text)).assertIsEnabled()
        val monitor=object:android.app.Instrumentation.ActivityMonitor(){
            var payload:android.content.Intent?=null
            override fun onStartActivity(intent:android.content.Intent):android.app.Instrumentation.ActivityResult? {
                if(intent.action!=android.content.Intent.ACTION_CHOOSER) return null
                payload=intent.getParcelableExtra(android.content.Intent.EXTRA_INTENT,android.content.Intent::class.java)
                return android.app.Instrumentation.ActivityResult(android.app.Activity.RESULT_CANCELED,null)
            }
        }
        test.addMonitor(monitor)
        try {
            button(R.string.share_text)
            ui.waitForIdle()
            check(monitor.payload?.type=="text/plain" && monitor.payload?.getStringExtra(android.content.Intent.EXTRA_TEXT)=="Reader")
        } finally {test.removeMonitor(monitor)}
        button(R.string.copy)
        ui.runOnIdle {
            val copied=app.getSystemService(android.content.ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text
            check(copied.toString()=="Reader")
        }
    }
    @Test fun findBothDirections()=run("unicode") {
        button(R.string.find)
        ui.onNode(hasSetTextAction()).performTextInput("reader")
        waitFor(hasText("1 / 4"))
        waitFor(page(1))
        val bmp=ui.onNode(page(1)).captureToImage().asAndroidBitmap().copy(android.graphics.Bitmap.Config.ARGB_8888,false)
        var active=0
        var other=0
        for(y in 0 until bmp.height step 2) for (x in 0 until bmp.width step 2) {
            val c=bmp.getPixel(x,y)
            if(android.graphics.Color.red(c)>240 && android.graphics.Color.blue(c)<175) {
                if(android.graphics.Color.green(c)<217) active++ else other++
            }
        }
        check(active>10 && other>10) { "Search pixels $active / $other" }
        button(R.string.prev_hit)
        waitFor(hasText("4 / 4"))
        waitFor(page(2))
        button(R.string.next_hit)
        waitFor(hasText("1 / 4"))
        waitFor(page(1))
    }

    @Test fun displayControls()=run("colors") { scenario ->
        mode(R.string.appearance)
        for (id in listOf(R.string.night_color,R.string.paper_color,R.string.inverse_color,R.string.original_color)) {
            button(id)
            ui.onNodeWithText(str(id)).assertIsSelected()
        }
        ui.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)).performSemanticsAction(SemanticsActions.SetProgress){it(.6f)}
        val awake=ui.onNodeWithText(str(R.string.awake))
        if(!awake.fetchSemanticsNode().config[SemanticsProperties.Selected]) awake.performClick()
        ui.waitForIdle()
        scenario.onActivity {
            check(kotlin.math.abs(it.window.attributes.screenBrightness-.6f)<.01f)
            check(it.window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON!=0)
        }
        button(R.string.reset_light)
        button(R.string.awake)
        ui.waitForIdle()
        scenario.onActivity {
            check(it.window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON==0)
            check(it.window.attributes.screenBrightness<0)
        }
    }
    @Test fun themePreference() {
        val prefs=app.prefs()
        val before=prefs.all["dark"] as? Boolean
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                button(R.string.settings)
                val toggle=ui.onNodeWithContentDescription(str(R.string.dark_option))
                val shades=mutableListOf<Int>()
                repeat(2) {
                    toggle.performClick()
                    ui.waitForIdle()
                    val rendered=ui.onAllNodes(isRoot()).onFirst().captureToImage().asAndroidBitmap().copy(android.graphics.Bitmap.Config.ARGB_8888,false)
                    val pixel=rendered.getPixel(rendered.width/2,rendered.height-50)
                    shades.add(android.graphics.Color.red(pixel))
                    if (prefs.getBoolean("dark",false)) toggle.assertIsOn() else toggle.assertIsOff()
                }
                check(kotlin.math.abs(shades[0]-shades[1])>70) {shades.toString()}
                button(R.string.done)
            }
        } finally {
            if(before==null) prefs.edit().remove("dark").apply() else prefs.edit().putBoolean("dark",before).apply()
        }
    }

    @Test fun resumeFavoriteAndBookmark()=run("navigation"){
        button(R.string.next_page)
        waitFor(page(2))
        button(R.string.more)
        button(R.string.marks)
        button(R.string.add_mark)
        waitFor(hasText(str(R.string.remove_mark)))
        button(R.string.close)
        val name=runBlocking {app.library.recent().first().name}
        button(R.string.back)
        waitFor(hasText(name))
        // The file and its buttons have independent semantics. Match only this row.
        val row=ui.onNodeWithText(name).fetchSemanticsNode().boundsInRoot
        val sameRow=SemanticsMatcher("center within file row") {
            it.boundsInRoot.center.y in row.top..row.bottom
        }
        ui.onNode(hasText(str(R.string.favorite)) and sameRow).performClick()
        waitFor(hasText(str(R.string.unstar)) and sameRow)
        ui.onAllNodesWithText(str(R.string.favorite)).onFirst().performClick()
        hit(hasText(name))
        waitFor(page(2))
        button(R.string.more)
        button(R.string.marks)
        button(R.string.remove_mark)
        waitFor(hasText(str(R.string.add_mark)))
    }

    private fun snapshot(i:Int):android.graphics.Bitmap {
        waitFor(page(i))
        ui.waitForIdle()
        return ui.onNode(page(i)).captureToImage().asAndroidBitmap().copy(android.graphics.Bitmap.Config.ARGB_8888,false)
    }
    @Test fun fitPixels()=run("ratios") {
        fun redWidth(b:android.graphics.Bitmap):Int {
            return (0 until b.width).count { x ->
                val c=b.getPixel(x,b.height/4)
                android.graphics.Color.red(c)>230 && android.graphics.Color.green(c)<20
            }
        }
        val fit=snapshot(1)
        check(kotlin.math.abs(redWidth(fit)-fit.height/6)<5)
        mode(R.string.fit_width)
        val wide=snapshot(1)
        check(redWidth(wide)>wide.width-5) { "width ${redWidth(wide)} of ${wide.width}" }
        mode(R.string.fit_page)
        check(kotlin.math.abs(redWidth(snapshot(1))-fit.height/6)<5)
    }
    @Test fun displayPixels()=run("colors") {
        for((id,rgb) in listOf(R.string.paper_color to intArrayOf(97,79,56),
            R.string.night_color to intArrayOf(21,215,205), R.string.inverse_color to intArrayOf(0,255,255),
            R.string.original_color to intArrayOf(255,0,0))){
            mode(R.string.appearance)
            button(id)
            button(R.string.close)
            val b=snapshot(1)
            val c=b.getPixel(b.width/4,b.height/2)
            val sample=intArrayOf(android.graphics.Color.red(c),android.graphics.Color.green(c),android.graphics.Color.blue(c))
            check(sample.indices.all{kotlin.math.abs(sample[it]-rgb[it])<6}) {"${str(id)} ${sample.toList()}"}
        }
    }
    @Test fun linkDialogs()=run("navigation"){
        val area=ui.onNode(page(1))
        area.performTouchInput {click(Offset(width/6f,center.y+width*(45f/300)))}
        waitFor(hasText("https://example.org/"))
        button(R.string.cancel)
        area.performTouchInput {advanceEventTime(600);click(Offset(width/6f,center.y+width*(85f/300)))}
        waitFor(page(2))
    }
    @Test fun highlightFromShortcut()=run("colors") {
        button(R.string.highlight)
        val surface=hasContentDescription(str(R.string.editor))
        waitFor(surface)
        ui.onNode(surface).performTouchInput {swipe(center,center+Offset(160f,70f))}
        val bmp=ui.onNode(surface).captureToImage().asAndroidBitmap().copy(android.graphics.Bitmap.Config.ARGB_8888,false)
        val p=bmp.getPixel(bmp.width/2+88,bmp.height/2+38)
        check(android.graphics.Color.red(p)>235 && android.graphics.Color.blue(p)<200)
        button(R.string.save_edits)
        waitFor(hasText(str(R.string.write_src)))
    }
    @Test fun localeDialogs()=run("navigation"){
        button(R.string.more)
        button(R.string.links)
        waitFor(hasText(app.getString(R.string.page_no,2)))
        button(R.string.close)
        mode(R.string.appearance)
        waitFor(hasText(str(R.string.paper_color)))
        button(R.string.close)
        button(R.string.more)
        button(R.string.forms)
        waitFor(hasText(str(R.string.no_fields)))
        button(R.string.close)
        button(R.string.back)
        button(R.string.settings)
        waitFor(hasText(str(R.string.dark_option)))
        button(R.string.done)
        // Do not tear down the activity while the settings dialog is being removed.
        ui.waitUntil(12000) { ui.onAllNodesWithText(str(R.string.dark_option)).fetchSemanticsNodes().isEmpty() }
        waitFor(hasText(str(R.string.open_pdf)))
    }

    @Test fun extremeScroll()=run("ratios") {
        hit(hasText("1 / 4"))
        ui.onNode(hasSetTextAction()).performTextInput("3")
        button(R.string.jump)
        waitFor(page(3))
        mode(R.string.scroll)
        waitFor(page(3))
        button(R.string.next_page)
        waitFor(page(4))
        waitFor(hasText("4 / 4"))
        ui.onNodeWithText(str(R.string.next_page)).assertIsNotEnabled()
    }
    @Test fun externalLinkIntent()=run("navigation"){
        val monitor=object:android.app.Instrumentation.ActivityMonitor(){
            var request:android.content.Intent?=null
            override fun onStartActivity(intent:android.content.Intent):android.app.Instrumentation.ActivityResult? {
                if(intent.action!=android.content.Intent.ACTION_VIEW) return null
                request=intent
                return android.app.Instrumentation.ActivityResult(android.app.Activity.RESULT_CANCELED,null)
            }
        }
        test.addMonitor(monitor)
        try {
            ui.onNode(page(1)).performTouchInput {click(Offset(width/6f,center.y+width*(45f/300)))}
            waitFor(hasText("https://example.org/"))
            check(monitor.request==null)
            button(R.string.open)
            ui.waitForIdle()
            check(monitor.request?.dataString=="https://example.org/" && monitor.request?.hasCategory(android.content.Intent.CATEGORY_BROWSABLE)==true)
        } finally {test.removeMonitor(monitor)}
    }
}

package app.local.pdf

import android.net.Uri
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import java.io.File

class ReaderUiTest {
    @get:Rule val ui = createEmptyComposeRule()
    private val test=InstrumentationRegistry.getInstrumentation()
    private val app=test.targetContext.applicationContext as ReaderApplication
    private fun visible(label:String) {
        ui.waitUntil(30000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    }
    private fun click(id:Int) {
        val label=app.getString(id)
        visible(label)
        ui.onAllNodesWithText(label).onFirst().performClick()
    }
    @Test fun formPreview() {
        val sample=File.createTempFile("preview-",".pdf",app.cacheDir)
        test.context.assets.open("fields.pdf").use { src -> sample.outputStream().use { src.copyTo(it) } }
        val entry=runBlocking { app.library.opened(Uri.fromFile(sample)) }
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                visible(entry.name)
                ui.onNodeWithText(entry.name).performClick()
                click(R.string.more)
                click(R.string.forms)
                val preview=app.getString(R.string.preview_form)
                ui.waitUntil(30000) { ui.onAllNodes(hasText(preview) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
                click(R.string.preview_form)
                ui.waitUntil(30000) { ui.onAllNodesWithContentDescription(preview).fetchSemanticsNodes().isNotEmpty() }
                ui.onNodeWithContentDescription(preview).assertIsDisplayed()
            }
        } finally {
            runBlocking { app.library.forget(listOf(entry)) }
            sample.delete()
        }
    }
    @Test fun libraryToReaderAndBack() {
        val sample=File.createTempFile("demo-", ".pdf", app.cacheDir)
        test.context.assets.open("navigation.pdf").use { source -> sample.outputStream().use { source.copyTo(it) } }
        val entry=runBlocking { app.library.opened(Uri.fromFile(sample)) }
        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                visible(entry.name)
                ui.onNodeWithText(entry.name).performClick()
                visible("1 / 2")
                click(R.string.next_page)
                visible("2 / 2")
                click(R.string.previous)
                visible("1 / 2")
                click(R.string.more)
                click(R.string.layers)
                visible(app.getString(R.string.empty_items))
                click(R.string.close)
                click(R.string.read_settings)
                click(R.string.fit_width)
                click(R.string.read_settings)
                click(R.string.reflow)
                visible(app.getString(R.string.share_text))
                click(R.string.close)
                click(R.string.find)
                ui.onNode(hasSetTextAction()).performTextInput("Reader")
                visible("1 / 2")
                click(R.string.close)
                click(R.string.highlight)
                visible(app.getString(R.string.undo))
                ui.onAllNodesWithText(app.getString(R.string.back)).onLast().performClick()
                ui.waitUntil(10000) { ui.onAllNodesWithText(app.getString(R.string.undo)).fetchSemanticsNodes().isEmpty() }
                visible(app.getString(R.string.find))
                click(R.string.back)
                click(R.string.settings)
                click(R.string.done)
            }
        } finally {
            runBlocking { app.library.forget(listOf(entry)) }
            sample.delete()
        }
    }
}

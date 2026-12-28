package app.local.pdf

import androidx.compose.ui.res.stringResource

import android.app.Activity
import android.speech.tts.TextToSpeech
import android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.text.input.TextFieldValue
import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val LocalPageFilter = compositionLocalOf<ColorFilter?> { null }

@Composable
internal fun pageFilter(mode: Int): ColorFilter? = remember(mode) {
    when (mode) {
        1 -> ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
            .38f,.70f,.14f,0f,0f, .31f,.62f,.11f,0f,0f, .22f,.47f,.10f,0f,0f, 0f,0f,0f,1f,0f)))
        2 -> ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
            -.78f,0f,0f,0f,220f, 0f,-.75f,0f,0f,215f, 0f,0f,-.68f,0f,205f, 0f,0f,0f,1f,0f)))
        3 -> ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
            -1f,0f,0f,0f,255f, 0f,-1f,0f,0f,255f, 0f,0f,-1f,0f,255f, 0f,0f,0f,1f,0f)))
        else -> null
    }
}

@Composable
internal fun ReadingWindow(activity: Activity, light: Float, awake: Boolean) {
    DisposableEffect(activity, light, awake) {
        val window = activity.window
        val old = window.attributes.screenBrightness
        val previous = window.attributes.flags and FLAG_KEEP_SCREEN_ON != 0
        window.attributes = window.attributes.apply { screenBrightness = light }
        if (awake) window.addFlags(FLAG_KEEP_SCREEN_ON)
        onDispose {
            window.attributes = window.attributes.apply { screenBrightness = old }
            if (!previous) window.clearFlags(FLAG_KEEP_SCREEN_ON)
        }
    }
}

@Composable
internal fun DisplayOptions(tint: Int, light: Float, awake: Boolean, setTint: (Int)->Unit,
                            setLight: (Float)->Unit, setAwake: (Boolean)->Unit, close: ()->Unit) {
    val uiRes=androidx.compose.ui.platform.LocalResources.current
    AlertDialog(onDismissRequest = close, title = { Text(stringResource(R.string.screen)) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            listOf(uiRes.getString(R.string.original_color), uiRes.getString(R.string.paper_color), uiRes.getString(R.string.night_color), uiRes.getString(R.string.inverse_color)).forEachIndexed { i, label ->
                FilterChip(i == tint, { setTint(i) }, { Text(label) })
            }
            Text(if (light < 0) uiRes.getString(R.string.default_light) else uiRes.getString(R.string.read_light)+" ${(light*100).toInt()}%")
            Slider(if (light < 0) .5f else light, setLight, valueRange = .03f..1f)
            TextButton({ setLight(-1f) }) { Text(stringResource(R.string.reset_light)) }
            FilterChip(awake, { setAwake(!awake) }, { Text(stringResource(R.string.awake)) })
        }
    }, confirmButton = { TextButton(close) { Text(stringResource(R.string.close)) } })
}

@Composable
internal fun Reflow(doc: PdfSession, page: Int, close: () -> Unit) {
    val uiRes=androidx.compose.ui.platform.LocalResources.current
    val context = LocalContext.current
    val lang = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language
    var text by remember { mutableStateOf<String?>(null) }
    var font by remember { mutableFloatStateOf(20f) }
    var engine by remember { mutableStateOf<TextToSpeech?>(null) }
    var ready by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    LaunchedEffect(page) {
        text = doc.text(page).replace("\r\n","\n").replace('\r','\n')
            .split(Regex("\\n[ \\t]*\\n+")).joinToString("\n\n"){it.replace('\n',' ')}
    }
    DisposableEffect(Unit) {
        val tts = TextToSpeech(context.applicationContext) { status ->
            ready = status == TextToSpeech.SUCCESS
            if (!ready) message = uiRes.getString(R.string.tts_error)
        }
        engine = tts
        onDispose { tts.stop(); tts.shutdown() }
    }
    val value = text.orEmpty()
    var field by remember(value) { mutableStateOf(TextFieldValue(value)) }
    val selected=if (field.selection.collapsed) "" else value.substring(field.selection.min,field.selection.max)
    AlertDialog(onDismissRequest = close, title = { Text(uiRes.getString(R.string.page_no, page+1)+" · "+uiRes.getString(R.string.reflow)) }, text = {
        Column {
            Slider(font, { font = it }, valueRange = 14f..38f)
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TextButton({
                    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("PDF",selected))
                },enabled=selected.isNotEmpty()) { Text(stringResource(R.string.copy)) }
                TextButton({
                    val send=textShareIntent(selected)
                    runCatching { context.startActivity(Intent.createChooser(send,null)) }
                        .onFailure { message=uiRes.getString(R.string.share_error) }
                },enabled=selected.isNotEmpty()) { Text(stringResource(R.string.share_text)) }
            }
            if(value.isBlank()) Text(if (text==null) uiRes.getString(R.string.extracting) else uiRes.getString(R.string.restricted_text))
            else BasicTextField(field,{field=it},Modifier.weight(1f,fill=false).fillMaxWidth().padding(4.dp),
                readOnly=true, textStyle=MaterialTheme.typography.bodyLarge.copy(color=LocalContentColor.current,
                    fontSize=font.sp,lineHeight=(font*1.55).sp))
            if (message.isNotEmpty()) Text(message)
        }
    }, confirmButton = { TextButton(close) { Text(stringResource(R.string.close)) } }, dismissButton = {
        Row {
            TextButton({
                val tts = engine ?: return@TextButton

                val voice=localVoice(tts,lang)
                if (voice == null || tts.setVoice(voice) != TextToSpeech.SUCCESS) message = uiRes.getString(R.string.tts_pack)
                else {
                    message = ""
                    tts.stop()
                    speechChunks(selected.ifEmpty { value }, TextToSpeech.getMaxSpeechInputLength()/2).forEachIndexed { i, part ->
                        if (tts.speak(part,TextToSpeech.QUEUE_ADD,null,"page-$page-$i")==TextToSpeech.ERROR) message=uiRes.getString(R.string.tts_error)
                    }
                }
            }, enabled = ready && value.isNotBlank()) { Text(stringResource(R.string.speak)) }
            TextButton({ engine?.stop() }) { Text(stringResource(R.string.stop)) }
        }
    })
}

internal fun textShareIntent(selection:String)=Intent(Intent.ACTION_SEND).apply {
    require(selection.isNotEmpty())
    type="text/plain"
    putExtra(Intent.EXTRA_TEXT,selection)
}

internal fun localVoice(tts:TextToSpeech,lang:String) = tts.voices.orEmpty().firstOrNull {
                    !it.isNetworkConnectionRequired && it.locale.language == lang &&
                        TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty()
                }

internal fun speechChunks(text:String,limit:Int):List<String> = buildList {
    require(limit>=2)
    var from=0
    while (from<text.length) {
        var end=minOf(text.length,from+limit)
        if(end<text.length){
            var pause=end-1
            while(pause>=from+limit/2 && text[pause] !in "。.！？\n ") pause--
            if(pause>=from+limit/2) end=pause+1
            if(text[end-1].isHighSurrogate()) end--
        }
        add(text.substring(from,end))
        from=end
    }
}

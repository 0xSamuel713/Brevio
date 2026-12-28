package app.local.pdf

import androidx.compose.ui.res.stringResource

import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*

// Signature coordinates are normalized in a 3:1 pad. The tap is the upper left.
internal data class Signature(val lines: List<List<Offset>>, val fraction: Float) {
    fun place(p: Offset, aspect: Float, color: Int, width: Float): List<Mark> {
        val w = minOf(fraction, 3f / aspect)
        val h = w * aspect / 3f
        val x = minOf(p.x, 1f - w)
        val y = minOf(p.y, 1f - h)
        return lines.map { line ->
            Mark(15, color, width, line.map { Offset(x + w*it.x, y + h*it.y) }, "")
        }
    }
}

// Convert the local font's outlines to standard ink strokes. No font or name leaves the device.
internal fun outlines(text: String, regular: Boolean): List<List<Offset>> {
    if (text.isBlank()) return emptyList()
    val paint = Paint().apply {
        textSize = 90f
        typeface = if (regular) Typeface.DEFAULT else Typeface.create("cursive", Typeface.NORMAL)
    }
    val path = Path()
    paint.getTextPath(text, 0, text.length, 0f, 0f, path)
    val bounds = android.graphics.RectF()
    @Suppress("DEPRECATION")
    path.computeBounds(bounds, true)
    if (bounds.isEmpty) return emptyList()
    val unit = maxOf(bounds.width(), bounds.height()*3f)
    val values = path.approximate(.5f)
    val lines = mutableListOf<MutableList<Offset>>()
    for (i in values.indices step 3) {
        if (i == 0 || values[i] == values[i-3]) lines.add(mutableListOf())
        lines.last().add(Offset((values[i+1]-bounds.left)/unit, (values[i+2]-bounds.top)*3f/unit))
    }
    return lines.filter { it.size > 1 }
}

@Composable
internal fun SignaturePad(cancel: () -> Unit, accept: (Signature) -> Unit) {
    val uiRes=androidx.compose.ui.platform.LocalResources.current
    var handwritten by remember { mutableStateOf(true) }
    var regular by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    var strokes by remember { mutableStateOf<List<List<Offset>>>(emptyList()) }
    var drawing by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var width by remember { mutableFloatStateOf(.35f) }
    val typed = remember(text, regular) { outlines(text, regular) }
    val lines = if (handwritten) strokes else typed
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    var has by remember { mutableStateOf(SavedInk.exists(context)) }
    var replace by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            runCatching { withContext(Dispatchers.IO) { SavedInk.trace(context,uri) } }
                .onSuccess { strokes = it; handwritten = true; status = uiRes.getString(R.string.ink_check) }
                .onFailure { status = uiRes.getString(R.string.ink_image_hint) }
        }
    }
    fun saveInk() {
        val sample = lines
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { SavedInk.write(context,sample) } }
                .onSuccess { has=true; status=uiRes.getString(R.string.stored_ink) }.onFailure { status=uiRes.getString(R.string.ink_limit) }
        }
    }
    if (replace) AlertDialog(onDismissRequest={replace=false},title={Text(uiRes.getString(R.string.replace_q))},
        confirmButton={ TextButton({ replace=false; saveInk() }){Text(uiRes.getString(R.string.replace_ink))} },
        dismissButton={ TextButton({replace=false}){Text(stringResource(R.string.cancel))} })
    AlertDialog(onDismissRequest = cancel, title = { Text(stringResource(R.string.sign)) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text(uiRes.getString(R.string.ink_notice), style = MaterialTheme.typography.bodySmall)
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                FilterChip(handwritten, { handwritten = true }, { Text(stringResource(R.string.ink)) })
                FilterChip(!handwritten && !regular, { handwritten = false; regular = false }, { Text(uiRes.getString(R.string.signature_pad)) })
                FilterChip(!handwritten && regular, { handwritten = false; regular = true }, { Text(uiRes.getString(R.string.type_ink)) })
            }
            if (!handwritten) {
                OutlinedTextField(text, { text = it.take(48) }, singleLine = true, label = { Text(uiRes.getString(R.string.fill_name)) })
                TextButton({ text = LocalDate.now().toString(); regular = true }) { Text(uiRes.getString(R.string.today)) }
            }
            Canvas(Modifier.fillMaxWidth().aspectRatio(3f).background(Color.White).semantics { contentDescription=uiRes.getString(R.string.signature_pad) }.pointerInput(handwritten) {
                if (!handwritten) return@pointerInput
                fun point(p: Offset) = Offset((p.x/size.width).coerceIn(0f,1f), (p.y/size.height).coerceIn(0f,1f))
                detectDragGestures(onDragStart = { drawing = listOf(point(it)) },
                    onDrag = { change, _ ->
                        change.consume()
                        if (drawing.size < 4096) drawing = drawing + point(change.position)
                    }, onDragCancel = { drawing = emptyList() },
                    onDragEnd = {
                        if (drawing.size > 1) strokes = strokes + listOf(drawing)
                        drawing = emptyList()
                    })
            }) {
                for (line in lines + listOf(drawing)) {
                    fun at(p: Offset) = Offset(p.x*size.width, p.y*size.height)
                    for (i in 1 until line.size) drawLine(Color.Black,at(line[i-1]),at(line[i]),2f)
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TextButton({ picker.launch(arrayOf("image/*")) }) { Text(uiRes.getString(R.string.image_ink)) }
                TextButton({ if (has) replace=true else saveInk() },enabled=lines.isNotEmpty()) { Text(uiRes.getString(R.string.save_ink)) }
                if (has) TextButton({ scope.launch {
                    runCatching { withContext(Dispatchers.IO) { SavedInk.read(context) } }
                        .onSuccess { strokes=it; handwritten=true; status="" }.onFailure {status=uiRes.getString(R.string.ink_error)}
                } }) { Text(uiRes.getString(R.string.load_ink)) }
            }
            if (status.isNotEmpty()) Text(status)
            if (handwritten) TextButton({ strokes = emptyList() }) { Text(uiRes.getString(R.string.clear_ink)) }
            Text(uiRes.getString(R.string.ink_width)+" ${(width*100).toInt()}%")
            Slider(width, { width = it }, Modifier.semantics {contentDescription=uiRes.getString(R.string.ink_width)}, valueRange = .1f.. .9f)
            Text(uiRes.getString(R.string.place_help), style = MaterialTheme.typography.bodySmall)
        }
    }, confirmButton = { TextButton({ accept(Signature(lines, width)) }, enabled = lines.isNotEmpty()) { Text(uiRes.getString(R.string.place_now)) } },
        dismissButton = { TextButton(cancel) { Text(stringResource(R.string.cancel)) } })
}

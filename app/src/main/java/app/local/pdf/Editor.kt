package app.local.pdf

import androidx.compose.ui.res.stringResource

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.activity.compose.LocalActivity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import kotlinx.coroutines.*
import java.io.File
import kotlin.math.abs

internal data class Mark(val type: Int, val argb: Int, val width: Float, val points: List<Offset>, val note: String, val group: Long = 0L) {
    fun touches(p:Offset):Boolean {
        if (type!=15) return p.x in (points.minOf{it.x}-.02f)..(points.maxOf{it.x}+.02f) &&
            p.y in (points.minOf{it.y}-.02f)..(points.maxOf{it.y}+.02f)
        for(i in 1 until points.size) {
            val a=points[i-1]
            val v=points[i]-a
            val t=(((p.x-a.x)*v.x+(p.y-a.y)*v.y)/v.getDistanceSquared().coerceAtLeast(1e-10f)).coerceIn(0f,1f)
            if((p-a-v*t).getDistance()<.013f+width/1200f) return true
        }
        return false
    }
    fun record() = listOf(type, argb, width, points.joinToString(",") {
        "${(it.x*10000).toInt()},${(it.y*10000).toInt()}"
    }, note.replace(charControl, " ")).joinToString("\t")
    companion object { val charControl = Regex("[\\p{Cntrl}]") }
}

internal class Draft : ViewModel() {
    var marks by mutableStateOf<List<Mark>>(emptyList())
    val undo = mutableStateListOf<List<Mark>>()
    val redo = mutableStateListOf<List<Mark>>()
    fun change(next: List<Mark>) {
        if (undo.size >= 40) undo.removeAt(0)
        undo.add(marks)
        redo.clear()
        marks = next
    }
    fun clear() { marks = emptyList(); undo.clear(); redo.clear() }
}

@Composable
internal fun Editor(doc: PdfSession, page: Int, entry: Entry, initialTool:Int, saved: (android.net.Uri) -> Unit, close: () -> Unit) {
    val uiRes=androidx.compose.ui.platform.LocalResources.current
    val context = LocalActivity.current as MainActivity
    val draft = remember(entry.uri,page) { ViewModelProvider(context)["${entry.uri}:$page",Draft::class.java] }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var tool by remember { mutableIntStateOf(if(initialTool<0) 15 else initialTool) }
    var rgb by remember { mutableIntStateOf(if(initialTool==9) 0xFFCE00 else 0x1656BD) }
    var width by remember { mutableFloatStateOf(2f) }
    var opacity by remember { mutableFloatStateOf(if(initialTool==9) .45f else 1f) }
    var settings by remember { mutableStateOf(false) }
    var pad by remember { mutableStateOf(initialTool==-1) }
    var signature by remember { mutableStateOf<Signature?>(null) }
    var ink by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var notePoint by remember { mutableStateOf<Offset?>(null) }
    var note by remember { mutableStateOf("") }
    val color = ((opacity * 255).toInt() shl 24) or rgb
    fun finish() { draft.clear(); close() }
    fun back() { if (!busy) { if (draft.marks.isEmpty()) finish() else confirm = true } }
    fun inform(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    var writing by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = { back() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                    TextButton({ back() }, enabled = !busy) { Text(stringResource(R.string.back)) }
                    TextButton({ draft.redo.add(draft.marks); draft.marks = draft.undo.removeAt(draft.undo.lastIndex) },
                        enabled = !busy && draft.undo.isNotEmpty()) { Text(stringResource(R.string.undo)) }
                    TextButton({ draft.undo.add(draft.marks); draft.marks = draft.redo.removeAt(draft.redo.lastIndex) },
                        enabled = !busy && draft.redo.isNotEmpty()) { Text(stringResource(R.string.redo)) }
                    Button({ writing=true },
                        enabled = !busy && draft.marks.isNotEmpty()) { Text(stringResource(R.string.save_edits)) }
                }
                if (busy) LinearProgressIndicator()
                if (tool == -1) Text(uiRes.getString(R.string.place_hint))
                val group=draft.marks.lastOrNull { it.group!=0L }?.group
                if (group!=null && tool == -1) Row(Modifier.horizontalScroll(rememberScrollState())) {
                    fun move(x:Float,y:Float,f:Float=1f) {
                        val next=transformSignature(draft.marks,group,x,y,f)
                        if (next!=draft.marks) draft.change(next)
                    }
                    TextButton({move(-.01f,0f)}) { Text("←",Modifier.semantics { contentDescription=uiRes.getString(R.string.move_left) }) }
                    TextButton({move(.01f,0f)}) { Text("→",Modifier.semantics { contentDescription=uiRes.getString(R.string.move_right) }) }
                    TextButton({move(0f,-.01f)}) { Text("↑",Modifier.semantics { contentDescription=uiRes.getString(R.string.move_up) }) }
                    TextButton({move(0f,.01f)}) { Text("↓",Modifier.semantics { contentDescription=uiRes.getString(R.string.move_down) }) }
                    TextButton({move(0f,0f,.9f)}) { Text("−",Modifier.semantics { contentDescription=uiRes.getString(R.string.shrink) }) }
                    TextButton({move(0f,0f,1.1f)}) { Text("+",Modifier.semantics { contentDescription=uiRes.getString(R.string.grow) }) }
                    TextButton({draft.change(draft.marks.filterNot{it.group==group})}) { Text("×",Modifier.semantics { contentDescription=uiRes.getString(R.string.drop_signature) }) }
                }
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().background(Color(0xFFE3E6EA)),
                    contentAlignment = Alignment.Center) {
                    val target = constraints.maxWidth.coerceAtLeast(1)
                    var image by remember(target) { mutableStateOf<Bitmap?>(null) }
                    var failed by remember { mutableStateOf(false) }
                    LaunchedEffect(doc, page, target) {
                        try { image = doc.page(page, target, 0) }
                        catch (e: CancellationException) { throw e }
                        catch (_: Exception) { failed = true }
                    }
                    val bmp = image
                    if (failed) Text(uiRes.getString(R.string.load_failed))
                    else if (bmp == null) CircularProgressIndicator()
                    else Box(Modifier.aspectRatio(bmp.width.toFloat()/bmp.height)) {
                        Image(bmp.asImageBitmap(), uiRes.getString(R.string.page_no, page+1), Modifier.fillMaxSize())
                        Canvas(Modifier.fillMaxSize().semantics { contentDescription=uiRes.getString(R.string.editor) }.pointerInput(tool, color, width, busy, signature) {
                            if (busy) return@pointerInput
                            fun normalized(p: Offset) = Offset((p.x/size.width).coerceIn(0f,1f), (p.y/size.height).coerceIn(0f,1f))
                            if (tool == 1 || tool == 0 || tool == -1) detectTapGestures { pos ->
                                val p = normalized(pos)
                                if (tool == -1) signature?.let {
                                    val group=System.nanoTime()
                                    draft.change(draft.marks + it.place(p, size.width.toFloat()/size.height, color, width).map { m -> m.copy(group=group) })
                                } else if (tool == 1) notePoint = p
                                else {
                                    val hit = draft.marks.lastOrNull { it.touches(p) }
                                    if (hit != null) draft.change(draft.marks.filterNot { it===hit || (hit.group!=0L && it.group==hit.group) })
                                }
                            } else detectDragGestures(
                                onDragStart = { ink = listOf(normalized(it)) },
                                onDrag = { change, _ ->
                                    change.consume()
                                    if (ink.isNotEmpty() && ink.size < 4096) {
                                        val p = normalized(change.position)
                                        ink = if (tool == 15) ink + p else listOf(ink.first(), p)
                                    }
                                },
                                onDragCancel = { ink = emptyList() },
                                onDragEnd = {
                                    if (ink.size >= 2) {
                                        val points = if (tool == 10 || tool == 12 || tool == 9) {
                                            val a = ink.first()
                                            val b = ink.last()
                                            listOf(a, Offset(b.x, if (abs(a.y-b.y)<.008f) (if(a.y>.985f) a.y-.015f else a.y+.015f) else b.y))
                                        } else ink
                                        if (tool == 15 || abs(points.first().x-points.last().x)>.0002f)
                                            draft.change(draft.marks + Mark(tool,color,width,points,""))
                                    }
                                    ink = emptyList()
                                })
                        }) {
                            val all = if (ink.isEmpty()) draft.marks else draft.marks + Mark(tool,color,width,ink,"")
                            for (mark in all) {
                                val pts = mark.points.map { Offset(it.x*size.width, it.y*size.height) }
                                val start = pts.first()
                                val end = pts.last()
                                val paint = Color(mark.argb)
                                val stroke = mark.width * size.width / 600f
                                when (mark.type) {
                                    1 -> drawCircle(paint, 9.dp.toPx(), start)
                                    9 -> drawRect(paint, Offset(minOf(start.x,end.x),minOf(start.y,end.y)),
                                        Size(abs(start.x-end.x),abs(start.y-end.y)))
                                    10,12 -> {
                                        val y = if (mark.type == 10) maxOf(start.y,end.y) else (start.y+end.y)/2
                                        drawLine(paint,Offset(start.x,y),Offset(end.x,y),stroke)
                                    }
                                    15 -> for (i in 1 until pts.size) drawLine(paint,pts[i-1],pts[i],stroke,StrokeCap.Round)
                                }
                            }
                        }
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(tool == -1, { pad = true }, { Text(stringResource(R.string.sign)) }, enabled = !busy)
                    listOf(15 to R.string.ink, 1 to R.string.note, 9 to R.string.highlight, 10 to R.string.underline, 12 to R.string.strike, 0 to R.string.eraser).forEach { (kind,label) ->
                        FilterChip(tool == kind, {
                            tool = kind
                            ink = emptyList()
                            if (kind == 9) { rgb = 0xFFCE00; opacity = .45f }
                            else { rgb = 0x1656BD; opacity = 1f }
                        }, { Text(stringResource(label)) }, enabled = !busy)
                    }
                    TextButton({ settings = true }) { Text(stringResource(R.string.style)) }
                }
            }
        }
    }
    if (writing) CommitDialog(doc,entry,page,draft.marks,null,{ uri ->
        if(uri!=entry.uri) saved(uri)
        finish()
    },{ writing=false })
    if (pad) SignaturePad({ pad = false }) {
        signature = it
        tool = -1
        rgb = 0x181818
        width = 1f
        opacity = 1f
        pad = false
    }
    if (settings) AlertDialog(onDismissRequest = { settings = false }, title = { Text(uiRes.getString(R.string.style)) },
        text = { Column {
            Row { listOf(0x1656BD,0x171717,0xCA3030,0xFFCE00,0x008765).forEach { c ->
                Box(Modifier.padding(4.dp).size(40.dp).background(Color(c or 0xFF000000.toInt())).semantics { contentDescription=uiRes.getString(when(c){
                    0x1656BD->R.string.blue_ink
                    0x171717->R.string.black_ink
                    0xCA3030->R.string.red_ink
                    0xFFCE00->R.string.yellow_ink
                    else->R.string.green_ink
                }); selected=rgb==c }.clickable { rgb = c })
            } }
            Text(uiRes.getString(R.string.pen_width)+" ${width.toInt()}", color = Color(rgb or 0xFF000000.toInt()))
            Slider(width, { width = it }, Modifier.semantics { contentDescription=uiRes.getString(R.string.pen_width) }, valueRange = 1f..12f, steps = 10)
            Text(uiRes.getString(R.string.alpha_label)+" ${(opacity*100).toInt()}%")
            Slider(opacity, { opacity = it }, Modifier.semantics { contentDescription=uiRes.getString(R.string.alpha_label) }, valueRange = .1f..1f)
        } }, confirmButton = { TextButton({ settings = false }) { Text(stringResource(R.string.done)) } })
    notePoint?.let { point ->
        AlertDialog(onDismissRequest = { notePoint = null }, title = { Text(uiRes.getString(R.string.add_note)) },
            text = { OutlinedTextField(note, { note = it.take(2000) }) },
            confirmButton = { TextButton({
                draft.change(draft.marks + Mark(1,color,width,listOf(point),note))
                note = ""; notePoint = null
            }, enabled = note.isNotBlank()) { Text(stringResource(R.string.add)) } })
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text(uiRes.getString(R.string.discard_marks)) },
        confirmButton = { TextButton({ finish() }) { Text(stringResource(R.string.discard)) } },
        dismissButton = { TextButton({ confirm = false }) { Text(stringResource(R.string.continue_edit)) } })
}

internal fun transformSignature(marks:List<Mark>,group:Long,x:Float,y:Float,f:Float):List<Mark> {
    val pts=marks.filter {it.group==group}.flatMap {it.points}
    if (group==0L || pts.isEmpty() || f<=0f) return marks
    val origin=Offset(pts.minOf { it.x },pts.minOf { it.y })
    val w=(pts.maxOf {it.x}-origin.x)*f
    val h=(pts.maxOf {it.y}-origin.y)*f
    if(w>1f || h>1f || maxOf(w,h)<.005f) return marks
    val dest=Offset((origin.x+x).coerceIn(0f,1f-w),(origin.y+y).coerceIn(0f,1f-h))
    return marks.map { mark ->
        if(mark.group!=group) mark else mark.copy(points=mark.points.map { p ->
            val next=dest+(p-origin)*f
            Offset(next.x.coerceIn(0f,1f),next.y.coerceIn(0f,1f))
        })
    }
}

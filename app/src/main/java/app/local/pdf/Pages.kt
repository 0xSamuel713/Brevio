package app.local.pdf

import androidx.compose.ui.res.stringResource

import android.content.Intent
import android.graphics.Bitmap
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.semantics.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.core.net.toUri
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.distinctUntilChanged

private val LocalJump = staticCompositionLocalOf<(Int)->Unit> { {} }
private enum class Mode(val label: Int) {
    Single(R.string.fit_page), Width(R.string.fit_width), Vertical(R.string.scroll), Horizontal(R.string.horizontal), Pair(R.string.pair), Grid(R.string.grid)
}

@Composable
internal fun Pages(doc: PdfSession, count: Int, entry: Entry, library: Library, close: () -> Unit) {
    val uiRes=androidx.compose.ui.platform.LocalResources.current
    val context = LocalContext.current
    val activity = requireNotNull(androidx.activity.compose.LocalActivity.current)
    var index by rememberSaveable { mutableIntStateOf(if (context.prefs().getBoolean("resume",true)) entry.page.coerceIn(0, count - 1) else 0) }
    val tablet=tabletWindow()
    val wide=tabletWindow(wide=true)
    var strip by rememberSaveable { mutableStateOf(true) }
    var chosenMode by rememberSaveable { mutableStateOf<Mode?>(null) }
    val mode=chosenMode ?: if(wide && count>1) Mode.Pair else Mode.Single
    
    var turn by rememberSaveable { mutableIntStateOf(0) }
    var full by rememberSaveable { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var jump by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var hit by remember { mutableStateOf<Hit?>(null) }
    var panel by rememberSaveable { mutableIntStateOf(-1) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var initialTool by rememberSaveable { mutableIntStateOf(15) }
    fun edit(tool: Int) { initialTool=tool; searching=false; hit=null; editing=true }
    var forms by rememberSaveable { mutableStateOf(false) }
    var saved by rememberSaveable { mutableStateOf<android.net.Uri?>(null) }
    fun sharePdf(uri: android.net.Uri) {
        val share = pdfShareIntent(uri)
        runCatching { context.startActivity(Intent.createChooser(share, context.getString(R.string.share))) }
            .onFailure { Toast.makeText(context, uiRes.getString(R.string.share_error), Toast.LENGTH_SHORT).show() }
    }
    var transfer by rememberSaveable { mutableStateOf(false) }
    var textMode by rememberSaveable { mutableStateOf(false) }
    var display by rememberSaveable { mutableStateOf(false) }
    var tint by rememberSaveable { mutableIntStateOf(0) }
    var light by rememberSaveable { mutableFloatStateOf(-1f) }
    var awake by rememberSaveable { mutableStateOf(context.prefs().getBoolean("keep",false)) }
    var active by remember { mutableStateOf(true) }
    LaunchedEffect(active,doc,doc.revision) {
        if (active && context.prefs().getBoolean("index",true)) { kotlinx.coroutines.delay(400); doc.buildIndex(count) }
    }
    ReadingWindow(activity, light, awake)
    var anchor by remember { mutableIntStateOf(0) }
    fun go(page: Int) {
        index = page.coerceIn(0, count - 1)
        anchor++
    }
    LaunchedEffect(index) {
        try { library.position(entry.uri, index) } catch (_: android.database.SQLException) {
            Toast.makeText(context, uiRes.getString(R.string.position_error), Toast.LENGTH_SHORT).show()
        }
    }
    DisposableEffect(doc) {
        val listener = object : android.app.Application.ActivityLifecycleCallbacks {
            override fun onActivityStopped(a: android.app.Activity) { if (a === activity) { active = false; doc.trim() } }
            override fun onActivityCreated(a: android.app.Activity, b: android.os.Bundle?) {}
            override fun onActivityStarted(a: android.app.Activity) { if (a === activity) active=true }
            override fun onActivityResumed(a: android.app.Activity) {}
            override fun onActivityPaused(a: android.app.Activity) {}
            override fun onActivitySaveInstanceState(a: android.app.Activity, b: android.os.Bundle) {}
            override fun onActivityDestroyed(a: android.app.Activity) {}
        }
        activity.registerActivityLifecycleCallbacks(listener)
        onDispose { activity.unregisterActivityLifecycleCallbacks(listener) }
    }
    DisposableEffect(full) {
        val controller = activity.window.insetsController
        val behavior = controller?.systemBarsBehavior
        if (full) {
            controller?.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller?.hide(WindowInsets.Type.systemBars())
        }
        onDispose {
            if (full) controller?.show(WindowInsets.Type.systemBars())
            if (behavior != null) controller.systemBarsBehavior = behavior
        }
    }
    BackHandler(full || mode == Mode.Grid) {
        if (full) full = false else chosenMode = Mode.Single
    }
    val step = if (mode == Mode.Pair) 2 else 1
    val rails=tablet && !full && mode!=Mode.Grid
    Column(Modifier.fillMaxSize()) {
        if (!full) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if(tablet) {
                IconButton(close){ Symbol(Glyph.Left,stringResource(R.string.back)) }
                IconButton({strip=!strip},enabled=rails){
                    Symbol(Glyph.Panel,stringResource(R.string.grid),if(strip && rails) tabletAccent() else LocalContentColor.current)
                }
            } else TextButton(close) { Text(stringResource(R.string.back)) }
            Text(entry.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if(tablet) {
                IconButton({go(index-step)},enabled=index>0){Symbol(Glyph.Left,stringResource(R.string.previous))}
                TextButton({jump=true}) { Text(if(step==2 && index+1<count) "${index+1}–${index+2} / $count" else "${index+1} / $count",color=tabletAccent()) }
                IconButton({go(index+step)},enabled=index+step<count){Symbol(Glyph.Right,stringResource(R.string.next_page))}
                if(!searching && count>1) IconButton({ chosenMode=if(mode==Mode.Pair) Mode.Single else Mode.Pair }){
                    Symbol(Glyph.Book,stringResource(if(mode==Mode.Pair) R.string.fit_page else R.string.pair),
                        if(mode==Mode.Pair) tabletAccent() else LocalContentColor.current)
                }
            }
            TextButton({ chosenMode = Mode.Single; searching = !searching; hit = null }) { Text(stringResource(R.string.find)) }
            Box {
                TextButton({ menu = true }) { Text(stringResource(R.string.read_settings)) }
                DropdownMenu(menu, { menu = false }) {
                    Mode.entries.forEach { option ->
                        DropdownMenuItem(text = { Text(stringResource(option.label) + if (mode == option) " ✓" else "") },
                            onClick = { chosenMode = option; menu = false; searching = false; hit = null })
                    }
                    HorizontalDivider()
                    DropdownMenuItem({ Text(stringResource(R.string.reflow)) }, { menu = false; textMode = true })
                    DropdownMenuItem({ Text(stringResource(R.string.appearance)) }, { menu = false; display = true })
                    DropdownMenuItem({ Text(stringResource(R.string.rotate)) }, { menu = false; turn = (turn + 1) % 4 })
                    DropdownMenuItem({ Text(stringResource(R.string.full)) }, { menu = false; full = true })
                }
            }
            Box {
                TextButton({ more = true },contentPadding=PaddingValues(horizontal=4.dp)) { Text(stringResource(R.string.more)) }
                DropdownMenu(more, { more = false }) {
                    DropdownMenuItem({ Text(stringResource(R.string.forms)) }, {
                        more = false; searching = false; hit = null; forms = true
                    })
                    DropdownMenuItem({ Text(stringResource(R.string.editor)) }, {
                        more = false
                        searching = false
                        hit = null
                        edit(15)
                    })
                    DropdownMenuItem({ Text(stringResource(R.string.layers)) }, { more=false; panel=5 })
                    panelNames.forEachIndexed { kind, label ->
                        DropdownMenuItem({ Text(stringResource(label)) }, { more = false; panel = kind })
                    }
                    DropdownMenuItem({ Text(stringResource(R.string.cloud)) }, { more = false; transfer = true })
                    DropdownMenuItem({ Text(stringResource(R.string.print_pdf)) }, {
                        more = false
                        runCatching {
                            context.getSystemService(android.print.PrintManager::class.java)
                                .print(entry.name, Printing(context, doc, entry.name, count), null)
                        }.onFailure { Toast.makeText(context, uiRes.getString(R.string.no_print), Toast.LENGTH_SHORT).show() }
                    })
                    DropdownMenuItem({ Text(stringResource(R.string.share)) }, {
                        more = false
                        sharePdf(entry.uri)
                    })
                }
            }
        }
        if (searching) SearchBar(doc, count, turn, { result ->
            hit = result
            if (result != null) go(result.page)
        }, { searching = false; hit = null })
        Row(Modifier.weight(1f).fillMaxWidth()) {
        if(rails && strip) PageStrip(doc,count,index,turn,mode==Mode.Pair){ go(it);hit=null }
        Box(Modifier.weight(1f).fillMaxHeight().background(if(tablet) tabletDesk() else MaterialTheme.colorScheme.surfaceVariant)
            .padding(if(rails && (mode==Mode.Single || mode==Mode.Pair)) 14.dp else 0.dp)) {
            val toggle = { full = !full }
            CompositionLocalProvider(LocalPageFilter provides pageFilter(tint), LocalJump provides { p -> go(p) }) {
            key(mode, anchor, doc.revision) {
                when (mode) {
                    Mode.Single -> Sheet(doc, index, turn, highlight = hit?.takeIf { it.page == index }, tap = toggle)
                    Mode.Width -> Sheet(doc,index,turn,stretch=true,tap=toggle)
                    Mode.Pair -> Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (i in index..minOf(count - 1, index + 1)) {
                            Box(Modifier.weight(1f)) { Sheet(doc, i, turn, tap = toggle) }
                        }
                    }
                    Mode.Vertical -> {
                        val list = rememberLazyListState(index)
                        LaunchedEffect(list) {
                            snapshotFlow { list.firstVisibleItemIndex }.distinctUntilChanged().collect { index = it }
                        }
                        BoxWithConstraints(Modifier.fillMaxSize()) {
                            val viewport=maxHeight
                            LazyColumn(Modifier.fillMaxSize(), state = list, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(count) { i ->
                                    // Let even a short last page anchor at the top. Otherwise the
                                    // previous asynchronous raster can push it out of the viewport.
                                    Box(if(i==count-1) Modifier.heightIn(min=viewport) else Modifier) {
                                        Sheet(doc, i, turn, fitWidth = true, tap = toggle)
                                    }
                                }
                            }
                        }
                    }
                    Mode.Horizontal -> {
                        val pager = rememberPagerState(initialPage = index) { count }
                        LaunchedEffect(pager) { snapshotFlow { pager.settledPage }.collect { index = it } }
                        HorizontalPager(pager, Modifier.fillMaxSize()) { Sheet(doc, it, turn, tap = toggle) }
                    }
                    Mode.Grid -> {
                        val grid = rememberLazyGridState(index)
                        LazyVerticalGrid(GridCells.Adaptive(120.dp), state = grid, contentPadding = PaddingValues(6.dp)) {
                            items(count) { i ->
                                Column(Modifier.padding(5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Box(Modifier.aspectRatio(.72f)) {
                                        Sheet(doc, i, turn, preview = true) { go(i); chosenMode = Mode.Single }
                                    }
                                    Text((i + 1).toString())
                                }
                            }
                        }
                    }
                }
            }
        }
        }
        if(rails && !searching) ToolDock(::edit,{panel=3},{sharePdf(entry.uri)},{full=true})
        }
        if (!full && !tablet) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically) {
                TextButton({ go(index - step) }, enabled = index > 0) { Text(stringResource(R.string.previous)) }
                TextButton({ jump = true }) { Text("${index + 1} / $count") }
                TextButton({ go(index + step) }, enabled = index + step < count) { Text(stringResource(R.string.next_page)) }
            }
            if (!searching && mode!=Mode.Grid) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement=Arrangement.SpaceEvenly) {
                TextButton({edit(1)}) {Text(stringResource(R.string.note))}
                TextButton({edit(9)}) {Text(stringResource(R.string.highlight))}
                TextButton({edit(15)}) {Text(stringResource(R.string.ink))}
                TextButton({edit(-1)}) {Text(stringResource(R.string.sign))}
                TextButton({sharePdf(entry.uri)}) {Text(stringResource(R.string.share))}
            }
        }
    }
    if (display) DisplayOptions(tint, light, awake, { tint = it }, { light = it }, { awake = it }) { display = false }
    if (textMode) Reflow(doc, index) { textMode = false }
    if (editing) Editor(doc, index, entry, initialTool, { saved = it }) { editing = false }
    if (forms) Forms(doc, index, entry, { saved = it }) { forms = false }
    saved?.let { uri ->
        AlertDialog(onDismissRequest = { saved = null }, title = { Text(uiRes.getString(R.string.copy_done)) },
            text = { Text(uiRes.getString(R.string.copy_info)) },
            confirmButton = { TextButton({ saved = null; sharePdf(uri) }) { Text(stringResource(R.string.share)) } },
            dismissButton = { TextButton({ saved = null }) { Text(stringResource(R.string.close)) } })
    }
    if (transfer) Transfer(entry,index,count,library,{ go(it) },{ transfer = false })
    if (panel==4 || panel==5) DocumentTools(doc,entry,panel==5,
        { if (it!=entry.uri) saved=it },{ chosenMode = Mode.Single;go(it);panel=-1 },{ panel=-1 })
    if (panel in 0..3) Navigation(doc, panel, index, entry.uri, library, { panel = -1 }) {
        chosenMode = Mode.Single
        go(it)
        panel = -1
    }
    if (jump) {
        var input by remember { mutableStateOf("") }
        val target = input.toIntOrNull() ?: 0
        AlertDialog(onDismissRequest = { jump = false }, title = { Text(stringResource(R.string.jump_title)) },
            text = { OutlinedTextField(input, { input = it.filter(Char::isDigit).take(9) },
                label = { Text("1 – $count") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)) },
            confirmButton = { TextButton({ go(target - 1); jump = false }, enabled = target in 1..count) { Text(stringResource(R.string.jump)) } },
            dismissButton = { TextButton({ jump = false }) { Text(stringResource(R.string.cancel)) } })
    }
}

@Composable
private fun Sheet(doc: PdfSession, page: Int, turn: Int, fitWidth: Boolean = false, stretch: Boolean = false,
                  preview: Boolean = false, highlight: Hit? = null, tap: () -> Unit) {
    val uiRes=androidx.compose.ui.platform.LocalResources.current
    val onTap by rememberUpdatedState(tap)
    val jump by rememberUpdatedState(LocalJump.current)
    var url by remember(page) { mutableStateOf<String?>(null) }
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    url?.let { link ->
        AlertDialog(onDismissRequest={url=null}, title={Text(uiRes.getString(R.string.browser_q))}, text={Text(link)},
            confirmButton={TextButton({
                val uri=link.toUri()
                if (uri.scheme in listOf("http","https") && !uri.host.isNullOrBlank())
                    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW,uri).addCategory(Intent.CATEGORY_BROWSABLE)) }
                        .onFailure { Toast.makeText(ctx,uiRes.getString(R.string.no_browser),Toast.LENGTH_SHORT).show() }
                url=null
            }){Text(stringResource(R.string.open))}},
            dismissButton={TextButton({url=null}){Text(stringResource(R.string.cancel))}})
    }
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val width = with(LocalDensity.current) { maxWidth.roundToPx() }.coerceAtLeast(1)
        var image by remember(doc, page, width, turn) { mutableStateOf<Bitmap?>(null) }
        var failed by remember(doc, page, width, turn) { mutableStateOf(false) }
        var scale by remember(page, turn, width) { mutableFloatStateOf(1f) }
        var offset by remember(page, turn, width) { mutableStateOf(Offset.Zero) }
        var bounds by remember { mutableStateOf(IntSize.Zero) }
        fun displayed(): Offset {
            val bitmap=image ?: return Offset.Zero
            val fit=if(stretch) bounds.width.toFloat()/bitmap.width else minOf(bounds.width.toFloat()/bitmap.width,bounds.height.toFloat()/bitmap.height)
            return Offset(bitmap.width*fit,bitmap.height*fit)
        }
        fun adjust(proposed:Offset) {
            val pageSize=displayed()*scale
            val x=maxOf(0f,(pageSize.x-bounds.width)/2)
            val y=maxOf(0f,(pageSize.y-bounds.height)/2)
            offset=Offset(proposed.x.coerceIn(-x,x),proposed.y.coerceIn(-y,y))
        }
        val gesture = rememberTransformableState { zoom, delta, _ ->
            val before=scale
            scale = (scale * zoom).coerceIn(1f, 6f)
            adjust(offset*(scale/before)+delta)
        }
        LaunchedEffect(doc, page, width, turn) {
            try { image = doc.page(page, if (preview) minOf(width, 360) else width, turn) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed = true }
        }
        val bmp = image
        LaunchedEffect(bounds, bmp!=null, page, turn) {
            if (stretch && bmp!=null && scale==1f) adjust(Offset(0f,displayed().y/2f)) else adjust(offset)
        }
        LaunchedEffect(doc,page,turn,width,scale,gesture.isTransformInProgress) {
            if (!preview && scale>1f && !gesture.isTransformInProgress) {
                delay(140)
                val raster=(width * scale).toInt().coerceIn(1,8192)
                if ((image?.width ?: 0) < raster) {
                    try { image=doc.page(page,raster,turn) }
                    catch (e:CancellationException){ throw e }
                    catch (_:Exception) { /* Keep the previous raster. */ }
                }
            }
        }
        // A one-pixel-wide scan can imply millions of layout pixels in a scrolling list.
        // Cap the item, then use Fit inside it so neither edge is cut off.
        val frame = if (fitWidth) {
            val aspect=if (bmp == null) .71f else bmp.width.toFloat()/bmp.height
            val safeHeight=with(LocalDensity.current) { (width/aspect).coerceIn(48.dp.toPx(),8192f).toDp() }
            Modifier.fillMaxWidth().height(safeHeight)
        } else Modifier.fillMaxSize()
        Box(frame.onSizeChanged { bounds=it }.graphicsLayer { clip = true }.semantics {
            stateDescription = "${(scale*100).toInt()}%"
            if (!preview) traversalIndex=0f
            onClick { onTap(); true }
            if (!preview) customActions=listOf(
                CustomAccessibilityAction(uiRes.getString(R.string.grow)){scale=(scale*1.5f).coerceAtMost(6f); adjust(offset); true},
                CustomAccessibilityAction(uiRes.getString(R.string.shrink)){scale=(scale/1.5f).coerceAtLeast(1f); adjust(offset); true}
            )
        }.pointerInput(page, preview,turn,width) {
            detectTapGestures(onTap = { pos ->
                val dim=displayed()*scale
                if (preview || dim.x<=0 || dim.y<=0) onTap() else {
                    val local=pos-Offset(size.width/2f,size.height/2f)-offset+dim/2f
                    val x=(local.x*10000/dim.x).toInt()
                    val y=(local.y*10000/dim.y).toInt()
                    scope.launch {
                        val link=doc.navigation(10+turn,page).firstOrNull { (_,label) ->
                            val r=label.substringBefore('\t').split(',').mapNotNull(String::toIntOrNull)
                            r.size==4 && x in r[0]..r[2] && y in r[1]..r[3]
                        }
                        if (link==null) onTap()
                        else if (link.first>=0) jump(link.first) else url=link.second.substringAfter('\t')
                    }
                }
            }, onDoubleTap = if (preview) null else { point ->
                if (scale>1f) {
                    scale = 1f
                    adjust(if(stretch) Offset(0f,displayed().y/2f) else Offset.Zero)
                }
                else {
                    scale = maxOf(2f,width/displayed().x.coerceAtLeast(1f)).coerceAtMost(6f)
                    adjust((Offset(size.width/2f,size.height/2f)-point)*(scale-1))
                }
            })
        }.then(if (preview) Modifier else Modifier.transformable(gesture, canPan = { scale > 1f || stretch })),
            contentAlignment = Alignment.Center) {
            when {
                failed -> Text(uiRes.getString(R.string.load_failed)+" "+uiRes.getString(R.string.page_no, page + 1))
                bmp == null -> CircularProgressIndicator()
                else -> Image(bmp.asImageBitmap(), uiRes.getString(R.string.page_no, page + 1),
                    Modifier.fillMaxSize().graphicsLayer {
                        val fit = if (stretch && size.height>0) maxOf(1f,size.width*bmp.height/(size.height*bmp.width)) else 1f
                        scaleX = scale*fit; scaleY = scale*fit
                        translationX = offset.x; translationY = offset.y
                    }.drawWithContent {
                        drawContent()
                        val factor = minOf(size.width / bmp.width, size.height / bmp.height)
                        val w = bmp.width * factor
                        val h = bmp.height * factor
                        fun paintBoxes(boxes:IntArray,tone:Color) {
                            for (i in boxes.indices step 4) {
                                drawRect(tone,
                                    Offset((size.width-w)/2 + boxes[i]*w/10000, (size.height-h)/2 + boxes[i+1]*h/10000),
                                    Size((boxes[i+2]-boxes[i])*w/10000, (boxes[i+3]-boxes[i+1])*h/10000))
                            }
                        }
                        highlight?.others?.forEach { paintBoxes(it,Color(0x65FFE900)) }
                        highlight?.boxes?.let { paintBoxes(it,Color(0x99FF9000)) }
                    }, contentScale = ContentScale.Fit, colorFilter = LocalPageFilter.current)
            }
        }
    }
}

internal fun pdfShareIntent(uri:android.net.Uri) = Intent(Intent.ACTION_SEND).apply {
    type="application/pdf"
    putExtra(Intent.EXTRA_STREAM,uri)
    clipData=android.content.ClipData.newRawUri("PDF",uri)
    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}

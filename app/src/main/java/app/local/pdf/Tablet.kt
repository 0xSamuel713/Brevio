package app.local.pdf

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal enum class Glyph(val data:String) {
    Recent("M21 12A9 9 0 1 1 12 3A9 9 0 0 1 21 12Z M12 7V12L15.5 14"),
    Star("M12 2L15 8.5L22 9.3L16.9 14.3L18.2 21.5L12 18L5.8 21.5L7.1 14.3L2 9.3L9 8.5Z"),
    Folder("M2 6Q2 4 4 4H9L12 7H20Q22 7 22 9V18Q22 20 20 20H4Q2 20 2 18Z M2 10H22"),
    Cloud("M6 18A4 4 0 0 1 5 10A7 7 0 0 1 18.6 9.2A4.5 4.5 0 0 1 18 18Z"),
    Settings("M3 6H9M13 6H21M3 12H14M18 12H21M3 18H6M10 18H21M9 4V8Q9 9 10 9H12Q13 9 13 8V4Q13 3 12 3H10Q9 3 9 4ZM14 10V14H18V10ZM6 16V20H10V16Z"),
    Add("M4 12H20M12 4V20"),
    Search("M17 10A7 7 0 1 1 3 10A7 7 0 0 1 17 10ZM15 15L21 21"),
    Sort("M3 6H14M3 12H11M3 18H8M18 5V19M15 16L18 19L21 16"),
    Trash("M3 6H21M9 6V3H15V6M5 6L6 21H18L19 6M10 10V17M14 10V17"),
    Page("M5 2H15L20 7V22H5ZM14 2V8H20M9 12H16M9 16H14"),
    Left("M15 5L8 12L15 19"),
    Right("M9 5L16 12L9 19"),
    Panel("M2 4H22V20H2ZM9 4V20M5 8H6M5 12H6"),
    Book("M12 6Q7 3 2 5V19Q7 17 12 20Q17 17 22 19V5Q17 3 12 6V20"),
    Note("M4 3H20V15L14 21H4ZM14 21V15H20M8 8H16M8 12H12"),
    Marker("M5 13L15 3L21 9L11 19ZM6 14L3 18L6 21L10 18M11 21H21"),
    Pen("M4 15L16 3Q17 2 18 3L21 6Q22 7 21 8L9 20L3 21ZM13 6L18 11M4 15L9 20"),
    Sign("M2 17C13 9 12 0 8 5C3 12 5 23 10 15Q13 10 13 15Q13 18 17 14L22 14M3 21H21"),
    Share("M12 16V2M7 7L12 2L17 7M6 10H3V21H21V10H18"),
    Mark("M5 3H19V21L12 16L5 21Z"),
    Full("M3 9V3H9M15 3H21V9M3 15V21H9M15 21H21V15")
}

@Composable
internal fun Symbol(g:Glyph, label:String?=null, color:Color=LocalContentColor.current, filled:Boolean=false) {
    val path=remember(g){ PathParser().parsePathString(g.data).toPath() }
    Canvas(Modifier.size(21.dp).semantics { if(label!=null) contentDescription=label }) {
        scale(size.width/24f, pivot=Offset.Zero) {
            drawPath(path,color,style=if(filled) Fill else Stroke(1.85f,cap=StrokeCap.Round,join=StrokeJoin.Round))
        }
    }
}

@Composable internal fun tabletAccent()=if(MaterialTheme.colorScheme.surface.luminance()>.5f) Color(0xFF3457DA) else Color(0xFFAFC4FF)
@Composable internal fun tabletDesk()=if(MaterialTheme.colorScheme.surface.luminance()>.5f) Color(0xFFEFF3FB) else Color(0xFF151A26)
@Composable private fun paper()=if(MaterialTheme.colorScheme.surface.luminance()>.5f) Color.White else Color(0xFF222939)

// Never trigger downloads from a cloud provider while browsing history.
private val coverSlots=Semaphore(2)
@Composable
private fun DocumentCover(entry:Entry) {
    val resolver=LocalContext.current.contentResolver
    val bitmap by produceState<Bitmap?>(null,entry.uri) {
        if(entry.uri.authority!="com.android.externalstorage.documents" && entry.uri.scheme!="file") return@produceState
        coverSlots.withPermit {
            val session=PdfSession()
            try {
                if(session.open(resolver,entry.uri,byteArrayOf())>0) value=session.page(0,240,0)
            } catch(e:CancellationException){ throw e }
            catch(_:Exception){ value=null }
            finally { session.close() }
        }
    }
    val cover=bitmap
    if(cover==null) Column(horizontalAlignment=Alignment.CenterHorizontally) {
        Symbol(Glyph.Page,color=tabletAccent())
        Text("PDF",color=tabletAccent(),style=MaterialTheme.typography.labelSmall)
    } else {
        val aspect=cover.width.toFloat()/cover.height
        Image(cover.asImageBitmap(),null,Modifier.aspectRatio(aspect.coerceIn(.22f,4f))
            .shadow(5.dp,RoundedCornerShape(3.dp)).background(Color.White))
    }
}

@Composable
internal fun TabletLibrary(
    entries:List<Entry>, query:String, search:(String)->Unit, starred:Boolean, select:(Boolean)->Unit,
    byName:Boolean, sort:()->Unit, pick:()->Unit, browse:()->Unit, providers:()->Unit, settings:()->Unit,
    open:(Entry)->Unit, star:(Entry)->Unit, remove:(List<Entry>)->Unit
) {
    val shown=remember(entries,query,starred,byName) {
        val results=entries.filter { (!starred || it.star) && it.name.contains(query,true) }
        if(byName) results.sortedBy { it.name.lowercase() } else results
    }
    val grid=rememberLazyGridState()
    var lastFilter by rememberSaveable { mutableStateOf(query) }
    var lastStar by rememberSaveable { mutableStateOf(starred) }
    var lastSort by rememberSaveable { mutableStateOf(byName) }
    LaunchedEffect(query,starred,byName){
        if(query!=lastFilter || starred!=lastStar || byName!=lastSort) grid.scrollToItem(0)
        lastFilter=query
        lastStar=starred
        lastSort=byName
    }
    val accent=tabletAccent()
    val desk=tabletDesk()
    val surface=paper()
    val section=if(starred) R.string.favorite else R.string.recent
    @Composable fun link(icon:Glyph,id:Int,action:()->Unit) {
        val chosen=id==section
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(if(chosen) accent.copy(alpha=.12f) else Color.Transparent)
            .clickable(onClick=action).semantics { if(chosen) selected=true }
            .heightIn(min=50.dp).padding(horizontal=14.dp,vertical=8.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(13.dp)) {
            val tint=if(chosen) accent else MaterialTheme.colorScheme.onSurfaceVariant
            Symbol(icon,color=tint)
            Text(stringResource(id),color=tint,fontWeight=if(chosen) FontWeight.Bold else FontWeight.Medium,style=MaterialTheme.typography.bodyMedium)
        }
    }
    Row(Modifier.fillMaxSize().background(desk)) {
        Column(Modifier.width(206.dp).fillMaxHeight().background(surface).padding(horizontal=16.dp)
            .verticalScroll(rememberScrollState()).padding(vertical=24.dp),verticalArrangement=Arrangement.spacedBy(5.dp)) {
            Row(Modifier.padding(start=9.dp),verticalAlignment=Alignment.CenterVertically) {
                Image(painterResource(R.drawable.brevio_logo),null,Modifier.size(40.dp).clip(RoundedCornerShape(11.dp)))
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.app_name),fontSize=25.sp,fontWeight=FontWeight.Bold,letterSpacing=(-1).sp)
            }
            Spacer(Modifier.height(20.dp))
            Button(pick,Modifier.fillMaxWidth().heightIn(min=50.dp),shape=RoundedCornerShape(15.dp),
                contentPadding=PaddingValues(10.dp),colors=ButtonDefaults.buttonColors(containerColor=Color(0xFF365BE0),contentColor=Color.White)) {
                Symbol(Glyph.Add)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.open_pdf))
            }
            Spacer(Modifier.height(20.dp))
            link(Glyph.Recent,R.string.recent){ select(false) }
            link(Glyph.Star,R.string.favorite){ select(true) }
            HorizontalDivider(Modifier.padding(10.dp),color=accent.copy(alpha=.13f))
            link(Glyph.Folder,R.string.all_files,browse)
            link(Glyph.Cloud,R.string.cloud_files,providers)
            Spacer(Modifier.height(32.dp))
            link(Glyph.Settings,R.string.settings,settings)
            if(entries.isNotEmpty()) link(Glyph.Trash,R.string.clear){ remove(entries) }
        }
        Column(Modifier.weight(1f).padding(horizontal=26.dp)) {
            Row(Modifier.fillMaxWidth().padding(vertical=20.dp),verticalAlignment=Alignment.CenterVertically) {
                Text(stringResource(section),Modifier.weight(1f),fontWeight=FontWeight.Bold,style=MaterialTheme.typography.headlineSmall)
                TextField(query,search,Modifier.weight(1.3f).widthIn(max=380.dp),singleLine=true,
                    shape=RoundedCornerShape(17.dp), leadingIcon={Symbol(Glyph.Search)},
                    placeholder={Text(stringResource(R.string.filename),maxLines=1,overflow=TextOverflow.Ellipsis)},
                    colors=TextFieldDefaults.colors(unfocusedContainerColor=surface,focusedContainerColor=surface,
                        unfocusedIndicatorColor=Color.Transparent,focusedIndicatorColor=Color.Transparent))
                Spacer(Modifier.width(10.dp))
                TextButton(sort) {
                    Symbol(Glyph.Sort,color=accent)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(if(byName) R.string.name_sort else R.string.time_sort),color=accent)
                }
            }
            if(shown.isEmpty()) Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){
                Text(stringResource(if(entries.isEmpty()) R.string.empty else R.string.empty_items))
            } else LazyVerticalGrid(GridCells.Adaptive(194.dp),state=grid,verticalArrangement=Arrangement.spacedBy(19.dp),
                horizontalArrangement=Arrangement.spacedBy(18.dp),contentPadding=PaddingValues(bottom=22.dp)) {
                items(shown,key={it.uri.toString()}) { item ->
                    var options by remember { mutableStateOf(false) }
                    Box(Modifier.clip(RoundedCornerShape(19.dp)).background(surface)) {
                        Column(Modifier.clickable { open(item) }.padding(8.dp)) {
                            Box(Modifier.fillMaxWidth().height(177.dp).clip(RoundedCornerShape(14.dp))
                                .background(Brush.linearGradient(listOf(accent.copy(.065f),accent.copy(.16f))))
                                .padding(13.dp),contentAlignment=Alignment.Center){ DocumentCover(item) }
                            Column(Modifier.fillMaxWidth().padding(start=7.dp,end=39.dp,top=11.dp,bottom=6.dp)) {
                                Text(item.name,maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold)
                                val size=if(item.bytes<0) "" else "  ·  "+fileSize(item.bytes)
                                Text(stringResource(R.string.page_no,item.page+1)+size,style=MaterialTheme.typography.bodySmall,
                                    color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
                            }
                        }
                        IconButton({star(item)},Modifier.align(Alignment.TopEnd).padding(6.dp)) {
                            Box(Modifier.size(32.dp).background(surface,RoundedCornerShape(16.dp)),contentAlignment=Alignment.Center) {
                                Symbol(Glyph.Star,stringResource(if(item.star) R.string.unstar else R.string.favorite),
                                    if(item.star) Color(0xFFEBA323) else accent,item.star)
                            }
                        }
                        Box(Modifier.align(Alignment.BottomEnd).padding(bottom=6.dp)){
                            val more=stringResource(R.string.more)
                            IconButton({options=true},Modifier.semantics { contentDescription=more }) { Text("•••",color=accent) }
                            DropdownMenu(options,{options=false}){
                                DropdownMenuItem({Text(stringResource(R.string.remove))},{options=false;remove(listOf(item))},leadingIcon={Symbol(Glyph.Trash)})
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PageStrip(doc:PdfSession,count:Int,index:Int,turn:Int,pair:Boolean,go:(Int)->Unit) {
    val list=rememberLazyListState(index)
    val accent=tabletAccent()
    LaunchedEffect(index) {
        val visible=list.layoutInfo.visibleItemsInfo
        if(visible.none { it.index==index && it.offset>=0 && it.offset+it.size<=list.layoutInfo.viewportEndOffset })
            list.scrollToItem(index)
    }
    Column(Modifier.width(142.dp).fillMaxHeight().background(paper())) {
        Text(stringResource(R.string.grid),Modifier.padding(start=19.dp,top=14.dp,bottom=8.dp),style=MaterialTheme.typography.titleSmall)
        LazyColumn(Modifier.fillMaxSize(),list,contentPadding=PaddingValues(vertical=8.dp),horizontalAlignment=Alignment.CenterHorizontally) {
            items(count) { page ->
                val active=page==index
                val facing=pair && page==index+1
                val thumb by produceState<Bitmap?>(null,doc,page,turn,doc.revision) {
                    try { value=doc.page(page,156,turn) }
                    catch(e:CancellationException){throw e}
                    catch(_:Exception){value=null}
                }
                val description=stringResource(R.string.page_no,page+1)
                Column(Modifier.width(112.dp).clip(RoundedCornerShape(12.dp))
                    .clickable { go(page) }.semantics { selected=active; contentDescription=description }
                    .padding(6.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                    Box(Modifier.size(100.dp,126.dp).background(tabletDesk(),RoundedCornerShape(9.dp))
                        .border(2.dp,if(active) accent else if(facing) accent.copy(.28f) else Color.Transparent,RoundedCornerShape(9.dp)).padding(6.dp),
                        contentAlignment=Alignment.Center) {
                        thumb?.let { Image(it.asImageBitmap(),null) } ?: Symbol(Glyph.Page,color=accent)
                    }
                    Text((page+1).toString(),Modifier.padding(top=4.dp),color=if(active) accent else LocalContentColor.current,
                        style=MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
internal fun ToolDock(edit:(Int)->Unit,bookmarks:()->Unit,share:()->Unit,full:()->Unit) {
    @Composable fun tool(icon:Glyph,label:Int,action:()->Unit){
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick=action).padding(vertical=10.dp),
            horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(5.dp)){
            Symbol(icon,color=tabletAccent())
            Text(stringResource(label),style=MaterialTheme.typography.labelSmall,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
    Column(Modifier.width(90.dp).fillMaxHeight().background(paper()).verticalScroll(rememberScrollState())
        .padding(horizontal=6.dp,vertical=14.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
        tool(Glyph.Note,R.string.note){edit(1)}
        tool(Glyph.Marker,R.string.highlight){edit(9)}
        tool(Glyph.Pen,R.string.ink){edit(15)}
        tool(Glyph.Sign,R.string.sign){edit(-1)}
        HorizontalDivider(Modifier.padding(10.dp))
        tool(Glyph.Mark,R.string.marks,bookmarks)
        tool(Glyph.Share,R.string.share,share)
        tool(Glyph.Full,R.string.full,full)
    }
}


@Composable
internal fun tabletWindow(wide:Boolean=false):Boolean {
    val window=androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
    return with(androidx.compose.ui.platform.LocalDensity.current) {
        window.height.toDp()>=480.dp && window.width.toDp()>=(if(wide) 1000.dp else 760.dp)
    }
}

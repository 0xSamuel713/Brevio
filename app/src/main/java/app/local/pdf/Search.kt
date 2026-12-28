package app.local.pdf

import androidx.compose.ui.res.stringResource

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

internal data class Hit(val page: Int, val boxes: IntArray, val others: List<IntArray> = emptyList())

@Composable
internal fun SearchBar(doc: PdfSession, count: Int, turn: Int, select: (Hit?) -> Unit, close: () -> Unit) {
    val uiRes=androidx.compose.ui.platform.LocalResources.current
    BackHandler { close() }
    var query by remember { mutableStateOf("") }
    var exact by remember { mutableStateOf(false) }
    val results = remember(query, exact, turn,doc.revision) { mutableListOf<Hit>() }
    var total by remember(query,exact,turn,doc.revision) { mutableIntStateOf(0) }
    var at by remember(query,exact,turn,doc.revision) { mutableIntStateOf(0) }
    val groups = remember(query,exact,turn,doc.revision) { mutableMapOf<Int,List<IntArray>>() }
    fun focus(i:Int) {
        if (i !in results.indices) return
        at=i
        val current=results[i]
        select(current.copy(others=groups[current.page].orEmpty().filter { it!==current.boxes }))
    }
    var running by remember { mutableStateOf(false) }
    var limited by remember { mutableStateOf(false) }
    LaunchedEffect(query, exact, turn,doc.revision) {
        select(null)
        total = 0
        at = 0
        limited = false
        running = query.isNotBlank()
        if (!running) return@LaunchedEffect
        delay(300)
        var used = 0
        scan@ for (page in 0 until count) {
            val data = doc.search(page, query, exact, turn)
            val start = results.size
            var i = 0
            while (i < data.size) {
                val end = i + 1 + 4 * data[i]
                if (results.size >= 20000 || used + end - i > 1000000) {
                    limited = true
                    break@scan
                }
                results.add(Hit(page, data.copyOfRange(i + 1, end)))
                used += end - i
                i = end
            }
            if (results.size>start) groups[page]=results.subList(start,results.size).map { it.boxes }
            if (total == 0 && results.isNotEmpty()) focus(0)
            total = results.size
            if (data.size >= 65536) { limited = true; break }
        }
        if (total==0 && results.isNotEmpty()) focus(0)
        total = results.size
        running = false
    }
    Row(Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(query, { query = it.take(512) }, Modifier.weight(1f), singleLine = true,
            placeholder = { Text(stringResource(R.string.fulltext)) })
        FilterChip(exact, { exact = !exact }, { Text(stringResource(R.string.match)) })
        TextButton(close) { Text(stringResource(R.string.close)) }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        TextButton({ if(total>0) focus((at + total - 1) % total) }, enabled = total>0) { Text(stringResource(R.string.prev_hit)) }
        Text(if (total == 0) if (running) stringResource(R.string.searching) else "0"
             else "${at+1} / $total" + if (limited) uiRes.getString(R.string.cut_results) else if (running) " …" else "")
        TextButton({ if(total>0) focus((at + 1) % total) }, enabled = total>0) { Text(stringResource(R.string.next_hit)) }
    }
}

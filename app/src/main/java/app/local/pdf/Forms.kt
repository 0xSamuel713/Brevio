package app.local.pdf

import androidx.compose.ui.res.stringResource

import android.content.ContentResolver
import android.graphics.Point
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import android.graphics.pdf.PdfRenderer
import android.graphics.pdf.models.FormEditRecord as Edit
import android.graphics.pdf.models.FormWidgetInfo as Field
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import java.io.File

// The platform adapter is scoped to form fields. All reader bitmaps use Rust/PDFium.
private fun ContentResolver.formDocument(uri: Uri): PdfRenderer {
    val file = requireNotNull(openFileDescriptor(uri, "r"))
    return try { PdfRenderer(file) } catch (e: Exception) { file.close(); throw e }
}

internal suspend fun saveFields(resolver: ContentResolver, entry: Entry, page: Int,
                                edits: List<Edit>, cache: File, target: Uri) = withContext(Dispatchers.IO) {
    resolver.requireSeparateOutput(entry.uri,target)
    val tmp = File.createTempFile("form-", ".pdf", cache)
    try {
        val count = resolver.formDocument(entry.uri).use { pdf ->
            require(pdf.pdfFormType == PdfRenderer.PDF_FORM_TYPE_ACRO_FORM)
            pdf.openPage(page).use { p -> edits.forEach { p.applyEdit(it) } }
            ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_WRITE).use { pdf.write(it, false) }
            pdf.pageCount
        }
        resolver.formDocument(Uri.fromFile(tmp)).use { pdf ->
            check(pdf.pageCount == count)
            pdf.openPage(page).use { p ->
                val saved=p.formWidgetInfos.associateBy { it.widgetIndex }
                for (edit in edits) {
                    val field=requireNotNull(saved[edit.widgetIndex])
                    when (edit.type) {
                        Edit.EDIT_TYPE_SET_TEXT -> check(field.textValue.orEmpty().replace("\r\n","\n")==edit.text.orEmpty().replace("\r\n","\n"))
                        Edit.EDIT_TYPE_SET_INDICES -> check(field.listItems.indices.filter { field.listItems[it].isSelected } == edit.selectedIndices?.toList())
                    }
                }
            }
        }
        requireNotNull(resolver.openOutputStream(target, "wt")).use { out ->
            tmp.inputStream().use { check(it.copyTo(out) == tmp.length()) }
        }
    } finally { tmp.delete() }
}

@Composable
internal fun Forms(doc: PdfSession, page: Int, entry: Entry, saved: (Uri) -> Unit, close: () -> Unit) {
    val uiRes=androidx.compose.ui.platform.LocalResources.current
    val context = LocalContext.current
    val resolver = context.contentResolver
    val scope = rememberCoroutineScope()
    val changes = remember { mutableStateMapOf<Int, Edit>() }
    var fields by remember { mutableStateOf(emptyList<Field>()) }
    var info by remember { mutableStateOf(uiRes.getString(R.string.loading_fields)) }
    var busy by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var discard by remember { mutableStateOf(false) }
    fun back() { if (!busy) { if (changes.isEmpty()) close() else discard = true } }
    val clearCopy=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { dest ->
        if(dest!=null && dest!=entry.uri) scope.launch {
            busy=true
            try {
                doc.commit(context,entry.uri,dest,request=org.json.JSONObject().put("op","clear_form"))
                saved(dest)
                close()
            } catch(e:CancellationException){throw e}
            catch(e:Exception){info=problem(uiRes,e)}
            finally {busy=false}
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { dest ->
        if (dest != null) scope.launch {
            busy = true
            try {
                saveFields(resolver, entry, page, changes.values.toList(), context.cacheDir, dest)
                saved(dest)
                close()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { info = uiRes.getString(R.string.save_form_error) }
            finally { busy = false }
        }
    }
    LaunchedEffect(doc, page) {
        if (!doc.allowForms()) {
            info = uiRes.getString(R.string.no_protected)
            return@LaunchedEffect
        }
        try {
            val data = withContext(Dispatchers.IO) {
                resolver.formDocument(entry.uri).use { pdf ->
                    val kind = pdf.pdfFormType
                    kind to if (kind == PdfRenderer.PDF_FORM_TYPE_ACRO_FORM)
                        pdf.openPage(page).use { it.formWidgetInfos } else emptyList()
                }
            }
            fields = data.second
            info = when {
                data.first == PdfRenderer.PDF_FORM_TYPE_XFA_FULL ||
                data.first == PdfRenderer.PDF_FORM_TYPE_XFA_FOREGROUND -> uiRes.getString(R.string.no_xfa)
                fields.isEmpty() -> uiRes.getString(R.string.no_fields)
                else -> ""
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { info = uiRes.getString(R.string.read_fields_error) }
    }
    AlertDialog(onDismissRequest = { back() }, title = { Text(uiRes.getString(R.string.page_no, page+1)+" · "+uiRes.getString(R.string.forms)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 450.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item { if (info.isNotEmpty()) Text(info) }
                item {
                    TextButton({ scope.launch {
                        busy=true
                        val actions=changes.values.toList()
                        try {
                            preview=withContext(Dispatchers.IO) {
                                resolver.formDocument(entry.uri).use { pdf ->
                                    pdf.openPage(page).use { p ->
                                        actions.forEach { p.applyEdit(it) }
                                        val ratio=1600f/maxOf(p.width,p.height)
                                        androidx.core.graphics.createBitmap((p.width*ratio).toInt().coerceAtLeast(1),
                                            (p.height*ratio).toInt().coerceAtLeast(1),Bitmap.Config.ARGB_8888).also {
                                            it.eraseColor(android.graphics.Color.WHITE)
                                            p.render(it,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                        }
                                    }
                                }
                            }
                        } catch(e:CancellationException){throw e}
                        catch(_:Exception){info=uiRes.getString(R.string.read_fields_error)}
                        finally { busy=false }
                    } },enabled=!busy && fields.isNotEmpty()) { Text(uiRes.getString(R.string.preview_form)) }
                }
                items(fields, key = { it.widgetIndex }) { field ->
                    val id = field.widgetIndex
                    val title = field.accessibilityLabel.orEmpty().ifBlank { uiRes.getString(R.string.field_no, id+1) }
                    val builder = { type: Int -> Edit.Builder(type, page, id) }
                    when {
                        field.isReadOnly -> Text(title+" · "+uiRes.getString(R.string.readonly_label))
                        field.widgetType == Field.WIDGET_TYPE_TEXTFIELD -> {
                            val value = changes[id]?.text ?: field.textValue.orEmpty()
                            OutlinedTextField(value, { v ->
                                val limit = field.maxLength.takeIf { it > 0 } ?: 65536
                                changes[id] = builder(Edit.EDIT_TYPE_SET_TEXT).setText(v.take(limit)).build()
                            }, enabled = !busy, label = { Text(title) }, singleLine = !field.isMultiLineText,
                                keyboardOptions=KeyboardOptions(keyboardType=if (Regex("amount|number|price|金额|数字",RegexOption.IGNORE_CASE).containsMatchIn(title)) KeyboardType.Decimal else KeyboardType.Text))
                            if (!field.isMultiLineText) TextButton({
                                val date=java.time.LocalDate.now().toString()
                                if (field.maxLength<=0 || field.maxLength>=date.length)
                                    changes[id]=builder(Edit.EDIT_TYPE_SET_TEXT).setText(date).build()
                            },enabled=!busy && (field.maxLength<=0 || field.maxLength>=10)) { Text(uiRes.getString(R.string.today)) }
                        }
                        field.widgetType in listOf(Field.WIDGET_TYPE_CHECKBOX, Field.WIDGET_TYPE_RADIOBUTTON) -> {
                            FilterChip(id in changes, {
                                if (id in changes) changes.remove(id) else {
                                    val rect = field.widgetRect
                                    changes[id] = builder(Edit.EDIT_TYPE_CLICK)
                                        .setClickPoint(Point(rect.centerX(),rect.centerY())).build()
                                }
                            }, { Text("$title · " + if (id in changes) uiRes.getString(R.string.tap_field) else uiRes.getString(R.string.keep_field)) }, enabled = !busy)
                        }
                        field.widgetType in listOf(Field.WIDGET_TYPE_COMBOBOX, Field.WIDGET_TYPE_LISTBOX) -> {
                            Column {
                                Text(title)
                                val selected = changes[id]?.selectedIndices?.toSet()
                                    ?: field.listItems.indices.filter { field.listItems[it].isSelected }.toSet()
                                field.listItems.forEachIndexed { i, option ->
                                    FilterChip(i in selected, {
                                        val next = if (!field.isMultiSelect) setOf(i)
                                            else if (i in selected) selected - i else selected + i
                                        changes[id] = builder(Edit.EDIT_TYPE_SET_INDICES)
                                            .setSelectedIndices(next.sorted().toIntArray()).build()
                                    }, { Text(option.label) }, enabled = !busy)
                                }
                            }
                        }
                        field.widgetType == Field.WIDGET_TYPE_SIGNATURE -> Text(title+" · "+uiRes.getString(R.string.no_cert))
                        else -> Text(title+" · "+uiRes.getString(R.string.no_control))
                    }
                }
                item {
                    TextButton({
                        fields.filter { !it.isReadOnly && it.widgetType == Field.WIDGET_TYPE_TEXTFIELD }.forEach {
                            changes[it.widgetIndex] = Edit.Builder(Edit.EDIT_TYPE_SET_TEXT, page, it.widgetIndex)
                                .setText("").build()
                        }
                    }, enabled = !busy && fields.any { !it.isReadOnly && it.widgetType == Field.WIDGET_TYPE_TEXTFIELD }) {
                        Text(uiRes.getString(R.string.clear_fields))
                    }
                }
                if(fields.isNotEmpty()) item {
                    TextButton({ clearCopy.launch(entry.name.substringBeforeLast('.')+"-blank.pdf") },
                        enabled=!busy && changes.isEmpty()) { Text(stringResource(R.string.blank_form_copy)) }
                }
                item { TextButton({ changes.clear() }, enabled = !busy && changes.isNotEmpty()) { Text(uiRes.getString(R.string.undo_fields)) } }
            }
        },
        confirmButton = { TextButton({ save.launch(entry.name.substringBeforeLast('.') + "-form.pdf") },
            enabled = !busy && changes.isNotEmpty()) { Text(stringResource(R.string.save_copy)) } },
        dismissButton = { TextButton({ back() }, enabled = !busy) { Text(stringResource(R.string.close)) } })
    preview?.let { bmp ->
        AlertDialog(onDismissRequest={preview=null},text={Image(bmp.asImageBitmap(),uiRes.getString(R.string.preview_form),Modifier.fillMaxWidth())},
            confirmButton={TextButton({preview=null}){Text(stringResource(R.string.close))}})
    }
    if (discard) AlertDialog(onDismissRequest = { discard = false }, title = { Text(uiRes.getString(R.string.discard_form)) },
        confirmButton = { TextButton(close) { Text(stringResource(R.string.discard)) } },
        dismissButton = { TextButton({ discard = false }) { Text(uiRes.getString(R.string.continue_edit)) } })
}

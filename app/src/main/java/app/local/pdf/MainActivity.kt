package app.local.pdf

import androidx.compose.ui.res.stringResource

import android.net.Uri
import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.PasswordVisualTransformation
import kotlinx.coroutines.*

class MainActivity : ComponentActivity() {
    private val peers by lazy { PeerHub(applicationContext) }
    override fun onStart(){super.onStart();peers.start()}
    override fun onStop(){peers.stop();super.onStop()}
    override fun onSaveInstanceState(outState:Bundle){
        outState.putBoolean("peerDialog",peers.visible)
        super.onSaveInstanceState(outState)
    }
    override fun onNewIntent(intent:Intent){
        super.onNewIntent(intent)
        if(intent.action==UPDATE_ACTION) peers.visible=true
    }
    private val library by lazy { (application as ReaderApplication).library }
    private fun incoming(): Uri? = when (intent.action) {
        Intent.ACTION_VIEW -> intent.data
        Intent.ACTION_SEND -> intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        else -> null
    }?.takeIf { it.scheme == "content" && intent.type == "application/pdf" }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        peers.visible=savedInstanceState?.getBoolean("peerDialog") ?: (intent.action==UPDATE_ACTION)
        enableEdgeToEdge()
        setContent {
            val systemDark=isSystemInDarkTheme()
            var dark by remember(systemDark) { mutableStateOf(prefs().getBoolean("dark",systemDark)) }
            DisposableEffect(systemDark) {
                val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { shared, _ -> dark = shared.getBoolean("dark",systemDark) }
                prefs().registerOnSharedPreferenceChangeListener(listener)
                onDispose { prefs().unregisterOnSharedPreferenceChangeListener(listener) }
            }
            val palette=if (dark) darkColorScheme() else lightColorScheme()
            val scheme=if(tabletWindow()) palette.copy(
                primary=androidx.compose.ui.graphics.Color(if(dark) 0xFFAFC4FF else 0xFF3457DA),
                surface=androidx.compose.ui.graphics.Color(if(dark) 0xFF222939 else 0xFFFFFFFF)
            ) else palette
            MaterialTheme(colorScheme = scheme) {
                CompositionLocalProvider(LocalPeer provides peers){
                    Reader()
                    if(peers.visible) PeerDialog(peers)
                }
            }
        }
    }

    @Composable
    private fun Reader() {
        var file by rememberSaveable { mutableStateOf(incoming()) }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
            if (it != null) file = it
        }
        var progress by remember { mutableFloatStateOf(0f) }
        val view = LocalView.current
        PredictiveBackHandler(enabled = file != null) { events ->
            val previous = view.requestedFrameRate
            try {
                view.requestedFrameRate = View.REQUESTED_FRAME_RATE_CATEGORY_HIGH
                events.collect { progress = it.progress }
                file = null
            } finally {
                progress = 0f
                view.requestedFrameRate = previous
            }
        }
        val homeState=androidx.compose.runtime.saveable.rememberSaveableStateHolder()
        Surface(Modifier.fillMaxSize()) {
            Box(Modifier.safeDrawingPadding(), contentAlignment = Alignment.Center) {
                val uri = file
                if (uri == null) {
                    homeState.SaveableStateProvider("library") {
                        Home(library, { picker.launch(arrayOf("application/pdf")) }, { file = it })
                    }
                } else key(uri) {
                    Box(Modifier.graphicsLayer {
                        scaleX = 1f - progress * 0.12f
                        scaleY = scaleX
                        alpha = 1f - progress * 0.5f
                    }) { Document(uri) { file = null } }
                }
            }
        }
    }

    @Composable
    private fun Document(uri: Uri, close: () -> Unit) {
        val uiRes=resources
        var attempt by remember { mutableIntStateOf(0) }
        var password by remember { mutableStateOf("") }
        var status by remember { mutableIntStateOf(0) }
        val doc = remember(attempt) { PdfSession() }
        var entry by remember { mutableStateOf<Entry?>(null) }
        LaunchedEffect(doc) {
            val bytes = password.toByteArray()
            password = ""
            try {
                status = try { doc.open(contentResolver, uri, bytes, cacheDir) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { -2 }
                    finally { bytes.fill(0) }
                if (status > 0) {
                    entry = try { library.opened(uri) }
                        catch (_: android.database.SQLException) { Entry(uri, "PDF", -1, 0, false) }
                    awaitCancellation()
                }
            } finally { doc.close() }
        }
        when {
            status > 0 && entry != null -> Pages(doc, status, entry!!, library, close)
            status > 0 -> CircularProgressIndicator()
            status == 0 -> CircularProgressIndicator()
            status == -4 -> AlertDialog(onDismissRequest = close,
                title = { Text(if (attempt == 0) uiRes.getString(R.string.password_needed) else uiRes.getString(R.string.bad_password)) },
                text = { OutlinedTextField(password, { password = it }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), label = { Text(stringResource(R.string.password)) }) },
                confirmButton = { TextButton({ status = 0; attempt++ }) { Text(stringResource(R.string.open)) } },
                dismissButton = { TextButton(close) { Text(stringResource(R.string.cancel)) } })
            else -> AlertDialog(onDismissRequest = close,
                title = { Text(stringResource(R.string.error_open)) },
                text = { Text(when (status) {
                    -2 -> uiRes.getString(R.string.bad_permission)
                    -7 -> uiRes.getString(R.string.bad_size)
                    else -> uiRes.getString(R.string.bad_format)
                }) },
                confirmButton = { TextButton(close) { Text(stringResource(R.string.close)) } })
        }
    }
}

package app.local.pdf

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable
internal fun PeerDialog(hub:PeerHub) {
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    var verified by remember { mutableStateOf<Verified?>(null) }
    var bytes by remember { mutableLongStateOf(0L) }
    var error by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var permit by remember { mutableStateOf(ctx.packageManager.canRequestPackageInstalls()) }
    var notices by remember { mutableStateOf(ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED) }
    val ask=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){ notices=it }
    val grant=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()){
        permit=ctx.packageManager.canRequestPackageInstalls()
    }
    fun work(block:suspend ()->Unit){
        if(busy) return
        error=0
        bytes=0
        busy=true
        scope.launch {
            try {block()}
            catch(_:TimeoutCancellationException){error=R.string.peer_fail}
            catch(e:CancellationException){throw e}
            catch(e:Rejected){error=e.reason}
            catch(_:Exception){error=R.string.peer_fail}
            finally {busy=false}
        }
    }
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){ uri->
        if(uri!=null) work { verified=importUpdate(ctx,uri){bytes=it} }
    }
    LaunchedEffect(Unit){
        val file=ctx.pendingApk()
        if(file.exists()) work {
            try { verified=withContext(Dispatchers.IO){ inspectUpdate(ctx,file) } }
            catch(_:Rejected){ file.delete() }
        }
    }
    DisposableEffect(hub){onDispose { hub.stopSharing() }}
    fun dismiss(){hub.visible=false}
    AlertDialog(onDismissRequest={dismiss()},title={Text(stringResource(R.string.peer_title))},
        text={Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(9.dp)){
            Text("Brevio  "+BuildConfig.VERSION_NAME,style=MaterialTheme.typography.titleMedium)
            if(error!=0) Text(stringResource(error),color=MaterialTheme.colorScheme.error)
            val pkg=verified
            if(busy){
                LinearProgressIndicator(Modifier.fillMaxWidth())
                if(bytes>0) Text(fileSize(bytes))
            } else if(pkg!=null) {
                Text(stringResource(R.string.peer_ready,BuildConfig.VERSION_NAME,pkg.version))
                if(permit) Button({work {
                    val file=ctx.pendingApk()
                    withContext(Dispatchers.IO){ inspectUpdate(ctx,file,pkg.code) }
                    ctx.startActivity(apkIntent(ctx,file,false))
                }}){Text(stringResource(R.string.peer_install))}
                else {
                    Text(stringResource(R.string.peer_permission))
                    Button({runCatching {
                        grant.launch(Intent(AndroidSettings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+ctx.packageName)))
                    }.onFailure { error=R.string.peer_fail }}){Text(stringResource(R.string.peer_allow))}
                }
                TextButton({ctx.pendingApk().delete();verified=null;error=0}){Text(stringResource(R.string.peer_discard))}
            } else if(hub.sharing){
                Text(stringResource(R.string.peer_hint))
                Text(hub.shareText,style=MaterialTheme.typography.titleMedium,color=MaterialTheme.colorScheme.primary)
                Button({hub.stopSharing()}){Text(stringResource(R.string.peer_stop))}
            } else {
                Text(stringResource(R.string.peer_lan),style=MaterialTheme.typography.titleSmall)
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text(stringResource(R.string.peer_scan),Modifier.weight(1f))
                    Switch(hub.scanning,{enable->
                        hub.setScan(enable)
                        if(enable && !notices) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
                    })
                }
                val peers=hub.offers
                var id by remember { mutableStateOf<String?>(null) }
                var address by remember { mutableStateOf("") }
                var pin by remember { mutableStateOf("") }
                val selected=peers.firstOrNull { it.id==id }
                if(hub.scanning) {
                    if(!notices) TextButton({ask.launch(Manifest.permission.POST_NOTIFICATIONS)}){Text(stringResource(R.string.peer_notice))}
                    if(peers.isEmpty()) Text(stringResource(if(hub.scanError) R.string.peer_fail else R.string.peer_search))
                    peers.forEach { peer->
                        FilterChip(id==peer.id,{id=peer.id;pin=""},{Text(stringResource(R.string.peer_offer,peer.version,peer.id))})
                    }
                }
                TextButton({id="";pin=""}){Text(stringResource(R.string.peer_manual))}
                if(id=="" || selected!=null) {
                    if(id=="") OutlinedTextField(address,{address=it.take(21)},Modifier.fillMaxWidth(),
                        singleLine=true,label={Text(stringResource(R.string.peer_address))})
                    OutlinedTextField(pin,{pin=it.filter { c->c in '0'..'9' }.take(6)},Modifier.fillMaxWidth(),
                        keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.NumberPassword),singleLine=true,
                        label={Text(stringResource(R.string.peer_pin))})
                    Button({work {verified=download(ctx,selected,address,pin){bytes=it}}},
                        enabled=pin.length==6 && (selected!=null || address.isNotBlank())){Text(stringResource(R.string.peer_get))}
                }
                if(hub.shareError) Text(stringResource(R.string.peer_fail),color=MaterialTheme.colorScheme.error)
                Text(stringResource(R.string.peer_hint),style=MaterialTheme.typography.bodySmall)
                OutlinedButton({hub.share(scope)}){Text(stringResource(R.string.peer_share))}
                HorizontalDivider()
                Text(stringResource(R.string.peer_near))
                Row(Modifier.horizontalScroll(rememberScrollState())){
                    TextButton({work {
                        val file=outgoing(ctx)
                        ctx.startActivity(Intent.createChooser(apkIntent(ctx,file,true),null))
                    }}){Text(stringResource(R.string.peer_send))}
                    TextButton({picker.launch(arrayOf(APK_TYPE,"application/octet-stream"))}){Text(stringResource(R.string.peer_import))}
                }
            }
        }},
        confirmButton={TextButton({dismiss()}){Text(stringResource(if(busy) R.string.cancel else R.string.close))}})
}


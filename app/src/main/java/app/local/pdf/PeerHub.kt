package app.local.pdf

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import java.net.*
import java.security.SecureRandom

internal val peerServiceType=if(BuildConfig.APPLICATION_ID=="app.brevio.reader") "_brevio-prod._tcp." else "_brevio._tcp."
internal val UPDATE_ACTION=BuildConfig.APPLICATION_ID+".PEER_UPDATES"
private const val NOTIFICATION=861
internal val LocalPeer=staticCompositionLocalOf<PeerHub> { error("Missing update controller") }

internal data class Offer(val service:NsdServiceInfo,val code:Long,val version:String,val id:String)
internal fun offer(info:NsdServiceInfo):Offer? {
    val fields=Regex("""Brevio-(\d{1,10})-([0-9]+(?:\.[0-9]+){1,3})-([A-F0-9]{6})""").matchEntire(info.serviceName ?: return null)?.groupValues ?: return null
    val code=fields[1].toLong()
    if(code<=BuildConfig.VERSION_CODE || code>Int.MAX_VALUE) return null
    return Offer(info,code,fields[2],fields[3])
}

private suspend fun resolve(ctx:Context,service:NsdServiceInfo):NsdServiceInfo=withTimeout(10000) {
    callbackFlow {
        val manager=ctx.getSystemService(NsdManager::class.java)
        val cb=object:NsdManager.ServiceInfoCallback {
            override fun onServiceUpdated(info:NsdServiceInfo) { if(info.hostAddresses.any { it is Inet4Address }) trySend(info) }
            override fun onServiceLost(){close()}
            override fun onServiceInfoCallbackRegistrationFailed(errorCode:Int){close()}
            override fun onServiceInfoCallbackUnregistered(){close()}
        }
        manager.registerServiceInfoCallback(service,ctx.mainExecutor,cb)
        awaitClose { runCatching { manager.unregisterServiceInfoCallback(cb) } }
    }.first()
}

internal suspend fun download(ctx:Context,peer:Offer?,manual:String,pin:String,progress:(Long)->Unit):Verified =
    withContext(Dispatchers.IO) {
        val links=localLinks()
        val endpoint=if(peer!=null) {
            val service=resolve(ctx,peer.service)
            val ip=service.hostAddresses.first { address->links.any { it.accepts(address) } }
            InetSocketAddress(ip,service.port)
        } else {
            val address=manual.trim().substringBefore(':')
            require(address.matches(Regex("""\d{1,3}(?:\.\d{1,3}){3}""")))
            val ip=InetAddress.getByAddress(address.split('.').map { it.toInt().also { n->require(n in 0..255) }.toByte() }.toByteArray())
            require(links.any { it.accepts(ip) })
            InetSocketAddress(ip,manual.substringAfter(':').toInt())
        }
        require(endpoint.port in 1024..65535)
        Socket().use { socket ->
            val watchdog=launch(start=CoroutineStart.UNDISPATCHED) { try {delay(120000)} finally {runCatching { socket.close() }} }
            try {
                socket.connect(endpoint,7000)
                receiveApk(ctx,socket,pin,peer?.code,progress)
            } finally {watchdog.cancel()}
        }
    }

internal class PeerHub(private val ctx:Context) {
    private val manager=ctx.getSystemService(NsdManager::class.java)
    private val notices=ctx.getSystemService(NotificationManager::class.java)
    private var listener:NsdManager.DiscoveryListener?=null
    private val seen=mutableStateMapOf<String,Offer>()
    val offers get()=seen.values.sortedByDescending { it.code }
    var scanning by mutableStateOf(ctx.prefs().getBoolean("peer_scan",false))
        private set
    var visible by mutableStateOf(false)
    var scanError by mutableStateOf(false)
    private var active=false
    var sharing by mutableStateOf(false)
        private set
    var shareText by mutableStateOf("")
        private set
    var shareError by mutableStateOf(false)
        private set
    private var shareJob:Job?=null

    fun start(){active=true; if(scanning) discover()}
    fun stop(){active=false;endScan();stopSharing()}
    fun setScan(enable:Boolean) {
        scanning=enable
        ctx.prefs().edit().putBoolean("peer_scan",enable).apply()
        if(enable && active) discover() else {
            endScan()
            notices.cancel(NOTIFICATION)
        }
    }
    private fun endScan(){
        listener?.let { runCatching {manager.stopServiceDiscovery(it)} }
        listener=null
        seen.clear()
        scanError=false
    }
    private fun discover(){
        if(listener!=null) return
        scanError=false
        val cb=object:NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(t:String){}
            override fun onDiscoveryStopped(t:String){}
            override fun onStopDiscoveryFailed(t:String,e:Int){}
            override fun onStartDiscoveryFailed(t:String,e:Int){
                if(listener===this){listener=null;scanError=true}
            }
            override fun onServiceFound(s:NsdServiceInfo) {
                if(listener!==this || seen.size>=32) return
                val peer=offer(s)?:return
                seen[s.serviceName]=peer
                if(offers.firstOrNull()==peer) notifyUpdate(peer)
            }
            override fun onServiceLost(s:NsdServiceInfo) {
                if(listener===this) {
                    seen.remove(s.serviceName)
                    if(seen.isEmpty()) notices.cancel(NOTIFICATION)
                }
            }
        }
        listener=cb
        runCatching {manager.discoverServices(peerServiceType,NsdManager.PROTOCOL_DNS_SD,null as android.net.Network?,ctx.mainExecutor,cb)}
            .onFailure {listener=null;scanError=true}
    }
    private fun notifyUpdate(peer:Offer) {
        if(ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) return
        val prefs=ctx.prefs()
        val last=prefs.getLong("peer_notice",0L)
        val age=System.currentTimeMillis()-last
        if(age in 0L..60000L || (age in 0L..3600000L && peer.code<=prefs.getLong("peer_code",0))) return
        val channel="brevio_updates"
        notices.createNotificationChannel(NotificationChannel(channel,ctx.getString(R.string.peer_title),NotificationManager.IMPORTANCE_DEFAULT))
        val open=Intent(ctx,MainActivity::class.java).setAction(UPDATE_ACTION)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pending=PendingIntent.getActivity(ctx,NOTIFICATION,open,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notice=Notification.Builder(ctx,channel).setSmallIcon(R.drawable.brevio_mono)
            .setContentTitle(ctx.getString(R.string.peer_title))
            .setContentText(ctx.getString(R.string.peer_offer,peer.version,peer.id))
            .setContentIntent(pending).setAutoCancel(true).setTimeoutAfter(300000).build()
        runCatching { notices.notify(NOTIFICATION,notice) }.onSuccess {
            prefs.edit().putLong("peer_notice",System.currentTimeMillis()).putLong("peer_code",peer.code).apply()
        }
    }
    fun stopSharing(){
        shareJob?.cancel()
        shareJob=null
        sharing=false
        shareText=""
    }
    fun share(scope:CoroutineScope){
        stopSharing()
        sharing=true
        shareError=false
        shareJob=scope.launch {
            try { withTimeoutOrNull(300000){ host() } }
            catch(e:CancellationException){throw e}
            catch(_:Exception){shareError=true}
            finally {if(shareJob===coroutineContext[Job]) {sharing=false;shareText=""}}
        }
    }
    private suspend fun host()=withContext(Dispatchers.IO){
        val links=localLinks()
        require(links.isNotEmpty())
        val file=ctx.baseApk()
        val rng=SecureRandom()
        val pin=(100000+rng.nextInt(900000)).toString()
        val session=rng.nextInt(0x1000000).toString(16).uppercase().padStart(6,'0')
        val server=ServerSocket(0,3,InetAddress.getByName("0.0.0.0"))
        val ad=object:NsdManager.RegistrationListener {
            override fun onRegistrationFailed(s:NsdServiceInfo,e:Int){}
            override fun onUnregistrationFailed(s:NsdServiceInfo,e:Int){}
            override fun onServiceRegistered(s:NsdServiceInfo){}
            override fun onServiceUnregistered(s:NsdServiceInfo){}
        }
        try {
            val service=NsdServiceInfo().apply {
                serviceName="Brevio-${BuildConfig.VERSION_CODE}-${BuildConfig.VERSION_NAME}-$session"
                serviceType=peerServiceType
                port=server.localPort
            }
            runCatching { manager.registerService(service,NsdManager.PROTOCOL_DNS_SD,ad) }
            val addresses=links.joinToString("\n") { "${it.address.hostAddress}:${server.localPort}" }
            withContext(Dispatchers.Main){shareText="#$session  ·  $pin\n$addresses"}
            server.soTimeout=700
            var failures=0
            while(isActive && failures<6) {
                val conn=try {server.accept()} catch(_:SocketTimeoutException){continue}
                conn.use {
                    if(links.any { link->link.accepts(it.inetAddress) }) {
                        val timeout=launch(start=CoroutineStart.UNDISPATCHED) {try {delay(90000)} finally {runCatching {conn.close()}} }
                        try {
                            if(serveApk(conn,file,pin,BuildConfig.VERSION_CODE.toLong())) return@withContext
                            failures++
                        } catch(_:java.io.IOException){failures++}
                        finally {timeout.cancel()}
                    }
                }
            }
        } finally {
            server.close()
            runCatching {manager.unregisterService(ad)}
        }
    }
}


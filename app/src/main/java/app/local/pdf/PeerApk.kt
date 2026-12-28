package app.local.pdf

import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.FileProvider
import kotlinx.coroutines.*
import java.io.*
import java.net.*
import java.security.MessageDigest
import java.util.zip.ZipFile

class UpdateFiles : FileProvider()

internal const val APK_TYPE="application/vnd.android.package-archive"
internal const val MAX_APK=96L*1024*1024
private const val MAGIC=0x42525631 // BRV1

internal class Rejected(val reason:Int):IOException()
internal data class LocalLink(val address:Inet4Address,val prefix:Int) {
    fun accepts(peer:InetAddress):Boolean {
        if(peer !is Inet4Address || peer==address || prefix !in 1..31 ||
            !(peer.isSiteLocalAddress || peer.isLinkLocalAddress)) return false
        val a=address.address
        val b=peer.address
        return (0 until prefix).all { bit ->
            (a[bit/8].toInt() xor b[bit/8].toInt()) and (128 shr (bit%8)) == 0
        }
    }
}

internal fun localLinks():List<LocalLink> =
    NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback &&
        !it.isPointToPoint && !it.name.startsWith("tun") && !it.name.startsWith("rmnet") }
        .flatMap { it.interfaceAddresses }.mapNotNull {
            val ip=it.address as? Inet4Address ?: return@mapNotNull null
            if(!ip.isSiteLocalAddress && !ip.isLinkLocalAddress) null else LocalLink(ip,it.networkPrefixLength.toInt())
        }

internal fun Context.updateDir()=File(cacheDir,"peer-apk").apply { mkdirs() }
internal fun Context.pendingApk()=File(updateDir(),"Brevio-update.apk")
internal fun Context.baseApk():File {
    if(!applicationInfo.splitSourceDirs.isNullOrEmpty()) throw Rejected(R.string.peer_split)
    return File(applicationInfo.sourceDir).also { require(it.length() in 1..MAX_APK) }
}

internal data class Verified(val version:String,val code:Long)
internal fun inspectUpdate(ctx:Context,file:File,expected:Long?=null):Verified {
    if(file.length() !in 1..MAX_APK) throw Rejected(R.string.peer_invalid)
    val pm=ctx.packageManager
    val flags=PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
    val installed=pm.getPackageInfo(ctx.packageName,flags)
    val candidate=pm.getPackageArchiveInfo(file.absolutePath,flags) ?: throw Rejected(R.string.peer_invalid)
    if(candidate.packageName!=installed.packageName || candidate.applicationInfo?.minSdkVersion!=36 ||
        candidate.applicationInfo?.targetSdkVersion!=36 ||
        candidate.signingInfo?.apkContentsSigners?.toSet()?.takeIf { it.isNotEmpty() } !=
            installed.signingInfo?.apkContentsSigners?.toSet() || installed.signingInfo==null)
        throw Rejected(R.string.peer_invalid)
    if(candidate.longVersionCode<=installed.longVersionCode) throw Rejected(R.string.peer_old)
    if(expected!=null && candidate.longVersionCode!=expected) throw Rejected(R.string.peer_invalid)
    ZipFile(file).use { apk ->
        for(lib in listOf("libreader.so","libpdfium.so"))
            if(apk.getEntry("lib/arm64-v8a/$lib")==null) throw Rejected(R.string.peer_invalid)
    }
    val name=candidate.versionName?.takeIf { it.matches(Regex("[A-Za-z0-9.+_-]{1,32}")) }
        ?: throw Rejected(R.string.peer_invalid)
    return Verified(name,candidate.longVersionCode)
}

internal fun apkIntent(ctx:Context,file:File,share:Boolean):Intent {
    val uri=FileProvider.getUriForFile(ctx,ctx.packageName+".updates",file)
    return Intent(if(share) Intent.ACTION_SEND else Intent.ACTION_VIEW).apply {
        if(share) {
            type=APK_TYPE
            putExtra(Intent.EXTRA_STREAM,uri)
        } else setDataAndType(uri,APK_TYPE)
        clipData=ClipData.newRawUri("Brevio",uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

internal suspend fun outgoing(ctx:Context):File=withContext(Dispatchers.IO) {
    val source=ctx.baseApk()
    val target=File(ctx.updateDir(),"Brevio-${BuildConfig.VERSION_NAME}.apk")
    val temp=File.createTempFile("share-", ".part",ctx.cacheDir)
    try {
        source.inputStream().use { input->temp.outputStream().use { check(input.copyTo(it)==source.length()) } }
        ensureActive()
        check(temp.renameTo(target))
        target
    } finally {temp.delete()}
}

internal suspend fun stage(ctx:Context,input:InputStream,length:Long?,expected:Long?,hash:ByteArray?,
                           progress:(Long)->Unit):Verified {
    if(length!=null && length !in 1..MAX_APK) throw Rejected(R.string.peer_invalid)
    val temp=File.createTempFile("incoming-", ".apk",ctx.cacheDir)
    try {
        val digest=MessageDigest.getInstance("SHA-256")
        val buf=ByteArray(65536)
        var total=0L
        temp.outputStream().use { out ->
            while(length==null || total<length) {
                currentCoroutineContext().ensureActive()
                val n=input.read(buf,0,minOf(buf.size.toLong(),(length?:MAX_APK+1)-total).toInt())
                if(n<0) break
                total+=n
                if(total>MAX_APK) throw Rejected(R.string.peer_invalid)
                out.write(buf,0,n)
                digest.update(buf,0,n)
                progress(total)
            }
        }
        if((length!=null && total!=length) || (hash!=null && !MessageDigest.isEqual(hash,digest.digest())))
            throw Rejected(R.string.peer_invalid)
        val info=inspectUpdate(ctx,temp,expected)
        currentCoroutineContext().ensureActive()
        check(temp.renameTo(ctx.pendingApk()))
        return info
    } finally {temp.delete()}
}

internal suspend fun importUpdate(ctx:Context,uri:Uri,progress:(Long)->Unit)=withContext(Dispatchers.IO) {
    require(uri.scheme=="content")
    requireNotNull(ctx.contentResolver.openInputStream(uri)).use { stage(ctx,it,null,null,null,progress) }
}

internal fun serveApk(socket:Socket,file:File,pin:String,code:Long):Boolean {
    socket.soTimeout=5000
    val input=DataInputStream(socket.getInputStream())
    val out=DataOutputStream(socket.getOutputStream().buffered())
    if(input.readInt()!=MAGIC || input.readInt()!=pin.toInt()){
        out.writeInt(0)
        out.flush()
        return false
    }
    val digest=MessageDigest.getInstance("SHA-256")
    file.inputStream().use { java.security.DigestInputStream(it,digest).copyTo(OutputStream.nullOutputStream(),65536) }
    out.writeInt(MAGIC)
    out.writeLong(code)
    out.writeLong(file.length())
    out.write(digest.digest())
    file.inputStream().use { it.copyTo(out,65536) }
    out.flush()
    return true
}

internal suspend fun receiveApk(ctx:Context,socket:Socket,pin:String,expected:Long?,progress:(Long)->Unit):Verified {
    socket.soTimeout=15000
    DataOutputStream(socket.getOutputStream()).apply { writeInt(MAGIC);writeInt(pin.toInt());flush() }
    val input=DataInputStream(socket.getInputStream().buffered())
    if(input.readInt()!=MAGIC) throw Rejected(R.string.peer_wrong)
    val code=input.readLong()
    if(code<=BuildConfig.VERSION_CODE) throw Rejected(R.string.peer_old)
    if(expected!=null && code!=expected) throw Rejected(R.string.peer_invalid)
    val length=input.readLong()
    val hash=ByteArray(32)
    input.readFully(hash)
    return stage(ctx,input,length,code,hash,progress)
}


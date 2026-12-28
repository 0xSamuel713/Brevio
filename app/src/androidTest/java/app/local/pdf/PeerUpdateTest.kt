package app.local.pdf

import android.net.nsd.NsdServiceInfo
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import org.junit.Test
import java.io.*
import java.net.*
import java.security.MessageDigest

class PeerUpdateTest {
    private val ctx=InstrumentationRegistry.getInstrumentation().targetContext
    @Test fun filterAnnouncements(){
        val s=NsdServiceInfo()
        s.serviceName="Brevio-${BuildConfig.VERSION_CODE}-9.9.9-00ABCD"
        check(offer(s)==null)
        s.serviceName="Brevio-${BuildConfig.VERSION_CODE+1}-1.2.3-00ABCD"
        check(offer(s)?.version=="1.2.3")
        s.serviceName="Brevio-99-BROKEN-00ABCD"
        check(offer(s)==null)
    }

    @Test fun subnetOnly(){
        val link=LocalLink(InetAddress.getByName("192.168.1.4") as Inet4Address,24)
        check(link.accepts(InetAddress.getByName("192.168.1.8")))
        for(ip in listOf("192.168.1.4","192.168.2.7","127.0.0.1","8.8.8.8","224.0.0.251"))
            check(!link.accepts(InetAddress.getByName(ip)))
    }

    @Test fun rejectBadInput()=runBlocking {
        val invalid=byteArrayOf(1,2,3)
        for(size in listOf(0L,MAX_APK+1,3L,4L)){
            val ex=runCatching { stage(ctx,invalid.inputStream(),size,null,ByteArray(32)){} }.exceptionOrNull()
            check(ex is Rejected && ex.reason==R.string.peer_invalid)
        }
        val same=runCatching { inspectUpdate(ctx,ctx.baseApk()) }.exceptionOrNull()
        check(same is Rejected && same.reason==R.string.peer_old)
    }

    @Test fun localTransferAndIncorrectPin()=runBlocking {
        val source=ctx.baseApk()
        val ip=InetAddress.getLoopbackAddress()
        for(pin in listOf("111111","654321")){
            ServerSocket(0,1,ip).use { server->
                server.soTimeout=15000
                val sender=async(Dispatchers.IO){
                    server.accept().use { serveApk(it,source,"654321",BuildConfig.VERSION_CODE+1L) }
                }
                var copied=0L
                val error=Socket(ip,server.localPort).use { client->
                    runCatching { receiveApk(ctx,client,pin,null){copied=it} }.exceptionOrNull()
                }
                check(error is Rejected)
                if(pin=="654321"){
                    // A valid transfer still cannot install an APK with a forged higher advertised version.
                    check(sender.await() && copied==source.length() && error.reason==R.string.peer_old)
                } else check(!sender.await() && copied==0L && error.reason==R.string.peer_wrong)
            }
        }
    }

    @Test fun outgoingIsOnlyApk()=runBlocking {
        val file=outgoing(ctx)
        fun hash(f:File):ByteArray {
            val d=MessageDigest.getInstance("SHA-256")
            f.inputStream().use { java.security.DigestInputStream(it,d).copyTo(OutputStream.nullOutputStream()) }
            return d.digest()
        }
        check(hash(file).contentEquals(hash(ctx.baseApk())))
        check(apkIntent(ctx,file,true).type==APK_TYPE)
        check(apkIntent(ctx,file,false).data?.authority==ctx.packageName+".updates")
        check(runCatching { apkIntent(ctx,File(ctx.cacheDir,"private.pdf"),true) }.isFailure)
    }
}

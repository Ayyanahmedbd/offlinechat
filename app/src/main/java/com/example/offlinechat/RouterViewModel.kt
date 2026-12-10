package com.example.offlinechat

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import androidx.camera.core.ImageProxy
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

private const val DISC_PORT = 45454
private const val VOICE_RATE = 16000
private const val T_CALL = 2
private const val T_ACCEPT = 3
private const val T_REJECT = 4
private const val T_END = 5
private const val T_VIDEO = 6
private const val T_AUDIO = 7

data class Peer(val id: String, val name: String, val ip: String, val port: Int, val lastSeen: Long)

sealed class CallState {
    object Idle : CallState()
    data class Calling(val peer: String) : CallState()
    data class Incoming(val peer: String) : CallState()
    data class Active(val peer: String) : CallState()
}

private class Conn(val socket: Socket) {
    private val input = DataInputStream(socket.getInputStream().buffered())
    private val output = DataOutputStream(socket.getOutputStream().buffered())
    private val lock = Any()

    fun send(type: Int, payload: ByteArray = ByteArray(0)): Boolean {
        try {
            synchronized(lock) {
                output.writeByte(type)
                output.writeInt(payload.size)
                output.write(payload)
                output.flush()
            }
            return true
        } catch (e: Exception) {
            return false
        }
    }

    fun read(): Pair<Int, ByteArray>? {
        try {
            val t = input.readUnsignedByte()
            val n = input.readInt()
            if (n < 0 || n > 2000000) return null
            val b = ByteArray(n)
            input.readFully(b)
            return Pair(t, b)
        } catch (e: Exception) {
            return null
        }
    }

    fun close() {
        try {
            socket.close()
        } catch (e: Exception) {
        }
    }
}

class RouterViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx: Context = app.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private val myId = UUID.randomUUID().toString().take(8)
    var myName = "বন্ধু"

    val started = mutableStateOf(false)
    val netStatus = mutableStateOf("Wi-Fi খোঁজা হচ্ছে...")
    val peers = mutableStateOf<List<Peer>>(emptyList())
    val callState = mutableStateOf<CallState>(CallState.Idle)
    val notice = mutableStateOf<String?>(null)
    val remoteFrame = mutableStateOf<ImageBitmap?>(null)
    val localFrame = mutableStateOf<ImageBitmap?>(null)
    val muted = mutableStateOf(false)

    private val peerMap = ConcurrentHashMap<String, Peer>()
    private val callLock = Any()

    @Volatile private var running = false
    @Volatile private var networkStarted = false
    @Volatile private var bcastTargets: List<InetAddress> = emptyList()
    @Volatile private var conn: Conn? = null
    @Volatile private var callActive = false
    @Volatile private var micRunning = false
    @Volatile private var callToken = 0

    private var cm: ConnectivityManager? = null
    private var netCb: ConnectivityManager.NetworkCallback? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var udp: DatagramSocket? = null
    private var server: ServerSocket? = null
    private var track: AudioTrack? = null
    private var prevMode = AudioManager.MODE_NORMAL
    private var audioModeSet = false
    private var lastSent = 0L

    // ---------- চালু / বন্ধ ----------

    fun start(name: String) {
        if (started.value) return
        myName = name.ifBlank { "বন্ধু" }
        started.value = true
        running = true
        networkStarted = false

        val c = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        cm = c
        try {
            val wm = ctx.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val lock = wm.createMulticastLock("offlinechat")
            lock.setReferenceCounted(false)
            lock.acquire()
            multicastLock = lock
        } catch (e: Exception) {
        }

        val req = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                try {
                    c.bindProcessToNetwork(network)
                } catch (e: Exception) {
                }
                bcastTargets = computeTargets(c, network)
                handler.post { netStatus.value = "Wi-Fi যুক্ত" }
                startNetworking()
            }

            override fun onLost(network: Network) {
                handler.post { netStatus.value = "Wi-Fi সংযোগ হারিয়েছে" }
            }
        }
        netCb = cb
        try {
            c.requestNetwork(req, cb)
        } catch (e: Exception) {
            netStatus.value = "Wi-Fi অনুরোধ ব্যর্থ: ${e.message}"
            startNetworking()
        }
        handler.postDelayed({
            if (running && !networkStarted) {
                netStatus.value = "Wi-Fi পাওয়া যায়নি, তবুও চেষ্টা চলছে"
                startNetworking()
            }
        }, 6000)
    }

    fun stop() {
        if (!started.value) return
        running = false
        if (conn != null) endCall(T_END, null)
        try {
            udp?.close()
        } catch (e: Exception) {
        }
        try {
            server?.close()
        } catch (e: Exception) {
        }
        udp = null
        server = null
        networkStarted = false
        try {
            netCb?.let { cm?.unregisterNetworkCallback(it) }
        } catch (e: Exception) {
        }
        try {
            cm?.bindProcessToNetwork(null)
        } catch (e: Exception) {
        }
        try {
            multicastLock?.release()
        } catch (e: Exception) {
        }
        netCb = null
        peerMap.clear()
        peers.value = emptyList()
        netStatus.value = "Wi-Fi খোঁজা হচ্ছে..."
        started.value = false
    }

    override fun onCleared() {
        stop()
    }

    private fun computeTargets(c: ConnectivityManager, n: Network): List<InetAddress> {
        val list = mutableListOf<InetAddress>(InetAddress.getByName("255.255.255.255"))
        try {
            val lp = c.getLinkProperties(n)
            lp?.linkAddresses?.forEach { la ->
                val a = la.address
                if (a is Inet4Address) {
                    val b = a.address
                    val ip = ((b[0].toInt() and 255) shl 24) or
                        ((b[1].toInt() and 255) shl 16) or
                        ((b[2].toInt() and 255) shl 8) or
                        (b[3].toInt() and 255)
                    val p = la.prefixLength
                    val mask = if (p == 0) 0 else (-1 shl (32 - p))
                    val bc = ip or mask.inv()
                    val bb = byteArrayOf(
                        (bc ushr 24).toByte(),
                        (bc ushr 16).toByte(),
                        (bc ushr 8).toByte(),
                        bc.toByte()
                    )
                    list.add(InetAddress.getByAddress(bb))
                }
            }
        } catch (e: Exception) {
        }
        return list
    }

    // ---------- আবিষ্কার (কে কে অনলাইন) ----------

    @Synchronized
    private fun startNetworking() {
        if (networkStarted || !running) return
        networkStarted = true
        try {
            val ss = ServerSocket(0)
            server = ss
            Thread { acceptLoop(ss) }.start()
            val u = DatagramSocket(null)
            u.reuseAddress = true
            u.broadcast = true
            u.bind(InetSocketAddress(DISC_PORT))
            udp = u
            Thread { recvLoop(u) }.start()
            Thread { beaconLoop(u, ss.localPort) }.start()
        } catch (e: Exception) {
            networkStarted = false
            try {
                server?.close()
            } catch (x: Exception) {
            }
            handler.post { notice.value = "নেটওয়ার্ক চালু হয়নি: ${e.message}" }
        }
    }

    private fun beaconLoop(u: DatagramSocket, port: Int) {
        val data = "MT1|$myId|${myName.replace("|", " ")}|$port".toByteArray(Charsets.UTF_8)
        while (running && !u.isClosed) {
            for (t in bcastTargets) {
                try {
                    u.send(DatagramPacket(data, data.size, t, DISC_PORT))
                } catch (e: Exception) {
                }
            }
            val now = System.currentTimeMillis()
            var changed = false
            for ((k, v) in peerMap) {
                if (now - v.lastSeen > 9000) {
                    peerMap.remove(k)
                    changed = true
                }
            }
            if (changed) publishPeers()
            try {
                Thread.sleep(2000)
            } catch (e: InterruptedException) {
                return
            }
        }
    }

    private fun recvLoop(u: DatagramSocket) {
        val buf = ByteArray(512)
        while (running && !u.isClosed) {
            try {
                val p = DatagramPacket(buf, buf.size)
                u.receive(p)
                val s = String(p.data, 0, p.length, Charsets.UTF_8)
                val parts = s.split("|")
                if (parts.size == 4 && parts[0] == "MT1" && parts[1] != myId) {
                    val port = parts[3].toIntOrNull()
                    val ip = p.address?.hostAddress
                    if (port != null && ip != null) {
                        val peer = Peer(parts[1], parts[2], ip, port, System.currentTimeMillis())
                        val old = peerMap.put(peer.id, peer)
                        if (old == null || old.name != peer.name || old.ip != peer.ip || old.port != peer.port) {
                            publishPeers()
                        }
                    }
                }
            } catch (e: Exception) {
                if (!running) return
            }
        }
    }

    private fun publishPeers() {
        handler.post { peers.value = peerMap.values.sortedBy { it.name } }
    }

    // ---------- কল সংযোগ ----------

    private fun acceptLoop(ss: ServerSocket) {
        while (running && !ss.isClosed) {
            try {
                val s = ss.accept()
                s.tcpNoDelay = true
                Thread { handleIncoming(Conn(s)) }.start()
            } catch (e: Exception) {
                if (!running) return
            }
        }
    }

    private fun handleIncoming(c: Conn) {
        try {
            c.socket.soTimeout = 8000
        } catch (e: Exception) {
        }
        val first = c.read()
        if (first == null || first.first != T_CALL) {
            c.close()
            return
        }
        try {
            c.socket.soTimeout = 0
        } catch (e: Exception) {
        }
        val name = String(first.second, Charsets.UTF_8)
        var accepted = false
        synchronized(callLock) {
            if (conn == null) {
                conn = c
                accepted = true
            }
        }
        if (!accepted) {
            c.send(T_REJECT)
            c.close()
            return
        }
        handler.post { callState.value = CallState.Incoming(name) }
        readLoop(c)
    }

    fun call(peer: Peer) {
        if (conn != null || callState.value !is CallState.Idle) return
        callState.value = CallState.Calling(peer.name)
        val tok = ++callToken
        Thread {
            try {
                val s = Socket()
                s.connect(InetSocketAddress(peer.ip, peer.port), 4000)
                s.tcpNoDelay = true
                val c = Conn(s)
                if (tok != callToken) {
                    c.close()
                    return@Thread
                }
                var ok = false
                synchronized(callLock) {
                    if (conn == null) {
                        conn = c
                        ok = true
                    }
                }
                if (!ok) {
                    c.close()
                    return@Thread
                }
                c.send(T_CALL, myName.toByteArray(Charsets.UTF_8))
                handler.postDelayed({
                    if (conn === c && callState.value is CallState.Calling) {
                        endCall(T_END, "কেউ ধরেনি")
                    }
                }, 30000)
                readLoop(c)
            } catch (e: Exception) {
                handler.post {
                    if (conn == null && tok == callToken) {
                        callState.value = CallState.Idle
                        notice.value = "কানেক্ট করা যায়নি"
                    }
                }
            }
        }.start()
    }

    private fun readLoop(c: Conn) {
        while (true) {
            val f = c.read() ?: break
            onFrame(c, f.first, f.second)
        }
        handler.post {
            if (conn === c) endCall(null, "কল শেষ হয়েছে")
        }
    }

    private fun onFrame(c: Conn, type: Int, data: ByteArray) {
        when (type) {
            T_ACCEPT -> handler.post {
                val st = callState.value
                if (conn === c && st is CallState.Calling) beginCall(st.peer)
            }
            T_REJECT -> handler.post {
                if (conn === c) endCall(null, "কল রিজেক্ট হয়েছে")
            }
            T_END -> handler.post {
                if (conn === c) endCall(null, "কল শেষ হয়েছে")
            }
            T_VIDEO -> if (callActive) handleVideo(data)
            T_AUDIO -> if (callActive) handleAudio(data)
        }
    }

    fun accept() {
        val c = conn ?: return
        val st = callState.value as? CallState.Incoming ?: return
        Thread {
            val ok = c.send(T_ACCEPT)
            handler.post {
                if (ok) beginCall(st.peer) else endCall(null, "কানেকশন ব্যর্থ")
            }
        }.start()
    }

    fun hangup() {
        val st = callState.value
        endCall(if (st is CallState.Incoming) T_REJECT else T_END, null)
    }

    private fun beginCall(peer: String) {
        callState.value = CallState.Active(peer)
        try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            prevMode = am.mode
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            am.isSpeakerphoneOn = true
            audioModeSet = true
        } catch (e: Exception) {
        }
        callActive = true
        startAudio()
    }

    private fun endCall(sendType: Int?, msg: String?) {
        callToken++
        val c = conn
        conn = null
        callActive = false
        micRunning = false
        if (c != null) {
            if (sendType != null) {
                Thread {
                    c.send(sendType)
                    c.close()
                }.start()
            } else {
                c.close()
            }
        }
        releaseAudio()
        remoteFrame.value = null
        localFrame.value = null
        muted.value = false
        callState.value = CallState.Idle
        if (msg != null) notice.value = msg
    }

    // ---------- অডিও ----------

    @SuppressLint("MissingPermission")
    private fun startAudio() {
        try {
            val minOut = AudioTrack.getMinBufferSize(
                VOICE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            val t = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(VOICE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(minOut, 6400))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            t.play()
            track = t
        } catch (e: Exception) {
            notice.value = "স্পিকার চালু হয়নি"
        }

        val minIn = AudioRecord.getMinBufferSize(
            VOICE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val rec: AudioRecord? = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION, VOICE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minIn, 6400)
            )
        } catch (e: Exception) {
            null
        }
        if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
            rec?.release()
            notice.value = "মাইক চালু হয়নি"
            return
        }
        micRunning = true
        val c = conn
        Thread {
            try {
                rec.startRecording()
                val buf = ByteArray(640)
                while (micRunning) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n > 0) {
                        if (!muted.value && c != null) {
                            val chunk = if (n == buf.size) buf else buf.copyOf(n)
                            if (!c.send(T_AUDIO, chunk)) break
                        }
                    } else if (n < 0) {
                        break
                    }
                }
            } catch (e: Exception) {
            } finally {
                try {
                    rec.stop()
                } catch (e: Exception) {
                }
                rec.release()
            }
        }.start()
    }

    private fun handleAudio(data: ByteArray) {
        try {
            track?.write(data, 0, data.size)
        } catch (e: Exception) {
        }
    }

    private fun releaseAudio() {
        try {
            track?.stop()
            track?.release()
        } catch (e: Exception) {
        }
        track = null
        if (audioModeSet) {
            try {
                val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                am.isSpeakerphoneOn = false
                am.mode = prevMode
            } catch (e: Exception) {
            }
            audioModeSet = false
        }
    }

    // ---------- ভিডিও ----------

    fun onCameraFrame(img: ImageProxy) {
        try {
            val c = conn
            val now = System.currentTimeMillis()
            if (!callActive || c == null || now - lastSent < 90) return
            lastSent = now
            val w = img.width
            val h = img.height
            val nv21 = toNv21(img)
            val bos = ByteArrayOutputStream()
            YuvImage(nv21, ImageFormat.NV21, w, h, null).compressToJpeg(Rect(0, 0, w, h), 40, bos)
            val jpeg = bos.toByteArray()
            val payload = ByteArray(jpeg.size + 1)
            payload[0] = (img.imageInfo.rotationDegrees / 90).toByte()
            System.arraycopy(jpeg, 0, payload, 1, jpeg.size)
            val bmp = decode(payload)
            if (bmp != null) handler.post { localFrame.value = bmp.asImageBitmap() }
            c.send(T_VIDEO, payload)
        } catch (e: Exception) {
        } finally {
            img.close()
        }
    }

    private fun handleVideo(data: ByteArray) {
        if (data.size < 2) return
        val bmp = decode(data) ?: return
        handler.post { remoteFrame.value = bmp.asImageBitmap() }
    }

    private fun decode(p: ByteArray): Bitmap? {
        val bmp = BitmapFactory.decodeByteArray(p, 1, p.size - 1) ?: return null
        val rot = p[0].toInt() * 90
        if (rot == 0) return bmp
        val m = Matrix()
        m.postRotate(rot.toFloat())
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
    }

    private fun toNv21(img: ImageProxy): ByteArray {
        val w = img.width
        val h = img.height
        val yP = img.planes[0]
        val uP = img.planes[1]
        val vP = img.planes[2]
        val out = ByteArray(w * h * 3 / 2)
        val yBuf = yP.buffer
        var pos = 0
        for (row in 0 until h) {
            yBuf.position(row * yP.rowStride)
            yBuf.get(out, pos, w)
            pos += w
        }
        val uBuf = uP.buffer
        val vBuf = vP.buffer
        for (row in 0 until h / 2) {
            for (col in 0 until w / 2) {
                val ui = row * uP.rowStride + col * uP.pixelStride
                val vi = row * vP.rowStride + col * vP.pixelStride
                out[pos++] = vBuf.get(vi)
                out[pos++] = uBuf.get(ui)
            }
        }
        return out
    }
}

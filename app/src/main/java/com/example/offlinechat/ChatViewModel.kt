package com.example.offlinechat

import android.annotation.SuppressLint
import android.app.Application
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.AndroidViewModel
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors

enum class Kind { SELF, OTHER, SYSTEM }

data class ChatMsg(
    val kind: Kind,
    val sender: String,
    val text: String,
    val bn: String? = null
)

private const val RATE = 16000
private const val FRAME = 1280

class ChatViewModel(app: Application) : AndroidViewModel(app) {
    private val client = Nearby.getConnectionsClient(app)
    private val serviceId = "com.example.offlinechat"
    private val strategy = Strategy.P2P_CLUSTER
    private val endpoints = CopyOnWriteArraySet<String>()
    private val names = mutableMapOf<String, String>()
    private val requested = mutableSetOf<String>()
    private val handler = Handler(Looper.getMainLooper())

    val messages = mutableStateListOf<ChatMsg>()
    val connectedCount = mutableStateOf(0)
    val started = mutableStateOf(false)
    val transmitting = mutableStateOf(false)
    val receivingFrom = mutableStateOf<String?>(null)
    var myName = "Friend"

    @Volatile
    private var recording = false

    private val playExec = Executors.newSingleThreadExecutor()
    private var track: AudioTrack? = null
    private var written = 0

    private fun sys(en: String, bn: String) {
        messages.add(ChatMsg(Kind.SYSTEM, "", en, bn))
    }

    private fun nm(id: String): String = names[id] ?: tr("Someone", "কেউ")

    // ---------- voice playback ----------

    private fun releaseTrack() {
        try {
            track?.stop()
            track?.release()
        } catch (e: Exception) {
        }
        track = null
        written = 0
    }

    private val endRx = Runnable {
        receivingFrom.value = null
        playExec.execute { releaseTrack() }
    }

    private fun play(frame: ByteArray) {
        playExec.execute {
            try {
                var t = track
                if (t == null) {
                    val minBuf = AudioTrack.getMinBufferSize(
                        RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
                    )
                    t = AudioTrack.Builder()
                        .setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build()
                        )
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(RATE)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                .build()
                        )
                        .setBufferSizeInBytes(maxOf(minBuf, FRAME * 8))
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .build()
                    track = t
                    written = 0
                }
                t.write(frame, 1, frame.size - 1)
                written++
                if (written == 3) t.play()
            } catch (e: Exception) {
            }
        }
    }

    // ---------- Nearby ----------

    private val payloadCb = object : PayloadCallback() {
        override fun onPayloadReceived(id: String, p: Payload) {
            val b = p.asBytes() ?: return
            if (b.isEmpty()) return
            when (b[0].toInt()) {
                0 -> {
                    val s = String(b, 1, b.size - 1, Charsets.UTF_8)
                    val idx = s.indexOf('\n')
                    if (idx >= 0) {
                        messages.add(ChatMsg(Kind.OTHER, s.substring(0, idx), s.substring(idx + 1)))
                    } else {
                        messages.add(ChatMsg(Kind.OTHER, nm(id), s))
                    }
                }
                1 -> {
                    if (recording || b.size <= 1) return
                    receivingFrom.value = nm(id)
                    handler.removeCallbacks(endRx)
                    handler.postDelayed(endRx, 700)
                    play(b)
                }
            }
        }

        override fun onPayloadTransferUpdate(id: String, u: PayloadTransferUpdate) {}
    }

    private val connCb = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(id: String, i: ConnectionInfo) {
            names[id] = i.endpointName
            client.acceptConnection(id, payloadCb)
        }

        override fun onConnectionResult(id: String, r: ConnectionResolution) {
            requested.remove(id)
            if (r.status.isSuccess) {
                endpoints.add(id)
                connectedCount.value = endpoints.size
                val n = nm(id)
                sys("$n joined", "$n যুক্ত হয়েছে")
            } else {
                val c = r.status.statusCode
                sys("Connection failed (code $c)", "কানেকশন ব্যর্থ (কোড $c)")
            }
        }

        override fun onDisconnected(id: String) {
            endpoints.remove(id)
            requested.remove(id)
            connectedCount.value = endpoints.size
            val n = nm(id)
            sys("$n left", "$n বিচ্ছিন্ন হয়েছে")
        }
    }

    private val discCb = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(id: String, i: DiscoveredEndpointInfo) {
            if (myName < i.endpointName && requested.add(id)) {
                client.requestConnection(myName, id, connCb)
                    .addOnFailureListener {
                        requested.remove(id)
                        val m = it.message
                        sys("Request failed: $m", "রিকোয়েস্ট ব্যর্থ: $m")
                    }
            }
        }

        override fun onEndpointLost(id: String) {
            requested.remove(id)
        }
    }

    fun start(name: String) {
        if (started.value) return
        myName = name.ifBlank { "Friend" }
        started.value = true
        sys("Looking for nearby phones...", "আশেপাশের ফোন খোঁজা হচ্ছে...")
        client.startAdvertising(
            myName, serviceId, connCb,
            AdvertisingOptions.Builder().setStrategy(strategy).build()
        ).addOnFailureListener {
            val m = it.message
            sys("Advertising failed: $m", "Advertising ব্যর্থ: $m")
        }
        client.startDiscovery(
            serviceId, discCb,
            DiscoveryOptions.Builder().setStrategy(strategy).build()
        ).addOnFailureListener {
            val m = it.message
            sys("Discovery failed: $m", "Discovery ব্যর্থ: $m")
        }
    }

    fun leave() {
        recording = false
        transmitting.value = false
        handler.removeCallbacks(endRx)
        receivingFrom.value = null
        playExec.execute { releaseTrack() }
        client.stopAllEndpoints()
        client.stopAdvertising()
        client.stopDiscovery()
        endpoints.clear()
        requested.clear()
        names.clear()
        messages.clear()
        connectedCount.value = 0
        started.value = false
    }

    // ---------- text ----------

    fun send(text: String) {
        if (text.isBlank()) return
        messages.add(ChatMsg(Kind.SELF, myName, text))
        if (endpoints.isNotEmpty()) {
            val body = (myName + "\n" + text).toByteArray(Charsets.UTF_8)
            client.sendPayload(endpoints.toList(), Payload.fromBytes(byteArrayOf(0) + body))
        } else {
            sys("Nobody is connected, message was not delivered", "কেউ যুক্ত নেই, মেসেজ কাউকে যায়নি")
        }
    }

    // ---------- voice (push-to-talk) ----------

    @SuppressLint("MissingPermission")
    fun startTalking() {
        if (recording) return
        if (endpoints.isEmpty()) {
            sys("Nobody is connected, voice will not be heard", "কেউ যুক্ত নেই, কথা কাউকে যাবে না")
            return
        }
        if (receivingFrom.value != null) return
        val minBuf = AudioRecord.getMinBufferSize(
            RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC, RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf, FRAME * 4)
            )
        } catch (e: Exception) {
            val m = e.message
            sys("Microphone failed: $m", "মাইক চালু হয়নি: $m")
            return
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            sys(
                "Microphone failed. Allow microphone permission",
                "মাইক চালু হয়নি। মাইক্রোফোন পারমিশন দিন"
            )
            return
        }
        recording = true
        transmitting.value = true
        Thread {
            try {
                rec.startRecording()
                while (recording) {
                    val frame = ByteArray(FRAME + 1)
                    frame[0] = 1
                    val n = rec.read(frame, 1, FRAME)
                    if (n > 0) {
                        val out = if (n == FRAME) frame else frame.copyOf(n + 1)
                        client.sendPayload(endpoints.toList(), Payload.fromBytes(out))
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
                recording = false
                handler.post { transmitting.value = false }
            }
        }.start()
    }

    fun stopTalking() {
        recording = false
        transmitting.value = false
    }

    override fun onCleared() {
        recording = false
        handler.removeCallbacks(endRx)
        playExec.execute { releaseTrack() }
        playExec.shutdown()
        client.stopAllEndpoints()
        client.stopAdvertising()
        client.stopDiscovery()
    }
}

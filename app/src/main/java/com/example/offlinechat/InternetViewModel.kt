package com.example.offlinechat

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import androidx.camera.core.ImageProxy
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken
import org.eclipse.paho.client.mqttv3.MqttAsyncClient
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

private const val NRATE = 8000
private const val PTT_SAMPLES = 800
private const val CALL_SAMPLES = 640

private val BROKERS = listOf(
    "ssl://broker.hivemq.com:8883",
    "ssl://broker.emqx.io:8883",
    "tcp://broker.hivemq.com:1883",
    "tcp://broker.emqx.io:1883"
)

// packet types
private const val P_TEXT = 0
private const val P_VOICE = 1
private const val P_BEAT = 2
private const val P_CALL = 3
private const val P_ACCEPT = 4
private const val P_REJECT = 5
private const val P_END = 6
private const val P_VIDEO = 7
private const val P_AUDIO = 8

class InternetViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx: Context = app.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private val rnd = SecureRandom()
    private val myId = UUID.randomUUID().toString().take(8)
    private val sendExec = Executors.newSingleThreadExecutor()
    private val playExec = Executors.newSingleThreadExecutor()
    private val videoExec = Executors.newSingleThreadExecutor()

    var myName = "Friend"

    val messages = mutableStateListOf<ChatMsg>()
    val started = mutableStateOf(false)

    // 0 idle, 1 connecting, 2 connected, 3 failed, 4 reconnecting
    val status = mutableStateOf(0)
    val online = mutableStateOf(1)
    val memberList = mutableStateOf<List<Pair<String, String>>>(emptyList())
    val transmitting = mutableStateOf(false)
    val receivingFrom = mutableStateOf<String?>(null)
    val callState = mutableStateOf<CallState>(CallState.Idle)
    val remoteFrame = mutableStateOf<ImageBitmap?>(null)
    val localFrame = mutableStateOf<ImageBitmap?>(null)
    val muted = mutableStateOf(false)
    val notice = mutableStateOf<Note?>(null)

    @Volatile private var client: MqttAsyncClient? = null
    @Volatile private var key: SecretKeySpec? = null
    @Volatile private var topic = ""
    @Volatile private var recording = false
    @Volatile private var gen = 0

    private val members = HashMap<String, Pair<String, Long>>()

    // push-to-talk playback
    private var track: AudioTrack? = null
    private var written = 0

    // call state
    @Volatile private var callPeerId = ""
    @Volatile private var callId = ""
    @Volatile private var callTopic = ""
    @Volatile private var callActive = false
    @Volatile private var micOn = false
    @Volatile private var callTrack: AudioTrack? = null
    private var prevMode = AudioManager.MODE_NORMAL
    private var audioModeSet = false
    private var lastVideo = 0L
    private var callTok = 0

    private fun sys(en: String, bn: String) {
        messages.add(ChatMsg(Kind.SYSTEM, "", en, bn))
    }

    private fun note(en: String, bn: String) {
        handler.post { notice.value = Note(en, bn) }
    }

    // ---------- crypto ----------

    private fun derive(code: String): Pair<SecretKeySpec, String> {
        val spec = PBEKeySpec(
            code.toCharArray(), "offlineradio-v1".toByteArray(Charsets.UTF_8), 10000, 256
        )
        val raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        val h = MessageDigest.getInstance("SHA-256")
            .digest(("topic:" + code).toByteArray(Charsets.UTF_8))
        val hex = h.joinToString("") { "%02x".format(it) }.take(40)
        return Pair(SecretKeySpec(raw, "AES"), "offlineradio/v1/$hex")
    }

    private fun encrypt(k: SecretKeySpec, plain: ByteArray): ByteArray {
        val iv = ByteArray(12)
        rnd.nextBytes(iv)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, k, GCMParameterSpec(128, iv))
        return iv + c.doFinal(plain)
    }

    private fun decrypt(k: SecretKeySpec, raw: ByteArray): ByteArray? {
        if (raw.size < 28) return null
        return try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, raw.copyOfRange(0, 12)))
            c.doFinal(raw, 12, raw.size - 12)
        } catch (e: Exception) {
            null
        }
    }

    private fun buildPlain(type: Int, data: ByteArray): ByteArray {
        val idB = myId.toByteArray(Charsets.UTF_8)
        val nmB = myName.take(20).toByteArray(Charsets.UTF_8)
        val out = ByteArray(3 + idB.size + nmB.size + data.size)
        out[0] = type.toByte()
        out[1] = idB.size.toByte()
        System.arraycopy(idB, 0, out, 2, idB.size)
        out[2 + idB.size] = nmB.size.toByte()
        System.arraycopy(nmB, 0, out, 3 + idB.size, nmB.size)
        System.arraycopy(data, 0, out, 3 + idB.size + nmB.size, data.size)
        return out
    }

    private fun publish(type: Int, data: ByteArray, tp: String): Boolean {
        val c = client
        val k = key
        if (c == null || k == null || tp.isEmpty()) return false
        return try {
            if (!c.isConnected) {
                false
            } else {
                val msg = MqttMessage(encrypt(k, buildPlain(type, data)))
                msg.qos = 0
                msg.isRetained = false
                c.publish(tp, msg)
                true
            }
        } catch (e: Exception) {
            false
        }
    }

    // ---------- connect / leave ----------

    fun join(room: String, name: String) {
        if (started.value) return
        myName = name.ifBlank { "Friend" }
        started.value = true
        status.value = 1
        online.value = 1
        val g = ++gen
        val code = room.trim()
        Thread { connect(code, g) }.start()
    }

    private val cb = object : MqttCallbackExtended {
        override fun connectComplete(reconnect: Boolean, serverURI: String?) {
            if (reconnect) {
                try {
                    client?.subscribe(topic, 0)
                    val ct = callTopic
                    if (ct.isNotEmpty()) client?.subscribe(ct, 0)
                } catch (e: Exception) {
                }
                handler.post { status.value = 2 }
            }
        }

        override fun connectionLost(cause: Throwable?) {
            handler.post { if (started.value) status.value = 4 }
        }

        override fun messageArrived(t: String?, message: MqttMessage?) {
            val b = message?.payload ?: return
            onPacket(b)
        }

        override fun deliveryComplete(token: IMqttDeliveryToken?) {}
    }

    private fun closeQuiet(c: MqttAsyncClient?) {
        if (c == null) return
        try {
            if (c.isConnected) c.disconnect().waitForCompletion(2000)
        } catch (e: Exception) {
        }
        try {
            c.close()
        } catch (e: Exception) {
        }
    }

    private fun connect(code: String, g: Int) {
        val derived = try {
            derive(code)
        } catch (e: Exception) {
            null
        }
        if (derived == null) {
            handler.post {
                if (g == gen) {
                    status.value = 3
                    sys("Could not set up encryption", "এনক্রিপশন চালু করা যায়নি")
                }
            }
            return
        }
        key = derived.first
        topic = derived.second

        for (uri in BROKERS) {
            if (g != gen) return
            val c = try {
                MqttAsyncClient(uri, "or-" + myId + "-" + rnd.nextInt(100000), MemoryPersistence())
            } catch (e: Exception) {
                null
            } ?: continue
            try {
                c.setCallback(cb)
                val o = MqttConnectOptions()
                o.isCleanSession = true
                o.isAutomaticReconnect = true
                o.connectionTimeout = 10
                o.keepAliveInterval = 30
                c.connect(o).waitForCompletion(12000)
                if (g != gen) {
                    closeQuiet(c)
                    return
                }
                client = c
                c.subscribe(topic, 0)
                val host = uri.substringAfter("://").substringBefore(":")
                handler.post {
                    if (g == gen) {
                        status.value = 2
                        sys("Connected via $host", "$host দিয়ে যুক্ত হয়েছে")
                        handler.removeCallbacks(beat)
                        handler.post(beat)
                    }
                }
                return
            } catch (e: Exception) {
                closeQuiet(c)
            }
        }
        handler.post {
            if (g == gen) {
                status.value = 3
                sys(
                    "Could not reach the internet relay. Check your internet and try again.",
                    "ইন্টারনেট রিলে সার্ভারে যুক্ত হওয়া যায়নি। ইন্টারনেট দেখে আবার চেষ্টা করুন।"
                )
            }
        }
    }

    fun leave() {
        gen++
        if (callState.value !is CallState.Idle) endCall(true, null)
        recording = false
        transmitting.value = false
        handler.removeCallbacks(beat)
        handler.removeCallbacks(endRx)
        receivingFrom.value = null
        val c = client
        client = null
        key = null
        if (c != null) Thread { closeQuiet(c) }.start()
        playExec.execute { releaseTrack() }
        members.clear()
        memberList.value = emptyList()
        messages.clear()
        online.value = 1
        status.value = 0
        started.value = false
    }

    override fun onCleared() {
        leave()
        sendExec.shutdown()
        playExec.shutdown()
        videoExec.shutdown()
    }

    // ---------- presence ----------

    private fun refreshMembers() {
        memberList.value = members.map { Pair(it.key, it.value.first) }.sortedBy { it.second }
        online.value = members.size + 1
    }

    private fun touch(id: String, name: String) {
        val old = members.put(id, Pair(name, System.currentTimeMillis()))
        if (old == null) sys("$name joined", "$name যুক্ত হয়েছে")
        refreshMembers()
    }

    private val beat = object : Runnable {
        override fun run() {
            if (!started.value) return
            sendExec.execute { publish(P_BEAT, ByteArray(0), topic) }
            val now = System.currentTimeMillis()
            val iter = members.entries.iterator()
            while (iter.hasNext()) {
                val e = iter.next()
                if (now - e.value.second > 25000) {
                    val n = e.value.first
                    iter.remove()
                    sys("$n left", "$n চলে গেছে")
                }
            }
            refreshMembers()
            handler.postDelayed(this, 8000)
        }
    }

    // ---------- receiving ----------

    private fun onPacket(raw: ByteArray) {
        val k = key ?: return
        val p = decrypt(k, raw) ?: return
        if (p.size < 3) return
        val type = p[0].toInt() and 0xFF
        val idLen = p[1].toInt() and 0xFF
        val nameLenPos = 2 + idLen
        if (nameLenPos >= p.size) return
        val id = String(p, 2, idLen, Charsets.UTF_8)
        if (id == myId) return
        val nameLen = p[nameLenPos].toInt() and 0xFF
        val ds = nameLenPos + 1 + nameLen
        if (ds > p.size) return
        val name = String(p, nameLenPos + 1, nameLen, Charsets.UTF_8)

        when (type) {
            P_TEXT -> {
                val text = String(p, ds, p.size - ds, Charsets.UTF_8)
                handler.post {
                    touch(id, name)
                    messages.add(ChatMsg(Kind.OTHER, name, text))
                }
            }
            P_VOICE -> {
                if (recording || callActive || p.size <= ds) return
                val data = p.copyOfRange(ds, p.size)
                handler.post {
                    touch(id, name)
                    receivingFrom.value = name
                    handler.removeCallbacks(endRx)
                    handler.postDelayed(endRx, 900)
                }
                playMulaw(data)
            }
            P_BEAT -> handler.post { touch(id, name) }
            P_CALL -> {
                val s = String(p, ds, p.size - ds, Charsets.UTF_8)
                val parts = s.split("|")
                if (parts.size == 2 && parts[0] == myId) {
                    val cid = parts[1]
                    handler.post {
                        if (callState.value is CallState.Idle && !recording) {
                            callPeerId = id
                            callId = cid
                            callTopic = topic + "/c/" + cid
                            callState.value = CallState.Incoming(name)
                            val tok = ++callTok
                            handler.postDelayed({
                                if (tok == callTok && callState.value is CallState.Incoming) {
                                    endCall(true, null)
                                }
                            }, 40000)
                        } else {
                            sendExec.execute {
                                publish(P_REJECT, cid.toByteArray(Charsets.UTF_8), topic)
                            }
                        }
                    }
                }
            }
            P_ACCEPT -> {
                val cid = String(p, ds, p.size - ds, Charsets.UTF_8)
                handler.post {
                    val st = callState.value
                    if (st is CallState.Calling && cid == callId && id == callPeerId) beginCall(st.peer)
                }
            }
            P_REJECT -> {
                val cid = String(p, ds, p.size - ds, Charsets.UTF_8)
                handler.post {
                    if (cid == callId && id == callPeerId && callState.value !is CallState.Idle) {
                        endCall(false, Note("Call rejected", "কল রিজেক্ট হয়েছে"))
                    }
                }
            }
            P_END -> {
                val cid = String(p, ds, p.size - ds, Charsets.UTF_8)
                handler.post {
                    if (cid == callId && id == callPeerId && callState.value !is CallState.Idle) {
                        endCall(false, Note("Call ended", "কল শেষ হয়েছে"))
                    }
                }
            }
            P_VIDEO -> {
                if (!callActive || id != callPeerId || p.size <= ds) return
                val data = p.copyOfRange(ds, p.size)
                videoExec.execute {
                    val bmp = VideoUtil.decode(data)
                    if (bmp != null) handler.post { remoteFrame.value = bmp.asImageBitmap() }
                }
            }
            P_AUDIO -> {
                if (!callActive || id != callPeerId || p.size <= ds) return
                playCall(p.copyOfRange(ds, p.size))
            }
        }
    }

    // ---------- text ----------

    fun send(text: String) {
        if (text.isBlank()) return
        messages.add(ChatMsg(Kind.SELF, myName, text))
        val data = text.toByteArray(Charsets.UTF_8)
        sendExec.execute {
            if (!publish(P_TEXT, data, topic)) {
                handler.post {
                    sys("Message not sent: no connection", "মেসেজ যায়নি: সংযোগ নেই")
                }
            }
        }
    }

    // ---------- push-to-talk ----------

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

    private fun playMulaw(mu: ByteArray) {
        playExec.execute {
            try {
                var t = track
                if (t == null) {
                    val minBuf = AudioTrack.getMinBufferSize(
                        NRATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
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
                                .setSampleRate(NRATE)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                .build()
                        )
                        .setBufferSizeInBytes(maxOf(minBuf, PTT_SAMPLES * 2 * 8))
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .build()
                    track = t
                    written = 0
                }
                val pcm = ByteArray(mu.size * 2)
                for (i in mu.indices) {
                    val s = Mulaw.decode(mu[i])
                    pcm[2 * i] = (s and 0xFF).toByte()
                    pcm[2 * i + 1] = ((s shr 8) and 0xFF).toByte()
                }
                t.write(pcm, 0, pcm.size)
                written++
                if (written == 3) t.play()
            } catch (e: Exception) {
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun startTalking() {
        if (recording) return
        if (callState.value !is CallState.Idle) return
        if (status.value != 2) {
            sys("Not connected yet", "এখনো যুক্ত হয়নি")
            return
        }
        if (receivingFrom.value != null) return
        val minBuf = AudioRecord.getMinBufferSize(
            NRATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC, NRATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf, PTT_SAMPLES * 2 * 4)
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
        val tp = topic
        Thread {
            try {
                rec.startRecording()
                val pcm = ByteArray(PTT_SAMPLES * 2)
                var ok = true
                while (recording && ok) {
                    var off = 0
                    while (recording && off < pcm.size) {
                        val n = rec.read(pcm, off, pcm.size - off)
                        if (n < 0) {
                            ok = false
                            break
                        }
                        off += n
                    }
                    if (ok && off == pcm.size) {
                        val mu = ByteArray(PTT_SAMPLES)
                        for (i in 0 until PTT_SAMPLES) {
                            val s = (pcm[2 * i + 1].toInt() shl 8) or (pcm[2 * i].toInt() and 0xFF)
                            mu[i] = Mulaw.encode(s)
                        }
                        publish(P_VOICE, mu, tp)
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

    // ---------- video / audio call ----------

    fun call(peerId: String, peerName: String) {
        if (status.value != 2) {
            note("Not connected yet", "এখনো যুক্ত হয়নি")
            return
        }
        if (callState.value !is CallState.Idle || recording) return
        val cid = UUID.randomUUID().toString().take(8)
        callPeerId = peerId
        callId = cid
        callTopic = topic + "/c/" + cid
        callState.value = CallState.Calling(peerName)
        val payload = (peerId + "|" + cid).toByteArray(Charsets.UTF_8)
        sendExec.execute { publish(P_CALL, payload, topic) }
        val tok = ++callTok
        handler.postDelayed({
            if (tok == callTok && callState.value is CallState.Calling) {
                endCall(true, Note("No answer", "কেউ ধরেনি"))
            }
        }, 30000)
    }

    fun accept() {
        val st = callState.value as? CallState.Incoming ?: return
        val cid = callId
        beginCall(st.peer)
        sendExec.execute { publish(P_ACCEPT, cid.toByteArray(Charsets.UTF_8), topic) }
    }

    fun hangup() {
        endCall(true, null)
    }

    private fun beginCall(peerName: String) {
        callTok++
        try {
            client?.subscribe(callTopic, 0)
        } catch (e: Exception) {
        }
        callState.value = CallState.Active(peerName)
        try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            prevMode = am.mode
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            am.isSpeakerphoneOn = true
            audioModeSet = true
        } catch (e: Exception) {
        }
        callActive = true
        startCallAudio()
    }

    private fun endCall(notify: Boolean, msg: Note?) {
        callTok++
        val st = callState.value
        val cid = callId
        val ct = callTopic
        if (notify && st !is CallState.Idle) {
            val t = if (st is CallState.Incoming) P_REJECT else P_END
            sendExec.execute { publish(t, cid.toByteArray(Charsets.UTF_8), topic) }
        }
        callActive = false
        micOn = false
        if (ct.isNotEmpty()) {
            try {
                client?.unsubscribe(ct)
            } catch (e: Exception) {
            }
        }
        val t = callTrack
        callTrack = null
        playExec.execute {
            try {
                t?.stop()
                t?.release()
            } catch (e: Exception) {
            }
        }
        if (audioModeSet) {
            try {
                val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                am.isSpeakerphoneOn = false
                am.mode = prevMode
            } catch (e: Exception) {
            }
            audioModeSet = false
        }
        callPeerId = ""
        callId = ""
        callTopic = ""
        remoteFrame.value = null
        localFrame.value = null
        muted.value = false
        callState.value = CallState.Idle
        if (msg != null) notice.value = msg
    }

    @SuppressLint("MissingPermission")
    private fun startCallAudio() {
        try {
            val minOut = AudioTrack.getMinBufferSize(
                NRATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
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
                        .setSampleRate(NRATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(minOut, CALL_SAMPLES * 2 * 6))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            t.play()
            callTrack = t
        } catch (e: Exception) {
            note("Speaker failed to start", "স্পিকার চালু হয়নি")
        }

        val minIn = AudioRecord.getMinBufferSize(
            NRATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val rec: AudioRecord? = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION, NRATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minIn, CALL_SAMPLES * 2 * 4)
            )
        } catch (e: Exception) {
            null
        }
        if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
            rec?.release()
            note("Microphone failed to start", "মাইক চালু হয়নি")
            return
        }
        micOn = true
        val ct = callTopic
        Thread {
            try {
                rec.startRecording()
                val pcm = ByteArray(CALL_SAMPLES * 2)
                var ok = true
                while (micOn && ok) {
                    var off = 0
                    while (micOn && off < pcm.size) {
                        val n = rec.read(pcm, off, pcm.size - off)
                        if (n < 0) {
                            ok = false
                            break
                        }
                        off += n
                    }
                    if (ok && off == pcm.size && !muted.value) {
                        val mu = ByteArray(CALL_SAMPLES)
                        for (i in 0 until CALL_SAMPLES) {
                            val s = (pcm[2 * i + 1].toInt() shl 8) or (pcm[2 * i].toInt() and 0xFF)
                            mu[i] = Mulaw.encode(s)
                        }
                        publish(P_AUDIO, mu, ct)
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

    private fun playCall(mu: ByteArray) {
        playExec.execute {
            try {
                val t = callTrack ?: return@execute
                val pcm = ByteArray(mu.size * 2)
                for (i in mu.indices) {
                    val s = Mulaw.decode(mu[i])
                    pcm[2 * i] = (s and 0xFF).toByte()
                    pcm[2 * i + 1] = ((s shr 8) and 0xFF).toByte()
                }
                t.write(pcm, 0, pcm.size)
            } catch (e: Exception) {
            }
        }
    }

    fun onCameraFrame(img: ImageProxy) {
        try {
            val now = System.currentTimeMillis()
            if (!callActive || now - lastVideo < 125) return
            lastVideo = now
            val payload = VideoUtil.encode(img, 35) ?: return
            val bmp = VideoUtil.decode(payload)
            if (bmp != null) handler.post { localFrame.value = bmp.asImageBitmap() }
            publish(P_VIDEO, payload, callTopic)
        } catch (e: Exception) {
        } finally {
            img.close()
        }
    }
}

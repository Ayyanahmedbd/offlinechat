package com.example.offlinechat

import android.app.Application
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

class ChatViewModel(app: Application) : AndroidViewModel(app) {
    private val client = Nearby.getConnectionsClient(app)
    private val serviceId = "com.example.offlinechat"
    private val strategy = Strategy.P2P_CLUSTER
    private val endpoints = mutableSetOf<String>()
    private val names = mutableMapOf<String, String>()
    private val requested = mutableSetOf<String>()

    val messages = mutableStateListOf<String>()
    val connectedCount = mutableStateOf(0)
    val started = mutableStateOf(false)
    var myName = "বন্ধু"

    private fun log(text: String) {
        messages.add("⚙ $text")
    }

    private val payloadCb = object : PayloadCallback() {
        override fun onPayloadReceived(id: String, p: Payload) {
            p.asBytes()?.let { messages.add(String(it, Charsets.UTF_8)) }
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
                messages.add("— ${names[id] ?: "কেউ"} যুক্ত হয়েছে —")
            } else {
                log("কানেকশন ব্যর্থ (কোড ${r.status.statusCode})")
            }
        }

        override fun onDisconnected(id: String) {
            endpoints.remove(id)
            requested.remove(id)
            connectedCount.value = endpoints.size
            messages.add("— ${names[id] ?: "কেউ"} বিচ্ছিন্ন হয়েছে —")
        }
    }

    private val discCb = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(id: String, i: DiscoveredEndpointInfo) {
            log("ফোন পাওয়া গেছে: ${i.endpointName}")
            if (myName < i.endpointName && requested.add(id)) {
                client.requestConnection(myName, id, connCb)
                    .addOnFailureListener {
                        requested.remove(id)
                        log("রিকোয়েস্ট ব্যর্থ: ${it.message}")
                    }
            }
        }

        override fun onEndpointLost(id: String) {
            requested.remove(id)
        }
    }

    fun start(name: String) {
        if (started.value) return
        myName = name.ifBlank { "বন্ধু" }
        started.value = true
        log("খোঁজা শুরু হচ্ছে...")
        client.startAdvertising(
            myName, serviceId, connCb,
            AdvertisingOptions.Builder().setStrategy(strategy).build()
        ).addOnSuccessListener {
            log("নিজেকে দৃশ্যমান করা হয়েছে")
        }.addOnFailureListener {
            log("Advertising ব্যর্থ: ${it.message}")
        }
        client.startDiscovery(
            serviceId, discCb,
            DiscoveryOptions.Builder().setStrategy(strategy).build()
        ).addOnSuccessListener {
            log("আশেপাশের ফোন খোঁজা চলছে")
        }.addOnFailureListener {
            log("Discovery ব্যর্থ: ${it.message}")
        }
    }

    fun send(text: String) {
        if (text.isBlank()) return
        val msg = "$myName: $text"
        messages.add(msg)
        if (endpoints.isNotEmpty()) {
            client.sendPayload(endpoints.toList(), Payload.fromBytes(msg.toByteArray(Charsets.UTF_8)))
        } else {
            log("কেউ যুক্ত নেই, মেসেজ কাউকে যায়নি")
        }
    }

    override fun onCleared() {
        client.stopAllEndpoints()
        client.stopAdvertising()
        client.stopDiscovery()
    }
}

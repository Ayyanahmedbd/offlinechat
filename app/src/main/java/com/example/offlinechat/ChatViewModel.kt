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

    val messages = mutableStateListOf<String>()
    val connectedCount = mutableStateOf(0)
    val started = mutableStateOf(false)
    var myName = "বন্ধু"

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
            if (r.status.isSuccess) {
                endpoints.add(id)
                connectedCount.value = endpoints.size
                messages.add("— ${names[id] ?: "কেউ"} যুক্ত হয়েছে —")
            }
        }

        override fun onDisconnected(id: String) {
            endpoints.remove(id)
            connectedCount.value = endpoints.size
            messages.add("— ${names[id] ?: "কেউ"} বিচ্ছিন্ন হয়েছে —")
        }
    }

    private val discCb = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(id: String, i: DiscoveredEndpointInfo) {
            // ক্ল্যাশ এড়াতে: শুধু যার নাম অক্ষরক্রমে ছোট সে রিকোয়েস্ট পাঠায়
            if (myName < i.endpointName) {
                client.requestConnection(myName, id, connCb)
            }
        }

        override fun onEndpointLost(id: String) {}
    }

    fun start(name: String) {
        if (started.value) return
        myName = name.ifBlank { "বন্ধু" }
        client.startAdvertising(
            myName, serviceId, connCb,
            AdvertisingOptions.Builder().setStrategy(strategy).build()
        )
        client.startDiscovery(
            serviceId, discCb,
            DiscoveryOptions.Builder().setStrategy(strategy).build()
        )
        started.value = true
    }

    fun send(text: String) {
        if (text.isBlank()) return
        val msg = "$myName: $text"
        messages.add(msg)
        if (endpoints.isNotEmpty()) {
            client.sendPayload(endpoints.toList(), Payload.fromBytes(msg.toByteArray(Charsets.UTF_8)))
        }
    }

    override fun onCleared() {
        client.stopAllEndpoints()
        client.stopAdvertising()
        client.stopDiscovery()
    }
}

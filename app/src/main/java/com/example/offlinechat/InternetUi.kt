package com.example.offlinechat

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

@Composable
fun InternetScreen(vm: InternetViewModel, name: String, prefs: Prefs, onLeave: () -> Unit) {
    val state = vm.callState.value
    BackHandler {
        if (state is CallState.Idle) onLeave() else vm.hangup()
    }
    Box(Modifier.fillMaxSize()) {
        if (!vm.started.value) {
            JoinRoom(
                initial = prefs.room,
                onJoin = { code ->
                    prefs.room = code
                    vm.join(code, name)
                },
                onBack = onLeave
            )
        } else {
            when (state) {
                is CallState.Idle -> Room(vm, onLeave)
                is CallState.Calling -> CallingView(state.peer) { vm.hangup() }
                is CallState.Incoming -> IncomingView(state.peer, { vm.accept() }, { vm.hangup() })
                is CallState.Active -> VideoCallView(
                    peer = state.peer,
                    remote = vm.remoteFrame.value,
                    local = vm.localFrame.value,
                    muted = vm.muted.value,
                    onMute = { vm.muted.value = !vm.muted.value },
                    onHangup = { vm.hangup() },
                    onFrame = { vm.onCameraFrame(it) }
                )
            }
        }
        val n = vm.notice.value
        if (n != null) {
            LaunchedEffect(n) {
                delay(3500)
                vm.notice.value = null
            }
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(24.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MtCard)
                    .padding(12.dp)
            ) { Text(tr(n.en, n.bn), color = Color.White) }
        }
    }
}

@Composable
private fun Room(vm: InternetViewModel, onLeave: () -> Unit) {
    var showPeople by remember { mutableStateOf(false) }
    val n = vm.online.value
    val statusText = when (vm.status.value) {
        1 -> tr("Connecting...", "যুক্ত হচ্ছে...")
        2 -> tr("$n online", "$n জন অনলাইন")
        3 -> tr("Connection failed", "যুক্ত হওয়া যায়নি")
        4 -> tr("Reconnecting...", "আবার যুক্ত হচ্ছে...")
        else -> ""
    }
    ChatPanel(
        title = tr("🌐 Internet room", "🌐 ইন্টারনেট রুম"),
        status = statusText,
        online = vm.status.value == 2,
        messages = vm.messages,
        tx = vm.transmitting.value,
        rxName = vm.receivingFrom.value,
        onTalkStart = { vm.startTalking() },
        onTalkEnd = { vm.stopTalking() },
        onSend = { vm.send(it) },
        onLeave = onLeave,
        headerExtra = {
            TextButton(onClick = { showPeople = true }) {
                Text(tr("📹 People", "📹 মানুষ"), color = MtGreen)
            }
        }
    )
    if (showPeople) {
        val list = vm.memberList.value
        AlertDialog(
            onDismissRequest = { showPeople = false },
            confirmButton = {
                TextButton(onClick = { showPeople = false }) { Text(tr("Close", "বন্ধ")) }
            },
            title = { Text(tr("People in this room", "এই রুমে যারা আছেন")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (list.isEmpty()) {
                        Text(tr("Nobody else is here yet.", "এখনো আর কেউ নেই।"), color = MtGray)
                    } else {
                        for (m in list) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(m.second, modifier = Modifier.weight(1f), fontWeight = FontWeight.Bold)
                                Button(onClick = {
                                    showPeople = false
                                    vm.call(m.first, m.second)
                                }) { Text(tr("📹 Call", "📹 কল")) }
                            }
                        }
                    }
                }
            }
        )
    }
}

@Composable
private fun JoinRoom(initial: String, onJoin: (String) -> Unit, onBack: () -> Unit) {
    var code by remember { mutableStateOf(initial) }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(MtCard)
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                tr("🌐 Internet mode", "🌐 ইন্টারনেট মোড"),
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onBack) { Text(tr("Back", "পেছনে"), color = MtGray) }
        }
        Column(
            Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                tr("Room code", "রুম কোড"),
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
            Spacer(Modifier.height(8.dp))
            Text(
                tr(
                    "Everyone who enters the same code joins the same room. Chat, push-to-talk and video calls are encrypted with this code. Use at least 6 characters; a longer secret is safer.",
                    "যারা একই কোড দেবেন তারা একই রুমে ঢুকবেন। চ্যাট, কথা ও ভিডিও কল এই কোড দিয়ে এনক্রিপ্ট হয়। কমপক্ষে ৬ অক্ষর দিন; লম্বা কোড বেশি নিরাপদ।"
                ),
                color = MtGray,
                fontSize = 13.sp
            )
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                value = code,
                onValueChange = { code = it },
                label = { Text(tr("Secret room code", "গোপন রুম কোড")) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = { onJoin(code.trim()) },
                enabled = code.trim().length >= 6,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(26.dp)
            ) { Text(tr("Join room", "রুমে ঢুকুন"), fontSize = 16.sp, fontWeight = FontWeight.Bold) }
            Spacer(Modifier.height(16.dp))
            Text(
                tr(
                    "Needs internet on every phone. Nothing is saved. Video calls use a lot of data.",
                    "সবার ফোনে ইন্টারনেট লাগবে। কিছু সেভ হয় না। ভিডিও কলে অনেক ডেটা খরচ হয়।"
                ),
                color = MtGray,
                fontSize = 12.sp
            )
        }
    }
}

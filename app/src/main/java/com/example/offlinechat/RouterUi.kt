package com.example.offlinechat

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

@Composable
fun RouterScreen(vm: RouterViewModel, onBack: () -> Unit) {
    val state = vm.callState.value
    BackHandler {
        if (state is CallState.Idle) onBack() else vm.hangup()
    }
    Box(Modifier.fillMaxSize()) {
        when (state) {
            is CallState.Idle -> PeerList(vm, onBack)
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
private fun PeerList(vm: RouterViewModel, onBack: () -> Unit) {
    val status = when (vm.netStatus.value) {
        1 -> tr("Wi-Fi connected", "Wi-Fi যুক্ত")
        2 -> tr("Wi-Fi connection lost", "Wi-Fi সংযোগ হারিয়েছে")
        3 -> tr("Wi-Fi not found, still trying", "Wi-Fi পাওয়া যায়নি, তবুও চেষ্টা চলছে")
        else -> tr("Looking for Wi-Fi...", "Wi-Fi খোঁজা হচ্ছে...")
    }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(MtCard)
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    tr("📡 Router mode", "📡 রাউটার মোড"),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                Text("${vm.myName} • $status", color = MtGray, fontSize = 12.sp)
            }
            TextButton(onClick = onBack) { Text(tr("Leave", "বের হোন"), color = MtRed) }
        }
        val list = vm.peers.value
        if (list.isEmpty()) {
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    tr(
                        "Nobody found yet.\nMake sure everyone is on the same router Wi-Fi,\nand AP Isolation is turned off on the router.",
                        "এখনো কাউকে পাওয়া যায়নি।\nসবাই একই রাউটারের Wi-Fi তে যুক্ত আছে কিনা দেখুন,\nআর রাউটারে AP Isolation বন্ধ থাকতে হবে।"
                    ),
                    color = MtGray,
                    textAlign = TextAlign.Center
                )
            }
        } else {
            LazyColumn(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(list, key = { it.id }) { p ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(MtCard)
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(p.name, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Text(p.ip, color = MtGray, fontSize = 12.sp)
                        }
                        Button(onClick = { vm.call(p) }) { Text(tr("📹 Call", "📹 কল")) }
                    }
                }
            }
        }
    }
}

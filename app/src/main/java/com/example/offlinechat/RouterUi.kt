package com.example.offlinechat

import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.util.concurrent.Executors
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
            is CallState.Active -> CallView(vm, state.peer)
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
            ) { Text(n, color = Color.White) }
        }
    }
}

@Composable
private fun PeerList(vm: RouterViewModel, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(MtCard)
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("📡 রাউটার মোড", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Text("${vm.myName} • ${vm.netStatus.value}", color = MtGray, fontSize = 12.sp)
            }
            TextButton(onClick = onBack) { Text("বের হোন", color = MtRed) }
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
                    "এখনো কাউকে পাওয়া যায়নি।\nসবাই একই রাউটারের Wi-Fi তে যুক্ত আছে কিনা দেখুন,\nআর রাউটারে AP Isolation বন্ধ থাকতে হবে।",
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
                        Button(onClick = { vm.call(p) }) { Text("📹 কল") }
                    }
                }
            }
        }
    }
}

@Composable
private fun CallingView(peer: String, onCancel: () -> Unit) {
    Column(
        Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text("📹", fontSize = 64.sp)
        Spacer(Modifier.height(12.dp))
        Text(peer, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Text("কল করা হচ্ছে...", color = MtGray)
        Spacer(Modifier.height(40.dp))
        RoundBtn("📞", MtRed, onCancel)
    }
}

@Composable
private fun IncomingView(peer: String, onAccept: () -> Unit, onReject: () -> Unit) {
    Column(
        Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text("📹", fontSize = 64.sp)
        Spacer(Modifier.height(12.dp))
        Text(peer, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Text("ভিডিও কল করছেন", color = MtGray)
        Spacer(Modifier.height(40.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(48.dp)) {
            RoundBtn("✕", MtRed, onReject)
            RoundBtn("📞", MtGreen, onAccept)
        }
    }
}

@Composable
private fun CallView(vm: RouterViewModel, peer: String) {
    val ctx = LocalContext.current
    val view = LocalView.current
    var front by remember { mutableStateOf(true) }

    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    DisposableEffect(front) {
        val owner = ctx as? LifecycleOwner
        val exec = Executors.newSingleThreadExecutor()
        var provider: ProcessCameraProvider? = null
        var disposed = false
        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({
            try {
                if (disposed || owner == null) return@addListener
                val p = future.get()
                provider = p
                val analysis = ImageAnalysis.Builder()
                    .setTargetResolution(Size(240, 320))
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(exec) { img -> vm.onCameraFrame(img) }
                p.unbindAll()
                p.bindToLifecycle(
                    owner,
                    if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA,
                    analysis
                )
            } catch (e: Exception) {
            }
        }, ContextCompat.getMainExecutor(ctx))
        onDispose {
            disposed = true
            try {
                provider?.unbindAll()
            } catch (e: Exception) {
            }
            exec.shutdown()
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        val rf = vm.remoteFrame.value
        if (rf != null) {
            Image(
                bitmap = rf,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit
            )
        } else {
            Text(
                "$peer এর ভিডিও আসছে...",
                color = MtGray,
                modifier = Modifier.align(Alignment.Center)
            )
        }
        val lf = vm.localFrame.value
        if (lf != null) {
            Image(
                bitmap = lf,
                contentDescription = null,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(12.dp)
                    .size(width = 96.dp, height = 128.dp)
                    .clip(RoundedCornerShape(12.dp)),
                contentScale = ContentScale.Crop
            )
        }
        Text(
            peer,
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = 18.sp,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(16.dp)
        )
        Row(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 32.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            RoundBtn(if (vm.muted.value) "🔇" else "🎙", if (vm.muted.value) MtGray else MtCard) {
                vm.muted.value = !vm.muted.value
            }
            RoundBtn("📞", MtRed) { vm.hangup() }
            RoundBtn("🔄", MtCard) { front = !front }
        }
    }
}

@Composable
private fun RoundBtn(label: String, color: Color, onClick: () -> Unit) {
    Box(
        Modifier
            .size(64.dp)
            .clip(CircleShape)
            .background(color)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { Text(label, fontSize = 26.sp) }
}

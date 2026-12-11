package com.example.offlinechat

import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.util.concurrent.Executors

@Composable
fun RoundBtn(label: String, color: Color, onClick: () -> Unit) {
    Box(
        Modifier
            .size(64.dp)
            .clip(CircleShape)
            .background(color)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { Text(label, fontSize = 26.sp) }
}

@Composable
fun CallingView(peer: String, onCancel: () -> Unit) {
    Column(
        Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text("📹", fontSize = 64.sp)
        Spacer(Modifier.height(12.dp))
        Text(peer, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Text(tr("Calling...", "কল করা হচ্ছে..."), color = MtGray)
        Spacer(Modifier.height(40.dp))
        RoundBtn("📞", MtRed, onCancel)
    }
}

@Composable
fun IncomingView(peer: String, onAccept: () -> Unit, onReject: () -> Unit) {
    Column(
        Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text("📹", fontSize = 64.sp)
        Spacer(Modifier.height(12.dp))
        Text(peer, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Text(tr("Incoming video call", "ভিডিও কল করছেন"), color = MtGray)
        Spacer(Modifier.height(40.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(48.dp)) {
            RoundBtn("✕", MtRed, onReject)
            RoundBtn("📞", MtGreen, onAccept)
        }
    }
}

@Composable
fun VideoCallView(
    peer: String,
    remote: ImageBitmap?,
    local: ImageBitmap?,
    muted: Boolean,
    onMute: () -> Unit,
    onHangup: () -> Unit,
    onFrame: (ImageProxy) -> Unit
) {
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
                analysis.setAnalyzer(exec) { img -> onFrame(img) }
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
        if (remote != null) {
            Image(
                bitmap = remote,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit
            )
        } else {
            Text(
                tr("Waiting for $peer's video...", "$peer এর ভিডিও আসছে..."),
                color = MtGray,
                modifier = Modifier.align(Alignment.Center)
            )
        }
        if (local != null) {
            Image(
                bitmap = local,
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
            RoundBtn(if (muted) "🔇" else "🎙", if (muted) MtGray else MtCard, onMute)
            RoundBtn("📞", MtRed, onHangup)
            RoundBtn("🔄", MtCard) { front = !front }
        }
    }
}

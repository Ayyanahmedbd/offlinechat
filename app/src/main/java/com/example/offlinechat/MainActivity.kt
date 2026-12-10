package com.example.offlinechat

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel

internal val MtGreen = Color(0xFF2ECC71)
internal val MtBg = Color(0xFF0E1111)
internal val MtCard = Color(0xFF1B2222)
internal val MtGray = Color(0xFF8A9696)
internal val MtRed = Color(0xFFE74C3C)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = MtGreen,
                    onPrimary = Color.Black,
                    background = MtBg,
                    surface = MtCard,
                    onBackground = Color.White,
                    onSurface = Color.White
                )
            ) {
                AppRoot()
            }
        }
    }
}

private fun nearbyPermissions(): Array<String> {
    val base: Array<String> =
        if (Build.VERSION.SDK_INT >= 33) arrayOf(
            Manifest.permission.BLUETOOTH_ADVERTISE,
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.NEARBY_WIFI_DEVICES
        ) else if (Build.VERSION.SDK_INT >= 31) arrayOf(
            Manifest.permission.BLUETOOTH_ADVERTISE,
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    return base + Manifest.permission.RECORD_AUDIO
}

private fun routerPermissions(): Array<String> =
    arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)

@Composable
fun AppRoot() {
    val chat: ChatViewModel = viewModel()
    val router: RouterViewModel = viewModel()
    var mode by rememberSaveable { mutableStateOf("home") }
    var name by rememberSaveable { mutableStateOf("") }
    var denied by remember { mutableStateOf(false) }

    val nearbyLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        if (result.values.all { it }) {
            denied = false
            chat.start(name.trim())
            mode = "nearby"
        } else {
            denied = true
        }
    }
    val routerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        if (result.values.all { it }) {
            denied = false
            router.start(name.trim())
            mode = "router"
        } else {
            denied = true
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        when {
            mode == "nearby" && chat.started.value -> ChatBody(chat)
            mode == "router" && router.started.value ->
                RouterScreen(router) {
                    router.stop()
                    mode = "home"
                }
            else -> HomeScreen(
                name = name,
                onName = { name = it },
                denied = denied,
                onNearby = { nearbyLauncher.launch(nearbyPermissions()) },
                onRouter = { routerLauncher.launch(routerPermissions()) }
            )
        }
    }
}

@Composable
fun HomeScreen(
    name: String,
    onName: (String) -> Unit,
    denied: Boolean,
    onNearby: () -> Unit,
    onRouter: () -> Unit
) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            Modifier
                .size(100.dp)
                .clip(CircleShape)
                .background(MtGreen),
            contentAlignment = Alignment.Center
        ) { Text("📻", fontSize = 50.sp) }
        Spacer(Modifier.height(16.dp))
        Text("অফলাইন রেডিও", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Text("ইন্টারনেট ছাড়া বন্ধুদের সাথে চ্যাট ও কথা", color = MtGray, fontSize = 14.sp)
        Spacer(Modifier.height(28.dp))
        OutlinedTextField(
            value = name,
            onValueChange = onName,
            label = { Text("আপনার নাম (সবার আলাদা)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(20.dp))
        Button(
            onClick = onNearby,
            enabled = name.isNotBlank(),
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp),
            shape = RoundedCornerShape(28.dp)
        ) { Text("📶 কাছাকাছি মোড (ব্লুটুথ)", fontSize = 16.sp, fontWeight = FontWeight.Bold) }
        Spacer(Modifier.height(12.dp))
        Button(
            onClick = onRouter,
            enabled = name.isNotBlank(),
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp),
            shape = RoundedCornerShape(28.dp)
        ) { Text("📡 রাউটার মোড (ভিডিও কল)", fontSize = 16.sp, fontWeight = FontWeight.Bold) }
        if (denied) {
            Spacer(Modifier.height(12.dp))
            Text(
                "সব পারমিশন না দিলে চলবে না। সেটিংস থেকে দিন।",
                color = MtRed,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
fun ChatBody(vm: ChatViewModel) {
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(vm.messages.size) {
        if (vm.messages.isNotEmpty()) listState.animateScrollToItem(vm.messages.size - 1)
    }

    val tx = vm.transmitting.value
    val rx = vm.receivingFrom.value

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(MtCard)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("📻 অফলাইন রেডিও", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Spacer(Modifier.weight(1f))
            Box(
                Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(if (vm.connectedCount.value > 0) MtGreen else MtGray)
            )
            Spacer(Modifier.width(6.dp))
            Text("${vm.connectedCount.value} জন যুক্ত", color = MtGray, fontSize = 13.sp)
        }

        LazyColumn(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            state = listState,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(vm.messages) { Bubble(it) }
        }

        Column(
            Modifier
                .fillMaxWidth()
                .background(MtCard)
                .padding(vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                Modifier
                    .size(84.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            tx -> MtRed
                            rx != null -> MtGray
                            else -> MtGreen
                        }
                    )
                    .pointerInput(Unit) {
                        detectTapGestures(onPress = {
                            vm.startTalking()
                            tryAwaitRelease()
                            vm.stopTalking()
                        })
                    },
                contentAlignment = Alignment.Center
            ) { Text("🎙", fontSize = 36.sp) }
            Spacer(Modifier.height(6.dp))
            Text(
                when {
                    tx -> "কথা যাচ্ছে... ছাড়লে বন্ধ হবে"
                    rx != null -> "$rx কথা বলছেন..."
                    else -> "চেপে ধরে কথা বলুন"
                },
                color = if (tx) MtRed else MtGray,
                fontSize = 13.sp
            )
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = { Text("মেসেজ লিখুন") },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(24.dp)
                )
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = { vm.send(input); input = "" },
                    colors = ButtonDefaults.buttonColors(containerColor = MtGreen)
                ) { Text("পাঠান") }
            }
        }
    }
}

@Composable
fun Bubble(m: ChatMsg) {
    if (m.kind == Kind.SYSTEM) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(m.text, color = MtGray, fontSize = 12.sp, textAlign = TextAlign.Center)
        }
        return
    }
    val self = m.kind == Kind.SELF
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = if (self) Alignment.End else Alignment.Start
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = if (self) MtGreen else MtCard,
            modifier = Modifier.widthIn(max = 280.dp)
        ) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                if (!self) {
                    Text(m.sender, color = MtGreen, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                Text(m.text, color = if (self) Color.Black else Color.White)
            }
        }
    }
}

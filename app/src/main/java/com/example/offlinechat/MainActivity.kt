package com.example.offlinechat

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalContext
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
        Lang.bn.value = Prefs(this).bn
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

private fun mediaPermissions(): Array<String> =
    arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)

@Composable
fun AppRoot() {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    val chat: ChatViewModel = viewModel()
    val router: RouterViewModel = viewModel()
    val net: InternetViewModel = viewModel()

    var mode by rememberSaveable { mutableStateOf("home") }
    var name by rememberSaveable { mutableStateOf(prefs.name) }
    var editing by rememberSaveable { mutableStateOf(prefs.name.isBlank()) }
    var denied by remember { mutableStateOf(false) }

    val nearbyLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        if (result.values.all { it }) {
            denied = false
            chat.start(name)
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
            router.start(name)
            mode = "router"
        } else {
            denied = true
        }
    }
    val internetLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        if (result.values.all { it }) {
            denied = false
            mode = "internet"
        } else {
            denied = true
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        when {
            mode == "nearby" && chat.started.value -> {
                BackHandler {
                    chat.leave()
                    mode = "home"
                }
                NearbyScreen(chat) {
                    chat.leave()
                    mode = "home"
                }
            }
            mode == "router" && router.started.value ->
                RouterScreen(router) {
                    router.stop()
                    mode = "home"
                }
            mode == "internet" ->
                InternetScreen(net, name, prefs) {
                    net.leave()
                    mode = "home"
                }
            else -> HomeScreen(
                name = name,
                editing = editing,
                onSaveName = {
                    prefs.name = it
                    name = it
                    editing = false
                },
                onEditName = { editing = true },
                onLang = {
                    Lang.bn.value = it
                    prefs.bn = it
                },
                denied = denied,
                onNearby = { nearbyLauncher.launch(nearbyPermissions()) },
                onRouter = { routerLauncher.launch(mediaPermissions()) },
                onInternet = { internetLauncher.launch(mediaPermissions()) }
            )
        }
    }
}

@Composable
fun LangToggle(onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(MtCard)
    ) {
        for ((isBn, label) in listOf(false to "EN", true to "BN")) {
            val sel = Lang.bn.value == isBn
            Text(
                label,
                color = if (sel) Color.Black else Color.White,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(if (sel) MtGreen else Color.Transparent)
                    .clickable { onChange(isBn) }
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            )
        }
    }
}

@Composable
fun ModeCard(icon: String, title: String, sub: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(MtCard)
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(icon, fontSize = 30.sp)
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(sub, color = MtGray, fontSize = 12.sp)
        }
    }
}

@Composable
fun HomeScreen(
    name: String,
    editing: Boolean,
    onSaveName: (String) -> Unit,
    onEditName: () -> Unit,
    onLang: (Boolean) -> Unit,
    denied: Boolean,
    onNearby: () -> Unit,
    onRouter: () -> Unit,
    onInternet: () -> Unit
) {
    var draft by remember(editing, name) { mutableStateOf(name) }
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .padding(16.dp)
        ) { LangToggle(onLang) }

        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Spacer(Modifier.height(40.dp))
            Box(
                Modifier
                    .size(100.dp)
                    .clip(CircleShape)
                    .background(MtGreen),
                contentAlignment = Alignment.Center
            ) { Text("📻", fontSize = 50.sp) }
            Spacer(Modifier.height(16.dp))
            Text(
                tr("Offline Radio", "অফলাইন রেডিও"),
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
            Text(
                tr("Chat and talk with friends", "বন্ধুদের সাথে চ্যাট ও কথা"),
                color = MtGray,
                fontSize = 14.sp
            )
            Spacer(Modifier.height(28.dp))

            if (editing) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    label = { Text(tr("Your name (must be unique)", "আপনার নাম (সবার আলাদা)")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = { onSaveName(draft.trim()) },
                    enabled = draft.isNotBlank(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = RoundedCornerShape(26.dp)
                ) {
                    Text(tr("Continue", "এগিয়ে যান"), fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        tr("Hello, $name", "হ্যালো, $name"),
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    TextButton(onClick = onEditName) {
                        Text(tr("Change name", "নাম বদলান"), color = MtGreen)
                    }
                }
                Spacer(Modifier.height(12.dp))
                ModeCard(
                    "📶",
                    tr("Nearby mode", "কাছাকাছি মোড"),
                    tr(
                        "Chat and push-to-talk over Bluetooth/Wi-Fi, no internet",
                        "ব্লুটুথ/ওয়াইফাইয়ে চ্যাট ও কথা, ইন্টারনেট ছাড়া"
                    ),
                    onNearby
                )
                Spacer(Modifier.height(10.dp))
                ModeCard(
                    "📡",
                    tr("Router mode", "রাউটার মোড"),
                    tr(
                        "Video call through your own Wi-Fi router, no internet",
                        "নিজের রাউটারে ভিডিও কল, ইন্টারনেট ছাড়া"
                    ),
                    onRouter
                )
                Spacer(Modifier.height(10.dp))
                ModeCard(
                    "🌐",
                    tr("Internet mode", "ইন্টারনেট মোড"),
                    tr(
                        "Chat, voice and video call from anywhere, needs internet",
                        "যেকোনো জায়গা থেকে চ্যাট, কথা ও ভিডিও কল, ইন্টারনেট লাগবে"
                    ),
                    onInternet
                )
                if (denied) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        tr(
                            "All permissions are required. Allow them in Settings.",
                            "সব পারমিশন না দিলে চলবে না। সেটিংস থেকে দিন।"
                        ),
                        color = MtRed,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

@Composable
fun NearbyScreen(vm: ChatViewModel, onLeave: () -> Unit) {
    val n = vm.connectedCount.value
    ChatPanel(
        title = tr("📻 Nearby mode", "📻 কাছাকাছি মোড"),
        status = tr("$n connected", "$n জন যুক্ত"),
        online = n > 0,
        messages = vm.messages,
        tx = vm.transmitting.value,
        rxName = vm.receivingFrom.value,
        onTalkStart = { vm.startTalking() },
        onTalkEnd = { vm.stopTalking() },
        onSend = { vm.send(it) },
        onLeave = onLeave
    )
}

@Composable
fun ChatPanel(
    title: String,
    status: String,
    online: Boolean,
    messages: List<ChatMsg>,
    tx: Boolean,
    rxName: String?,
    onTalkStart: () -> Unit,
    onTalkEnd: () -> Unit,
    onSend: (String) -> Unit,
    onLeave: () -> Unit,
    headerExtra: @Composable () -> Unit = {}
) {
    var input by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size - 1)
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(MtCard)
                .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (online) MtGreen else MtGray)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(status, color = MtGray, fontSize = 12.sp)
                }
            }
            headerExtra()
            TextButton(onClick = onLeave) { Text(tr("Leave", "বের হোন"), color = MtRed) }
        }

        LazyColumn(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            state = listState,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(messages) { Bubble(it) }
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
                            rxName != null -> MtGray
                            else -> MtGreen
                        }
                    )
                    .pointerInput(Unit) {
                        detectTapGestures(onPress = {
                            onTalkStart()
                            tryAwaitRelease()
                            onTalkEnd()
                        })
                    },
                contentAlignment = Alignment.Center
            ) { Text("🎙", fontSize = 36.sp) }
            Spacer(Modifier.height(6.dp))
            Text(
                when {
                    tx -> tr("Talking... release to stop", "কথা যাচ্ছে... ছাড়লে বন্ধ হবে")
                    rxName != null -> tr("$rxName is talking...", "$rxName কথা বলছেন...")
                    else -> tr("Hold to talk", "চেপে ধরে কথা বলুন")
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
                    placeholder = { Text(tr("Type a message", "মেসেজ লিখুন")) },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(24.dp)
                )
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = {
                        onSend(input)
                        input = ""
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MtGreen)
                ) { Text(tr("Send", "পাঠান")) }
            }
        }
    }
}

@Composable
fun Bubble(m: ChatMsg) {
    if (m.kind == Kind.SYSTEM) {
        val t = if (Lang.bn.value && m.bn != null) m.bn else m.text
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(t, color = MtGray, fontSize = 12.sp, textAlign = TextAlign.Center)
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

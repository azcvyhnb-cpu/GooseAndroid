package com.goose.android

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.goose.android.core.*
import kotlinx.coroutines.launch
import java.util.UUID

class MainActivity : ComponentActivity() {
    private lateinit var store: SettingsStore
    private lateinit var adbManager: AdbManager
    private lateinit var apiClient: GooseApiClient

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = SettingsStore(this)
        adbManager = AdbManager(this)
        apiClient = GooseApiClient { store.daemonPort }
        adbManager.startDiscovery()

        setContent {
            GooseTheme {
                GooseApp(
                    store = store,
                    adbManager = adbManager,
                    apiClient = apiClient,
                    onStartDaemon = { startGooseService() },
                    onStopDaemon = { stopGooseService() }
                )
            }
        }
    }

    override fun onDestroy() {
        adbManager.stopDiscovery()
        super.onDestroy()
    }

    private fun startGooseService() {
        val intent = Intent(this, GooseDaemonService::class.java).apply {
            action = GooseDaemonService.ACTION_START
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }

    private fun stopGooseService() {
        val intent = Intent(this, GooseDaemonService::class.java).apply {
            action = GooseDaemonService.ACTION_STOP
        }
        startService(intent)
    }
}

@Composable
fun GooseTheme(content: @Composable () -> Unit) {
    val colors = darkColorScheme(
        primary = Color(0xFF8AB4F8),
        onPrimary = Color(0xFF0A0D12),
        background = Color(0xFF0E1116),
        surface = Color(0xFF161B22),
        surfaceVariant = Color(0xFF21262D),
        onBackground = Color(0xFFE6EDF3),
        onSurface = Color(0xFFE6EDF3),
        secondary = Color(0xFF3FB950)
    )
    MaterialTheme(colorScheme = colors, content = content)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GooseApp(
    store: SettingsStore,
    adbManager: AdbManager,
    apiClient: GooseApiClient,
    onStartDaemon: () -> Unit,
    onStopDaemon: () -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    val daemonStatus by GooseDaemonService.status.collectAsState()
    val adbState by adbManager.state.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Goose", fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(8.dp))
                        Box(
                            Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(if (daemonStatus.running) Color(0xFF3FB950) else Color(0xFFF85149))
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (daemonStatus.running) ":${daemonStatus.port}" else "offline",
                            fontSize = 12.sp,
                            color = Color(0xFF8B949E)
                        )
                    }
                },
                actions = {
                    if (adbState.connected) {
                        AssistChip(
                            onClick = { selectedTab = 1 },
                            label = { Text("ADB", fontSize = 11.sp) },
                            leadingIcon = {
                                Icon(Icons.Default.Usb, contentDescription = null, modifier = Modifier.size(14.dp))
                            }
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    IconButton(onClick = { if (daemonStatus.running) onStopDaemon() else onStartDaemon() }) {
                        Icon(
                            imageVector = if (daemonStatus.running) Icons.Default.Stop else Icons.Default.PlayArrow,
                            contentDescription = "Toggle Daemon"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.Chat, contentDescription = "Chat") },
                    label = { Text("Chat") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.Terminal, contentDescription = "ADB") },
                    label = { Text("ADB") }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Default.Extension, contentDescription = "MCP") },
                    label = { Text("MCP") }
                )
                NavigationBarItem(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    icon = { Icon(Icons.Default.Key, contentDescription = "API") },
                    label = { Text("API") }
                )
            }
        }
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (selectedTab) {
                0 -> ChatScreen(store, apiClient, daemonStatus, onStartDaemon)
                1 -> AdbScreen(adbManager, adbState)
                2 -> McpScreen(store)
                3 -> ProvidersScreen(store, onStartDaemon)
            }
        }
    }
}

@Composable
fun ChatScreen(
    store: SettingsStore,
    apiClient: GooseApiClient,
    daemonStatus: DaemonStatus,
    onStartDaemon: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val sessionId = remember { UUID.randomUUID().toString() }
    val messages = remember {
        mutableStateListOf(
            ChatMessage(
                id = "welcome",
                role = "assistant",
                content = "Goose for Android พร้อมใช้งานแล้วครับ\n• ตั้งค่า LLM API Key ได้ที่แท็บ API\n• ต่อ Wireless ADB ได้ที่แท็บ ADB\n• เพิ่ม MCP Server ได้ที่แท็บ MCP"
            )
        )
    }
    var input by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        if (!daemonStatus.running) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Row(
                    Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Goose Daemon หยุดทำงานอยู่", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(daemonStatus.lastLog, fontSize = 12.sp, color = Color(0xFF8B949E))
                    }
                    Button(onClick = onStartDaemon) { Text("Start") }
                }
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(vertical = 12.dp)
        ) {
            items(messages, key = { it.id }) { msg ->
                val isUser = msg.role == "user"
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
                ) {
                    Surface(
                        color = if (isUser) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.widthIn(max = 310.dp)
                    ) {
                        Text(
                            text = msg.content,
                            color = if (isUser) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(12.dp),
                            fontSize = 14.sp
                        )
                    }
                }
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                placeholder = { Text("สั่ง Goose (${store.selectedProviderId}/${store.selectedModel})...") },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(24.dp),
                maxLines = 4
            )
            Spacer(Modifier.width(8.dp))
            FilledIconButton(
                enabled = !sending && input.isNotBlank(),
                onClick = {
                    val prompt = input.trim()
                    input = ""
                    messages.add(ChatMessage(UUID.randomUUID().toString(), "user", prompt))
                    val replyId = UUID.randomUUID().toString()
                    messages.add(ChatMessage(replyId, "assistant", "..."))
                    sending = true
                    scope.launch {
                        val sb = StringBuilder()
                        val res = apiClient.sendPrompt(sessionId, prompt) { token ->
                            sb.append(token)
                            val idx = messages.indexOfFirst { it.id == replyId }
                            if (idx >= 0) messages[idx] = messages[idx].copy(content = sb.toString())
                        }
                        if (res.isFailure) {
                            val idx = messages.indexOfFirst { it.id == replyId }
                            if (idx >= 0) {
                                messages[idx] = messages[idx].copy(
                                    content = "Error: ${res.exceptionOrNull()?.message}"
                                )
                            }
                        }
                        sending = false
                    }
                }
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
            }
        }
    }
}

@Composable
fun AdbScreen(adbManager: AdbManager, state: AdbState) {
    val scope = rememberCoroutineScope()
    var pairAddr by remember { mutableStateOf("127.0.0.1:") }
    var pairCode by remember { mutableStateOf("") }
    var connectAddr by remember { mutableStateOf("127.0.0.1:") }
    var shellCmd by remember { mutableStateOf("id && ls /storage/emulated/0") }

    LaunchedEffect(state.discoveredPairPort) {
        state.discoveredPairPort?.let { pairAddr = "127.0.0.1:$it" }
    }
    LaunchedEffect(state.discoveredConnectPort) {
        state.discoveredConnectPort?.let { connectAddr = "127.0.0.1:$it" }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Direct Wireless ADB", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text(
            "ไม่ต้องใช้ Shizuku: เปิด Developer Options → Wireless Debugging แล้วจับคู่หรือเชื่อมต่อตรงได้เลย",
            fontSize = 13.sp,
            color = Color(0xFF8B949E)
        )

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("1. Pair Wireless Debugging", fontWeight = FontWeight.SemiBold)
                OutlinedTextField(value = pairAddr, onValueChange = { pairAddr = it }, label = { Text("IP:Pairing Port") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = pairCode, onValueChange = { pairCode = it }, label = { Text("6-digit Pairing Code") }, modifier = Modifier.fillMaxWidth())
                Button(onClick = { scope.launch { adbManager.pair(pairAddr.trim(), pairCode.trim()) } }) {
                    Text("Pair ADB")
                }
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("2. Connect ADB", fontWeight = FontWeight.SemiBold)
                OutlinedTextField(value = connectAddr, onValueChange = { connectAddr = it }, label = { Text("IP:Connect Port") }, modifier = Modifier.fillMaxWidth())
                Button(onClick = { scope.launch { adbManager.connect(connectAddr.trim()) } }) {
                    Text(if (state.connected) "Reconnect" else "Connect")
                }
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("3. Test ADB Shell", fontWeight = FontWeight.SemiBold)
                OutlinedTextField(value = shellCmd, onValueChange = { shellCmd = it }, label = { Text("Shell command") }, modifier = Modifier.fillMaxWidth())
                Button(onClick = { scope.launch { adbManager.shell(shellCmd) } }) {
                    Text("Run Shell")
                }
                Surface(color = Color(0xFF0A0D12), shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = state.lastOutput,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun McpScreen(store: SettingsStore) {
    var extensions by remember { mutableStateOf(store.getMcpExtensions()) }
    var newName by remember { mutableStateOf("") }
    var newTarget by remember { mutableStateOf("") }
    var newType by remember { mutableStateOf("streamable_http") }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("MCP Extensions", fontSize = 20.sp, fontWeight = FontWeight.Bold)

        extensions.forEachIndexed { idx, ext ->
            Card(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.padding(14.dp).fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(ext.name, fontWeight = FontWeight.SemiBold)
                        Text("${ext.type} • ${ext.commandOrUrl}", fontSize = 12.sp, color = Color(0xFF8B949E))
                    }
                    Switch(
                        checked = ext.enabled,
                        onCheckedChange = { checked ->
                            val updated = extensions.toMutableList()
                            updated[idx] = ext.copy(enabled = checked)
                            extensions = updated
                            store.saveMcpExtensions(updated)
                        }
                    )
                }
            }
        }

        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Add MCP Server", fontWeight = FontWeight.SemiBold)
                OutlinedTextField(value = newName, onValueChange = { newName = it }, label = { Text("Name") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = newTarget, onValueChange = { newTarget = it }, label = { Text("URL (HTTP/SSE) or Command (stdio)") }, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = newType == "streamable_http", onClick = { newType = "streamable_http" }, label = { Text("HTTP") })
                    FilterChip(selected = newType == "sse", onClick = { newType = "sse" }, label = { Text("SSE") })
                    FilterChip(selected = newType == "stdio", onClick = { newType = "stdio" }, label = { Text("stdio") })
                }
                Button(
                    enabled = newName.isNotBlank() && newTarget.isNotBlank(),
                    onClick = {
                        val updated = extensions + McpExtensionConfig(
                            id = newName.lowercase().replace(" ", "_"),
                            name = newName.trim(),
                            type = newType,
                            commandOrUrl = newTarget.trim(),
                            enabled = true
                        )
                        extensions = updated
                        store.saveMcpExtensions(updated)
                        newName = ""
                        newTarget = ""
                    }
                ) { Text("Add MCP") }
            }
        }
    }
}

@Composable
fun ProvidersScreen(store: SettingsStore, onRestartDaemon: () -> Unit) {
    var selectedId by remember { mutableStateOf(store.selectedProviderId) }
    val currentProvider = SettingsStore.PROVIDERS.first { it.id == selectedId }
    var apiKey by remember(selectedId) { mutableStateOf(store.getApiKey(selectedId)) }
    var model by remember { mutableStateOf(store.selectedModel) }
    var baseUrl by remember { mutableStateOf(store.customBaseUrl) }
    var workDir by remember { mutableStateOf(store.workingDirectory) }
    var savedMsg by remember { mutableStateOf("") }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("LLM API Providers (BYOK)", fontSize = 20.sp, fontWeight = FontWeight.Bold)

        SettingsStore.PROVIDERS.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { p ->
                    FilterChip(
                        selected = p.id == selectedId,
                        onClick = {
                            selectedId = p.id
                            model = p.defaultModel
                            baseUrl = p.defaultBaseUrl
                        },
                        label = { Text(p.displayName, fontSize = 12.sp) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        OutlinedTextField(
            value = apiKey,
            onValueChange = { apiKey = it },
            label = { Text("${currentProvider.displayName} API Key (${currentProvider.envKeyName})") },
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = model,
            onValueChange = { model = it },
            label = { Text("Model") },
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = baseUrl,
            onValueChange = { baseUrl = it },
            label = { Text("Custom Base URL (optional)") },
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = workDir,
            onValueChange = { workDir = it },
            label = { Text("Working Directory") },
            modifier = Modifier.fillMaxWidth()
        )

        Button(
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                store.selectedProviderId = selectedId
                store.setApiKey(selectedId, apiKey)
                store.selectedModel = model.trim()
                store.customBaseUrl = baseUrl.trim()
                store.workingDirectory = workDir.trim()
                savedMsg = "Saved! Restarting Goose daemon..."
                onRestartDaemon()
            }
        ) {
            Text("Save & Restart Goose Daemon")
        }

        if (savedMsg.isNotEmpty()) {
            Text(savedMsg, color = Color(0xFF3FB950), fontSize = 13.sp)
        }
    }
}

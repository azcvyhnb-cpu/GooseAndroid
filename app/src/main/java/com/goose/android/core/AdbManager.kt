package com.goose.android.core

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File

data class AdbState(
    val connected: Boolean = false,
    val targetAddress: String = "",
    val discoveredConnectPort: Int? = null,
    val discoveredPairPort: Int? = null,
    val lastOutput: String = "Ready. Enable Wireless Debugging in Developer Options."
)

class AdbManager(private val context: Context) {
    private val _state = MutableStateFlow(AdbState())
    val state: StateFlow<AdbState> = _state

    private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private var connectListener: NsdManager.DiscoveryListener? = null
    private var pairListener: NsdManager.DiscoveryListener? = null

    private fun adbBinaryPath(): String {
        val bundled = File(context.applicationInfo.nativeLibraryDir, "libadb.so")
        if (bundled.exists() && bundled.canExecute()) return bundled.absolutePath
        return "adb"
    }

    private fun adbEnv(): Map<String, String> {
        val home = File(context.filesDir, "adb_home").apply { mkdirs() }
        return mapOf(
            "HOME" to home.absolutePath,
            "ANDROID_SDK_HOME" to home.absolutePath,
            "TMPDIR" to context.cacheDir.absolutePath
        )
    }

    fun startDiscovery() {
        stopDiscovery()
        connectListener = createListener("_adb-tls-connect._tcp.") { port ->
            _state.value = _state.value.copy(discoveredConnectPort = port)
        }
        pairListener = createListener("_adb-tls-pairing._tcp.") { port ->
            _state.value = _state.value.copy(discoveredPairPort = port)
        }
        try {
            nsdManager.discoverServices("_adb-tls-connect._tcp.", NsdManager.PROTOCOL_DNS_SD, connectListener!!)
            nsdManager.discoverServices("_adb-tls-pairing._tcp.", NsdManager.PROTOCOL_DNS_SD, pairListener!!)
        } catch (_: Exception) {
        }
    }

    fun stopDiscovery() {
        connectListener?.let { runCatching { nsdManager.stopServiceDiscovery(it) } }
        pairListener?.let { runCatching { nsdManager.stopServiceDiscovery(it) } }
        connectListener = null
        pairListener = null
    }

    private fun createListener(serviceType: String, onPort: (Int) -> Unit): NsdManager.DiscoveryListener {
        return object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}
            override fun onServiceFound(service: NsdServiceInfo) {
                if (service.serviceType.contains(serviceType.trimEnd('.'))) {
                    nsdManager.resolveService(service, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                        override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                            onPort(serviceInfo.port)
                        }
                    })
                }
            }
            override fun onServiceLost(service: NsdServiceInfo) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }
    }

    suspend fun pair(hostPort: String, code: String): String = runAdb("pair", hostPort, code)

    suspend fun connect(hostPort: String): String {
        val out = runAdb("connect", hostPort)
        val ok = out.contains("connected to", ignoreCase = true)
        _state.value = _state.value.copy(
            connected = ok,
            targetAddress = if (ok) hostPort else _state.value.targetAddress,
            lastOutput = out
        )
        return out
    }

    suspend fun shell(command: String): String {
        val target = _state.value.targetAddress
        return if (target.isNotBlank()) {
            runAdb("-s", target, "shell", command)
        } else {
            runAdb("shell", command)
        }
    }

    suspend fun runAdb(vararg args: String): String = withContext(Dispatchers.IO) {
        try {
            val pb = ProcessBuilder(listOf(adbBinaryPath()) + args.toList())
            pb.environment().putAll(adbEnv())
            pb.redirectErrorStream(true)
            val proc = pb.start()
            val output = proc.inputStream.bufferedReader().readText().trim()
            proc.waitFor()
            _state.value = _state.value.copy(lastOutput = output.ifEmpty { "(exit ${proc.exitValue()})" })
            output
        } catch (e: Exception) {
            val msg = "ADB error: ${e.message}"
            _state.value = _state.value.copy(lastOutput = msg)
            msg
        }
    }
}

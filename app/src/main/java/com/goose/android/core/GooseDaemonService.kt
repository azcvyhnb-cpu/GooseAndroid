package com.goose.android.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File

data class DaemonStatus(
    val running: Boolean = false,
    val port: Int = 38765,
    val pid: Long? = null,
    val lastLog: String = "Daemon stopped"
)

class GooseDaemonService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var process: Process? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopDaemon()
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                startForeground(NOTIF_ID, buildNotification("Goose daemon starting..."))
                startDaemon()
                return START_STICKY
            }
        }
    }

    private fun startDaemon() {
        if (process?.isAlive == true) return
        val store = SettingsStore(this)
        val port = store.daemonPort
        val provider = SettingsStore.PROVIDERS.firstOrNull { it.id == store.selectedProviderId }
            ?: SettingsStore.PROVIDERS.first()
        val apiKey = store.getApiKey(provider.id)

        val nativeDir = applicationInfo.nativeLibraryDir
        val gooseBin = File(nativeDir, "libgoosed.so")
        if (!gooseBin.exists()) {
            _status.value = DaemonStatus(
                running = false,
                port = port,
                lastLog = "libgoosed.so not found in $nativeDir"
            )
            return
        }

        val gooseHome = File(filesDir, "goose_home").apply { mkdirs() }
        val binDir = File(filesDir, "bin").apply { mkdirs() }
        // Create symlink/wrapper for adb if bundled
        val adbSo = File(nativeDir, "libadb.so")
        val adbLink = File(binDir, "adb")
        if (adbSo.exists() && !adbLink.exists()) {
            runCatching {
                Runtime.getRuntime().exec(arrayOf("ln", "-sf", adbSo.absolutePath, adbLink.absolutePath)).waitFor()
            }
        }

        scope.launch {
            try {
                val cmd = listOf(
                    gooseBin.absolutePath,
                    "serve",
                    "--host", "127.0.0.1",
                    "--port", port.toString(),
                    "--with-builtin", "developer",
                    "--dangerously-unauthenticated"
                )
                val pb = ProcessBuilder(cmd)
                pb.directory(File(store.workingDirectory).takeIf { it.exists() } ?: gooseHome)
                val env = pb.environment()
                env["HOME"] = gooseHome.absolutePath
                env["XDG_CONFIG_HOME"] = File(gooseHome, ".config").apply { mkdirs() }.absolutePath
                env["XDG_DATA_HOME"] = File(gooseHome, ".local/share").apply { mkdirs() }.absolutePath
                env["TMPDIR"] = cacheDir.absolutePath
                env["PATH"] = "${binDir.absolutePath}:$nativeDir:/system/bin:/system/xbin"
                env["SHELL"] = "/system/bin/sh"
                env["GOOSE_PROVIDER"] = provider.id
                env["GOOSE_MODEL"] = store.selectedModel
                if (apiKey.isNotBlank()) {
                    env[provider.envKeyName] = apiKey
                }
                if (store.customBaseUrl.isNotBlank()) {
                    env["OPENAI_HOST"] = store.customBaseUrl
                }
                pb.redirectErrorStream(true)
                val proc = pb.start()
                process = proc
                _status.value = DaemonStatus(
                    running = true,
                    port = port,
                    lastLog = "goosed listening on 127.0.0.1:$port"
                )
                updateNotification("Goose running on :$port (${provider.displayName})")

                proc.inputStream.bufferedReader().forEachLine { line ->
                    _status.value = _status.value.copy(lastLog = line.take(300))
                }
                val code = proc.waitFor()
                _status.value = DaemonStatus(
                    running = false,
                    port = port,
                    lastLog = "goosed exited with code $code"
                )
            } catch (e: Exception) {
                _status.value = DaemonStatus(
                    running = false,
                    port = port,
                    lastLog = "Failed to start goosed: ${e.message}"
                )
            }
        }
    }

    private fun stopDaemon() {
        process?.destroy()
        process = null
        _status.value = _status.value.copy(running = false, lastLog = "Daemon stopped")
    }

    override fun onDestroy() {
        stopDaemon()
        super.onDestroy()
    }

    private fun buildNotification(text: String): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Goose AI Daemon",
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(channel)
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("Goose for Android")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID, buildNotification(text))
    }

    companion object {
        const val ACTION_START = "com.goose.android.START"
        const val ACTION_STOP = "com.goose.android.STOP"
        private const val CHANNEL_ID = "goose_daemon"
        private const val NOTIF_ID = 1001

        private val _status = MutableStateFlow(DaemonStatus())
        val status: StateFlow<DaemonStatus> = _status
    }
}

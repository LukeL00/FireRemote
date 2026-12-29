package com.luke.fireremote

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import com.luke.fireremote.FireTvClient.Keys
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val client get() = (application as RemoteApp).client

    // Stops the phone's Wi-Fi power saving (which can hold packets back for 100ms+)
    // while the remote is on screen. Released as soon as the app is in the background.
    private val wifiLock by lazy {
        val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        @Suppress("DEPRECATION")
        val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                   else WifiManager.WIFI_MODE_FULL_HIGH_PERF
        wm.createWifiLock(mode, "FireRemote:lowLatency").apply { setReferenceCounted(false) }
    }

    override fun onResume() {
        super.onResume()
        runCatching { wifiLock.acquire() }
    }

    override fun onPause() {
        runCatching { wifiLock.release() }
        super.onPause()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Lets the Quick Settings tile open the remote over the lock screen
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Accent, background = Bg, surface = Surface)) {
                RemoteScreen(client)
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        // Re-post the remote notification now that we're allowed to show it
        if ((application as RemoteApp).savedIp.isNotBlank()) RemoteService.start(this)
    }
}

@Composable
private fun RemoteScreen(client: FireTvClient) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("remote", Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current

    var ip by remember { mutableStateOf(prefs.getString("ip", "") ?: "") }
    var status by remember { mutableStateOf(Status.Disconnected) }
    var showSettings by remember { mutableStateOf(ip.isBlank()) }
    var showType by remember { mutableStateOf(false) }
    val app = context.applicationContext as RemoteApp
    var turnedOff by remember { mutableStateOf(app.turnedOff) }
    var latencyMs by remember { mutableStateOf<Long?>(null) }

    // Live round-trip time to the Fire Stick, refreshed every few seconds
    LaunchedEffect(status) {
        latencyMs = null
        while (status == Status.Connected) {
            latencyMs = client.ping()
            delay(3000)
        }
    }

    fun toast(msg: String) = Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()

    fun connect() {
        if (ip.isBlank()) { showSettings = true; return }
        turnedOff = false
        app.turnedOff = false
        status = Status.Connecting
        scope.launch {
            client.ensureConnected(ip).fold(
                onSuccess = {
                    status = Status.Connected
                    RemoteService.start(context)
                },
                onFailure = { e ->
                    status = Status.Disconnected
                    val reason = generateSequence(e) { it.cause }.last().let { "${it.javaClass.simpleName}: ${it.message}" }
                    Toast.makeText(context, "Couldn't connect to $ip\n$reason", Toast.LENGTH_LONG).show()
                }
            )
        }
    }

    // Auto-connect on launch
    LaunchedEffect(Unit) { if (ip.isNotBlank() && !turnedOff) connect() }

    fun turnOff() {
        turnedOff = true
        app.turnedOff = true
        status = Status.Disconnected
        RemoteService.stop(context)
        scope.launch { client.shutdown() }
        toast("Remote turned off")
    }

    fun send(block: suspend () -> Result<Unit>) {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        if (turnedOff) { toast("Remote is off – tap Turn on at the top"); return }
        if (status != Status.Connected) { connect(); return }
        scope.launch {
            block().onFailure {
                if (!client.isConnected) status = Status.Disconnected
                toast(it.message ?: "Something went wrong")
            }
        }
    }

    RemotePanel(
        status = status,
        turnedOff = turnedOff,
        latencyMs = latencyMs,
        settingsOpen = showSettings,
        onConnect = { connect() },
        onTurnOff = { turnOff() },
        onSettings = { showSettings = true },
        onType = { showType = true },
        onKey = { btn -> send { client.key(btn.code) } },
        onApp = { tv ->
            send {
                when (tv) {
                    TvApp.YOUTUBE -> client.launchApp("YouTube", FireTvClient.Apps.YOUTUBE, "youtube")
                    TvApp.NETFLIX -> client.launchApp("Netflix", FireTvClient.Apps.NETFLIX, "netflix")
                    TvApp.DISNEY -> client.launchApp("Disney+", FireTvClient.Apps.DISNEY, "disney")
                }
            }
        }
    )

    if (showSettings) {
        SettingsDialog(
            current = ip,
            onDismiss = { if (ip.isNotBlank()) showSettings = false },
            onSave = {
                ip = it.trim()
                prefs.edit().putString("ip", ip).apply()
                showSettings = false
                connect()
            }
        )
    }

    if (showType) {
        TypeDialog(
            onDismiss = { showType = false },
            onSend = { text -> send { client.typeText(text) } }
        )
    }
}

private val Btn.code: Int
    get() = when (this) {
        Btn.POWER -> Keys.POWER
        Btn.MUTE -> Keys.MUTE
        Btn.UP -> Keys.UP
        Btn.DOWN -> Keys.DOWN
        Btn.LEFT -> Keys.LEFT
        Btn.RIGHT -> Keys.RIGHT
        Btn.OK -> Keys.OK
        Btn.BACK -> Keys.BACK
        Btn.HOME -> Keys.HOME
        Btn.MENU -> Keys.MENU
        Btn.REWIND -> Keys.REWIND
        Btn.PLAY_PAUSE -> Keys.PLAY_PAUSE
        Btn.FAST_FORWARD -> Keys.FAST_FORWARD
        Btn.VOL_DOWN -> Keys.VOL_DOWN
        Btn.VOL_UP -> Keys.VOL_UP
    }

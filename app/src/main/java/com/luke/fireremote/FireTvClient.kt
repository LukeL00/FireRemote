package com.luke.fireremote

import android.content.Context
import dadb.AdbKeyPair
import dadb.AdbStream
import dadb.Dadb
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import java.util.concurrent.Executors
import kotlinx.coroutines.withTimeoutOrNull
import okio.source
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom

/**
 * Talks to a Fire TV Stick over Wi-Fi using ADB (port 5555).
 * The first connection makes the Fire Stick show an "Allow debugging?" prompt
 * on the TV - tick "Always allow from this computer" and press OK.
 */
class FireTvClient(private val context: Context) {

    private val keyPair: AdbKeyPair by lazy {
        val priv = File(context.filesDir, "adbkey")
        val pub = File(context.filesDir, "adbkey.pub")
        if (!priv.exists() || !pub.exists()) AdbKeyPair.generate(priv, pub)
        AdbKeyPair.read(priv, pub)
    }

    private val lock = Mutex()
    private var dadb: Dadb? = null
    private var host: String? = null
    private val packageCache = mutableMapOf<String, String>()

    // Fast path: a small program running on the Fire Stick that injects keys instantly
    @Volatile private var injector: AdbStream? = null
    // Fastest path: a direct socket to the injector, skipping the ADB relay
    @Volatile private var direct: Socket? = null
    private var injectorUnavailable = false
    // One thread for key sends so rapid presses always arrive in order
    private val keyDispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()

    suspend fun connect(ip: String): Result<Unit> = withContext(Dispatchers.IO) {
        lock.withLock {
            runCatching {
                closeQuietly()
                val d = Dadb.create(ip.trim(), 5555, keyPair, connectTimeout = 5000, keepAlive = true)
                // Forces the connection + auth handshake now rather than on first button press
                val resp = d.execShell("echo ok")
                check(resp.contains("ok")) { "Unexpected reply from Fire Stick: $resp" }
                dadb = d
                host = ip.trim()
                packageCache.clear()
                injectorUnavailable = false
                startInjector(d)
            }.onFailure { closeQuietly() }
        }
    }

    val isConnected: Boolean get() = dadb != null

    /** Connects only if not already connected to this IP (shared by app, notification and tile). */
    suspend fun ensureConnected(ip: String): Result<Unit> =
        if (dadb != null && host == ip.trim()) Result.success(Unit) else connect(ip)

    /** Send one Android key code (see Keys below). */
    suspend fun key(code: Int): Result<Unit> {
        direct?.let { sock ->
            val sent = withContext(keyDispatcher) {
                runCatching {
                    val out = sock.getOutputStream()
                    out.write("$code\n".toByteArray())
                    out.flush()
                }.isSuccess
            }
            if (sent) return Result.success(Unit)
            runCatching { sock.close() }
            direct = null
        }
        injector?.let { stream ->
            val sent = withContext(keyDispatcher) {
                runCatching {
                    synchronized(stream) {
                        stream.sink.writeUtf8("$code\n")
                        stream.sink.flush()
                    }
                }.isSuccess
            }
            if (sent) return Result.success(Unit)
            injector = null
        }
        // Slow path, then try to bring the fast path back for next time
        val result = shell("input keyevent $code").map { }
        if (result.isSuccess && injector == null && !injectorUnavailable) {
            withContext(Dispatchers.IO) { lock.withLock { dadb?.let { startInjector(it) } } }
        }
        return result
    }

    /** Pushes the injector to the Fire Stick and starts it. Failure just means the slow path is used. */
    private suspend fun startInjector(d: Dadb) {
        runCatching { injector?.close() }
        injector = null
        val remote = "/data/local/tmp/fireremote-injector.jar"
        runCatching {
            val asset = runCatching { context.assets.open("injector.jar") }.getOrNull()
            if (asset == null) { injectorUnavailable = true; return }
            asset.source().use { d.push(it, remote, 420 /* 0644 */, System.currentTimeMillis()) }

            val token = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
            val stream = d.open("shell:CLASSPATH=$remote app_process / com.luke.fireremote.Injector $token")
            val ready = CompletableDeferred<Boolean>()
            var directPort = -1
            Thread {
                try {
                    while (true) {
                        val line = stream.source.readUtf8Line()?.trim() ?: break
                        if (line.startsWith("READY")) {
                            directPort = line.removePrefix("READY").trim().toIntOrNull() ?: -1
                            ready.complete(true)
                        }
                    }
                } catch (_: Exception) {
                } finally {
                    ready.complete(false)
                    if (injector === stream) injector = null
                }
            }.apply { isDaemon = true }.start()

            if (withTimeoutOrNull(5000) { ready.await() } == true) {
                injector = stream
                if (directPort > 0) openDirect(directPort, token)
            } else {
                runCatching { stream.close() }
                injectorUnavailable = true
            }
        }.onFailure { injectorUnavailable = true }
    }

    private fun openDirect(port: Int, token: String) {
        runCatching { direct?.close() }
        direct = null
        val ip = host ?: return
        runCatching {
            val sock = Socket()
            sock.tcpNoDelay = true
            sock.keepAlive = true
            sock.trafficClass = 0xB8 // DSCP "expedited forwarding": routers that honour it send it first
            sock.connect(InetSocketAddress(ip, port), 2000)
            sock.soTimeout = 2000
            sock.getOutputStream().apply { write("$token\n".toByteArray()); flush() }
            val reply = sock.getInputStream().bufferedReader().readLine()
            sock.soTimeout = 0
            if (reply == "OK") direct = sock else sock.close()
        }
    }

    /** Round-trip time to the Fire Stick in ms, or null if it can't be measured. */
    suspend fun ping(): Long? {
        val sock = direct ?: return null
        return withContext(keyDispatcher) {
            runCatching {
                sock.soTimeout = 2000
                val start = System.nanoTime()
                sock.getOutputStream().apply { write("P\n".toByteArray()); flush() }
                // Read one line byte-by-byte so nothing is buffered away from later pings
                val input = sock.getInputStream()
                while (true) { val b = input.read(); if (b < 0) error("closed"); if (b == '\n'.code) break }
                sock.soTimeout = 0
                (System.nanoTime() - start) / 1_000_000
            }.getOrNull()
        }
    }

    /** Type text into whatever search box is focused on the TV. */
    suspend fun typeText(text: String): Result<Unit> {
        val escaped = text
            .replace("\\", "\\\\")
            .replace("'", "")
            .replace("\"", "")
            .replace(" ", "%s")
            .replace(Regex("[&|;<>()$`]"), "")
        return shell("input text '$escaped'").map { }
    }

    /** Launch an app. `candidates` = possible package names; the first installed one is used. */
    suspend fun launchApp(label: String, candidates: List<String>, keyword: String): Result<Unit> {
        val pkg = packageCache[label] ?: findPackage(candidates, keyword).getOrElse { return Result.failure(it) }
            .also { packageCache[label] = it }
        // Fire TV apps register as leanback launchers; fall back to the normal launcher category
        val out = shell("monkey -p $pkg -c android.intent.category.LEANBACK_LAUNCHER 1").getOrElse { return Result.failure(it) }
        if (out.contains("No activities found", ignoreCase = true)) {
            val out2 = shell("monkey -p $pkg -c android.intent.category.LAUNCHER 1").getOrElse { return Result.failure(it) }
            if (out2.contains("No activities found", ignoreCase = true)) {
                return Result.failure(IllegalStateException("Couldn't open $label"))
            }
        }
        return Result.success(Unit)
    }

    private suspend fun findPackage(candidates: List<String>, keyword: String): Result<String> {
        val list = shell("pm list packages").getOrElse { return Result.failure(it) }
        val installed = list.lines().map { it.removePrefix("package:").trim() }.filter { it.isNotEmpty() }
        val pkg = candidates.firstOrNull { it in installed }
            ?: installed.firstOrNull { it.contains(keyword, ignoreCase = true) }
        return if (pkg != null) Result.success(pkg)
        else Result.failure(IllegalStateException("$keyword isn't installed on the Fire Stick"))
    }

    private suspend fun shell(cmd: String): Result<String> = withContext(Dispatchers.IO) {
        lock.withLock {
            val d = dadb ?: return@withLock Result.failure(IllegalStateException("Not connected"))
            runCatching { d.execShell(cmd) }.recoverCatching {
                // Connection dropped (Wi-Fi blip, Fire Stick slept) - reconnect once and retry
                closeQuietly()
                val ip = host ?: throw it
                val fresh = Dadb.create(ip, 5555, keyPair, connectTimeout = 5000, keepAlive = true)
                dadb = fresh
                fresh.execShell(cmd)
            }.onFailure { closeQuietly() }
        }
    }

    /** Runs a shell command; uses the legacy shell protocol on older Fire OS. */
    private fun Dadb.execShell(cmd: String): String =
        if (supportsFeature("shell_v2")) shell(cmd).allOutput
        else open("shell:$cmd").use { it.source.readUtf8() }

    private fun closeQuietly() {
        runCatching { direct?.close() }
        direct = null
        runCatching { injector?.close() }
        injector = null
        runCatching { dadb?.close() }
        dadb = null
    }

    fun close() = closeQuietly()

    /**
     * Fully switches the remote off: stops the helper on the Fire Stick and drops
     * every connection, so nothing from this app is left running on the TV.
     */
    suspend fun shutdown() = withContext(Dispatchers.IO) {
        lock.withLock {
            dadb?.let { d ->
                // Best effort: kill the helper directly too, in case closing the stream isn't enough
                withTimeoutOrNull(1500) {
                    runCatching { d.execShell("pkill -f com.luke.fireremote.Injector 2>/dev/null; true") }
                }
            }
            closeQuietly()
            packageCache.clear()
        }
    }

    object Keys {
        const val HOME = 3
        const val BACK = 4
        const val UP = 19
        const val DOWN = 20
        const val LEFT = 21
        const val RIGHT = 22
        const val OK = 23
        const val VOL_UP = 24
        const val VOL_DOWN = 25
        const val POWER = 26       // Toggles Fire Stick sleep; with HDMI-CEC the TV follows
        const val MENU = 82
        const val PLAY_PAUSE = 85
        const val REWIND = 89
        const val FAST_FORWARD = 90
        const val MUTE = 164
    }

    object Apps {
        val YOUTUBE = listOf(
            "com.amazon.firetv.youtube",
            "com.amazon.firetv.youtube.tv",
            "com.google.android.youtube.tv",
        )
        val NETFLIX = listOf("com.netflix.ninja")
        val DISNEY = listOf("com.disney.disneyplus")
    }
}

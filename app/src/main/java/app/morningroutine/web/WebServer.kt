package app.morningroutine.web

import android.content.Context
import android.net.ConnectivityManager
import app.morningroutine.ServerSync
import app.morningroutine.data.Planner
import app.morningroutine.data.Settings
import app.morningroutine.data.Store
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.time.LocalDate
import java.time.LocalDateTime
import java.security.MessageDigest
import java.util.concurrent.Semaphore
import kotlin.concurrent.thread

/**
 * A tiny HTTP server for the home Wi-Fi: serves the settings page and a JSON API protected by
 * the parent PIN. It only runs while the app process is alive and the option is switched on.
 */
object WebServer {
    @Volatile private var server: ServerSocket? = null
    @Volatile private var port = 0
    private var failures = 0
    private var lockedUntil = 0L
    private var lockouts = 0
    /** At most this many requests are handled at the same time; more connections are dropped. */
    private val slots = Semaphore(8)

    @Synchronized
    fun apply(ctx: Context, s: Settings) {
        // With the server connected, its admin page has the settings; a change here would be lost.
        val want = s.webServerEnabled && ServerSync.get(ctx).link.value == null
        if (want && (server == null || port != s.webServerPort)) {
            stop()
            start(ctx.applicationContext, s.webServerPort)
        } else if (!want) stop()
    }

    private fun start(ctx: Context, p: Int) {
        val ss = runCatching { ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(p)) } }.getOrNull() ?: return
        server = ss
        port = p
        thread(name = "web-server", isDaemon = true) {
            while (!ss.isClosed) {
                val sock = runCatching { ss.accept() }.getOrNull() ?: break
                if (!isLocal(sock.inetAddress) || !slots.tryAcquire()) { runCatching { sock.close() }; continue }
                thread(isDaemon = true) {
                    try { runCatching { handle(ctx, sock) }; runCatching { sock.close() } } finally { slots.release() }
                }
            }
        }
    }

    /** Only answer devices on the home network (private, link-local or loopback addresses). */
    internal fun isLocal(a: InetAddress?): Boolean {
        if (a == null) return false
        if (a.isLoopbackAddress || a.isLinkLocalAddress || a.isSiteLocalAddress) return true
        // IPv6 unique local addresses (fc00::/7) are the IPv6 counterpart of 192.168.x.x.
        return a is Inet6Address && (a.address[0].toInt() and 0xFE) == 0xFC
    }

    fun stop() {
        runCatching { server?.close() }
        server = null
    }

    fun url(ctx: Context, port: Int): String? {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val lp = cm.getLinkProperties(cm.activeNetwork) ?: return null
        val ip = lp.linkAddresses.map { it.address }.firstOrNull { it is Inet4Address && !it.isLoopbackAddress } ?: return null
        return "http://${ip.hostAddress}:$port"
    }

    private class Req(val method: String, val path: String, val headers: Map<String, String>, val body: String)

    private fun read(sock: Socket): Req? {
        sock.soTimeout = 10_000
        val input = BufferedInputStream(sock.getInputStream())
        val head = ByteArrayOutputStream()
        var last4 = 0
        while (true) {
            val b = input.read()
            if (b < 0) return null
            head.write(b)
            last4 = (last4 shl 8) or b
            if (last4 == 0x0D0A0D0A) break
            if (head.size() > 16_384) return null
        }
        val lines = head.toString(Charsets.UTF_8.name()).split("\r\n")
        val parts = lines.first().split(" ")
        if (parts.size < 2) return null
        val headers = lines.drop(1).mapNotNull { l ->
            val i = l.indexOf(':')
            if (i > 0) l.substring(0, i).trim().lowercase() to l.substring(i + 1).trim() else null
        }.toMap()
        val len = headers["content-length"]?.toIntOrNull() ?: 0
        if (len > 1_000_000) return null
        val body = ByteArray(len)
        var off = 0
        while (off < len) {
            val n = input.read(body, off, len - off)
            if (n < 0) break
            off += n
        }
        return Req(parts[0], parts[1].substringBefore('?'), headers, String(body, 0, off, Charsets.UTF_8))
    }

    private fun send(out: OutputStream, code: Int, type: String, body: ByteArray) {
        val status = when (code) { 200 -> "OK"; 400 -> "Bad Request"; 401 -> "Unauthorized"; 404 -> "Not Found"; 429 -> "Too Many Requests"; else -> "Error" }
        out.write(
            ("HTTP/1.1 $code $status\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\n" +
                "Cache-Control: no-store\r\nConnection: close\r\n\r\n").toByteArray()
        )
        out.write(body)
        out.flush()
    }

    private fun json(out: OutputStream, code: Int, text: String) = send(out, code, "application/json; charset=utf-8", text.toByteArray())

    @Synchronized
    private fun pinOk(store: Store, req: Req): Boolean? {
        if (System.currentTimeMillis() < lockedUntil) return null
        val pin = store.settings.value.pin
        val given = req.headers["x-pin"].orEmpty().toByteArray()
        val ok = pin.length == 4 && MessageDigest.isEqual(given, pin.toByteArray())
        if (ok) {
            failures = 0
            lockouts = 0
        } else if (++failures >= 5) {
            // 1, 2, 4, 8 … minutes, capped at one hour.
            failures = 0
            val minutes = (1L shl lockouts.coerceAtMost(6)).coerceAtMost(60)
            lockouts++
            lockedUntil = System.currentTimeMillis() + minutes * 60_000
        }
        return ok
    }

    /** Settings as sent to the browser: the PIN never leaves the tablet. */
    private fun publicSettings(store: Store): String =
        Store.json.encodeToString(Settings.serializer(), store.settings.value.copy(pin = ""))

    private fun handle(ctx: Context, sock: Socket) {
        val req = read(sock) ?: return
        val out = sock.getOutputStream()
        val store = Store.get(ctx)
        if (req.method == "GET" && (req.path == "/" || req.path == "/index.html")) {
            val html = ctx.assets.open("web/index.html").use { it.readBytes() }
            send(out, 200, "text/html; charset=utf-8", html)
            return
        }
        if (!req.path.startsWith("/api/")) { send(out, 404, "text/plain", "not found".toByteArray()); return }
        when (pinOk(store, req)) {
            null -> { json(out, 429, """{"error":"locked"}"""); return }
            false -> { json(out, 401, """{"error":"pin"}"""); return }
            true -> {}
        }
        when {
            req.method == "GET" && req.path == "/api/settings" -> json(out, 200, publicSettings(store))
            req.method == "PUT" && req.path == "/api/settings" -> {
                val parsed = runCatching { Store.json.decodeFromString(Settings.serializer(), req.body) }.getOrNull()
                if (parsed == null) { json(out, 400, """{"error":"invalid"}"""); return }
                val cur = store.settings.value
                // The PIN and the web switch itself can only be changed on the tablet.
                store.replace(parsed.copy(pin = cur.pin, setupDone = cur.setupDone, webServerEnabled = true, webServerPort = cur.webServerPort))
                json(out, 200, publicSettings(store))
            }
            req.method == "GET" && req.path == "/api/status" -> {
                val s = store.settings.value
                val next = Planner.nextWake(LocalDateTime.now(), s)
                val r = store.rewards.value
                val days = (0..13).map { LocalDate.now().plusDays(it.toLong()) }
                val o = buildJsonObject {
                    put("nextWake", next?.wake?.toString() ?: "")
                    put("nextLeave", next?.leave?.toString() ?: "")
                    put("stars", r.stars)
                    put("streak", r.streak)
                    put("days", kotlinx.serialization.json.JsonArray(days.map { d ->
                        val p = Planner.plan(d, s)
                        buildJsonObject {
                            put("date", d.toString())
                            put("off", Planner.offReason(d, s).name)
                            put("wake", p?.wake?.toLocalTime()?.toString() ?: "")
                            put("leave", p?.leave?.toLocalTime()?.toString() ?: "")
                        }
                    }))
                }
                json(out, 200, o.toString())
            }
            else -> json(out, 404, """{"error":"not found"}""")
        }
    }
}

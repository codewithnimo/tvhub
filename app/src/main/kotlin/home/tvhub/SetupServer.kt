package home.tvhub

import android.os.Handler
import android.os.Looper
import android.util.Log
import home.tvhub.ha.Settings
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder

/**
 * A tiny web page on the TV for entering the Home Assistant address, token, camera streams and
 * the config, from a phone or computer on the same network. Runs only while the setup screen is
 * open, and nothing is applied until it's confirmed on the TV with the remote.
 */
class SetupServer(
  private val settings: Settings,
  private val example: String,
  private val onReceived: (Received) -> Unit,
) {
  data class Received(
    val from: String,
    val url: String,
    val fallback: String,
    val token: String,
    /** null = keep the current streams. */
    val streams: Map<String, String>?,
    val config: String,
  )

  private var socket: ServerSocket? = null
  private val main = Handler(Looper.getMainLooper())

  fun start() {
    if (socket != null) return
    val s = runCatching { ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(PORT)) } }
      .getOrElse { Log.w(TAG, "setup page: port $PORT busy: $it"); return }
    socket = s
    Thread({
      while (!s.isClosed) {
        val c = runCatching { s.accept() }.getOrNull() ?: break
        Thread({ runCatching { c.use { handle(it) } }.onFailure { Log.w(TAG, "setup page: $it") } }, "setup-req").start()
      }
    }, "setup-server").start()
    Log.i(TAG, "setup page on port $PORT")
  }

  fun stop() {
    runCatching { socket?.close() }
    socket = null
  }

  private fun handle(c: Socket) {
    c.soTimeout = 15_000
    val input = BufferedInputStream(c.getInputStream())
    val requestLine = readLine(input) ?: return
    var length = 0
    var type = ""
    while (true) {
      val h = readLine(input) ?: return
      if (h.isEmpty()) break
      if (h.startsWith("Content-Length:", ignoreCase = true)) length = h.substringAfter(':').trim().toIntOrNull() ?: 0
      if (h.startsWith("Content-Type:", ignoreCase = true)) type = h.substringAfter(':').trim().lowercase()
    }
    val (method, path) = requestLine.split(' ').let { it.getOrElse(0) { "" } to it.getOrElse(1) { "/" } }
    when {
      method == "GET" && path == "/" -> reply(c, 200, "text/html", page())
      method == "GET" && path == "/tvhub.example.yaml" -> reply(c, 200, "text/plain", example)
      method == "POST" && path == "/save" -> {
        if (length !in 1..MAX_BODY) return reply(c, 413, "text/plain", "Too large")
        // Only the page's own form format; anything else would arrive as empty fields.
        if (!type.startsWith("application/x-www-form-urlencoded")) return reply(c, 415, "text/plain", "Send the form as application/x-www-form-urlencoded")
        val body = ByteArray(length)
        var read = 0
        while (read < length) {
          val n = input.read(body, read, length - read)
          if (n < 0) break
          read += n
        }
        val f = parseForm(String(body, 0, read, Charsets.UTF_8))
        if (f["url"].isNullOrBlank()) return reply(c, 400, "text/plain", "The Home Assistant address is missing")
        val streams = f["streams"].orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
          .mapNotNull { l -> l.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim() } }
          .toMap().takeIf { it.isNotEmpty() || f["clear_streams"] == "on" }
        val r = Received(
          from = c.inetAddress.hostAddress.orEmpty(),
          url = f["url"].orEmpty(), fallback = f["fallback"].orEmpty(), token = f["token"].orEmpty(),
          streams = streams, config = f["config"].orEmpty().replace("\r\n", "\n"),
        )
        main.post { onReceived(r) }
        reply(c, 200, "text/html", done())
      }
      else -> reply(c, 404, "text/plain", "Not found")
    }
  }

  private fun page(): String {
    val streams = settings.streams.keys.sorted()
    return """<!DOCTYPE html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>TV Hub setup</title><style>
body{font:16px system-ui,sans-serif;max-width:760px;margin:24px auto;padding:0 16px;background:#0b0f14;color:#f3f1ec}
label{display:block;margin:18px 0 6px;font-weight:600}small{color:#9aa3ae;display:block;margin-top:4px}
input,textarea{width:100%;box-sizing:border-box;padding:10px;border-radius:8px;border:1px solid #333c47;background:#151a21;color:#f3f1ec;font:inherit}
textarea{font:13px ui-monospace,monospace;min-height:120px}#config{min-height:360px}
button{margin-top:22px;padding:12px 22px;border:0;border-radius:8px;background:#7dd3fc;color:#0b0f14;font-weight:700;font-size:16px}
a{color:#7dd3fc}</style></head><body>
<h1>TV Hub setup</h1>
<p>Nothing changes until you confirm on the TV with the remote. Sent over your home network without encryption, like Home Assistant's own page.</p>
<form method="post" action="/save">
<label for="url">Home Assistant address</label>
<input id="url" name="url" value="${esc(settings.haUrl)}" placeholder="http://192.168.1.10:8123">
<label for="fallback">Second address (optional)</label>
<input id="fallback" name="fallback" value="${esc(settings.haUrlFallback)}" placeholder="http://homeassistant.local:8123">
<label for="token">Long-lived access token</label>
<input id="token" name="token" type="password" autocomplete="off" placeholder="${if (settings.token.isNotBlank()) "Set. Leave empty to keep it" else "Profile → Security → Long-lived access tokens"}">
<label for="streams">Camera streams (optional)</label>
<textarea id="streams" name="streams" placeholder="camera.garden = rtsp://user:password@192.168.1.20:554/stream1"></textarea>
<small>One per line: camera entity = stream URL. ${if (streams.isEmpty()) "None set." else "Set for: " + esc(streams.joinToString(", ")) + ". Leave empty to keep them."}</small>
<label><input type="checkbox" name="clear_streams" style="width:auto"> Remove all camera streams</label>
<label for="config">Configuration (tvhub.yaml)</label>
<textarea id="config" name="config" spellcheck="false" placeholder="Leave empty to use tvhub.yaml from Home Assistant's www folder (/local/tvhub.yaml).">${esc(settings.pastedConfig.orEmpty())}</textarea>
<small>Leave empty to load <code>tvhub.yaml</code> from Home Assistant's <code>www</code> folder instead. Start from the <a href="/tvhub.example.yaml">example</a>.</small>
<button type="submit">Send to TV</button>
</form></body></html>"""
  }

  private fun done() = """<!DOCTYPE html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><title>TV Hub setup</title></head>
<body style="font:18px system-ui,sans-serif;background:#0b0f14;color:#f3f1ec;padding:24px"><h1>Sent</h1><p>Now confirm on the TV with the remote.</p><p><a style="color:#7dd3fc" href="/">Back</a></p></body></html>"""

  private fun reply(c: Socket, code: Int, type: String, body: String) {
    val bytes = body.toByteArray(Charsets.UTF_8)
    val status = mapOf(200 to "OK", 404 to "Not Found", 413 to "Payload Too Large", 400 to "Bad Request", 415 to "Unsupported Media Type")[code] ?: "OK"
    val head = "HTTP/1.1 $code $status\r\nContent-Type: $type; charset=utf-8\r\nContent-Length: ${bytes.size}\r\n" +
      "Cache-Control: no-store\r\nConnection: close\r\n\r\n"
    c.getOutputStream().apply { write(head.toByteArray()); write(bytes); flush() }
  }

  private fun readLine(input: InputStream): String? {
    val out = ByteArrayOutputStream()
    while (true) {
      val b = input.read()
      if (b < 0) return if (out.size() == 0) null else out.toString("UTF-8")
      if (b == '\n'.code) return out.toString("UTF-8").trimEnd('\r')
      if (out.size() > 8192) return null
      out.write(b)
    }
  }

  private fun parseForm(body: String): Map<String, String> = body.split('&').mapNotNull { kv ->
    val i = kv.indexOf('=')
    if (i <= 0) null else URLDecoder.decode(kv.substring(0, i), "UTF-8") to URLDecoder.decode(kv.substring(i + 1), "UTF-8")
  }.toMap()

  private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

  companion object {
    const val PORT = 8765
    private const val MAX_BODY = 512 * 1024
    private const val TAG = "TVHub"

    /** The TV's address on the home network, for the link and QR code. */
    fun address(): String? = runCatching {
      NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
        .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>().firstOrNull { it.isSiteLocalAddress }?.hostAddress
    }.getOrNull()
  }
}

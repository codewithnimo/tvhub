package home.tvhub.dlna

import android.util.Log
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.xmlpull.v1.XmlPullParser
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.TimeUnit

data class DlnaServer(val name: String, val controlUrl: String)

data class DlnaEntry(
  val id: String,
  val title: String,
  val isFolder: Boolean,
  val childCount: Int?,
  val url: String?,
  val mime: String?,
  val sizeBytes: Long?,
  /** "1:23:45.000" as sent by the server */
  val duration: String?,
)

data class DlnaPage(val entries: List<DlnaEntry>, val total: Int)

/** Minimal UPnP/DLNA client: SSDP discovery, device description, ContentDirectory Browse. */
object Dlna {
  private const val TAG = "TVHub.DLNA"
  private val http = OkHttpClient.Builder().connectTimeout(4, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()

  /** Device description URLs from tvhub.yaml (media_servers), for when SSDP finds nothing (multicast filtered). */
  private val knownDescriptions get() = home.tvhub.ha.Cfg.c.mediaServers

  suspend fun discover(): List<DlnaServer> = withContext(Dispatchers.IO) {
    val locations = (ssdp() + knownDescriptions).distinct()
    locations.mapNotNull { loc -> runCatching { describe(loc) }.onFailure { Log.w(TAG, "$loc: $it") }.getOrNull() }
      .distinctBy { it.controlUrl }
  }

  /** M-SEARCH for media servers; replies come back unicast, so no multicast lock is needed. */
  private fun ssdp(): List<String> {
    val found = mutableListOf<String>()
    runCatching {
      DatagramSocket().use { sock ->
        sock.soTimeout = 2500
        val msg = "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\n" +
          "ST: urn:schemas-upnp-org:device:MediaServer:1\r\n\r\n"
        val bytes = msg.toByteArray()
        sock.send(DatagramPacket(bytes, bytes.size, InetAddress.getByName("239.255.255.250"), 1900))
        val buf = ByteArray(4096)
        val end = System.currentTimeMillis() + 2500
        while (System.currentTimeMillis() < end) {
          val p = DatagramPacket(buf, buf.size)
          try {
            sock.receive(p)
          } catch (_: SocketTimeoutException) {
            break
          }
          String(p.data, 0, p.length).lineSequence()
            .firstOrNull { it.startsWith("location:", ignoreCase = true) }
            ?.substringAfter(':')?.trim()?.let(found::add)
        }
      }
    }.onFailure { Log.w(TAG, "ssdp: $it") }
    return found
  }

  private fun describe(location: String): DlnaServer? {
    val xml = http.newCall(Request.Builder().url(location).build()).execute().use { it.body?.string() } ?: return null
    val p = Xml.newPullParser().apply { setInput(xml.reader()) }
    var name: String? = null
    var inService = false
    var serviceType = ""
    var control: String? = null
    while (p.next() != XmlPullParser.END_DOCUMENT) {
      if (p.eventType == XmlPullParser.START_TAG) {
        when (p.name) {
          "friendlyName" -> if (name == null) name = p.nextText().trim()
          "service" -> { inService = true; serviceType = "" }
          "serviceType" -> if (inService) serviceType = p.nextText()
          "controlURL" -> if (inService && "ContentDirectory" in serviceType) control = p.nextText().trim()
        }
      } else if (p.eventType == XmlPullParser.END_TAG && p.name == "service") inService = false
    }
    val c = control ?: return null
    return DlnaServer(name ?: location, URL(URL(location), c).toString())
  }

  suspend fun browse(server: DlnaServer, objectId: String, start: Int, count: Int): DlnaPage = withContext(Dispatchers.IO) {
    val body = """<?xml version="1.0" encoding="utf-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body>
<u:Browse xmlns:u="urn:schemas-upnp-org:service:ContentDirectory:1"><ObjectID>${esc(objectId)}</ObjectID>
<BrowseFlag>BrowseDirectChildren</BrowseFlag><Filter>*</Filter><StartingIndex>$start</StartingIndex>
<RequestedCount>$count</RequestedCount><SortCriteria></SortCriteria></u:Browse></s:Body></s:Envelope>"""
    val req = Request.Builder().url(server.controlUrl)
      .header("SOAPACTION", "\"urn:schemas-upnp-org:service:ContentDirectory:1#Browse\"")
      .post(body.toRequestBody("text/xml; charset=\"utf-8\"".toMediaType()))
      .build()
    val soap = http.newCall(req).execute().use { r ->
      if (!r.isSuccessful) error("Browse HTTP ${r.code}")
      r.body?.string() ?: ""
    }
    var didl = ""
    var total = 0
    val p = Xml.newPullParser().apply { setInput(soap.reader()) }
    while (p.next() != XmlPullParser.END_DOCUMENT) {
      if (p.eventType == XmlPullParser.START_TAG) when (p.name.substringAfter(':')) {
        "Result" -> didl = p.nextText()
        "TotalMatches" -> total = p.nextText().trim().toIntOrNull() ?: 0
      }
    }
    DlnaPage(parseDidl(didl), total)
  }

  private fun parseDidl(didl: String): List<DlnaEntry> {
    if (didl.isBlank()) return emptyList()
    val out = mutableListOf<DlnaEntry>()
    val p = Xml.newPullParser().apply { setInput(didl.reader()) }
    var kind: String? = null
    var id = ""
    var count: Int? = null
    var title = ""
    var url: String? = null
    var mime: String? = null
    var size: Long? = null
    var duration: String? = null
    while (p.next() != XmlPullParser.END_DOCUMENT) {
      when (p.eventType) {
        XmlPullParser.START_TAG -> when (p.name) {
          "container", "item" -> {
            kind = p.name
            id = p.getAttributeValue(null, "id") ?: ""
            count = p.getAttributeValue(null, "childCount")?.toIntOrNull()
            title = ""; url = null; mime = null; size = null; duration = null
          }
          "dc:title" -> title = p.nextText()
          "res" -> if (url == null) {
            // First <res> is the original file; protocolInfo = "http-get:*:video/x-matroska:..."
            mime = p.getAttributeValue(null, "protocolInfo")?.split(':')?.getOrNull(2)
            size = p.getAttributeValue(null, "size")?.toLongOrNull()
            duration = p.getAttributeValue(null, "duration")
            url = p.nextText().trim()
          }
        }
        XmlPullParser.END_TAG -> if (p.name == kind) {
          val folder = kind == "container"
          // Only folders and videos: music and photos are skipped.
          if (folder || mime?.startsWith("video/") == true) {
            out += DlnaEntry(id, title, folder, count, url, mime, size, duration)
          }
          kind = null
        }
      }
    }
    return out
  }

  private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}

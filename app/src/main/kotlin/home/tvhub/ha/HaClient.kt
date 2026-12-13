package home.tvhub.ha

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/** One HA entity's current state. [attrs] is never mutated after creation. */
class HaEntity(val id: String, val state: String, val attrs: JSONObject) {
  val name: String get() = attrs.optString("friendly_name", id)
  val available: Boolean get() = state != "unavailable" && state != "unknown"
  val number: Double? get() = state.toDoubleOrNull()
  val unit: String get() = attrs.optString("unit_of_measurement", "")
}

data class ForecastDay(val day: Long, val condition: String, val high: Double?, val low: Double?)

enum class HaStatus { Off, Connecting, Connected, Offline, NoToken, AuthFailed }

/**
 * Home Assistant over its WebSocket API: one connection, live state updates for the entities
 * TV Hub shows (subscribe_entities), service calls. REST is used for the area lookup and history.
 * Tries each URL in turn (local first, then external) and reconnects with backoff.
 */
class HaClient(urls: List<String>, private val token: String) {
  companion object {
    private const val TAG = "TVHub.HA"
    private val JSON = "application/json".toMediaType()
  }

  private val urls = urls.map { it.trim().trimEnd('/') }.filter { it.isNotEmpty() }
  private val http = OkHttpClient.Builder()
    .connectTimeout(5, TimeUnit.SECONDS)
    .readTimeout(15, TimeUnit.SECONDS)
    .pingInterval(30, TimeUnit.SECONDS)
    .build()

  private val _status = MutableStateFlow(HaStatus.Off)
  val status: StateFlow<HaStatus> = _status.asStateFlow()

  private val _states = MutableStateFlow<Map<String, HaEntity>>(emptyMap())
  val states: StateFlow<Map<String, HaEntity>> = _states.asStateFlow()

  /** Room title -> entity ids (lights and covers) from HA areas, before filtering. */
  private val _roomEntities = MutableStateFlow<Map<String, List<String>>>(emptyMap())
  val roomEntities: StateFlow<Map<String, List<String>>> = _roomEntities.asStateFlow()

  /** Solar power since midnight: (epoch ms, W). */
  private val _solarHistory = MutableStateFlow<List<Pair<Long, Float>>>(emptyList())
  val solarHistory: StateFlow<List<Pair<Long, Float>>> = _solarHistory.asStateFlow()
  private val _houseHistory = MutableStateFlow<List<Pair<Long, Float>>>(emptyList())
  /** House consumption since midnight (W), for the energy page. */
  val houseHistory: StateFlow<List<Pair<Long, Float>>> = _houseHistory.asStateFlow()

  /** Latest camera snapshot per camera entity (downscaled), refreshed every 2 s while running. */
  private val _snapshots = MutableStateFlow<Map<String, Bitmap>>(emptyMap())
  val snapshots: StateFlow<Map<String, Bitmap>> = _snapshots.asStateFlow()

  /** Daily forecast from HA's weather entity, refreshed every 30 min. */
  private val _forecast = MutableStateFlow<List<ForecastDay>>(emptyList())
  val forecast: StateFlow<List<ForecastDay>> = _forecast.asStateFlow()

  /** Grid bought/sold per day, last 14 days (HA long-term statistics), refreshed every 30 min. */
  private val _meterDays = MutableStateFlow<List<MeterDay>>(emptyList())
  val meterDays: StateFlow<List<MeterDay>> = _meterDays.asStateFlow()
  private var meterStatsId = -1

  private var scope: CoroutineScope? = null
  private var ws: WebSocket? = null
  private var base: String? = null
  private var urlIndex = 0
  private var failures = 0
  private var nextId = 1
  private var subscribedIds: Set<String> = emptySet()
  /** Open requests on the main socket, by id. */
  private val calls = mutableMapOf<Int, CompletableDeferred<Any?>>()

  fun start() {
    if (scope != null) return
    if (token.isEmpty() || urls.isEmpty()) {
      _status.value = HaStatus.NoToken
      return
    }
    val s = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    scope = s
    connect()
    s.launch {
      while (isActive) {
        if (_status.value == HaStatus.Connected) refreshSnapshots()
        delay(2_000L)
      }
    }
    // Every 5 min: refresh the solar curve; every 15 min: re-read rooms (resubscribe if changed).
    s.launch {
      var tick = 0
      while (isActive) {
        delay(5 * 60_000L)
        tick++
        if (_status.value == HaStatus.Connected) {
          loadHistory()
          if (tick % 3 == 0) refreshRooms()
          if (tick % 6 == 0) { loadForecast(); loadMeterDays() }
        }
      }
    }
  }

  fun stop() {
    scope?.cancel()
    scope = null
    ws?.close(1000, "stopped")
    ws = null
    _status.value = HaStatus.Off
  }

  /** e.g. call("light", "toggle", "light.kitchen_light") */
  fun call(domain: String, service: String, entityId: String, data: JSONObject? = null) {
    val msg = JSONObject()
      .put("id", nextId++)
      .put("type", "call_service")
      .put("domain", domain)
      .put("service", service)
      .put("target", JSONObject().put("entity_id", entityId))
    if (data != null) msg.put("service_data", data)
    val sent = ws?.send(msg.toString()) ?: false
    Log.i(TAG, "call $domain.$service $entityId sent=$sent")
  }

  // --- connection -------------------------------------------------------------------------

  private fun connect() {
    val s = scope ?: return
    val url = urls[urlIndex % urls.size]
    _status.value = HaStatus.Connecting
    val wsUrl = url.replaceFirst("http", "ws") + "/api/websocket"
    Log.i(TAG, "connecting to ${hostOf(url)}")
    ws = http.newWebSocket(Request.Builder().url(wsUrl).build(), object : WebSocketListener() {
      override fun onMessage(webSocket: WebSocket, text: String) {
        s.launch { if (webSocket === ws) onMessage(url, text) }
      }

      override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
        s.launch { if (webSocket === ws) onDropped("failure at ${hostOf(url)}: $t") }
      }

      override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
        s.launch { if (webSocket === ws) onDropped("closed $code $reason") }
      }
    })
  }

  private fun onDropped(why: String) {
    Log.w(TAG, why)
    ws = null
    if (_status.value == HaStatus.AuthFailed) return
    // A working connection that dropped retries the same URL; a failed attempt tries the next one.
    if (_status.value != HaStatus.Connected) urlIndex++
    _status.value = HaStatus.Offline
    failures++
    val wait = listOf(2_000L, 5_000L, 10_000L, 30_000L)[(failures - 1).coerceIn(0, 3)]
    scope?.launch {
      delay(wait)
      connect()
    }
  }

  private suspend fun onMessage(url: String, text: String) {
    val msg = JSONObject(text)
    when (msg.optString("type")) {
      "auth_required" -> ws?.send(JSONObject().put("type", "auth").put("access_token", token).toString())
      "auth_invalid" -> {
        Log.e(TAG, "auth_invalid: check ha.token")
        _status.value = HaStatus.AuthFailed
        ws?.close(1000, "auth failed")
      }
      "auth_ok" -> {
        Log.i(TAG, "connected to ${hostOf(url)} (HA ${msg.optString("ha_version")})")
        base = url
        failures = 0
        _status.value = HaStatus.Connected
        refreshRooms(force = true)
        loadHistory()
        loadForecast()
        loadMeterDays()
      }
      "event" -> applyCompressed(msg.getJSONObject("event"))
      "result" -> when {
        calls.containsKey(msg.optInt("id")) ->
          calls.remove(msg.optInt("id"))?.complete(if (msg.optBoolean("success", true)) msg.opt("result") else null)
        !msg.optBoolean("success", true) -> Log.w(TAG, "request ${msg.optInt("id")} failed: ${msg.opt("error")}")
        msg.optInt("id") == meterStatsId -> parseMeterDays(msg.optJSONObject("result"))
      }
    }
  }

  private fun subscribe(ids: Set<String>) {
    subscribedIds = ids
    val msg = JSONObject()
      .put("id", nextId++)
      .put("type", "subscribe_entities")
      .put("entity_ids", JSONArray(ids.toList()))
    ws?.send(msg.toString())
  }

  /** subscribe_entities sends compressed states: a = added, c = changed (+/-), r = removed. */
  private fun applyCompressed(ev: JSONObject) {
    val map = _states.value.toMutableMap()
    ev.optJSONObject("a")?.let { a ->
      for (id in a.keys()) {
        val e = a.getJSONObject(id)
        map[id] = HaEntity(id, e.optString("s"), e.optJSONObject("a") ?: JSONObject())
      }
    }
    ev.optJSONObject("c")?.let { c ->
      for (id in c.keys()) {
        val old = map[id] ?: continue
        val diff = c.getJSONObject(id)
        var state = old.state
        val attrs = JSONObject(old.attrs.toString())
        diff.optJSONObject("+")?.let { plus ->
          if (plus.has("s")) state = plus.optString("s")
          plus.optJSONObject("a")?.let { pa -> for (k in pa.keys()) attrs.put(k, pa.get(k)) }
        }
        diff.optJSONObject("-")?.optJSONArray("a")?.let { gone -> for (i in 0 until gone.length()) attrs.remove(gone.getString(i)) }
        map[id] = HaEntity(id, state, attrs)
      }
    }
    ev.optJSONArray("r")?.let { r -> for (i in 0 until r.length()) map.remove(r.getString(i)) }
    _states.value = map
  }

  // --- REST: rooms and history ------------------------------------------------------------

  /** Asks HA which lights and covers are in each room's areas, then (re)subscribes. */
  private suspend fun refreshRooms(force: Boolean = false) {
    val parts = HaConfig.rooms.mapIndexed { i, room ->
      val areas = room.areas.joinToString(" + ") { "area_entities('$it')" }
      "\"$i\": {{ ($areas) | select('match', '^(light|cover)[.]') | list | tojson }}"
    }
    val template = "{" + parts.joinToString(", ") + "}"
    val body = rest("/api/template", JSONObject().put("template", template).toString()) ?: return
    val json = runCatching { JSONObject(body) }.getOrElse {
      Log.w(TAG, "room template: bad JSON: $it")
      return
    }
    val rooms = HaConfig.rooms.mapIndexed { i, room ->
      val arr = json.optJSONArray(i.toString()) ?: JSONArray()
      room.title to (0 until arr.length()).map { arr.getString(it) }
    }.toMap()
    _roomEntities.value = rooms
    val ids = (HaConfig.fixed + rooms.values.flatten()).toSet()
    if (force || ids != subscribedIds) subscribe(ids)
  }

  private suspend fun loadHistory() {
    if (HaConfig.SOLAR_POWER.isBlank() && HaConfig.HOUSE_POWER.isBlank()) return
    val midnight = Calendar.getInstance().apply {
      set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.time
    val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(midnight)
    val path = "/api/history/period/${java.net.URLEncoder.encode(iso, "UTF-8")}" +
      "?filter_entity_id=${listOf(HaConfig.SOLAR_POWER, HaConfig.HOUSE_POWER).filter { it.isNotBlank() }.joinToString(",")}&minimal_response&no_attributes"
    val body = rest(path, null) ?: return
    val parse = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
    // One series per entity; with minimal_response only the first point carries entity_id.
    val all = runCatching {
      val arr = JSONArray(body)
      (0 until arr.length()).associate { j ->
        val series = arr.getJSONArray(j)
        val id = series.optJSONObject(0)?.optString("entity_id").orEmpty()
        val unitKw = series.optJSONObject(0)?.optJSONObject("attributes")?.optString("unit_of_measurement") == "kW"
        id to (0 until series.length()).mapNotNull { i ->
          val p = series.getJSONObject(i)
          val w = p.optString("state").toFloatOrNull() ?: return@mapNotNull null
          val t = parse.parse(p.optString("last_changed").take(19))?.time ?: return@mapNotNull null
          t to if (unitKw) w * 1000f else w
        }
      }
    }.getOrElse {
      Log.w(TAG, "history: $it")
      emptyMap()
    }
    _solarHistory.value = all[HaConfig.SOLAR_POWER].orEmpty()
    _houseHistory.value = all[HaConfig.HOUSE_POWER].orEmpty()
  }

  /** Daily change of the grid import/export statistics, over the WebSocket (no REST endpoint). */
  private fun loadMeterDays() {
    if (Meter.STAT_IN.isBlank() && Meter.STAT_OUT.isBlank()) return
    val start = Calendar.getInstance().apply {
      add(Calendar.DAY_OF_YEAR, -13)
      set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.time
    meterStatsId = nextId++
    val msg = JSONObject()
      .put("id", meterStatsId)
      .put("type", "recorder/statistics_during_period")
      .put("start_time", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(start))
      .put("period", "day")
      .put("statistic_ids", JSONArray(listOf(Meter.STAT_IN, Meter.STAT_OUT).filter { it.isNotBlank() }))
      .put("types", JSONArray(listOf("change")))
    ws?.send(msg.toString())
  }

  private fun parseMeterDays(result: JSONObject?) {
    if (result == null) return
    fun series(id: String): Map<Long, Double> {
      val arr = result.optJSONArray(id) ?: return emptyMap()
      return (0 until arr.length()).associate { i ->
        val r = arr.getJSONObject(i)
        r.optLong("start") to r.optDouble("change", 0.0).let { if (it.isNaN()) 0.0 else it }
      }
    }
    val bought = series(Meter.STAT_IN)
    val sold = series(Meter.STAT_OUT)
    _meterDays.value = (bought.keys + sold.keys).sorted().map { MeterDay(it, bought[it] ?: 0.0, sold[it] ?: 0.0) }
  }

  /** weather.get_forecasts only reads; ?return_response gives the data back. */
  private suspend fun loadForecast() {
    if (HaConfig.WEATHER.isBlank()) return
    val body = rest(
      "/api/services/weather/get_forecasts?return_response",
      JSONObject().put("entity_id", HaConfig.WEATHER).put("type", "daily").toString(),
    ) ?: return
    val days = runCatching {
      val arr = JSONObject(body).getJSONObject("service_response").getJSONObject(HaConfig.WEATHER).getJSONArray("forecast")
      val parse = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)
      (0 until arr.length()).map { i ->
        val f = arr.getJSONObject(i)
        ForecastDay(
          day = parse.parse(f.getString("datetime"))?.time ?: 0L,
          condition = f.optString("condition"),
          high = f.optDouble("temperature").takeUnless { it.isNaN() },
          low = f.optDouble("templow").takeUnless { it.isNaN() },
        )
      }
    }.getOrElse {
      Log.w(TAG, "forecast: $it")
      return
    }
    _forecast.value = days
  }

  private suspend fun refreshSnapshots() {
    val map = _snapshots.value.toMutableMap()
    for (cam in HaConfig.cameras) {
      val st = _states.value[cam.entityId]
      if (st != null && !st.available) {
        map.remove(cam.entityId)
        continue
      }
      val bytes = restBytes("/api/camera_proxy/${cam.entityId}") ?: continue
      val bmp = withContext(Dispatchers.Default) {
        // Tiles are ~370 px wide: decode at 1/4 size to keep memory and CPU low.
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = 4 })
      } ?: continue
      map[cam.entityId] = bmp
    }
    _snapshots.value = map
  }

  private suspend fun restBytes(path: String): ByteArray? {
    val url = base ?: return null
    return withContext(Dispatchers.IO) {
      val req = Request.Builder().url(url + path).header("Authorization", "Bearer $token").build()
      runCatching { http.newCall(req).execute().use { r -> if (r.isSuccessful) r.body?.bytes() else null } }.getOrNull()
    }
  }

  /**
   * Asks HA for an HLS stream of a camera (fallback when RTSP fails). Returns an absolute URL
   * (HA puts a temporary access token in the path), or null.
   */
  /** One request on the connected socket; null if offline, refused or no answer in 15 s. */
  private suspend fun call(type: String): Any? {
    val socket = ws ?: return null
    if (_status.value != HaStatus.Connected) return null
    val id = nextId++
    val d = CompletableDeferred<Any?>()
    calls[id] = d
    socket.send(JSONObject().put("id", id).put("type", type).toString())
    return try {
      withTimeoutOrNull(15_000L) { d.await() }
    } finally {
      calls.remove(id)
    }
  }

  /**
   * Rooms from HA's floors and areas, for a tvhub.yaml without rooms. Floors map by level:
   * below 0 = cellar, then ground, top and attic (higher floors join the attic). An area named
   * like a staircase becomes the stairwell over all floors. Areas without lights or shutters are
   * left out. Per floor the hallway comes first and the kitchen last. Null when HA can't be asked.
   */
  suspend fun roomsFromAreas(skip: Set<String>): List<RoomSpec>? {
    val floors = call("config/floor_registry/list") as? JSONArray ?: return null
    val areas = call("config/area_registry/list") as? JSONArray ?: return null
    data class F(val id: String, val name: String, val level: Int)
    val fl = (0 until floors.length()).map { floors.getJSONObject(it) }.map { o ->
      val name = o.optString("name")
      F(o.getString("floor_id"), name, if (o.isNull("level")) guessLevel(name) else o.getInt("level"))
    }
    val above = fl.filter { it.level >= 0 }.map { it.level }.distinct().sorted()
    val slot = fl.associate { f ->
      f.id to when {
        f.level < 0 -> Floor.Cellar
        else -> listOf(Floor.Ground, Floor.Top, Floor.Attic)[above.indexOf(f.level).coerceAtMost(2)]
      }
    }
    val list = (0 until areas.length()).map { areas.getJSONObject(it) }
      .filter { !it.isNull("floor_id") && it.optString("floor_id") in slot && it.getString("area_id") !in skip }
    if (list.isEmpty()) return emptyList()

    // What each area holds, in one template call.
    fun sel(id: String, f: String) = "area_entities('$id') | $f | list"
    val parts = list.map { a ->
      val id = a.getString("area_id").replace("'", "")
      val bs = "select('match', '^binary_sensor[.]')"
      "\"$id\": {\"lc\": {{ ${sel(id, "select('match', '^(light|cover)[.]')")} | count }}, " +
        "\"cl\": {{ (${sel(id, "select('match', '^climate[.]')")} + ['']) | first | tojson }}, " +
        "\"w\": {{ (${sel(id, "$bs | select('is_state_attr', 'device_class', 'window')")} + ${sel(id, "$bs | select('is_state_attr', 'device_class', 'door')")}) | tojson }}}"
    }
    val body = rest("/api/template", JSONObject().put("template", "{" + parts.joinToString(", ") + "}").toString()) ?: return null
    val info = runCatching { JSONObject(body) }.getOrElse {
      Log.w(TAG, "area template: bad JSON: $it")
      return null
    }
    val stairs = Regex("stair|treppe|escalier|trap", RegexOption.IGNORE_CASE)
    val hall = Regex("hall|flur|diele|entr|corridor|foyer|gang", RegexOption.IGNORE_CASE)
    val kitchen = Regex("kitchen|k(ü|ue)che|cuisine|keuken|cucina|cocina", RegexOption.IGNORE_CASE)
    fun like(r: Regex, id: String, name: String) = r.containsMatchIn(id) || r.containsMatchIn(name)
    val used = slot.values.toSet()
    val rooms = list.mapNotNull { a ->
      val id = a.getString("area_id")
      val name = a.optString("name").ifEmpty { id }
      val i = info.optJSONObject(id.replace("'", "")) ?: JSONObject()
      val temp = a.optString("temperature_entity_id").takeIf { !a.isNull("temperature_entity_id") && it.isNotEmpty() }
      val climate = i.optString("cl").ifEmpty { null }
      // A room needs lights or shutters; staircase areas only add to the stairwell.
      if (i.optInt("lc") == 0 && !(like(stairs, id, name) && (temp != null || climate != null))) return@mapNotNull null
      val w = i.optJSONArray("w")
      val windows = if (w == null) emptyList() else (0 until w.length()).map { w.getString(it) }
      val key = if (like(kitchen, id, name)) "kitchen" else id
      RoomSpec(key = key, title = name, floor = slot.getValue(a.getString("floor_id")), areas = listOf(id), temp = temp, climate = climate, windows = windows)
    }
      // Hallway first (the fuse box hangs there), kitchen last (counter against the right wall).
      .sortedBy { r -> if (like(hall, r.areas.first(), r.title)) 0 else if (r.key == "kitchen") 2 else 1 }
    // All staircase areas become one stairwell over the floors below the attic.
    val (st, others) = rooms.partition { stairs.containsMatchIn(it.key) || stairs.containsMatchIn(it.title) }
    if (st.isEmpty()) return others
    val top = if (Floor.Top in used) Floor.Top else Floor.Ground
    val bottom = if (Floor.Cellar in used) Floor.Cellar else Floor.Ground
    val well = RoomSpec(
      key = "stairs", title = st.first().title, floor = top, toFloor = bottom.takeIf { it != top },
      areas = st.flatMap { it.areas }, temp = st.firstNotNullOfOrNull { it.temp }, climate = st.firstNotNullOfOrNull { it.climate },
      windows = st.flatMap { it.windows },
    )
    return listOf(well) + others
  }

  private fun guessLevel(name: String): Int {
    val n = name.lowercase()
    return when {
      listOf("cellar", "basement", "keller", "sous-sol", "kelder").any { it in n } -> -1
      listOf("ground", "erdgeschoss", "rez", "begane", "eg").any { it in n } -> 0
      listOf("attic", "dach", "loft", "zolder", "grenier").any { it in n } -> 3
      else -> 1
    }
  }

  suspend fun cameraHlsUrl(entityId: String): String? {
    // Works without start(): tries the connected URL first, then each configured URL.
    for (url in (listOfNotNull(base) + urls).distinct()) {
      hlsVia(url, entityId)?.let { return it }
    }
    return null
  }

  private suspend fun hlsVia(url: String, entityId: String): String? {
    if (token.isEmpty()) return null
    val result = CompletableDeferred<String?>()
    val socket = http.newWebSocket(
      Request.Builder().url(url.replaceFirst("http", "ws") + "/api/websocket").build(),
      object : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, text: String) {
          val m = JSONObject(text)
          when (m.optString("type")) {
            "auth_required" -> webSocket.send(JSONObject().put("type", "auth").put("access_token", token).toString())
            "auth_ok" -> webSocket.send(
              JSONObject().put("id", 1).put("type", "camera/stream").put("entity_id", entityId).put("format", "hls").toString()
            )
            "auth_invalid" -> result.complete(null)
            "result" -> result.complete(
              m.optJSONObject("result")?.optString("url")?.takeIf { m.optBoolean("success") && it.isNotEmpty() }?.let { url + it }
            )
          }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
          result.complete(null)
        }
      },
    )
    return try {
      withTimeoutOrNull(15_000L) { result.await() }
    } finally {
      socket.close(1000, null)
    }
  }

  /** GET a file or API path on the connected HA (e.g. /local/tvhub.yaml); null if missing or offline. */
  suspend fun getText(path: String): String? = rest(path, null)

  private suspend fun rest(path: String, postBody: String?): String? {
    val url = base ?: return null
    return withContext(Dispatchers.IO) {
      val req = Request.Builder()
        .url(url + path)
        .header("Authorization", "Bearer $token")
        .apply { if (postBody != null) post(postBody.toRequestBody(JSON)) }
        .build()
      runCatching {
        http.newCall(req).execute().use { r ->
          if (!r.isSuccessful) {
            Log.w(TAG, "REST ${path.substringBefore('?')}: HTTP ${r.code}")
            null
          } else r.body?.string()
        }
      }.getOrElse {
        Log.w(TAG, "REST ${path.substringBefore('?')}: $it")
        null
      }
    }
  }

  private fun hostOf(url: String) = url.substringAfter("://").substringBefore('/')
}

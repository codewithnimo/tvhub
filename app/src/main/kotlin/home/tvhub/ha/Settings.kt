package home.tvhub.ha

import android.content.Context
import android.util.Log
import home.tvhub.BuildConfig
import org.json.JSONObject

/**
 * What's entered on the TV's setup page, kept in the app's private storage (removed with
 * `adb uninstall home.tvhub`). Builds made with HA settings in local.properties use those until
 * something is entered on the TV.
 */
class Settings(context: Context) {
  private val p = context.applicationContext.getSharedPreferences("tvhub", Context.MODE_PRIVATE)

  val haUrl: String get() = p.getString(URL, null) ?: BuildConfig.HA_URL
  val haUrlFallback: String get() = p.getString(URL_FALLBACK, null) ?: BuildConfig.HA_URL_FALLBACK
  val token: String get() = p.getString(TOKEN, null) ?: BuildConfig.HA_TOKEN
  val urls: List<String> get() = listOf(haUrl, haUrlFallback).filter { it.isNotBlank() }
  val hasConnection: Boolean get() = haUrl.isNotBlank() && token.isNotBlank()

  /** Camera entity -> stream URL (RTSP, contains passwords). */
  val streams: Map<String, String>
    get() = (p.getString(STREAMS, null) ?: BuildConfig.CAM_RTSP).let { json ->
      runCatching { JSONObject(json).let { o -> o.keys().asSequence().associateWith { o.getString(it) } } }.getOrDefault(emptyMap())
    }

  /** Config pasted on the setup page; when set, it wins over tvhub.yaml in Home Assistant. */
  val pastedConfig: String? get() = p.getString(PASTED, null)?.takeIf { it.isNotBlank() }

  /** Last valid tvhub.yaml read from Home Assistant, used at start until HA answers. */
  var cachedConfig: String?
    get() = p.getString(CACHED, null)
    set(v) { p.edit().putString(CACHED, v).apply() }

  /** Rooms last read from HA's floors and areas (JSON), used at start until HA answers. */
  var haRooms: String?
    get() = p.getString(HA_ROOMS, null)
    set(v) { p.edit().putString(HA_ROOMS, v).apply() }

  /**
   * Saves what came from the setup page. Blank token/streams keep the current ones; the config
   * text replaces the pasted config (blank = use tvhub.yaml from Home Assistant).
   */
  fun save(url: String, fallback: String, token: String, streams: Map<String, String>?, config: String) {
    p.edit().apply {
      putString(URL, url.trim().trimEnd('/'))
      putString(URL_FALLBACK, fallback.trim().trimEnd('/'))
      if (token.isNotBlank()) putString(TOKEN, token.trim())
      if (streams != null) putString(STREAMS, JSONObject(streams).toString())
      putString(PASTED, config)
    }.commit()
    Log.i("TVHub", "settings saved from the setup page")
  }

  private companion object {
    const val URL = "ha_url"
    const val URL_FALLBACK = "ha_url_fallback"
    const val TOKEN = "ha_token"
    const val STREAMS = "camera_streams"
    const val PASTED = "config_pasted"
    const val CACHED = "config_cached"
    const val HA_ROOMS = "rooms_from_ha"
  }
}

/** The configuration in use. Set at start (and after a change, when the screen is rebuilt). */
object Cfg {
  @Volatile
  var c: TvHubConfig = TvHubConfig()
    private set
  var source: String = "none"
    private set
  /** Why the config couldn't be used, shown on the setup screen. */
  var error: String? = null

  val loaded: Boolean get() = source != "none" && error == null

  fun load(s: Settings) {
    val pasted = s.pastedConfig
    val (text, src) = when {
      pasted != null -> pasted to "pasted on the setup page"
      s.cachedConfig != null -> s.cachedConfig to "tvhub.yaml in Home Assistant"
      else -> null to "none"
    }
    source = src
    if (text == null) {
      c = TvHubConfig(); error = null
      return
    }
    try {
      c = TvHubConfig.parse(text)
      if (c.roomsFromHa) s.haRooms?.let(RoomSpec::listFromJson)?.let { c = c.withRooms(it) }
      error = null
    } catch (e: ConfigError) {
      c = TvHubConfig(); error = e.message
    }
  }
}

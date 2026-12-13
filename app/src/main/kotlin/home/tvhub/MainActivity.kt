package home.tvhub

import android.media.tv.TvInputManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.lifecycleScope
import home.tvhub.ha.Cfg
import home.tvhub.ha.ConfigError
import home.tvhub.ha.TvHubConfig
import home.tvhub.ha.Settings as HubSettings
import kotlinx.coroutines.launch
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import android.content.Intent
import androidx.compose.ui.graphics.asImageBitmap
import home.tvhub.ha.HaClient
import home.tvhub.ha.Evcc
import android.util.Log
import android.widget.Toast
import androidx.lifecycle.Lifecycle
import home.tvhub.ha.HaStatus
import org.json.JSONObject
import home.tvhub.ha.HaConfig
import home.tvhub.ha.MeterView
import home.tvhub.ha.HaViews
import home.tvhub.ha.HomeViews
import home.tvhub.ha.HouseViews
import home.tvhub.ha.RoomItem

class MainActivity : ComponentActivity() {
  private var tiles by mutableStateOf<List<Tile>>(emptyList())

  // Set up in onCreate from the setup page's settings and the loaded tvhub.yaml.
  private lateinit var settings: HubSettings
  private lateinit var ha: HaClient
  private lateinit var evcc: Evcc

  /** Setup screen: open until HA and a config are set, later with the ☰ menu key. */
  private var setupOpen by mutableStateOf(false)
  private var pending by mutableStateOf<SetupServer.Received?>(null)
  private var configNote by mutableStateOf<String?>(null)

  // HDMI-CEC devices come and go (e.g. when switched on); refresh the row when they do.
  private val inputCallback = object : TvInputManager.TvInputCallback() {
    override fun onInputAdded(inputId: String) = refresh()
    override fun onInputRemoved(inputId: String) = refresh()
    override fun onInputUpdated(inputId: String) = refresh()
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    settings = HubSettings(this)
    Cfg.load(settings)
    HaConfig.streams = settings.streams
    ha = HaClient(settings.urls, settings.token)
    evcc = Evcc(HubConfig.EVCC_URL)
    setupOpen = !settings.hasConnection || !Cfg.loaded
    val example = runCatching { assets.open("tvhub.example.yaml").bufferedReader().readText() }.getOrDefault("")
    val reduceMotion = Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    setContent {
      val status by ha.status.collectAsState()
      val states by ha.states.collectAsState()
      val roomEntities by ha.roomEntities.collectAsState()
      val history by ha.solarHistory.collectAsState()
      val houseHistory by ha.houseHistory.collectAsState()
      val snapshots by ha.snapshots.collectAsState()
      val forecast by ha.forecast.collectAsState()
      val evccView by evcc.view.collectAsState()
      val meterDays by ha.meterDays.collectAsState()
      Night.on = states[HaConfig.SUN]?.state == "below_horizon"
      val ui = remember(status, states, roomEntities, history, houseHistory, snapshots, forecast, evccView, meterDays) {
        val cams = HaConfig.cameras.map { c ->
          CamTile(c.title, c.entityId, snapshots[c.entityId]?.asImageBitmap(), states[c.entityId]?.available ?: true)
        }
        val rooms = HaViews.rooms(roomEntities, states)
        val house = HouseViews.rooms(rooms, states)
        HaUi(
          status, HaViews.solar(states), history, houseHistory, HaViews.car(states), rooms, cams,
          HomeViews.weather(states, forecast), HomeViews.appliances(states),
          house, HouseViews.heating(house, states), HouseViews.bins(states), HouseViews.car(states), HouseViews.energy(states),
          evccView, MeterView.of(states), meterDays,
        )
      }
      // tvhub.yaml from Home Assistant's www folder, read each time HA connects (unless one is pasted).
      LaunchedEffect(status) { if (status == HaStatus.Connected) { fetchConfig(force = false); fetchRooms() } }
      if (setupOpen) {
        DisposableEffect(Unit) {
          val server = SetupServer(settings, example) { pending = it }
          server.start()
          onDispose { server.stop() }
        }
        val canClose = settings.hasConnection && Cfg.loaded
        BackHandler(enabled = canClose && pending == null) { setupOpen = false }
        SetupScreen(
          SetupInfo(settings.haUrl, settings.token.isNotBlank(), status, HaConfig.streams.size, configNote),
          pending,
          onApply = { pending?.let { apply(it) } },
          onIgnore = { pending = null },
          onReload = { fetchConfig(force = true) },
          onClose = if (canClose) ({ setupOpen = false }) else null,
        )
        return@setContent
      }
      HomeScreen(
        tiles, ui, reduceMotion,
        onOpen = ::openTile,
        onRoomItem = ::press,
        onCamera = { startActivity(Intent(this, CameraActivity::class.java).putExtra(CameraActivity.EXTRA_ENTITY, it.entityId)) },
        onCall = { domain, service, id, data -> ha.call(domain, service, id, data) },
      )
    }
    // This is a home screen: Back stays here instead of closing it.
    onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
      override fun handleOnBackPressed() = Unit
    })
    getSystemService(TvInputManager::class.java)?.registerCallback(inputCallback, Handler(Looper.getMainLooper()))
  }

  // Home Assistant only while TV Hub is visible.
  override fun onStart() {
    super.onStart()
    ha.start()
    evcc.start()
  }

  override fun onStop() {
    ha.stop()
    evcc.stop()
    super.onStop()
  }

  override fun onResume() {
    super.onResume()
    refresh()
  }

  override fun onDestroy() {
    getSystemService(TvInputManager::class.java)?.unregisterCallback(inputCallback)
    super.onDestroy()
  }

  /** OK on a room chip: lights toggle; blinds cycle open -> stop -> close. */
  private val handler = Handler(Looper.getMainLooper())

  /**
   * Inputs with a CEC wake (Apple TV): ask the device via HA to announce itself as active source.
   * Fire OS then opens the input in its own player (full picture, Fire remote works, Home comes
   * back to TV Hub). Awake -> "menu" key; asleep -> turn_on, then "menu" once awake.
   * If Fire OS hasn't switched in time (6 s, 11 s when waking), falls back to TV Hub's HDMI view.
   */
  private fun openTile(tile: Tile) {
    val wake = (tile as? InputTile)?.wake
    if (wake == null || ha.status.value != HaStatus.Connected) {
      Launchables.open(this, tile)
      return
    }
    val asleep = setOf("off", "standby", "unavailable")
    val menu = { ha.call("remote", "send_command", wake.remote, JSONObject().put("command", "menu")) }
    var fallbackMs = 6_000L
    if (ha.states.value[wake.player]?.state.let { it == null || it in asleep }) {
      // Woken over the network, the Apple TV doesn't announce itself on HDMI (tested 2026-12-12);
      // the "menu" key does, once it is awake. So: wake, wait until HA reports it awake, then menu.
      ha.call("remote", "turn_on", wake.remote)
      val started = SystemClock.elapsedRealtime()
      fun waitAwake() {
        val st = ha.states.value[wake.player]?.state
        val waited = SystemClock.elapsedRealtime() - started
        if ((st != null && st !in asleep) || waited >= 5_000L) {
          Log.i("TVHub", "${tile.label}: state=$st after ${waited} ms, sending menu")
          menu()
        } else handler.postDelayed(::waitAwake, 500L)
      }
      handler.removeCallbacksAndMessages(null)
      handler.postDelayed(::waitAwake, 1_000L)
      fallbackMs = 11_000L
    } else {
      handler.removeCallbacksAndMessages(null)
      menu()
    }
    Toast.makeText(this, "Switching to ${tile.label}…", Toast.LENGTH_SHORT).show()
    handler.postDelayed({
      if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
        Log.i("TVHub", "${tile.label}: Fire OS didn't switch, using TV Hub's HDMI view")
        Launchables.openInput(this, tile.inputId)
      }
    }, fallbackMs)
  }

  private fun press(item: RoomItem) {
    if (item.offline) {
      Toast.makeText(this, "${item.entity.name} is offline in Home Assistant", Toast.LENGTH_SHORT).show()
      return
    }
    val id = item.entity.id
    if (item.isLight) {
      ha.call("light", "toggle", id)
      return
    }
    when (item.entity.state) {
      "opening", "closing" -> ha.call("cover", "stop_cover", id)
      "closed" -> ha.call("cover", "open_cover", id)
      else -> ha.call("cover", "close_cover", id)
    }
  }

  /** Settings confirmed on the TV: save, then rebuild the screen with the new connection and config. */
  private fun apply(r: SetupServer.Received) {
    pending = null
    if (r.config.isNotBlank()) {
      try {
        TvHubConfig.parse(r.config)
      } catch (e: ConfigError) {
        configNote = "Pasted config not used: ${e.message}"
        return
      }
    }
    settings.save(r.url, r.fallback, r.token, r.streams, r.config)
    if (r.config.isBlank()) settings.cachedConfig = null
    recreate()
  }

  /** Reads tvhub.yaml from HA; a changed, valid file is kept and the screen rebuilt with it. */
  private fun fetchConfig(force: Boolean) {
    if (settings.pastedConfig != null) {
      if (force) recreate()
      return
    }
    lifecycleScope.launch {
      val text = ha.getText("/local/tvhub.yaml")
      if (text == null) {
        configNote = "No tvhub.yaml found in Home Assistant's www folder (/local/tvhub.yaml)"
        return@launch
      }
      if (text == settings.cachedConfig && !force) return@launch
      try {
        TvHubConfig.parse(text)
      } catch (e: ConfigError) {
        configNote = "tvhub.yaml in Home Assistant not used: ${e.message}"
        Log.w("TVHub", "tvhub.yaml: ${e.message}")
        return@launch
      }
      settings.cachedConfig = text
      Log.i("TVHub", "tvhub.yaml loaded from Home Assistant")
      recreate()
    }
  }

  /** For a config without rooms: reads them from HA's floors and areas; rebuilds the screen when they changed. */
  private fun fetchRooms() {
    if (!Cfg.c.roomsFromHa || Cfg.error != null) return
    lifecycleScope.launch {
      val specs = ha.roomsFromAreas(Cfg.c.skipAreas) ?: return@launch
      if (specs.isEmpty()) {
        configNote = "No rooms: add floors to your Home Assistant areas, or list rooms in tvhub.yaml"
        return@launch
      }
      val json = home.tvhub.ha.RoomSpec.listToJson(specs)
      if (json == settings.haRooms) return@launch
      settings.haRooms = json
      Log.i("TVHub", "${specs.size} rooms read from Home Assistant's floors and areas")
      recreate()
    }
  }

  override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
    if (keyCode == KeyEvent.KEYCODE_MENU && !setupOpen) {
      setupOpen = true
      return true
    }
    return super.onKeyDown(keyCode, event)
  }

  private fun refresh() {
    tiles = Launchables.load(this)
  }
}

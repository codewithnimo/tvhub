package home.tvhub.ha

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** The wallbox as evcc sees it: which car is connected, mode, session. */
data class EvccView(
  val connected: Boolean,
  val charging: Boolean,
  /** evcc vehicle name from evcc.yaml, e.g. "my_car"; null for an unknown (guest) car. */
  val vehicleName: String?,
  val vehicleTitle: String?,
  val mode: String?,
  val chargeKw: Double?,
  val sessionKwh: Double?,
  /** Battery %, only when evcc can read it (not for a car without its own connection). */
  val socPct: Double?,
) {
  /** The second car from tvhub.yaml (second_car: evcc_vehicle) is on the wallbox. */
  val isSecondCar get() = connected && !vehicleName.isNullOrEmpty() && vehicleName == Cfg.c.secondCar?.evccVehicle
  val isMainCar get() = connected && !vehicleName.isNullOrEmpty() && vehicleName == Cfg.c.car.evccVehicle

  /** Name to show, from tvhub.yaml. */
  val carLabel: String
    get() = when {
      isSecondCar -> Cfg.c.secondCar!!.name
      isMainCar -> Cfg.c.car.shortName
      vehicleName.isNullOrEmpty() -> "Guest car"
      else -> vehicleTitle?.lowercase()?.split(' ')?.joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } } ?: vehicleName
    }

  val modeLabel: String?
    get() = when (mode) {
      "off" -> "Off"
      "now" -> "Fast"
      "minpv" -> "Min + solar"
      "pv" -> "Solar"
      "smart" -> "Smart"
      null, "" -> null
      else -> mode.replaceFirstChar { it.uppercase() }
    }
}

/**
 * Reads evcc's local status API (no login on the home network) every 10 s while TV Hub is in
 * front. Read-only: TV Hub never changes evcc settings.
 */
class Evcc(private val url: String) {
  companion object {
    private const val TAG = "TVHub.evcc"
  }

  private val http = OkHttpClient.Builder()
    .connectTimeout(4, TimeUnit.SECONDS)
    .readTimeout(8, TimeUnit.SECONDS)
    .build()
  private val _view = MutableStateFlow<EvccView?>(null)
  val view: StateFlow<EvccView?> = _view
  private var scope: CoroutineScope? = null

  fun start() {
    if (scope != null || url.isBlank()) return
    val s = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    scope = s
    s.launch {
      var fails = 0
      while (isActive) {
        val v = runCatching { fetch() }.onFailure { if (fails++ == 0) Log.w(TAG, "evcc not reachable: ${it.message}") }.getOrNull()
        if (v != null) fails = 0
        // Keep the last value through a short outage; drop it after ~1 min without answers.
        if (v != null || fails >= 6) _view.value = v
        delay(10_000)
      }
    }
  }

  fun stop() {
    scope?.cancel()
    scope = null
  }

  private fun fetch(): EvccView? {
    http.newCall(Request.Builder().url("$url/api/state").build()).execute().use { r ->
      if (!r.isSuccessful) return null
      val root = JSONObject(r.body!!.string())
      val st = root.optJSONObject("result") ?: root
      val lp = st.optJSONArray("loadpoints")?.optJSONObject(0) ?: return null
      fun num(k: String) = lp.optDouble(k).takeUnless { it.isNaN() }
      fun str(k: String) = lp.optString(k).takeIf { it.isNotEmpty() && !lp.isNull(k) }
      val soc = num("vehicleSoc")
      return EvccView(
        connected = lp.optBoolean("connected"),
        charging = lp.optBoolean("charging"),
        vehicleName = str("vehicleName"),
        vehicleTitle = str("vehicleTitle"),
        mode = str("mode"),
        chargeKw = num("chargePower")?.div(1000),
        sessionKwh = num("sessionEnergy")?.div(1000),
        socPct = soc?.takeIf { it > 0 },
      )
    }
  }
}

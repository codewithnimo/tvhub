package home.tvhub.ha

import kotlin.math.max
import kotlin.math.roundToInt

/** Plain display data for the cards, computed from HA states. Null = not available. */

data class SolarView(
  val solarKw: Double?,
  val todayKwh: Double?,
  val batteryPct: Double?,
  /** + = discharging, - = charging (assumed sign of battery_charge_power_negated). */
  val batteryKw: Double?,
  val houseKw: Double?,
  val carKw: Double?,
  /** + = buying from the grid, - = selling. */
  val gridKw: Double?,
  val wallbox: WallboxView,
)

/** The wallbox, whichever car is plugged in. */
data class WallboxView(val status: CarStatus, val statusText: String?, val kw: Double?, val amps: Double?)

data class CarView(
  val batteryPct: Double?,
  val rangeKm: Double?,
  val targetPct: Double?,
  /** From the car itself (its HA integration); null when it isn't charging. */
  val minutesToTarget: Int?,
  /** False while the car's integration reports unavailable. */
  val carOnline: Boolean,
)

enum class CarStatus { Charging, PluggedIn, NotPlugged, Error, Unknown }

data class RoomItem(val entity: HaEntity) {
  val isLight get() = entity.id.startsWith("light.")
  val on get() = entity.state == "on"
  val offline get() = !entity.available
  val position: Int? get() = if (entity.attrs.has("current_position") && !entity.attrs.isNull("current_position")) entity.attrs.optInt("current_position") else null
  /** 0..100 while on, null while off or not dimmable. */
  val brightnessPct: Int? get() = if (on && entity.attrs.has("brightness") && !entity.attrs.isNull("brightness")) Math.round(entity.attrs.optInt("brightness") * 100 / 255f) else null
  /** Lights: any color mode other than plain on/off. Covers: SET_POSITION (feature bit 4). */
  val adjustable: Boolean get() = if (isLight) {
    val modes = entity.attrs.optJSONArray("supported_color_modes")
    modes != null && (0 until modes.length()).any { modes.optString(it) != "onoff" }
  } else (entity.attrs.optInt("supported_features") and 4) != 0
}

data class RoomView(val title: String, val items: List<RoomItem>)

object HaViews {
  private fun Map<String, HaEntity>.num(id: String): Double? = this[id]?.takeIf { it.available }?.number

  /** W or kW sensor -> kW. */
  private fun Map<String, HaEntity>.kw(id: String): Double? {
    val e = this[id]?.takeIf { it.available } ?: return null
    val v = e.number ?: return null
    return if (e.unit.equals("kW", ignoreCase = true)) v else v / 1000.0
  }

  fun solar(s: Map<String, HaEntity>) = SolarView(
    solarKw = s.kw(HaConfig.SOLAR_POWER),
    todayKwh = s.num(HaConfig.SOLAR_TODAY),
    batteryPct = s.num(HaConfig.HOME_BATTERY_LEVEL),
    batteryKw = s.kw(HaConfig.HOME_BATTERY_POWER),
    houseKw = s.kw(HaConfig.HOUSE_POWER),
    carKw = s.kw(HaConfig.WALLBOX_POWER),
    gridKw = s.kw(HaConfig.GRID_POWER),
    wallbox = wallbox(s),
  )

  fun wallbox(s: Map<String, HaEntity>): WallboxView {
    val raw = s[HaConfig.WALLBOX_STATE]?.takeIf { it.available }?.state.orEmpty()
    val code = raw.toDoubleOrNull()?.roundToInt()
    var status = when {
      // Numeric: Heidelberg/Amperfied codes 2-3 no vehicle, 4-5 plugged, 6-7 charging, 8 derating, 9-11 error.
      code != null -> when (code) {
        6, 7, 8 -> CarStatus.Charging
        4, 5 -> CarStatus.PluggedIn
        2, 3 -> CarStatus.NotPlugged
        9, 10, 11 -> CarStatus.Error
        else -> CarStatus.Unknown
      }
      // Text states (most wallbox integrations), or a binary_sensor "plugged in": on/off.
      else -> textStatus(raw.lowercase())
    }
    val kw = s.kw(HaConfig.WALLBOX_POWER)
    if (status == CarStatus.Unknown && kw != null && kw > 0.1) status = CarStatus.Charging
    return WallboxView(
      status, s[HaConfig.WALLBOX_STATE_TEXT]?.takeIf { it.available }?.state,
      kw, s.num(HaConfig.WALLBOX_CURRENT),
    )
  }

  private fun textStatus(t: String) = when {
    t.isEmpty() -> CarStatus.Unknown
    listOf("error", "fault", "fail").any { it in t } -> CarStatus.Error
    t == "on" || "charging" in t && "not" !in t -> if (t == "on") CarStatus.PluggedIn else CarStatus.Charging
    listOf("disconnected", "not_connected", "not connected", "unplugged", "no_vehicle", "no vehicle", "available", "idle", "free", "ready_to_plug")
      .any { it in t } || t == "off" -> CarStatus.NotPlugged
    listOf("plugged", "connected", "suspended", "waiting", "paused", "complete", "finished", "ready").any { it in t } -> CarStatus.PluggedIn
    else -> CarStatus.Unknown
  }

  /** Main car data from the car only: the wallbox may be charging the second car. */
  fun car(s: Map<String, HaEntity>): CarView {
    val soc = s.num(HaConfig.EV_BATTERY)
    return CarView(
      batteryPct = soc,
      rangeKm = s.num(HaConfig.EV_RANGE),
      targetPct = s.num(HaConfig.EV_TARGET),
      minutesToTarget = s.num(HaConfig.EV_CHARGE_MINUTES)?.roundToInt()?.takeIf { it > 0 },
      carOnline = soc != null,
    )
  }

  /**
   * Lights and blinds per room: drops excluded entities and unavailable lights (unavailable
   * blinds stay, shown as offline), and hides lamps that a
   * group in the same room already covers (HA group "entity_id" attribute, or a light named
   * "X" next to lights named "X 1", "X 2", ...).
   */
  fun rooms(roomEntities: Map<String, List<String>>, s: Map<String, HaEntity>): List<RoomView> =
    HaConfig.rooms.map { room ->
      val entities = roomEntities[room.title].orEmpty()
        .filter { it !in HaConfig.excluded && !it.endsWith("_dnd") }
        .mapNotNull { s[it] }
        .filter { it.available || it.id.startsWith("cover.") }
      val lights = entities.filter { it.id.startsWith("light.") }
      val members = buildSet {
        for (g in lights) {
          g.attrs.optJSONArray("entity_id")?.let { arr -> for (i in 0 until arr.length()) add(arr.getString(i)) }
          val prefix = Regex("^" + Regex.escape(g.name) + " \\d+$")
          lights.filter { it.id != g.id && prefix.matches(it.name) }.forEach { add(it.id) }
        }
      }
      val items = entities.filter { it.id !in members }
        .sortedWith(compareBy({ !it.id.startsWith("light.") }, { it.name }))
        .map { RoomItem(it) }
      RoomView(room.title, items)
    }

  fun kwText(kw: Double?, decimals: Int = 1): String =
    if (kw == null) "–" else "%.${decimals}f".format(java.util.Locale.ENGLISH, kotlin.math.abs(kw))

  fun durationText(minutes: Int): String {
    val m = max(minutes, 0)
    return if (m >= 60) "${m / 60} h ${m % 60} min" else "$m min"
  }
}

// --- Weather and appliances ---------------------------------------------------------------

data class WeatherView(val insideC: Double?, val outsideC: Double?, val condition: String?, val days: List<ForecastDay>)

data class ApplianceView(
  val title: String,
  val key: String,
  /** e.g. "Cotton 40°" */
  val program: String?,
  /** run, pause, delayedstart, actionrequired, finished */
  val state: String,
  val finishAt: Long?,
  val progressPct: Double?,
)

object HomeViews {
  fun weather(s: Map<String, HaEntity>, days: List<ForecastDay>): WeatherView {
    val w = s[HaConfig.WEATHER]?.takeIf { it.available }
    return WeatherView(
      insideC = s[HaConfig.INSIDE_TEMP]?.takeIf { it.available }?.number,
      outsideC = w?.attrs?.optDouble("temperature")?.takeUnless { it.isNaN() },
      condition = w?.state,
      days = days.take(5),
    )
  }

  private val shown = setOf("run", "pause", "delayedstart", "actionrequired", "finished")

  /** Only appliances that are doing something (or finished and not yet reset). */
  fun appliances(s: Map<String, HaEntity>): List<ApplianceView> = HaConfig.appliances.mapNotNull { a ->
    val state = s[a.state]?.state ?: return@mapNotNull null
    if (state !in shown) return@mapNotNull null
    val prog = listOf(a.active, a.selected).mapNotNull { s[it]?.takeIf { e -> e.available }?.state }.firstOrNull()
    val extra = a.extra?.let { s[it]?.takeIf { e -> e.available }?.state }?.let(::temperatureText)
    val finish = s[a.finish]?.takeIf { it.available }?.state?.let(::parseTime)
    ApplianceView(
      title = a.title,
      key = a.key,
      program = listOfNotNull(prog?.let(::programText), extra).joinToString(" ").ifEmpty { null },
      state = state,
      finishAt = finish,
      progressPct = s[a.progress]?.takeIf { it.available }?.number,
    )
  }

  /** "laundry_care_washer_program_cotton_eco_4060" -> "Cotton eco 40-60"; oven "…heating_mode_hot_air" -> "Hot air". */
  fun programText(key: String): String {
    var t = key.substringAfter("_program_").removePrefix("heating_mode_")
    t = t.replace(Regex("(\\d{2})(\\d{2})$"), "$1-$2").replace('_', ' ').trim()
    return t.replaceFirstChar { it.uppercase() }
  }

  /** washer select "…temperature_g_c_40" -> "40°", "…_cold" -> "cold"; oven number "180.0" -> "180°". */
  fun temperatureText(v: String): String? {
    v.toDoubleOrNull()?.let { return "%.0f°".format(it) }
    Regex("_(\\d+)$").find(v)?.let { return "${it.groupValues[1]}°" }
    return if (v.endsWith("_cold")) "cold" else null
  }

  private fun parseTime(iso: String): Long? = runCatching {
    java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", java.util.Locale.US).parse(iso.replace(Regex("\\.\\d+"), ""))?.time
  }.getOrNull()
}

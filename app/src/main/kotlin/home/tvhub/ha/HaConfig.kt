package home.tvhub.ha

/** Which Home Assistant entities TV Hub shows: read from the loaded tvhub.yaml (see [Cfg]). */
object HaConfig {
  private val c get() = Cfg.c

  // Solar card
  val SOLAR_POWER get() = c.energy.solarPower // W or kW
  val SOLAR_TODAY get() = c.energy.solarToday // kWh
  val HOME_BATTERY_LEVEL get() = c.energy.batteryLevel // %
  val HOME_BATTERY_POWER get() = c.energy.batteryPower // W, + = discharging
  val HOUSE_POWER get() = c.energy.housePower // W, total house load
  val GRID_POWER get() = c.energy.gridPower // W, + = buying, - = selling

  // Car card (car integration + wallbox)
  val EV_BATTERY get() = c.car["battery"] // %, the drive battery
  val EV_RANGE get() = c.car["range"] // km
  val EV_TARGET get() = c.car["ac_limit"] // %, the wallbox charges AC
  val EV_CHARGE_MINUTES get() = c.car["charge_minutes"] // min
  val WALLBOX_POWER get() = c.wallbox.power // W
  val WALLBOX_STATE get() = c.wallbox.state // numeric Heidelberg/Amperfied code or a text state
  val WALLBOX_STATE_TEXT get() = c.wallbox.stateText
  val WALLBOX_CURRENT get() = c.wallbox.current // A

  // Weather card
  val INSIDE_TEMP get() = c.weather.insideTemperature
  val SUN get() = c.weather.sun // below_horizon = night mode
  val WEATHER get() = c.weather.forecast // daily forecast via weather.get_forecasts

  /** A Home Connect appliance. finish = timestamp or remaining time when the program ends. */
  data class Appliance(
    val title: String,
    val key: String, // entity prefix, e.g. "washing_machine"
    val finish: String,
    val extra: String?, // temperature shown after the program, e.g. "Cotton 40°"
  ) {
    val state get() = "sensor.${key}_operation_state"
    val active get() = "select.${key}_active_program"
    val selected get() = "select.${key}_selected_program"
    val progress get() = "sensor.${key}_program_progress"
    val ids get() = listOfNotNull(state, active, selected, progress, finish, extra)
  }

  val appliances get() = c.appliances

  /** Used to estimate time to target when the car integration has no estimate. */
  val EV_BATTERY_KWH get() = c.car.batteryKwh

  /** Every entity to subscribe to (rooms' lights and shutters come from their areas). */
  val fixed: List<String>
    get() = (listOf(
      SOLAR_POWER, SOLAR_TODAY, HOME_BATTERY_LEVEL, HOME_BATTERY_POWER, HOUSE_POWER, GRID_POWER,
      EV_BATTERY, EV_RANGE, EV_TARGET, EV_CHARGE_MINUTES, WALLBOX_POWER, WALLBOX_STATE, WALLBOX_STATE_TEXT,
      WALLBOX_CURRENT, INSIDE_TEMP, WEATHER, SUN,
    ) + c.cameras.map { it.entityId } + appliances.flatMap { it.ids } + House.ids + Meter.ids +
      c.inputs.mapNotNull { it.wake }.flatMap { listOf(it.player, it.remote) }).filter { it.isNotBlank() }

  /** A room on the TV, built from one or more HA areas. Lights and blinds are read from HA. */
  data class Room(val title: String, val areas: List<String>)

  /** Rooms come from the house layout (House.rooms). */
  val rooms: List<Room> get() = House.rooms.map { Room(it.title, it.areas) }

  /** A camera: HA entity (snapshots, HLS fallback) and its stream URL from the setup page (may be ""). */
  data class Camera(val title: String, val entityId: String, val rtsp: String)

  /** Stream URLs entered on the setup page (or from local.properties); set at start. */
  @Volatile var streams: Map<String, String> = emptyMap()

  val cameras: List<Camera> get() = c.cameras.map { Camera(it.title, it.entityId, streams[it.entityId].orEmpty()) }

  /** Assigned to these areas in HA but not wanted on the TV (plus every "*_dnd" indicator light). */
  val excluded: Set<String> get() = c.hide
}

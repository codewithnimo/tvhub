package home.tvhub.ha

/**
 * Direction D: the house drawn as a cross-section. Room positions are in scene units
 * (1216 x 500, the mockup's size); the scene is scaled to the screen. Adjust rooms here.
 */
enum class Floor { Attic, Top, Ground, Cellar }

data class HouseRoom(
  val key: String,
  val title: String,
  val floor: Floor,
  /** Left and right edge in scene units. */
  val x0: Float,
  val x1: Float,
  /** HA areas: lights and shutters are read from these. */
  val areas: List<String>,
  val temp: String? = null,
  val climate: String? = null,
  /** Window and door contacts (on = open). */
  val windows: List<String> = emptyList(),
  /** For a room over several floors (the stairwell): the lowest floor. */
  val toFloor: Floor? = null,
  /** Lights per floor, so a tall room glows only where a light is on. */
  val floorLights: Map<Floor, List<String>> = emptyMap(),
)

object House {
  const val W = 1216f
  const val H = 500f
  // Vertical layout of the scene.
  const val GROUND_Y = 360f
  const val ATTIC_Y0 = 98f
  const val ATTIC_Y1 = 158f
  const val TOP_Y0 = 160f
  const val TOP_Y1 = 250f
  const val GROUND_Y1 = 360f
  const val CELLAR_Y0 = 368f
  const val CELLAR_Y1 = 472f
  const val HOUSE_X0 = 330f
  const val HOUSE_X1 = 870f
  /** Right edge of the stairwell; rooms start here. */
  const val STAIRS_X1 = 390f

  fun floorY(f: Floor) = when (f) {
    Floor.Attic -> ATTIC_Y0 to ATTIC_Y1
    Floor.Top -> TOP_Y0 to TOP_Y1
    Floor.Ground -> TOP_Y1 to GROUND_Y1
    Floor.Cellar -> CELLAR_Y0 to CELLAR_Y1
  }

  fun roomY(r: HouseRoom) = floorY(r.floor).first to floorY(r.toFloor ?: r.floor).second

  /** Rooms from tvhub.yaml (house: rooms:). */
  val rooms: List<HouseRoom> get() = Cfg.c.rooms

  private val h get() = Cfg.c.heating
  private val e get() = Cfg.c.energy
  // Cellar: stairs 330..390, heating 390..560 (inverter, home battery, boiler), laundry 560..710, rooms 710..870.
  val BOILER get() = h.boiler
  val HOT_WATER get() = h.hotWater
  val BURNER get() = h.burner
  val HEATING_OUTSIDE get() = h.outside
  val SUPPLY get() = h.supply
  val CIRCUITS get() = h.circuits
  val MOLD get() = h.mold

  val BINS get() = Cfg.c.bins

  // Energy page
  val BATTERY_STATUS get() = e.batteryStatus
  val BATTERY_DAY_IN get() = e.batteryTodayIn
  val BATTERY_DAY_OUT get() = e.batteryTodayOut
  val SELF_SUFFICIENCY get() = e.selfSufficiency
  val INVERTER_STATUS get() = e.inverterStatus
  val PV1_V get() = e.pvStrings.getOrNull(0)?.first.orEmpty()
  val PV1_A get() = e.pvStrings.getOrNull(0)?.second.orEmpty()
  val PV2_V get() = e.pvStrings.getOrNull(1)?.first.orEmpty()
  val PV2_A get() = e.pvStrings.getOrNull(1)?.second.orEmpty()
  val WALLBOX_SESSION get() = Cfg.c.wallbox.session // Wh
  val WALLBOX_TOTAL get() = Cfg.c.wallbox.total // kWh

  /** Car page: entity ids by role from tvhub.yaml (car:). */
  object Car {
    private val c get() = Cfg.c.car
    val SOC get() = c["battery"]
    val RANGE get() = c["range"]
    val AC_LIMIT get() = c["ac_limit"]
    val DC_LIMIT get() = c["dc_limit"]
    val CHARGE_MIN get() = c["charge_minutes"]
    val CHARGE_KW get() = c["charge_power"]
    val PLUGGED get() = c["plugged"]
    val CHARGING get() = c["charging"]
    val LOCK get() = c["lock"]
    val DOORS get() = c.list("doors")
    val WINDOWS get() = c.list("windows")
    val TYRES get() = c.list("tyres")
    val CLIMATE_SWITCH get() = c["climate_switch"]
    val CLIMATE get() = c["climate"]
    val SET_TEMP get() = c["set_temperature"]
    val DEFROST get() = c["defrost"]
    val WHEEL_HEAT get() = c["wheel_heat"]
    val DEPARTURE_ON get() = c["departure_on"]
    val DEPARTURE_TIME get() = c["departure_time"]
    val DEPARTURE_DAYS get() = c["departure_days"]
    val DEPARTURE_TEMP get() = c["departure_temperature"]
    val TODAY get() = c["today"]
    val CONSUMPTION get() = c["consumption"]
    val ODOMETER get() = c["odometer"]
    val HEALTH get() = c["health"]
    val LOCATION get() = c["location"]
    val UPDATED get() = c["updated"]
    val WARNINGS get() = c.list("warnings")
    val REFRESH get() = c["refresh"]
    val ids get() = c.e.values.toList() + TvHubConfig.CAR_LISTS.flatMap { c.list(it) }
  }

  /** Every extra entity the house and its pages need (rooms' lights come from the areas). */
  val ids: List<String> get() = rooms.flatMap { listOfNotNull(it.temp, it.climate) + it.windows } +
    listOf(BOILER, HOT_WATER, BURNER, HEATING_OUTSIDE, MOLD, BINS, BATTERY_STATUS, BATTERY_DAY_IN, BATTERY_DAY_OUT,
      SELF_SUFFICIENCY, INVERTER_STATUS, PV1_V, PV1_A, PV2_V, PV2_A, WALLBOX_SESSION, WALLBOX_TOTAL) +
    SUPPLY + CIRCUITS + Car.ids
}

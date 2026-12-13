package home.tvhub.ha

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToInt

/** One room as drawn in the house. */
data class RoomState(
  val room: HouseRoom,
  val items: List<RoomItem>,
  val lightsOn: Int,
  val lights: Int,
  val tempC: Double?,
  val targetC: Double?,
  val humidity: Double?,
  /** Thermostat is heating right now. */
  val heating: Boolean,
  val openWindows: List<String>,
  /** 0 = open, 100 = closed; null when the room has no shutters that report. */
  val shutterClosedPct: Int?,
  val shuttersOffline: Boolean,
  /** Floors with a light on (for the stairwell, which spans floors). */
  val litFloors: Set<Floor> = emptySet(),
)

data class HeatingView(
  val rooms: List<RoomState>,
  val boilerC: Double?,
  val hotWaterC: Double?,
  val burner: Boolean,
  val supplyC: List<Double?>,
  val outsideC: Double?,
  val circuits: List<Pair<String, String?>>,
  val moldPct: Double?,
)

/** Next waste collection: which bins and in how many days (0 = today). */
data class BinsView(val bins: List<String>, val inDays: Int, val dateMillis: Long)

data class CarDetail(
  val online: Boolean,
  val socPct: Double?,
  val rangeKm: Double?,
  val acLimit: Double?,
  val dcLimit: Double?,
  val chargeMinutes: Int?,
  val chargeKw: Double?,
  val plugged: Boolean?,
  val charging: Boolean?,
  val locked: Boolean?,
  val openDoors: List<String>,
  val openWindows: List<String>,
  val lowTyres: List<String>,
  val climateOn: Boolean?,
  val setTempC: Double?,
  val defrost: Boolean?,
  val wheelHeat: Boolean?,
  val departureOn: Boolean?,
  val departureTime: String?,
  val departureDays: String?,
  val departureTempC: Double?,
  val today: String?,
  val consumption: String?,
  val odometerKm: Double?,
  val healthPct: Double?,
  val location: String?,
  val updated: String?,
  val warnings: List<String>,
)

data class EnergyDetail(
  val pv1Kw: Double?,
  val pv1V: Double?,
  val pv2Kw: Double?,
  val pv2V: Double?,
  val batteryInKwh: Double?,
  val batteryOutKwh: Double?,
  val selfPct: Double?,
  val inverterStatus: String?,
  val batteryStatus: String?,
  val sessionKwh: Double?,
  val wallboxTotalKwh: Double?,
)

object HouseViews {
  private fun Map<String, HaEntity>.ok(id: String?) = id?.let { this[it] }?.takeIf { it.available }
  private fun Map<String, HaEntity>.num(id: String?) = ok(id)?.number
  private fun Map<String, HaEntity>.on(id: String): Boolean? = ok(id)?.state?.let { it == "on" }
  private fun HaEntity.attrNum(key: String) = attrs.optDouble(key).takeUnless { it.isNaN() }
  private fun pretty(id: String) = id.substringAfter('.').replace('_', ' ')
    .replaceFirstChar { it.uppercase() }

  fun rooms(views: List<RoomView>, s: Map<String, HaEntity>): List<RoomState> = House.rooms.map { r ->
    val items = views.firstOrNull { it.title == r.title }?.items.orEmpty()
    val lights = items.filter { it.isLight && !it.offline }
    val covers = items.filter { !it.isLight }
    val reporting = covers.filter { !it.offline }
    val climate = s.ok(r.climate)
    RoomState(
      room = r,
      items = items,
      lightsOn = lights.count { it.on },
      lights = lights.size,
      tempC = s.num(r.temp) ?: climate?.attrNum("current_temperature"),
      targetC = climate?.attrNum("temperature"),
      humidity = climate?.attrNum("current_humidity"),
      heating = climate?.attrs?.optString("hvac_action") == "heating",
      openWindows = r.windows.filter { s.on(it) == true }.map { s[it]?.name ?: pretty(it) },
      shutterClosedPct = if (reporting.isEmpty()) null else reporting.map { 100 - (it.position ?: if (it.entity.state == "closed") 0 else 100) }.average().roundToInt(),
      shuttersOffline = covers.isNotEmpty() && reporting.isEmpty(),
      litFloors = r.floorLights.filterValues { ids -> ids.any { s[it]?.state == "on" } }.keys,
    )
  }

  fun heating(rooms: List<RoomState>, s: Map<String, HaEntity>) = HeatingView(
    rooms = rooms.filter { it.room.climate != null || it.room.temp != null },
    boilerC = s.num(House.BOILER),
    hotWaterC = s.num(House.HOT_WATER),
    burner = s.on(House.BURNER) == true,
    supplyC = House.SUPPLY.map { s.num(it) },
    outsideC = s.num(House.HEATING_OUTSIDE),
    circuits = House.CIRCUITS.map { id -> (s[id]?.name ?: pretty(id)) to s.ok(id)?.attrs?.optString("preset_mode")?.ifBlank { null } },
    moldPct = s.num(House.MOLD),
  )

  private val binNames = linkedMapOf(
    "Restmuellbehaelter" to "Restmüll", "Gelbe Tonne" to "Gelbe Tonne", "Biomuellbehaelter" to "Bio",
    "Papierbehaelter" to "Papier", "Glas" to "Glas", "Schadstoffmobil" to "Schadstoffmobil",
  )

  /** From the waste-collection sensor's attributes: one date per bin type. */
  fun bins(s: Map<String, HaEntity>): BinsView? {
    val e = s.ok(House.BINS) ?: return null
    val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    val today = Calendar.getInstance().apply {
      set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    val dates = binNames.keys.mapNotNull { k ->
      val d = e.attrs.optString(k, "").takeIf { it.isNotBlank() }?.let { runCatching { fmt.parse(it)?.time }.getOrNull() }
      d?.takeIf { it >= today }?.let { binNames.getValue(k) to it }
    }
    val next = dates.minOfOrNull { it.second } ?: return null
    return BinsView(dates.filter { it.second == next }.map { it.first }, ((next - today) / 86_400_000L).toInt(), next)
  }

  fun car(s: Map<String, HaEntity>) = House.Car.let { c ->
    CarDetail(
      online = s.ok(c.SOC) != null,
      socPct = s.num(c.SOC),
      rangeKm = s.num(c.RANGE),
      acLimit = s.num(c.AC_LIMIT),
      dcLimit = s.num(c.DC_LIMIT),
      chargeMinutes = s.num(c.CHARGE_MIN)?.roundToInt()?.takeIf { it > 0 },
      chargeKw = s.num(c.CHARGE_KW),
      plugged = s.on(c.PLUGGED),
      charging = s.on(c.CHARGING),
      locked = s.ok(c.LOCK)?.state?.let { it == "locked" },
      openDoors = c.DOORS.filter { s.on(it) == true }.map(::pretty),
      openWindows = c.WINDOWS.filter { s.on(it) == true }.map(::pretty),
      lowTyres = c.TYRES.filter { s.on(it) == true }.map(::pretty),
      climateOn = s.on(c.CLIMATE_SWITCH) ?: s.ok(c.CLIMATE)?.state?.let { it != "off" },
      setTempC = s.num(c.SET_TEMP),
      defrost = s.on(c.DEFROST),
      wheelHeat = s.on(c.WHEEL_HEAT),
      departureOn = s.on(c.DEPARTURE_ON),
      departureTime = s.ok(c.DEPARTURE_TIME)?.state,
      departureDays = s.ok(c.DEPARTURE_DAYS)?.state,
      departureTempC = s.num(c.DEPARTURE_TEMP),
      today = s.ok(c.TODAY)?.let { "${it.state} ${it.unit}".trim() },
      consumption = s.ok(c.CONSUMPTION)?.let { "${it.state} ${it.unit}".trim() },
      odometerKm = s.num(c.ODOMETER),
      healthPct = s.num(c.HEALTH),
      location = s.ok(c.LOCATION)?.state,
      updated = s.ok(c.UPDATED)?.state,
      warnings = c.WARNINGS.filter { s.on(it) == true }.map(::pretty),
    )
  }

  fun energy(s: Map<String, HaEntity>): EnergyDetail {
    fun kw(v: String, a: String) = s.num(v)?.let { volts -> s.num(a)?.let { amps -> volts * amps / 1000.0 } }
    return EnergyDetail(
      pv1Kw = kw(House.PV1_V, House.PV1_A), pv1V = s.num(House.PV1_V),
      pv2Kw = kw(House.PV2_V, House.PV2_A), pv2V = s.num(House.PV2_V),
      batteryInKwh = s.num(House.BATTERY_DAY_IN), batteryOutKwh = s.num(House.BATTERY_DAY_OUT),
      selfPct = s.num(House.SELF_SUFFICIENCY),
      inverterStatus = s.ok(House.INVERTER_STATUS)?.state, batteryStatus = s.ok(House.BATTERY_STATUS)?.state,
      sessionKwh = s.num(House.WALLBOX_SESSION)?.let { it / 1000.0 }, wallboxTotalKwh = s.num(House.WALLBOX_TOTAL),
    )
  }
}

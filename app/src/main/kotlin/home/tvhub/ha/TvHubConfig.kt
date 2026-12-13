package home.tvhub.ha

import home.tvhub.Glyph
import home.tvhub.HubConfig
import org.snakeyaml.engine.v2.api.Load
import org.snakeyaml.engine.v2.api.LoadSettings

/**
 * Everything specific to one home: which Home Assistant entities to show, the rooms of the house,
 * the launcher row. Read from a YAML file (tvhub.yaml, see tvhub.example.yaml); never contains
 * secrets: the HA token and camera stream URLs are entered on the TV's setup page.
 *
 * A missing entity is "" and simply shows as "–"; a missing section hides nothing but stays empty.
 */
data class TvHubConfig(
  val apps: List<HubConfig.AppEntry> = emptyList(),
  val inputs: List<HubConfig.InputEntry> = emptyList(),
  val energy: Energy = Energy(),
  val meter: MeterCfg = MeterCfg(),
  val wallbox: Wallbox = Wallbox(),
  val car: Car = Car(),
  val secondCar: SecondCar? = null,
  val weather: Weather = Weather(),
  val heating: Heating = Heating(),
  val bins: String = "",
  val appliances: List<HaConfig.Appliance> = emptyList(),
  val cameras: List<CameraCfg> = emptyList(),
  val rooms: List<HouseRoom> = emptyList(),
  val hide: Set<String> = emptySet(),
  /** Problems that didn't stop loading (unknown floor, room without position, ...). */
  val warnings: List<String> = emptyList(),
  /** No rooms in tvhub.yaml (or `rooms: auto`): rooms come from HA's floors and areas. */
  val roomsFromHa: Boolean = false,
  /** HA areas left out of the automatic rooms. */
  val skipAreas: Set<String> = emptySet(),
  /** DLNA device description URLs, tried besides SSDP discovery. */
  val mediaServers: List<String> = emptyList(),
) {
  // Which parts of the house have anything configured; the others aren't drawn.
  val hasSolar get() = energy.solarPower.isNotEmpty()
  val hasHomeBattery get() = energy.batteryLevel.isNotEmpty()
  /** The roof spot and energy page: solar, or at least house or grid power. */
  val hasEnergy get() = hasSolar || energy.housePower.isNotEmpty() || energy.gridPower.isNotEmpty()
  val hasCar get() = car.e.values.any { it.isNotEmpty() }
  val hasWallbox get() = wallbox.power.isNotEmpty() || wallbox.state.isNotEmpty()
  val hasHeating get() = with(heating) { listOf(boiler, hotWater, burner).any { it.isNotEmpty() } || supply.isNotEmpty() || circuits.isNotEmpty() }
  val hasMeter get() = with(meter) { listOf(readingIn, today, statisticsIn).any { it.isNotEmpty() } || phases.isNotEmpty() }
  val hasWeather get() = weather.forecast.isNotEmpty() || weather.insideTemperature.isNotEmpty()

  /** Washer or dryer configured: the cellar keeps its laundry corner. */
  val hasLaundry get() = appliances.any { it.key == "washing_machine" || it.key == "dryer" }
  /** Oven or dishwasher configured: the kitchen gets its counter. */
  val hasKitchenUnits get() = appliances.any { it.key == "oven" || it.key == "dishwasher" }

  /** This config with rooms placed from [specs] (used for the rooms read from HA). */
  fun withRooms(specs: List<RoomSpec>): TvHubConfig {
    val warn = mutableListOf<String>()
    return copy(rooms = RoomLayout.place(specs, hasLaundry, hasKitchenUnits, warn), warnings = warnings + warn)
  }

  data class Energy(
    val solarPower: String = "", val solarToday: String = "", val batteryLevel: String = "", val batteryPower: String = "",
    val housePower: String = "", val gridPower: String = "", val batteryStatus: String = "", val batteryTodayIn: String = "",
    val batteryTodayOut: String = "", val selfSufficiency: String = "", val inverterStatus: String = "",
    /** Roof strings: (voltage, current) entities. */
    val pvStrings: List<Pair<String, String>> = emptyList(),
    val priceBuy: Double = 0.0, val priceSell: Double = 0.0,
  )

  data class MeterCfg(
    val readingIn: String = "", val readingOut: String = "", val today: String = "", val yesterday: String = "",
    val month: String = "", val phases: List<String> = emptyList(), val powerFactor: String = "", val frequency: String = "",
    val statisticsIn: String = "", val statisticsOut: String = "",
    /** Some meters report phase power negative while buying (phases_buying: negative). */
    val phasesBuyingNegative: Boolean = false,
  )

  data class Wallbox(
    val power: String = "", val state: String = "", val stateText: String = "", val current: String = "",
    val session: String = "", val total: String = "", val evccUrl: String = "",
  )

  /** The main car (with HA integration). Entity ids by role, see tvhub.example.yaml. */
  data class Car(
    val name: String = "Car", val shortName: String = "Car", val evccVehicle: String = "", val batteryKwh: Double = 0.0,
    val e: Map<String, String> = emptyMap(), val lists: Map<String, List<String>> = emptyMap(),
    val shape: CarShape = CarShape.Crossover, val color: Long? = null,
  ) {
    operator fun get(role: String) = e[role].orEmpty()
    fun list(role: String) = lists[role].orEmpty()
  }

  /** A second car without HA integration, recognised on the wallbox through evcc. */
  data class SecondCar(val name: String, val evccVehicle: String, val shape: CarShape = CarShape.Hatchback, val color: Long? = null)

  data class Weather(val insideTemperature: String = "", val forecast: String = "", val sun: String = "sun.sun")

  data class Heating(
    val boiler: String = "", val hotWater: String = "", val burner: String = "", val outside: String = "",
    val supply: List<String> = emptyList(), val circuits: List<String> = emptyList(), val mold: String = "",
  )

  /** [slot]: place in the house drawing, 0 = over the carport, 1 and 2 = top right; -1 = none. */
  data class CameraCfg(val title: String, val entityId: String, val slot: Int = -1)

  companion object {
    /** Camera snapshots in the house drawing. */
    const val CAMERA_SLOTS = 3
    val CAR_ENTITIES = listOf(
      "battery", "range", "ac_limit", "dc_limit", "charge_minutes", "charge_power", "plugged", "charging", "lock",
      "climate_switch", "climate", "set_temperature", "defrost", "wheel_heat", "departure_on", "departure_time",
      "departure_days", "departure_temperature", "today", "consumption", "odometer", "health", "location", "updated", "refresh",
    )
    val CAR_LISTS = listOf("doors", "windows", "tyres", "warnings")

    /** Parses YAML (or JSON). Throws [ConfigError] with a readable message on syntax errors. */
    fun parse(text: String): TvHubConfig {
      val root = try {
        Load(LoadSettings.builder().setLabel("tvhub.yaml").build()).loadFromString(text)
      } catch (e: Exception) {
        throw ConfigError(e.message?.lines()?.take(4)?.joinToString(" ")?.trim() ?: "YAML error")
      }
      val n = Node(root as? Map<*, *> ?: throw ConfigError("tvhub.yaml must start with sections like 'energy:' or 'house:'"))
      val warn = mutableListOf<String>()

      val launcher = n.obj("launcher")
      val apps = launcher.objs("apps").mapNotNull { a ->
        a.s("package").takeIf { it.isNotEmpty() }?.let { HubConfig.AppEntry(it, a.s("label").ifEmpty { it }) }
      }
      val inputs = launcher.objs("inputs").mapNotNull { i ->
        val label = i.s("label").ifEmpty { i.s("cec_name") }.ifEmpty { return@mapNotNull null }
        val hdmi = i.d("hdmi", 0.0).toInt()
        if (hdmi !in 1..4) warn += "Input '$label': hdmi must be 1 to 4"
        val wake = i.obj("wake").takeIf { it.s("remote").isNotEmpty() }?.let { HubConfig.CecWake(it.s("player"), it.s("remote")) }
        HubConfig.InputEntry(i.s("cec_name").ifEmpty { label }, label, glyph(i.s("icon")), "HW${hdmi + 3}", wake)
      }

      val e = n.obj("energy")
      val prices = e.obj("prices")
      val energy = Energy(
        e.s("solar_power"), e.s("solar_today"), e.s("battery_level"), e.s("battery_power"), e.s("house_power"),
        e.s("grid_power"), e.s("battery_status"), e.s("battery_today_in"), e.s("battery_today_out"),
        e.s("self_sufficiency"), e.s("inverter_status"),
        e.objs("pv_strings").map { it.s("voltage") to it.s("current") },
        prices.d("buy", 0.0), prices.d("sell", 0.0),
      )

      val m = n.obj("meter")
      val meter = MeterCfg(
        m.s("reading_in"), m.s("reading_out"), m.s("today"), m.s("yesterday"), m.s("month"), m.list("phases"),
        m.s("power_factor"), m.s("frequency"), m.s("statistics_in"), m.s("statistics_out"),
        m.s("phases_buying").equals("negative", ignoreCase = true),
      )

      val w = n.obj("wallbox")
      val wallbox = Wallbox(w.s("power"), w.s("state"), w.s("state_text"), w.s("current"), w.s("session"), w.s("total"), w.s("evcc_url").trimEnd('/'))

      val c = n.obj("car")
      val car = Car(
        c.s("name").ifEmpty { "Car" }, c.s("short_name").ifEmpty { c.s("name") }.ifEmpty { "Car" }, c.s("evcc_vehicle"),
        c.d("battery_kwh", 0.0),
        CAR_ENTITIES.associateWith { c.s(it) }, CAR_LISTS.associateWith { c.list(it) },
        shape(c.s("shape"), CarShape.Crossover, warn), color(c.s("color"), warn),
      )
      val sc = n.obj("second_car")
      val second = sc.s("name").takeIf { it.isNotEmpty() }?.let {
        SecondCar(it, sc.s("evcc_vehicle"), shape(sc.s("shape"), CarShape.Hatchback, warn), color(sc.s("color"), warn))
      }

      val wt = n.obj("weather")
      val weather = Weather(wt.s("inside_temperature"), wt.s("forecast"), wt.s("sun").ifEmpty { "sun.sun" })

      val h = n.obj("heating")
      val heating = Heating(h.s("boiler"), h.s("hot_water"), h.s("burner"), h.s("outside"), h.list("supply"), h.list("circuits"), h.s("mold"))

      val appliances = n.objs("appliances").mapNotNull { a ->
        val key = a.s("key").ifEmpty { return@mapNotNull null }
        HaConfig.Appliance(a.s("title").ifEmpty { key }, key, a.s("finish"), a.s("extra").ifEmpty { null })
      }
      val camList = n.objs("cameras").filter { it.s("entity").isNotEmpty() }
      // slot: 1 = over the carport, 2 and 3 = top right; cameras without one fill the free slots in order.
      val asked = camList.map { k -> k.d("slot", 0.0).toInt().takeIf { it in 1..CAMERA_SLOTS }?.minus(1) }
      val free = ((0 until CAMERA_SLOTS).toList() - asked.filterNotNull().toSet()).toMutableList()
      val cameras = camList.mapIndexed { i, k ->
        val e = k.s("entity")
        CameraCfg(k.s("title").ifEmpty { e }, e, asked[i] ?: free.removeFirstOrNull() ?: -1)
      }

      val house = n.obj("house")
      val specs = rooms(house.objs("rooms"), warn)
      val fromHa = specs.isEmpty()

      val cfg = TvHubConfig(
        apps, inputs, energy, meter, wallbox, car, second, weather, heating, n.s("bins"), appliances, cameras, emptyList(),
        house.list("hide").toSet(), warn, fromHa, house.list("skip_areas").toSet(), n.list("media_servers"),
      )
      return if (fromHa) cfg else cfg.withRooms(specs)
    }

    private fun shape(s: String, def: CarShape, warn: MutableList<String>): CarShape {
      if (s.isEmpty()) return def
      return CarShape.entries.firstOrNull { it.name.equals(s, ignoreCase = true) }
        ?: def.also { warn += "Car shape '$s' unknown: use ${CarShape.entries.joinToString(" or ") { it.name.lowercase() }}" }
    }

    /** "#RRGGBB" -> ARGB. */
    private fun color(s: String, warn: MutableList<String>): Long? {
      if (s.isEmpty()) return null
      val hex = s.removePrefix("#")
      return hex.takeIf { it.length == 6 }?.toLongOrNull(16)?.let { 0xFF000000L or it }
        ?: null.also { warn += "Car color '$s' should look like \"#3E5A6E\"" }
    }

    private fun floor(s: String): Floor? = Floor.entries.firstOrNull { it.name.equals(s, ignoreCase = true) }

    private fun glyph(s: String): Glyph {
      val name = s.split('_', '-', ' ').joinToString("") { p -> p.replaceFirstChar { it.uppercase() } }
      return Glyph.entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: Glyph.Hdmi
    }

    /** Rooms as written in tvhub.yaml; placed by [RoomLayout]. */
    private fun rooms(list: List<Node>, warn: MutableList<String>): List<RoomSpec> = list.mapIndexedNotNull { i, r ->
      val title = r.s("title")
      val key = r.s("key").ifEmpty { title.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_') }.ifEmpty { "room$i" }
      val f = floor(r.s("floor")) ?: run { warn += "Room '$key': floor must be attic, top, ground or cellar"; return@mapIndexedNotNull null }
      val x = r.floats("x")
      if (x.isNotEmpty() && x.size != 2) warn += "Room '$key': x needs two numbers, [left, right]"
      val fl = r.obj("floor_lights")
      RoomSpec(
        key = key, title = title.ifEmpty { key }, floor = f, toFloor = floor(r.s("to_floor")),
        x = x.takeIf { it.size == 2 }?.let { it[0] to it[1] }, size = r.d("size", 1.0).toFloat(),
        areas = r.list("areas"), temp = r.s("temperature").ifEmpty { null }, climate = r.s("climate").ifEmpty { null },
        windows = r.list("windows"),
        floorLights = Floor.entries.associateWith { fl.list(it.name.lowercase()) }.filterValues { it.isNotEmpty() },
      )
    }
  }
}

/** Car drawings: a crossover/SUV and a small upright hatchback. */
enum class CarShape { Crossover, Hatchback }

class ConfigError(message: String) : Exception(message)

/** Lenient reader over the YAML tree: wrong or missing values become empty. */
private class Node(private val m: Map<*, *>?) {
  fun s(k: String): String = m?.get(k)?.takeIf { it !is Map<*, *> && it !is List<*> }?.toString()?.trim().orEmpty()
  fun d(k: String, def: Double): Double = when (val v = m?.get(k)) {
    is Number -> v.toDouble()
    is String -> v.trim().toDoubleOrNull() ?: def
    else -> def
  }
  fun list(k: String): List<String> = when (val v = m?.get(k)) {
    is List<*> -> v.mapNotNull { it?.toString()?.trim()?.takeIf(String::isNotEmpty) }
    is String -> listOf(v.trim()).filter(String::isNotEmpty)
    else -> emptyList()
  }
  fun floats(k: String): List<Float> = (m?.get(k) as? List<*>)?.mapNotNull { (it as? Number)?.toFloat() }.orEmpty()
  fun obj(k: String) = Node(m?.get(k) as? Map<*, *>)
  fun objs(k: String): List<Node> = (m?.get(k) as? List<*>)?.mapNotNull { (it as? Map<*, *>)?.let(::Node) }.orEmpty()
}

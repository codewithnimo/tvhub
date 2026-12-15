package home.tvhub

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.sin
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import home.tvhub.ha.Cfg
import home.tvhub.ha.ApplianceView
import home.tvhub.ha.CarShape
import home.tvhub.ha.CarStatus
import home.tvhub.ha.Floor
import home.tvhub.ha.HaViews
import home.tvhub.ha.House
import home.tvhub.ha.HouseRoom
import home.tvhub.ha.RoomLayout
import home.tvhub.ha.RoomState
import kotlin.math.abs

/** Focus targets in the house, so a detail page can hand focus back to where it was opened. */
object Spot {
  const val ROOF = "roof"
  const val CAR = "car"
  const val HEATING = "heating"
  const val METER = "meter"
  fun room(key: String) = "room:$key"
  fun cam(entity: String) = "cam:$entity"
}

private val WARM = Color(0xFFFFC56B)

/** Camera snapshot places (x, y, w, h): over the carport, then two at the top right. */
private val CAM_SLOTS = listOf(
  floatArrayOf(24f, 14f, 160f, 90f),
  floatArrayOf(904f, 14f, 140f, 79f),
  floatArrayOf(1056f, 14f, 140f, 79f),
)

/** Top of the fuse box spot in the hall (scene units); the box itself is drawn at y 316. */
private const val FUSE_Y = 308f
/** Right end of the fuse box's kWh label. */
private const val FUSE_TEXT_X1 = 486f

/** Carport drawn: a car or a wallbox is configured. */
private val hasCarport get() = Cfg.c.hasCar || Cfg.c.hasWallbox || Cfg.c.secondCar != null

/**
 * The second car (no HA integration) is on the wallbox. evcc says which car is connected; when evcc
 * can't be reached, fall back to: wallbox plugged in but the main car doesn't report being plugged in.
 */
internal val HaUi.secondCarOnWallbox: Boolean
  get() {
    if (Cfg.c.secondCar == null) return false
    evcc?.let { return it.isSecondCar }
    val st = solar.wallbox.status
    return (st == CarStatus.Charging || st == CarStatus.PluggedIn) && carDetail.plugged != true
  }
private val LIT_ROOM = Color(0xFF2A2218)
private val WALL = Color(0xFF2A323C)
private val FRAME = Color(0xFF3A444F)
private val GLASS = Color(0xFF0B1420)
private val SLAT = Color(0xFF8A939E)

/**
 * Direction D: the house in cross-section, drawn in scene units (House.W x House.H) and scaled
 * to fit. Moving parts: energy flows, lamp glow, washer drum, boiler flame, charging cable.
 * All of them stop when animations are off.
 */
@Composable
fun HouseScene(
  ui: HaUi,
  reduceMotion: Boolean,
  interactive: Boolean,
  focus: Map<String, FocusRequester>,
  onCamera: (CamTile) -> Unit,
  onRoof: () -> Unit,
  onCar: () -> Unit,
  onRoom: (RoomState) -> Unit,
  onHeating: () -> Unit,
  onMeter: () -> Unit,
  modifier: Modifier,
) {
  // ~12 fps clock, read only while drawing: the Canvas redraws, nothing recomposes.
  val clock = sceneClock(reduceMotion)
  val sky = if (BuildConfig.WEATHER_DEMO) demoSky() else skyOf(ui.weather.condition)

  BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
    val k = minOf(maxWidth / House.W, maxHeight / House.H)
    fun u(v: Float): Dp = k * v
    Box(
      Modifier
        .size(u(House.W), u(House.H))
        .clip(RoundedCornerShape(16.dp))
        .border(1.dp, C.line, RoundedCornerShape(16.dp)),
    ) {
      // Static layer: redrawn only when Home Assistant data changes.
      Canvas(Modifier.fillMaxSize()) {
        val sc = size.width / House.W
        withTransform({ scale(sc, sc, Offset.Zero) }) { drawHouse(ui, sky) }
      }
      // Moving parts only (flows, glow, drums, flame), on their own layer, redrawn by the clock.
      Canvas(Modifier.fillMaxSize().graphicsLayer()) {
        val sc = size.width / House.W
        val secs = clock.value
        val p = secs % 1f
        val b = if (reduceMotion) 0.9f else 0.875f + 0.125f * sin(secs * 2f * PI.toFloat() / 3.5f)
        withTransform({ scale(sc, sc, Offset.Zero) }) {
          drawWeather(sky, secs, Night.on)
          drawMoving(ui, p, b)
        }
      }

      // --- focusable areas, positioned in scene units ---------------------------------------
      @Composable
      fun Hotspot(
        key: String, x: Float, y: Float, w: Float, h: Float, onClick: () -> Unit,
        content: @Composable () -> Unit = {},
      ) {
        val shape = RoundedCornerShape(8.dp)
        Surface(
          onClick = onClick,
          modifier = Modifier
            .offset(u(x), u(y))
            .size(u(w), u(h))
            .focusRequester(focus.getValue(key))
            .focusProperties { canFocus = interactive },
          shape = ClickableSurfaceDefaults.shape(shape),
          colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            focusedContainerColor = Color.White.copy(alpha = 0.07f),
            contentColor = C.text, focusedContentColor = C.text,
          ),
          border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, C.focus), shape = shape)),
          scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
          glow = ClickableSurfaceDefaults.glow(),
        ) { content() }
      }

      // Cameras: snapshots in the scene, OK opens live video.
      for (cam in ui.cameras) {
        val slot = Cfg.c.cameras.firstOrNull { it.entityId == cam.entityId }?.slot ?: -1
        val r = CAM_SLOTS.getOrNull(slot) ?: continue
        // No pulsing LIVE dot here: it would redraw the whole screen every frame.
        CameraTile(
          cam, true, { onCamera(cam) },
          Modifier.offset(u(r[0]), u(r[1])).size(u(r[2]), u(r[3]))
            .focusRequester(focus.getValue(Spot.cam(cam.entityId)))
            .focusProperties { canFocus = interactive },
        )
      }

      if (BuildConfig.WEATHER_DEMO) T("Weather demo: ${sky.name}", 13.sp, C.warn, FontWeight.Medium, Modifier.offset(u(200f), u(20f)))

      // Roof: solar now, house load, today. Opens the energy page.
      val cfg = Cfg.c
      if (cfg.hasEnergy) Hotspot(Spot.ROOF, 440f, 6f, 300f, 50f, onRoof) {
        Column(Modifier.background(C.bg.copy(alpha = 0.8f), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 3.dp)) {
          if (cfg.hasSolar) {
            T("${HaViews.kwText(ui.solar.solarKw)} kW solar", 16.sp, C.solar, FontWeight.Medium)
            T("House ${HaViews.kwText(ui.solar.houseKw)} kW · today ${ui.solar.todayKwh?.let { "%.1f".format(it) } ?: "–"} kWh", 11.sp, C.solarSoft)
          } else {
            T("House ${HaViews.kwText(ui.solar.houseKw)} kW", 16.sp, C.house, FontWeight.Medium)
            T(gridText(ui.solar.gridKw), 11.sp, C.soft)
          }
        }
      }

      // Car under the carport. Opens the car page.
      if (hasCarport) Hotspot(Spot.CAR, 84f, 282f, 212f, 90f, onCar)
      if (hasCarport) Column(
        Modifier.offset(u(70f), u(170f))
          .background(C.bg.copy(alpha = 0.85f), RoundedCornerShape(8.dp))
          .border(1.dp, C.carLine, RoundedCornerShape(8.dp))
          .padding(horizontal = 7.dp, vertical = 3.dp),
      ) {
        val w = ui.solar.wallbox
        val status = when (w.status) {
          CarStatus.Charging -> "Charging ${HaViews.kwText(w.kw)} kW"
          CarStatus.PluggedIn -> "Plugged in"
          CarStatus.NotPlugged -> "Wallbox free"
          CarStatus.Error -> "Wallbox error"
          CarStatus.Unknown -> w.statusText ?: "Wallbox –"
        }
        if (cfg.hasWallbox) T(status + (ui.evcc?.takeIf { it.connected }?.modeLabel?.let { " · $it" } ?: ""), 11.sp, if (w.status == CarStatus.Charging) C.car else C.carMuted)
        val carName = Cfg.c.car.shortName
        val main = if (ui.car.carOnline) "$carName ${ui.car.batteryPct?.let { "%.0f%%".format(it) } ?: "–"} · ${ui.car.rangeKm?.let { "%.0f km".format(it) } ?: "–"}"
          else "$carName data offline"
        if (ui.secondCarOnWallbox) {
          // Both cars: the second car on the wallbox, the main car parked next to it.
          T(Cfg.c.secondCar?.name.orEmpty() + (ui.evcc?.socPct?.let { " · %.0f%%".format(it) } ?: "") + " on the wallbox", 13.sp, weight = FontWeight.Medium)
          if (cfg.hasCar) T(main, 12.sp, C.soft)
        } else if (cfg.hasCar) {
          T(main, 13.sp, weight = FontWeight.Medium)
        }
      }

      // Rooms.
      for (r in ui.house) {
        val (y0, y1) = roomY(r)
        val appliances = if (r.room.key == "kitchen") ui.appliances.filter { it.key == "oven" || it.key == "dishwasher" } else emptyList()
        // The hall stops above the fuse box, which has its own spot below (D-pad down reaches it).
        val bottom = if (cfg.hasMeter && isFuseRoom(r.room)) FUSE_Y - 2 else y1 - 2
        Hotspot(Spot.room(r.room.key), r.room.x0 + 2, y0 + 2, r.room.x1 - r.room.x0 - 4, bottom - y0 - 2, { onRoom(r) }) {
          RoomLabel(r, appliances)
        }
      }

      // Fuse box in the hall: grid meter readings and daily usage. Opens the meter page.
      if (cfg.hasMeter) Hotspot(Spot.METER, RoomLayout.FUSE_X, FUSE_Y, 74f, 356f - FUSE_Y, onMeter) {
        // Energy bought today (not power). Number and unit on two lines: the hall can be too
        // narrow for "18 kWh" on one, and a cut-off "18 kW" would read as power.
        Column(Modifier.offset(u(34f), u(2f))) {
          val kwh = ui.meter?.todayKwh
          T(kwh?.let { "%.0f".format(it) } ?: "–", 13.sp, C.house, FontWeight.Medium)
          T("kWh", 11.sp, C.muted)
        }
      }

      // Heating corner of the cellar. Opens the heating page.
      if (cfg.hasHeating) Hotspot(Spot.HEATING, 392f, 370f, 166f, 100f, onHeating) {
        // Just the hot water temperature, inside the boiler above its flame (the flame shows the burner).
        Box(Modifier.offset(u(98f), u(12f)).size(u(56f), u(26f)), contentAlignment = Alignment.Center) {
          val h = ui.heating
          T(h.hotWaterC?.let { "%.0f°".format(it) } ?: "–", 13.sp, if (h.burner) C.warn else C.text, FontWeight.Medium)
        }
      }

      // Laundry: running washer and dryer.
      val laundry = ui.appliances.filter { it.key == "washing_machine" || it.key == "dryer" }
      if (Cfg.c.hasLaundry) Column(Modifier.offset(u(564f), u(371f)).size(u(144f), u(33f))) {
        for (a in laundry.take(1)) ApplianceLabel(a)
        if (laundry.isEmpty()) T("Laundry", 11.sp, C.muted)
      }

      // Flow labels.
      val s = ui.solar
      if (cfg.hasWallbox) Label(u(150f), u(404f), "${HaViews.kwText(s.carKw)} kW", C.car)
      if (cfg.hasHomeBattery) Label(u(400f), u(474f), "Battery ${s.batteryPct?.let { "%.0f%%".format(it) } ?: "–"} · ${batteryText(s.batteryKw)}", Color(0xFFC4B5FD))
      if (hasGrid) Label(u(1000f), u(470f), gridText(s.gridKw), C.muted)
    }
  }
}

/** Seconds since shown, advanced about 12 times a second; frozen when animations are off. */
@Composable
internal fun sceneClock(reduceMotion: Boolean): State<Float> = produceState(0f, reduceMotion) {
  if (reduceMotion) return@produceState
  while (true) {
    delay(83L)
    value += 0.083f
  }
}

/** Test build: the next weather look every 8 seconds. */
@Composable
private fun demoSky(): Sky = produceState(Sky.Sunny) {
  var i = 0
  while (true) {
    value = Sky.entries[i++ % Sky.entries.size]
    delay(8_000)
  }
}.value

@Composable
private fun Label(x: Dp, y: Dp, text: String, color: Color) {
  T(text, 11.sp, color, FontWeight.Medium, Modifier.offset(x, y))
}

private fun batteryText(kw: Double?) = when {
  kw == null -> "–"
  kw < -0.05 -> "+${HaViews.kwText(kw)} kW"
  kw > 0.05 -> "−${HaViews.kwText(kw)} kW"
  else -> "idle"
}

private fun gridText(kw: Double?) = when {
  kw == null -> "Grid –"
  kw > 0.05 -> "Grid buying ${HaViews.kwText(kw)} kW"
  kw < -0.05 -> "Grid selling ${HaViews.kwText(kw)} kW"
  else -> "Grid 0.0 kW"
}

/** Status and, while running, the time left: two lines, as "Dishwasher · 1 h 20 min" is too wide for most rooms. */
internal fun applianceLines(a: ApplianceView): Pair<String, String?> {
  val name = when (a.key) {
    "washing_machine" -> "Washer"
    "dryer" -> "Dryer"
    "oven" -> "Oven"
    else -> "Dishwasher"
  }
  val left = a.finishAt?.let { ((it - System.currentTimeMillis()) / 60_000L).toInt() }
  return when (a.state) {
    "finished" -> "$name done" to null
    "pause" -> "$name paused" to null
    "actionrequired" -> "$name: check" to null
    else -> name to left?.let { (if (it <= 0) "< 1 min" else HaViews.durationText(it)) + " left" }
  }
}

@Composable
private fun ApplianceLabel(a: ApplianceView) {
  val (status, left) = applianceLines(a)
  T(status, 11.sp, C.house, FontWeight.Medium)
  left?.let { T(it, 11.sp, C.soft) }
}

@Composable
private fun RoomLabel(r: RoomState, appliances: List<ApplianceView>) {
  val lit = r.lightsOn > 0
  Column(Modifier.fillMaxSize().padding(horizontal = 4.dp, vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
    // Long names may take two lines (the layout counts on it when a floor is crowded); the attic is too low.
    T(r.room.title, 11.sp, if (lit) Color(0xFFF3D9B0) else C.muted, FontWeight.Medium, maxLines = if (r.room.floor == Floor.Attic) 1 else 2)
    r.tempC?.let { tc ->
      val target = r.targetC?.takeIf { r.heating }?.let { " → %.0f°".format(it) } ?: ""
      T("%.1f°".format(tc) + target, 13.sp, if (r.heating) C.warn else C.text)
    }
    when {
      r.openWindows.isNotEmpty() -> T(if (r.openWindows.size == 1) "Window open" else "${r.openWindows.size} open", 11.sp, if (r.heating) C.warn else C.house, FontWeight.Medium)
      appliances.isNotEmpty() -> ApplianceLabel(appliances.first())
      lit -> T("${r.lightsOn} on", 11.sp, WARM)
      // Same wording as the room panel: how far open, as Home Assistant counts it (0 = closed).
      r.shutterClosedPct != null && r.shutterClosedPct > 0 ->
        T(if (r.shutterClosedPct >= 100) "Shutter closed" else "Open ${100 - r.shutterClosedPct}%", 11.sp, C.soft)
    }
  }
}

// --- drawing (scene units) ----------------------------------------------------------------

private fun DrawScope.flow(path: Path, color: Color, width: Float, phase: Float, active: Boolean, reverse: Boolean = false) {
  if (!active) {
    drawPath(path, color.copy(alpha = 0.18f), style = Stroke(width * 0.7f))
    return
  }
  val off = (if (reverse) phase else -phase) * 16f
  drawPath(path, color, style = Stroke(width, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), off)))
}

private fun path(vararg pts: Float) = Path().apply {
  moveTo(pts[0], pts[1])
  var i = 2
  while (i < pts.size) { lineTo(pts[i], pts[i + 1]); i += 2 }
}

private fun DrawScope.drawHouse(ui: HaUi, sky: Sky) {
  val breath = 0.9f
  val night = Night.on
  // Sky, sun or moon, ground.
  drawRect(
    Brush.verticalGradient(
      if (night) listOf(Color(0xFF070B14), Color(0xFF101828), Color(0xFF1A1E28))
      else listOf(Color(0xFF16243A), Color(0xFF3B3A4A), Color(0xFF5A4A48)),
      0f, House.GROUND_Y,
    ),
    size = Size(House.W, House.GROUND_Y),
  )
  // Weather: sun or moon and stars only when the sky is clear or partly cloudy.
  if (sky.showSun && night) {
    for ((x, y) in listOf(220f to 40f, 300f to 120f, 610f to 30f, 760f to 70f, 840f to 120f, 200f to 150f, 690f to 110f)) {
      drawCircle(Color.White.copy(alpha = 0.5f * breath), 1.5f, Offset(x, y))
    }
    drawCircle(Color(0xFFE8E6DA), 16f, Offset(255f, 100f))
    drawCircle(Color(0xFF0B1120), 14f, Offset(263f, 95f))
  } else if (sky.showSun) {
    drawCircle(Brush.radialGradient(listOf(Color(0xFFFFD58A).copy(alpha = 0.45f), Color.Transparent), Offset(255f, 110f), 70f), 70f, Offset(255f, 110f))
    drawCircle(Color(0xFFFFCF7A), 20f, Offset(255f, 110f))
  }
  drawSkyTint(sky, night)
  drawRect(Brush.verticalGradient(listOf(Color(0xFF151310), Color(0xFF0C0B0A)), House.GROUND_Y, House.H), Offset(0f, House.GROUND_Y), Size(House.W, House.H - House.GROUND_Y))
  drawRect(Color(0xFF2E3A2C), Offset(0f, 352f), Size(House.W, 8f))

  // Garden and grid pole.
  drawRect(Color(0xFF2F4A2E), Offset(890f, 340f), Size(326f, 20f))
  drawCircle(Color(0xFF24382A), 58f, Offset(1110f, 250f)); drawCircle(Color(0xFF2B4231), 40f, Offset(1070f, 275f))
  drawRect(Color(0xFF3A2E24), Offset(1104f, 290f), Size(12f, 64f))
  if (hasGrid) {
    drawLine(Color(0xFF5B6672), Offset(1180f, 230f), Offset(1180f, 356f), 4f)
    drawLine(Color(0xFF5B6672), Offset(1166f, 242f), Offset(1194f, 242f), 4f)
  }

  // Carport, wallbox, car: only with a car or wallbox in tvhub.yaml.
  val cfg = Cfg.c
  if (hasCarport) {
    val w = ui.solar.wallbox
    val plugged = w.status == CarStatus.Charging || w.status == CarStatus.PluggedIn
    drawRoundRect(WALL, Offset(30f, 246f), Size(280f, 9f), CornerRadius(3f))
    drawLine(WALL, Offset(40f, 255f), Offset(40f, 356f), 6f); drawLine(WALL, Offset(300f, 255f), Offset(300f, 356f), 6f)
    if (cfg.hasWallbox) {
      drawRoundRect(Color(0xFF1E242B), Offset(48f, 282f), Size(26f, 40f), CornerRadius(5f))
      drawRoundRect(if (plugged) C.car else FRAME, Offset(48f, 282f), Size(26f, 40f), CornerRadius(5f), style = Stroke(1.5f))
    }
    val second = cfg.secondCar
    if (ui.secondCarOnWallbox && second != null) {
      // Both cars side by side at 62%: the second car next to the wallbox, the main car parked to its right.
      withTransform({ translate(-30f, 0f); scale(0.62f, 0.62f, Offset(110f, 364f)) }) { drawCarShape(second.shape, second.color, null) }
      if (cfg.hasCar) withTransform({ translate(85f, 0f); scale(0.62f, 0.62f, Offset(100f, 364f)) }) { drawCarShape(cfg.car.shape, cfg.car.color, ui.car.batteryPct) }
    } else if (cfg.hasCar) {
      drawCarShape(cfg.car.shape, cfg.car.color, ui.car.batteryPct)
    }
  }

  // Roof, with solar panels when there is solar.
  drawPath(path(310f, 160f, 600f, 50f, 890f, 160f).apply { close() }, Color(0xFF2A2F37))
  if (cfg.hasSolar) rotate(-20.77f, Offset(310f, 160f)) {
    val active = (ui.solar.solarKw ?: 0.0) > 0.05
    drawRect(if (active) Color(0xFF1B2A44) else Color(0xFF151C28), Offset(350f, 143f), Size(236f, 13f))
    drawRect(Color(0xFF3E5C8A), Offset(350f, 143f), Size(236f, 13f), style = Stroke(1f))
    for (i in 1..5) drawLine(Color(0xFF3E5C8A), Offset(350f + i * 39.3f, 143f), Offset(350f + i * 39.3f, 156f), 1f)
  }

  if (sky == Sky.Snow) drawSnowCover()

  // Interior, lit rooms, cellar.
  // Attic under the roof.
  drawPath(path(320f, 157f, 600f, 54f, 880f, 157f).apply { close() }, Color(0xFF151A21))
  drawRect(Color(0xFF11161D), Offset(House.HOUSE_X0, House.TOP_Y0), Size(House.HOUSE_X1 - House.HOUSE_X0, House.GROUND_Y1 - House.TOP_Y0))
  drawRect(Color(0xFF11161D), Offset(House.HOUSE_X0, House.GROUND_Y1), Size(House.STAIRS_X1 - House.HOUSE_X0, House.CELLAR_Y0 - House.GROUND_Y1))
  drawRect(Color(0xFF0F1318), Offset(House.HOUSE_X0, House.CELLAR_Y0), Size(House.HOUSE_X1 - House.HOUSE_X0, House.CELLAR_Y1 - House.CELLAR_Y0))
  for (r in ui.house) {
    val (y0, y1) = roomY(r)
    for ((ly0, ly1) in litBands(r)) {
      drawRect(LIT_ROOM, Offset(r.room.x0, ly0), Size(r.room.x1 - r.room.x0, ly1 - ly0))
      val cx = (r.room.x0 + r.room.x1) / 2
      drawCircle(WARM, 4.5f, Offset(cx, ly0 + 12f))
      drawLine(WARM, Offset(cx, ly0), Offset(cx, ly0 + 8f), 1.5f)
    }
    drawWindow(r)
  }
  // Walls and floors.
  drawLine(WALL, Offset(House.STAIRS_X1, House.TOP_Y1), Offset(House.HOUSE_X1, House.TOP_Y1), 3f)
  // Stairwell wall over all three floors, room walls, cellar dividers.
  drawLine(WALL, Offset(House.STAIRS_X1, House.TOP_Y0), Offset(House.STAIRS_X1, House.CELLAR_Y1), 3f)
  for (r in ui.house) {
    val (y0, y1) = roomY(r)
    if (r.room.x0 > House.STAIRS_X1 && r.room.floor != Floor.Attic) drawLine(WALL, Offset(r.room.x0, y0), Offset(r.room.x0, y1), 3f)
  }
  if (Cfg.c.hasLaundry) drawLine(WALL, Offset(560f, House.CELLAR_Y0), Offset(560f, House.CELLAR_Y1), 3f)
  // Stairs: one flight per floor.
  for (f in listOf(Floor.Top, Floor.Ground, Floor.Cellar)) {
    val (fy0, fy1) = House.floorY(f)
    val steps = 6
    val stepW = 44f / steps
    val stepH = (fy1 - fy0 - 14f) / steps
    val pts = FloatArray(steps * 4 + 2)
    var x = if (f == Floor.Ground) 384f else 338f
    val dir = if (f == Floor.Ground) -1f else 1f
    var y = fy1 - 1f
    pts[0] = x; pts[1] = y
    for (i in 0 until steps) {
      y -= stepH; pts[4 * i + 2] = x; pts[4 * i + 3] = y
      x += dir * stepW; pts[4 * i + 4] = x; pts[4 * i + 5] = y
    }
    drawPath(path(*pts), Color(0xFF5B6672), style = Stroke(2f))
  }
  drawRect(FRAME, Offset(House.HOUSE_X0, House.TOP_Y0), Size(House.HOUSE_X1 - House.HOUSE_X0, House.GROUND_Y1 - House.TOP_Y0), style = Stroke(4f))
  drawRect(WALL, Offset(House.HOUSE_X0, House.CELLAR_Y0), Size(House.HOUSE_X1 - House.HOUSE_X0, House.CELLAR_Y1 - House.CELLAR_Y0), style = Stroke(3f))
  drawLine(FRAME, Offset(320f, 158f), Offset(880f, 158f), 3f)

  // Fuse box on the hall wall: where the house consumption line ends.
  if (cfg.hasMeter || cfg.energy.housePower.isNotEmpty()) drawFuseBox()
  if (cfg.hasEnergy) drawInverter()
  if (cfg.hasHomeBattery) drawHomeBattery(ui)
  if (cfg.hasHeating) drawBoiler(ui.heating.burner)
  val runningKeys = ui.appliances.filter { it.state == "run" }.map { it.key }.toSet()

  // Cellar: washer, dryer.
  fun drum(x: Float, running: Boolean, color: Color) {
    drawRoundRect(Color(0xFF1E242B), Offset(x, 404f), Size(56f, 62f), CornerRadius(6f))
    drawRoundRect(if (running) color else FRAME, Offset(x, 404f), Size(56f, 62f), CornerRadius(6f), style = Stroke(1.5f))
    val c = Offset(x + 28f, 438f)
    drawCircle(GLASS, 18f, c)
    drawCircle(if (running) color else FRAME, 18f, c, style = Stroke(2f))
  }
  if (Cfg.c.hasLaundry) {
    drum(570f, "washing_machine" in runningKeys, C.house)
    drum(640f, "dryer" in runningKeys, C.solar)
  }

  // Kitchen: counter, oven and dishwasher, always drawn; lit while running, dot when done.
  val states = ui.appliances.associate { it.key to it.state }
  if (!Cfg.c.hasKitchenUnits || !kitchenFits(ui)) return
  val dx = kitchenDx(ui)
  drawRect(Color(0xFF3A444F), Offset(748f + dx, 314f), Size(120f, 4f))
  fun unit(x: Float, key: String, color: Color) {
    val st = states[key]
    val running = st == "run"
    drawRoundRect(Color(0xFF1E242B), Offset(x, 318f), Size(42f, 40f), CornerRadius(4f))
    drawRoundRect(if (st != null) color else FRAME, Offset(x, 318f), Size(42f, 40f), CornerRadius(4f), style = Stroke(1.5f))
    drawLine(if (running) color else FRAME, Offset(x + 6f, 323f), Offset(x + 36f, 323f), 2f) // handle
    if (st == "finished") drawCircle(Color(0xFF6EE7B7), 3f, Offset(x + 36f, 352f))
  }
  unit(754f + dx, "oven", C.warn)
  drawRoundRect(GLASS, Offset(760f + dx, 328f), Size(30f, 22f), CornerRadius(2f)) // oven window
  unit(806f + dx, "dishwasher", C.house)


}

/** Everything that moves, drawn over the static house each clock tick. */
private fun DrawScope.drawMoving(ui: HaUi, phase: Float, breath: Float) {
  for (r in ui.house) {
    val share = if (r.lights > 0) r.lightsOn.toFloat() / r.lights else 1f
    for ((y0, y1) in litBands(r)) {
      val c = Offset((r.room.x0 + r.room.x1) / 2, y0 + (y1 - y0) * 0.45f)
      val rad = maxOf(r.room.x1 - r.room.x0, y1 - y0) * 0.75f
      // Clipped to the room, so light never spills into the neighbours.
      clipRect(r.room.x0, y0, r.room.x1, y1) {
        drawCircle(Brush.radialGradient(listOf(WARM.copy(alpha = (0.25f + 0.3f * share) * breath), Color.Transparent), c, rad), rad, c)
      }
    }
  }
  val w = ui.solar.wallbox
  val charging = w.status == CarStatus.Charging && Cfg.c.hasWallbox
  if (charging) drawCircle(C.car.copy(alpha = breath), 3f, Offset(61f, 292f))
  if (charging || (w.status == CarStatus.PluggedIn && Cfg.c.hasWallbox)) {
    val cable = if (ui.secondCarOnWallbox) Path().apply { moveTo(74f, 312f); cubicTo(80f, 336f, 84f, 342f, 88f, 344f) }
      else Path().apply { moveTo(74f, 312f); cubicTo(90f, 330f, 100f, 330f, 112f, 322f) }
    flow(cable, C.car, 3f, phase * 0.5f, charging)
  }
  val burner = ui.heating.burner
  if (Cfg.c.hasHeating) drawFlame(burner, breath)
  val runningKeys = ui.appliances.filter { it.state == "run" }.map { it.key }.toSet()
  val dx = kitchenDx(ui)
  if ("oven" in runningKeys && kitchenFits(ui)) {
    drawRoundRect(C.warn.copy(alpha = 0.35f + 0.4f * breath), Offset(760f + dx, 328f), Size(30f, 22f), CornerRadius(2f))
    for (i in 0..2) drawLine(C.warn.copy(alpha = 0.6f * breath), Offset(766f + dx + i * 9f, 312f - 4f * breath), Offset(766f + dx + i * 9f, 306f - 4f * breath), 1.5f)
  }
  if ("dishwasher" in runningKeys && kitchenFits(ui)) {
    // Spray drops rising inside the door.
    for (i in 0..3) {
      val t = (phase + i * 0.25f) % 1f
      drawCircle(C.house.copy(alpha = 1f - t), 2f, Offset(814f + dx + i * 8f, 352f - 22f * t))
    }
  }
  for ((x, key, color) in listOf(Triple(570f, "washing_machine", C.house), Triple(640f, "dryer", C.solar))) {
    if (key !in runningKeys || !Cfg.c.hasLaundry) continue
    val c = Offset(x + 28f, 438f)
    rotate(phase * 360f, c) { drawArc(color, 180f, 180f, false, Offset(c.x - 11f, c.y - 11f), Size(22f, 22f), style = Stroke(3f)) }
  }

  // Energy flows: roof -> inverter -> battery / house / wallbox / grid.
  val s = ui.solar
  fun on(v: Double?) = v != null && abs(v) > 0.05
  val c = Cfg.c
  if (c.hasSolar) flow(path(336f, 150f, 322f, 166f, 322f, 401f, 398f, 401f), C.solar, 3.5f, phase, on(s.solarKw))
  if (c.hasHomeBattery) flow(path(432f, 401f, 442f, 401f), C.battery, 3f, phase, on(s.batteryKw), reverse = (s.batteryKw ?: 0.0) > 0)
  if (c.energy.housePower.isNotEmpty()) {
    flow(path(415f, 384f, 415f, 340f), C.house, 3f, phase, on(s.houseKw))
    if (on(s.houseKw)) drawCircle(C.house.copy(alpha = breath), 2.5f, Offset(415f, 324f))
  }
  if (c.hasWallbox) flow(path(404f, 418f, 404f, 442f, 61f, 442f, 61f, 322f), C.car, 3f, phase, on(s.carKw))
  if (hasGrid) flow(path(426f, 418f, 426f, 488f, 1180f, 488f, 1180f, 360f), C.muted, 2.5f, phase, on(s.gridKw), reverse = (s.gridKw ?: 0.0) > 0)
}

private fun DrawScope.drawFuseBox() {
  drawRoundRect(Color(0xFF1E242B), Offset(406f, 316f), Size(18f, 24f), CornerRadius(3f))
  drawRoundRect(C.house, Offset(406f, 316f), Size(18f, 24f), CornerRadius(3f), style = Stroke(1.5f))
  for (i in 0..2) drawLine(C.house.copy(alpha = 0.6f), Offset(410f, 330f + i * 3f), Offset(420f, 330f + i * 3f), 1f)
}

/** Inverter (or just the house connection without solar): where the energy flows start. */
private fun DrawScope.drawInverter() {
  drawRoundRect(Color(0xFF1E242B), Offset(398f, 384f), Size(34f, 34f), CornerRadius(4f))
  drawRoundRect(C.solar, Offset(398f, 384f), Size(34f, 34f), CornerRadius(4f), style = Stroke(1.5f))
  drawPath(path(408f, 401f, 413f, 395f, 413f, 407f, 418f, 401f), C.solar, style = Stroke(1.5f))
}

private fun DrawScope.drawHomeBattery(ui: HaUi) {
  val pct = ((ui.solar.batteryPct ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f)
  drawRoundRect(Color(0xFF1E242B), Offset(442f, 380f), Size(36f, 84f), CornerRadius(5f))
  drawRoundRect(C.battery, Offset(442f, 380f), Size(36f, 84f), CornerRadius(5f), style = Stroke(1.5f))
  if (pct > 0f) drawRoundRect(C.battery.copy(alpha = 0.7f), Offset(446f, 460f - 76f * pct), Size(28f, 76f * pct), CornerRadius(3f))
}

private fun DrawScope.drawBoiler(burner: Boolean) {
  drawRoundRect(Color(0xFF1E242B), Offset(490f, 380f), Size(56f, 84f), CornerRadius(6f))
  drawRoundRect(if (burner) C.warn else Color(0xFF5B6672), Offset(490f, 380f), Size(56f, 84f), CornerRadius(6f), style = Stroke(1.5f))
}

/** The boiler's flame: filled and flickering while the burner runs. */
private fun DrawScope.drawFlame(burner: Boolean, breath: Float) {
  val flame = Path().apply { moveTo(518f, 452f); cubicTo(508f, 444f, 516f, 434f, 518f, 426f - (if (burner) 4f * breath else 0f)); cubicTo(524f, 434f, 530f, 444f, 518f, 452f) }
  drawPath(flame, if (burner) C.warn.copy(alpha = breath) else Color(0xFF5B6672), style = if (burner) androidx.compose.ui.graphics.drawscope.Fill else Stroke(1.5f))
}

/** A grid connection is shown when grid power is configured. */
private val hasGrid get() = Cfg.c.energy.gridPower.isNotEmpty()

private fun roomY(r: RoomState) = House.roomY(r.room)

/** The fuse box hangs in the first ground-floor room; its spot sits under that room's. */
private fun isFuseRoom(r: HouseRoom) = r.floor == Floor.Ground && r.toFloor == null && r.x0 <= RoomLayout.FUSE_X && r.x1 > RoomLayout.FUSE_X

/** Shift of the kitchen counter from its place against the house's right wall to the kitchen's right wall. */
/** The counter is drawn only in a kitchen wide enough for it (or none: then at the house's right wall). */
private fun kitchenFits(ui: HaUi) = ui.house.firstOrNull { it.room.key == "kitchen" }?.room?.let { it.x1 - it.x0 >= RoomLayout.KITCHEN_UNITS_W - 2f } ?: true

private fun kitchenDx(ui: HaUi) = (ui.house.firstOrNull { it.room.key == "kitchen" }?.room?.x1 ?: House.HOUSE_X1) - House.HOUSE_X1

/** Vertical bands to light: per floor for the stairwell, the whole room otherwise. */
private fun litBands(r: RoomState): List<Pair<Float, Float>> = when {
  r.room.floorLights.isNotEmpty() -> r.litFloors.map { House.floorY(it) }
  r.lightsOn > 0 -> listOf(roomY(r))
  else -> emptyList()
}

/** A window on the room's back wall: shutter slats as far as it is closed, blue frame when open. */
private fun DrawScope.drawWindow(r: RoomState) {
  if (r.room.floor == Floor.Cellar || r.room.toFloor != null) return
  val (y0, y1) = roomY(r)
  val wide = r.room.x1 - r.room.x0 > 100f
  var ww = if (wide) 50f else 26f
  var x = r.room.x1 - ww - 10f
  if (isFuseRoom(r.room)) {
    // Keep clear of the fuse box and its kWh label; no window when the room is too narrow for both.
    x = maxOf(x, FUSE_TEXT_X1)
    ww = minOf(ww, r.room.x1 - 6f - x)
    if (ww < 16f) return
  }
  val y = y0 + (y1 - y0) * (if (r.room.key == "kitchen") 0.3f else 0.38f)
  val h = if (r.room.key == "kitchen") 24f else (y1 - y0) * 0.42f
  drawRect(GLASS, Offset(x, y), Size(ww, h))
  val open = r.openWindows.isNotEmpty()
  drawRect(if (open) (if (r.heating) C.warn else C.house) else Color(0xFF5B6672), Offset(x, y), Size(ww, h), style = Stroke(if (open) 2.5f else 1f))
  if (open) drawLine(C.house, Offset(x + ww, y), Offset(x + ww + 8f, y + 6f), 2f)
  val closed = (r.shutterClosedPct ?: 0) / 100f
  val slats = (h * closed / 6f).toInt()
  for (i in 0 until slats) drawLine(SLAT, Offset(x, y + 3f + i * 6f), Offset(x + ww, y + 3f + i * 6f), 2.5f)
}

/** A car under the carport, side view; [color] is ARGB from tvhub.yaml (null = the shape's default). */
private fun DrawScope.drawCarShape(shape: CarShape, color: Long?, socPct: Double?) = when (shape) {
  CarShape.Crossover -> drawCrossover(color?.let { Color(it) } ?: CROSSOVER_BODY, socPct)
  CarShape.Hatchback -> drawHatchback(color?.let { Color(it) } ?: HATCHBACK_BODY, socPct)
}

private val CROSSOVER_BODY = Color(0xFF2B3540)
private val HATCHBACK_BODY = Color(0xFF3E5A6E)

/** Small upright hatchback; battery bar under the windows when the car reports one. */
private fun DrawScope.drawHatchback(bodyColor: Color, socPct: Double?) {
  val body = Path().apply {
    moveTo(110f, 350f); lineTo(110f, 330f); cubicTo(110f, 324f, 114f, 321f, 122f, 320f); lineTo(152f, 316f)
    lineTo(170f, 298f); lineTo(250f, 296f); cubicTo(258f, 296f, 262f, 302f, 264f, 312f)
    lineTo(270f, 326f); lineTo(270f, 350f); close()
  }
  drawPath(body, bodyColor)
  drawPath(path(160f, 316f, 174f, 302f, 212f, 302f, 212f, 316f).apply { close() }, Color(0xFF12161B))
  drawPath(path(218f, 316f, 218f, 302f, 248f, 301f, 256f, 316f).apply { close() }, Color(0xFF12161B))
  if (socPct == null) drawLine(Color(0xFF9FB4C4), Offset(122f, 334f), Offset(262f, 334f), 2f)
  else {
    drawRoundRect(C.carLine, Offset(130f, 331f), Size(124f, 6f), CornerRadius(3f))
    drawRoundRect(C.car, Offset(130f, 331f), Size(124f * (socPct / 100.0).toFloat().coerceIn(0f, 1f), 6f), CornerRadius(3f))
  }
  for (cx in listOf(142f, 244f)) {
    drawCircle(Color(0xFF0B0F14), 12f, Offset(cx, 351f))
    drawCircle(FRAME, 12f, Offset(cx, 351f), style = Stroke(3f))
  }
}

/** Crossover/SUV, battery bar along the body. */
private fun DrawScope.drawCrossover(bodyColor: Color, socPct: Double?) {
  val body = Path().apply {
    moveTo(100f, 350f); lineTo(100f, 336f); cubicTo(100f, 330f, 106f, 326f, 114f, 325f); lineTo(150f, 318f)
    cubicTo(160f, 306f, 176f, 302f, 192f, 302f); lineTo(238f, 302f); cubicTo(252f, 302f, 262f, 310f, 270f, 322f)
    lineTo(282f, 328f); lineTo(282f, 350f); close()
  }
  drawPath(body, bodyColor)
  drawPath(path(160f, 320f, 176f, 308f, 232f, 308f, 246f, 320f).apply { close() }, Color(0xFF12161B))
  drawRoundRect(C.carLine, Offset(132f, 333f), Size(124f, 6f), CornerRadius(3f))
  socPct?.let { drawRoundRect(C.car, Offset(132f, 333f), Size(124f * (it / 100.0).toFloat().coerceIn(0f, 1f), 6f), CornerRadius(3f)) }
  for (cx in listOf(136f, 252f)) {
    drawCircle(Color(0xFF0B0F14), 13f, Offset(cx, 351f))
    drawCircle(FRAME, 13f, Offset(cx, 351f), style = Stroke(3f))
  }
}

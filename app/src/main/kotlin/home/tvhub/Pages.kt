package home.tvhub

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import home.tvhub.ha.Cfg
import home.tvhub.ha.CarStatus
import home.tvhub.ha.EnergyDetail
import home.tvhub.ha.HaViews
import home.tvhub.ha.House
import home.tvhub.ha.Meter
import home.tvhub.ha.MeterDay
import home.tvhub.ha.RoomItem
import home.tvhub.ha.RoomState
import home.tvhub.ha.SolarView
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

// --- shared page parts --------------------------------------------------------------------

private val PanelShape = RoundedCornerShape(14.dp)

/** Focusable button; the first one on a page takes focus when the page opens. */
@Composable
internal fun PageButton(text: String, modifier: Modifier = Modifier, accent: Color = C.text, onClick: () -> Unit) {
  val shape = RoundedCornerShape(12.dp)
  Surface(
    onClick = onClick,
    modifier = modifier,
    shape = ClickableSurfaceDefaults.shape(shape),
    colors = ClickableSurfaceDefaults.colors(
      containerColor = C.card, focusedContainerColor = Color(0xFF1C2530), contentColor = accent, focusedContentColor = accent,
    ),
    border = ClickableSurfaceDefaults.border(
      border = Border(BorderStroke(1.dp, C.line), shape = shape),
      focusedBorder = Border(BorderStroke(2.dp, C.focus), shape = shape),
    ),
    scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
  ) {
    T(text, 14.sp, accent, FontWeight.Medium, Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
  }
}

@Composable
private fun PageFrame(title: String, subtitle: String?, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
  val first = remember { FocusRequester() }
  Column(Modifier.fillMaxSize().padding(horizontal = 28.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      PageButton("‹ Home", Modifier.focusRequester(first), onClick = onBack)
      Spacer(Modifier.width(16.dp))
      T(title, 28.sp, weight = FontWeight.Light)
      subtitle?.let {
        Spacer(Modifier.width(14.dp))
        T(it, 13.sp, C.muted)
      }
    }
    content()
  }
  LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
}

@Composable
private fun Panel(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
  Column(
    modifier.clip(PanelShape).background(C.card).border(1.dp, C.line, PanelShape).padding(horizontal = 14.dp, vertical = 10.dp),
    verticalArrangement = Arrangement.spacedBy(3.dp),
  ) {
    T(title, 12.sp, C.muted)
    content()
  }
}

@Composable
private fun Big(text: String, color: Color = C.text, size: TextUnit = 18.sp) = T(text, size, color, FontWeight.Medium)

@Composable
private fun Small(text: String, color: Color = C.soft) = T(text, 12.sp, color)

private fun d0(v: Double?, unit: String = "") = v?.let { "%.0f".format(it) + unit } ?: "–"
private fun d1(v: Double?, unit: String = "") = v?.let { "%.1f".format(it) + unit } ?: "–"

// --- room sheet ---------------------------------------------------------------------------

/** Side panel for one room: climate, windows, all lights, then every light and shutter. */
@Composable
fun RoomSheet(r: RoomState, onItem: (RoomItem) -> Unit, onCall: HaCall, modifier: Modifier) {
  val first = remember { FocusRequester() }
  Column(
    // Opaque: at 97 % the weather row and launcher icons behind it showed through.
    modifier.fillMaxHeight().width(330.dp)
      .background(C.bg)
      .border(1.dp, C.line)
      .padding(horizontal = 18.dp, vertical = 18.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    T(r.room.title, 24.sp, weight = FontWeight.Light)
    val climate = listOfNotNull(
      r.tempC?.let { "%.1f°".format(it) },
      r.targetC?.let { "target %.1f°".format(it) },
      r.humidity?.let { "%.0f%% humidity".format(it) },
    ).joinToString(" · ")
    if (climate.isNotEmpty()) Small(climate + if (r.heating) " · heating" else "", if (r.heating) C.warn else C.soft)
    if (r.openWindows.isNotEmpty()) Small("Open: " + r.openWindows.joinToString(), C.house)
    if (r.shuttersOffline) Small("Shutters offline in Home Assistant", C.muted)
    val lights = r.items.filter { it.isLight && !it.offline }
    if (lights.isNotEmpty()) {
      val anyOn = lights.any { it.on }
      PageButton(if (anyOn) "All lights off" else "All lights on", Modifier.fillMaxWidth().focusRequester(first), WARM_TEXT) {
        for (l in lights) if (l.on == anyOn) onCall("light", if (anyOn) "turn_off" else "turn_on", l.entity.id, null)
      }
    }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      r.items.forEachIndexed { i, item ->
        RoomChip(item, { onItem(item) }, Modifier.fillMaxWidth().then(if (lights.isEmpty() && i == 0) Modifier.focusRequester(first) else Modifier), onCall)
      }
      if (r.items.isEmpty()) Small("No lights or shutters in this room.", C.muted)
      if (r.items.any { it.adjustable && !it.offline }) Small("Hold OK to dim or roll, then ▲▼", C.muted)
    }
  }
  LaunchedEffect(r.room.key) { runCatching { first.requestFocus() } }
}

private val WARM_TEXT = Color(0xFFFFC56B)

// --- car ----------------------------------------------------------------------------------

@Composable
fun CarPage(ha: HaUi, reduceMotion: Boolean, onBack: () -> Unit, onCall: HaCall) {
  val c = ha.carDetail
  val w = ha.solar.wallbox
  PageFrame(Cfg.c.car.name, c.updated?.let { "car data from " + it.take(16).replace('T', ' ') } ?: if (c.online) null else "car data offline", onBack) {
    if (ha.secondCarOnWallbox) {
      Row(Modifier.fillMaxWidth().background(C.carCard, PanelShape).border(1.dp, C.carLine, PanelShape).padding(12.dp)) {
        Small(
          "The ${Cfg.c.secondCar?.name} is on the wallbox: " + when (w.status) {
            CarStatus.Charging -> "charging ${HaViews.kwText(w.kw)} kW, ${d1(ha.evcc?.sessionKwh ?: ha.energy.sessionKwh, " kWh")} this session."
            else -> "plugged in, not charging."
          } + (ha.evcc?.modeLabel?.let { " evcc mode: $it." } ?: ""),
          C.text,
        )
      }
    }
    if (!c.online) {
      Row(Modifier.fillMaxWidth().background(C.warn.copy(alpha = 0.12f), PanelShape).border(1.dp, C.warn.copy(alpha = 0.5f), PanelShape).padding(12.dp)) {
        Small("The car integration is offline in Home Assistant, so car values are missing. Wallbox data still works.", C.text)
      }
    }
    Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
      Column(Modifier.width(400.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.fillMaxWidth().height(130.dp).clip(PanelShape).background(C.carCard).border(1.dp, C.carLine, PanelShape)) {
          val mainPlugged = !ha.secondCarOnWallbox && (w.status == CarStatus.Charging || w.status == CarStatus.PluggedIn)
          CarSide(c.socPct, mainPlugged && w.status == CarStatus.Charging, mainPlugged, reduceMotion)
        }
        Row(verticalAlignment = Alignment.Bottom) {
          T(d0(c.socPct, "%"), 44.sp, C.car, FontWeight.Light)
          Spacer(Modifier.width(14.dp))
          Column { Big(d0(c.rangeKm, " km")); Small("range", C.carMuted) }
          Spacer(Modifier.weight(1f))
          Column(horizontalAlignment = Alignment.End) {
            Big(if (ha.secondCarOnWallbox) "0.0 kW" else "${HaViews.kwText(w.kw)} kW")
            Small(if (ha.secondCarOnWallbox) "wallbox: ${Cfg.c.secondCar?.name.orEmpty()}" else w.amps?.let { "%.0f A at the wallbox".format(it) } ?: "wallbox", C.carMuted)
          }
        }
        TargetBar(c.socPct, c.acLimit, Modifier.fillMaxWidth().height(10.dp))
        Small(
          when {
            c.chargeMinutes != null -> "${d0(c.acLimit, "%")} (AC target) in ${HaViews.durationText(c.chargeMinutes)}"
            else -> "AC target ${d0(c.acLimit, "%")} · DC target ${d0(c.dcLimit, "%")}"
          },
          C.text,
        )
        Small("This session ${d1(ha.energy.sessionKwh, " kWh")} · wallbox total ${d0(ha.energy.wallboxTotalKwh, " kWh")}", C.muted)
      }
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          Panel("Doors and windows", Modifier.weight(1f)) {
            Big(when (c.locked) { true -> "Locked"; false -> "Unlocked"; null -> "–" }, if (c.locked == false) C.warn else C.text)
            Small(
              when {
                !c.online -> "–"
                c.openDoors.isEmpty() && c.openWindows.isEmpty() -> "Doors, windows, trunk and hood closed"
                else -> "Open: " + (c.openDoors + c.openWindows).joinToString()
              },
            )
          }
          Panel("Tyres", Modifier.weight(1f)) {
            Big(if (!c.online) "–" else if (c.lowTyres.isEmpty()) "Pressure OK" else "Low pressure", if (c.lowTyres.isEmpty()) C.text else C.warn)
            Small(if (c.lowTyres.isEmpty()) "All four tyres" else c.lowTyres.joinToString())
          }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          Panel("Climate", Modifier.weight(1f)) {
            Big(when (c.climateOn) { true -> "On · ${d0(c.setTempC, "°")}"; false -> "Off · set to ${d0(c.setTempC, "°")}"; null -> "–" })
            Small(listOfNotNull(c.defrost?.let { "defrost " + if (it) "on" else "off" }, c.wheelHeat?.let { "wheel heating " + if (it) "on" else "off" }).joinToString(" · ").ifEmpty { "–" })
          }
          Panel("Next departure", Modifier.weight(1f)) {
            Big(if (c.departureOn == true) c.departureTime ?: "–" else if (c.departureOn == false) "Off" else "–")
            Small(listOfNotNull(c.departureDays, c.departureTempC?.let { "pre-heat to %.0f°".format(it) }).joinToString(" · ").ifEmpty { "–" })
          }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          Panel("Driving", Modifier.weight(1f)) {
            Big(c.today ?: "–")
            Small(listOfNotNull(c.consumption, c.odometerKm?.let { "%,.0f km total".format(it) }).joinToString(" · ").ifEmpty { "–" })
          }
          Panel("Battery and warnings", Modifier.weight(1f)) {
            Big(c.healthPct?.let { "Health %.0f%%".format(it) } ?: "Health –")
            Small(if (!c.online) "–" else if (c.warnings.isEmpty()) "No warnings" else c.warnings.joinToString(), if (c.warnings.isEmpty()) C.soft else C.warn)
          }
        }
        c.location?.let { Small("Location: $it", C.muted) }
      }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      if (c.climateOn == true) PageButton("Stop climate") { onCall("switch", "turn_off", House.Car.CLIMATE_SWITCH, null) }
      else PageButton("Pre-heat now") { onCall("switch", "turn_on", House.Car.CLIMATE_SWITCH, null) }
      if (c.locked == false) PageButton("Lock", accent = C.warn) { onCall("lock", "lock", House.Car.LOCK, null) }
      PageButton("Refresh car data") { onCall("button", "press", House.Car.REFRESH, null) }
    }
  }
}

/** Side view of the car with its battery bar and, when plugged in, the cable to the wallbox. */
@Composable
private fun CarSide(soc: Double?, charging: Boolean, plugged: Boolean, reduceMotion: Boolean) {
  val clock = sceneClock(reduceMotion)
  Canvas(Modifier.fillMaxSize()) {
    val phase = clock.value % 1f
    val sc = size.height / 236f
    val dx = (size.width - 560f * sc) / 2
    fun o(x: Float, y: Float) = Offset(dx + x * sc, y * sc)
    drawRect(Color(0xFF0F1A16), o(0f, 196f), Size(size.width, 40f * sc))
    drawRoundRect(Color(0xFF1E242B), o(30f, 92f), Size(40f * sc, 64f * sc), CornerRadius(8f * sc))
    drawRoundRect(if (plugged) C.car else Color(0xFF3A444F), o(30f, 92f), Size(40f * sc, 64f * sc), CornerRadius(8f * sc), style = Stroke(2f * sc))
    if (plugged) {
      val cable = Path().apply { moveTo(o(70f, 140f).x, o(70f, 140f).y); cubicTo(o(100f, 170f).x, o(100f, 170f).y, o(120f, 168f).x, o(120f, 168f).y, o(140f, 150f).x, o(140f, 150f).y) }
      drawPath(cable, C.car, style = Stroke(4f * sc, cap = StrokeCap.Round,
        pathEffect = if (charging) androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(8f * sc, 8f * sc), -phase * 16f * sc) else null))
    }
    val body = Path().apply {
      val pts = listOf(120f to 194f, 120f to 168f, 144f to 148f, 210f to 136f, 260f to 104f, 392f to 102f, 456f to 140f, 490f to 150f, 512f to 172f, 512f to 194f)
      pts.forEachIndexed { i, (x, y) -> val p = o(x, y); if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) }
      close()
    }
    drawPath(body, Color(0xFF2B3540))
    val win = Path().apply { listOf(226f to 136f, 256f to 112f, 384f to 112f, 414f to 136f).forEachIndexed { i, (x, y) -> val p = o(x, y); if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) }; close() }
    drawPath(win, Color(0xFF0F151B))
    drawRoundRect(C.carLine, o(220f, 160f), Size(260f * sc, 10f * sc), CornerRadius(5f * sc))
    soc?.let { drawRoundRect(C.car, o(220f, 160f), Size(260f * sc * (it / 100.0).toFloat().coerceIn(0f, 1f), 10f * sc), CornerRadius(5f * sc)) }
    for (cx in listOf(178f, 452f)) {
      drawCircle(Color(0xFF0B0F14), 24f * sc, o(cx, 196f))
      drawCircle(Color(0xFF3A444F), 24f * sc, o(cx, 196f), style = Stroke(5f * sc))
    }
  }
}



// --- energy -------------------------------------------------------------------------------

@Composable
fun EnergyPage(ha: HaUi, reduceMotion: Boolean, onBack: () -> Unit) {
  val s = ha.solar
  val e = ha.energy
  PageFrame("Energy", listOfNotNull(ownShareText(s, e), e.inverterStatus).joinToString(" · ").ifEmpty { null }, onBack) {
    Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
      Column(Modifier.width(540.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.fillMaxWidth().height(190.dp).clip(PanelShape).background(C.card).border(1.dp, C.line, PanelShape)) {
          Flows(ha, reduceMotion)
        }
        Panel("Today: solar and use", Modifier.fillMaxWidth().weight(1f)) {
          DayChart(ha.solarHistory, ha.houseHistory, Modifier.fillMaxWidth().weight(1f))
          Row { Small("00", C.muted); Spacer(Modifier.weight(1f)); Small("12", C.muted); Spacer(Modifier.weight(1f)); Small("24", C.muted) }
        }
      }
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Panel("Today", Modifier.fillMaxWidth()) {
          Big("Solar ${d1(s.todayKwh, " kWh")}", C.solar)
          Small("Battery in ${d1(e.batteryInKwh, " kWh")} · out ${d1(e.batteryOutKwh, " kWh")}")
          Small("Wallbox session ${d1(e.sessionKwh, " kWh")}")
        }
        Panel("Roof strings", Modifier.fillMaxWidth()) {
          Big("PV 1 ${d1(e.pv1Kw, " kW")} · PV 2 ${d1(e.pv2Kw, " kW")}")
          Small("${d0(e.pv1V, " V")} · ${d0(e.pv2V, " V")}")
        }
        Panel("Home battery", Modifier.fillMaxWidth()) {
          val b = s.batteryKw
          Big("${d0(s.batteryPct, "%")} · " + when { b == null -> "–"; b < -0.05 -> "charging ${HaViews.kwText(b)} kW"; b > 0.05 -> "discharging ${HaViews.kwText(b)} kW"; else -> "idle" }, C.battery)
          Small(e.batteryStatus ?: "–")
        }
        Panel("Grid", Modifier.fillMaxWidth()) {
          val g = s.gridKw
          Big(when { g == null -> "–"; g > 0.05 -> "Buying ${HaViews.kwText(g)} kW"; g < -0.05 -> "Selling ${HaViews.kwText(g)} kW"; else -> "0.0 kW" })
        }
      }
    }
  }
}

/** Sources on the left, uses on the right, ribbons as wide as the power. */
/**
 * Share of the house load (wallbox included) not bought from the grid, from the live power values.
 * The self_sufficiency sensor is only a fallback: many integrations update it rarely or per day.
 */
private fun ownShareText(s: SolarView, e: EnergyDetail): String? {
  val house = s.houseKw
  val grid = s.gridKw
  if (house == null || grid == null || house < 0.05) return e.selfPct?.let { "Self-sufficiency %.0f%%".format(it) }
  val pct = ((house - max(grid, 0.0)) / house * 100).coerceIn(0.0, 100.0)
  val source = if ((s.batteryKw ?: 0.0) > 0.05) "from solar and battery" else "from the roof"
  return "%.0f%% %s right now".format(pct, source)
}

@Composable
private fun Flows(ha: HaUi, reduceMotion: Boolean) {
  val s = ha.solar
  val clock = sceneClock(reduceMotion)
  val car = max(s.carKw ?: 0.0, 0.0)
  val house = max((s.houseKw ?: 0.0) - car, 0.0)
  val battIn = max(-(s.batteryKw ?: 0.0), 0.0)
  val battOut = max(s.batteryKw ?: 0.0, 0.0)
  val buy = max(s.gridKw ?: 0.0, 0.0)
  val sell = max(-(s.gridKw ?: 0.0), 0.0)
  val sources = listOf(Triple("Solar", max(s.solarKw ?: 0.0, 0.0), C.solar), Triple("Battery", battOut, C.battery), Triple("Grid", buy, C.muted))
  val uses = listOf(Triple("House", house, C.house), Triple("Wallbox", car, C.car), Triple("Battery", battIn, C.battery), Triple("Export", sell, C.muted))
  Box(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 10.dp)) {
    Canvas(Modifier.fillMaxSize().padding(horizontal = 96.dp)) {
      val phase = clock.value % 1f
      val total = max(sources.sumOf { it.second }, max(uses.sumOf { it.second }, 0.1)).toFloat()
      val scale = size.height * 0.8f / total
      // Pair sources to uses in order, like a simple Sankey.
      val src = sources.map { it.second.toFloat() * scale }.toMutableList()
      val dst = uses.map { it.second.toFloat() * scale }.toMutableList()
      var i = 0; var j = 0
      var srcY = 0f; var dstY = 0f
      while (i < src.size && j < dst.size) {
        val w = minOf(src[i], dst[j])
        if (w > 0.5f) {
          val color = uses[j].third
          val p = Path().apply {
            moveTo(0f, srcY + w / 2); cubicTo(size.width / 2, srcY + w / 2, size.width / 2, dstY + w / 2, size.width, dstY + w / 2)
          }
          drawPath(p, color.copy(alpha = 0.3f), style = Stroke(w))
          drawPath(p, color, style = Stroke(2f, pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(10f, 10f), -phase * 20f)))
        }
        srcY += w; dstY += w; src[i] -= w; dst[j] -= w
        if (src[i] <= 0.5f) { i++; srcY += 6f }
        if (j < dst.size && dst[j] <= 0.5f) { j++; dstY += 6f }
      }
    }
    Column(Modifier.align(Alignment.CenterStart), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      for ((n, v, col) in sources) Column { T(n, 12.sp, col); T("${HaViews.kwText(v)} kW", 15.sp, if (v > 0.05) C.text else C.muted) }
    }
    Column(Modifier.align(Alignment.CenterEnd), verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.End) {
      for ((n, v, col) in uses) Column(horizontalAlignment = Alignment.End) { T(n, 12.sp, col); T("${HaViews.kwText(v)} kW", 15.sp, if (v > 0.05) C.text else C.muted) }
    }
  }
}

/** Solar (area) and house use (line) since midnight. */
@Composable
private fun DayChart(solar: List<Pair<Long, Float>>, house: List<Pair<Long, Float>>, modifier: Modifier) {
  val day0 = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
  Canvas(modifier) {
    val maxW = max(max(solar.maxOfOrNull { it.second } ?: 0f, house.maxOfOrNull { it.second } ?: 0f), 1000f) * 1.1f
    fun x(t: Long) = ((t - day0) / 86_400_000f).coerceIn(0f, 1f) * size.width
    fun y(w: Float) = size.height - (w / maxW) * size.height
    drawLine(C.line, Offset(0f, size.height), Offset(size.width, size.height), 1f)
    fun step(points: List<Pair<Long, Float>>) = Path().apply {
      points.forEachIndexed { i, (t, w) ->
        if (i == 0) moveTo(x(t), y(w)) else { lineTo(x(t), y(points[i - 1].second)); lineTo(x(t), y(w)) }
      }
    }
    val sp = solar.filter { it.first >= day0 }
    if (sp.size >= 2) {
      val line = step(sp)
      val area = Path().apply { addPath(line); lineTo(x(sp.last().first), size.height); lineTo(x(sp.first().first), size.height); close() }
      drawPath(area, Brush.verticalGradient(listOf(C.solar.copy(alpha = 0.5f), C.solar.copy(alpha = 0.03f))))
      drawPath(line, C.solar, style = Stroke(2.dp.toPx()))
    }
    val hp = house.filter { it.first >= day0 }
    if (hp.size >= 2) drawPath(step(hp), C.house, style = Stroke(1.5.dp.toPx()))
  }
}

// --- meter (fuse box) ------------------------------------------------------------------------

private fun eur(v: Double?) = v?.let { "€%.2f".format(it) } ?: "–"
private fun reading(v: Double?) = v?.let { "%,.1f kWh".format(Locale.GERMANY, it) } ?: "–"

/** Smart meter readings, today / yesterday / month, live phases and the last 14 days. */
@Composable
fun MeterPage(ha: HaUi, onBack: () -> Unit) {
  val m = ha.meter
  val days = ha.meterDays
  val today0 = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
  val todaySold = days.firstOrNull { it.dayMillis == today0 }?.outKwh
  PageFrame("Grid meter", "Fuse box · prices €${Meter.PRICE_IN} bought, €${Meter.PRICE_OUT} sold per kWh", onBack) {
    Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
      Column(Modifier.width(560.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Panel("Now", Modifier.fillMaxWidth()) {
          val g = ha.solar.gridKw
          Big(when { g == null -> "–"; g > 0.05 -> "Buying ${HaViews.kwText(g)} kW"; g < -0.05 -> "Selling ${HaViews.kwText(-g)} kW"; else -> "0.0 kW" },
            if (g != null && g < -0.05) C.solar else C.house, 22.sp)
          // Shown as + = buying, like the total; some meters report buying as negative.
          Small(m?.phases?.mapIndexed { i, w -> "L${i + 1} " + (w?.let { "%+.2f kW".format((if (Cfg.c.meter.phasesBuyingNegative) -it else it) / 1000.0) } ?: "–") }?.joinToString("   ") ?: "–")
          Small("Power factor ${m?.powerFactor?.let { "%.2f".format(kotlin.math.abs(it)) } ?: "–"} · ${d1(m?.frequency, " Hz")}", C.muted)
        }
        Panel("Last 14 days", Modifier.fillMaxWidth().weight(1f)) {
          Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Small("■ bought", C.house); Small("■ sold", C.solar)
            val n = days.size.coerceAtLeast(1)
            Small("avg ${"%.1f".format(days.sumOf { it.inKwh } / n)} kWh bought per day", C.muted)
          }
          MeterBars(days, today0, Modifier.fillMaxWidth().weight(1f))
        }
      }
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Panel("Meter readings", Modifier.fillMaxWidth()) {
          Big("Bought ${reading(m?.readingIn)}", C.house)
          Big("Sold ${reading(m?.readingOut)}", C.solar)
          Small("Smart meter", C.muted)
        }
        Panel("Today", Modifier.fillMaxWidth()) {
          Big("${d1(m?.todayKwh, " kWh")} bought · ${eur(m?.todayKwh?.times(Meter.PRICE_IN))}")
          Small("Sold ${d1(todaySold, " kWh")} · ${eur(todaySold?.times(Meter.PRICE_OUT))}")
        }
        Panel("Yesterday", Modifier.fillMaxWidth()) {
          Big("${d1(m?.yesterdayKwh, " kWh")} bought · ${eur(m?.yesterdayKwh?.times(Meter.PRICE_IN))}")
        }
        Panel("This month", Modifier.fillMaxWidth()) {
          Big("${d0(m?.monthKwh, " kWh")} bought · ${eur(m?.monthKwh?.times(Meter.PRICE_IN))}")
          Small("Last month ${d0(m?.lastMonthKwh, " kWh")} · ${eur(m?.lastMonthKwh?.times(Meter.PRICE_IN))}")
        }
      }
    }
  }
}

/** Bought (blue) and sold (amber) per day, side by side; today is brighter, day of month below. */
@Composable
private fun MeterBars(days: List<MeterDay>, today0: Long, modifier: Modifier) {
  Column(modifier) {
    Canvas(Modifier.fillMaxWidth().weight(1f)) {
      if (days.isEmpty()) return@Canvas
      val maxKwh = max(days.maxOf { max(it.inKwh, it.outKwh) }, 1.0).toFloat() * 1.1f
      val slot = size.width / days.size
      val bar = slot * 0.34f
      drawLine(C.line, Offset(0f, size.height), Offset(size.width, size.height), 1f)
      days.forEachIndexed { i, d ->
        val a = if (d.dayMillis == today0) 1f else 0.6f
        val x = i * slot + slot * 0.14f
        val hIn = (d.inKwh.toFloat() / maxKwh) * size.height
        val hOut = (d.outKwh.toFloat() / maxKwh) * size.height
        if (hIn > 0f) drawRoundRect(C.house.copy(alpha = a), Offset(x, size.height - hIn), Size(bar, hIn), CornerRadius(3f))
        if (hOut > 0f) drawRoundRect(C.solar.copy(alpha = a), Offset(x + bar + 2f, size.height - hOut), Size(bar, hOut), CornerRadius(3f))
      }
    }
    Row(Modifier.fillMaxWidth()) {
      val cal = Calendar.getInstance()
      for (d in days) {
        cal.timeInMillis = d.dayMillis
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
          T(cal.get(Calendar.DAY_OF_MONTH).toString(), 11.sp, if (d.dayMillis == today0) C.text else C.muted)
        }
      }
    }
  }
}

// --- heating ------------------------------------------------------------------------------

@Composable
fun HeatingPage(ha: HaUi, onBack: () -> Unit, onCall: HaCall) {
  val h = ha.heating
  PageFrame("Heating", h.outsideC?.let { "outside %.1f°".format(it) }, onBack) {
    Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
      Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (r in h.rooms) HeatingRow(r, onCall)
      }
      Column(Modifier.width(300.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Panel("Boiler", Modifier.fillMaxWidth()) {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Image(Glyph.Flame.vector, null, Modifier.size(20.dp), colorFilter = ColorFilter.tint(if (h.burner) C.warn else C.muted))
            Spacer(Modifier.width(8.dp))
            Big(if (h.burner) "Burner on" else "Burner off", if (h.burner) C.warn else C.text)
          }
          Small("Boiler ${d1(h.boilerC, "°")} · supply ${h.supplyC.joinToString(" / ") { d0(it, "°") }}")
        }
        Panel("Hot water", Modifier.fillMaxWidth()) { Big(d1(h.hotWaterC, "°"), C.solar, 22.sp) }
        Panel("Heating circuits", Modifier.fillMaxWidth()) {
          for ((name, preset) in h.circuits) Small("$name: ${preset ?: "–"}")
        }
        h.moldPct?.let { m ->
          Panel("Mould risk (ground floor)", Modifier.fillMaxWidth()) {
            Big("%.0f%%".format(m), if (m >= 70) C.warn else C.text)
            Small(if (m >= 70) "Air the room" else "OK")
          }
        }
      }
    }
  }
}

/** One thermostat room: temperature, target with − and +, humidity, open windows. */
@Composable
private fun HeatingRow(r: RoomState, onCall: HaCall) {
  Row(
    Modifier.fillMaxWidth().clip(PanelShape).background(C.card).border(1.dp, if (r.openWindows.isNotEmpty() && r.heating) C.warn else C.line, PanelShape)
      .padding(horizontal = 14.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(Modifier.width(150.dp)) {
      T(r.room.title, 14.sp, weight = FontWeight.Medium)
      Small(listOfNotNull(r.humidity?.let { "%.0f%% humidity".format(it) }, if (r.heating) "heating" else null).joinToString(" · ").ifEmpty { " " }, if (r.heating) C.warn else C.muted)
    }
    T(d1(r.tempC, "°"), 26.sp, if (r.heating) C.warn else C.text, FontWeight.Light)
    Spacer(Modifier.width(16.dp))
    Column(Modifier.weight(1f)) {
      if (r.openWindows.isNotEmpty()) Small("Open: " + r.openWindows.joinToString(), C.house)
    }
    val id = r.room.climate
    val target = r.targetC
    if (id != null && target != null) {
      PageButton("−") { onCall("climate", "set_temperature", id, JSONObject().put("temperature", target - 0.5)) }
      T("%.1f°".format(target), 16.sp, weight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 10.dp))
      PageButton("+") { onCall("climate", "set_temperature", id, JSONObject().put("temperature", target + 0.5)) }
    }
  }
}

package home.tvhub

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import org.json.JSONObject
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.Glow
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.produceState
import home.tvhub.ha.Cfg
import home.tvhub.ha.ApplianceView
import home.tvhub.ha.CarStatus
import home.tvhub.ha.WallboxView
import home.tvhub.ha.WeatherView
import kotlinx.coroutines.delay
import home.tvhub.ha.CarView
import home.tvhub.ha.HaStatus
import home.tvhub.ha.HaViews
import home.tvhub.ha.RoomItem
import home.tvhub.ha.RoomView
import home.tvhub.ha.SolarView
import java.util.Calendar
import kotlin.math.max

internal val CardShape = RoundedCornerShape(16.dp)

@Composable
internal fun T(
  text: String,
  size: TextUnit,
  color: Color = C.text,
  weight: FontWeight = FontWeight.Normal,
  modifier: Modifier = Modifier,
  maxLines: Int = 1,
) = BasicText(
  text, modifier, TextStyle(color = color, fontSize = size, fontWeight = weight),
  maxLines = maxLines, overflow = TextOverflow.Ellipsis,
)

/** Subtle pulsing dot ("live"/"charging"); static when animations are off. */
@Composable
internal fun PulseDot(color: Color, reduceMotion: Boolean, size: Dp = 6.dp) {
  val alpha = if (reduceMotion) 1f else {
    val t = rememberInfiniteTransition(label = "pulse")
    val a by t.animateFloat(1f, 0.3f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "a")
    a
  }
  Box(Modifier.size(size).alpha(alpha).background(color, CircleShape))
}

// --- Solar --------------------------------------------------------------------------------

@Composable
fun SolarCard(v: SolarView, history: List<Pair<Long, Float>>, reduceMotion: Boolean, modifier: Modifier) {
  Column(
    modifier
      .clip(CardShape)
      .background(C.card)
      .border(1.dp, C.line, CardShape)
      .padding(horizontal = 14.dp, vertical = 11.dp),
    verticalArrangement = Arrangement.SpaceBetween,
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Image(Glyph.Sun.vector, null, Modifier.size(20.dp), colorFilter = ColorFilter.tint(C.solar))
      Spacer(Modifier.width(8.dp))
      T("Solar", 15.sp, weight = FontWeight.Medium)
      Spacer(Modifier.weight(1f))
      BatteryIcon(v.batteryPct)
      Spacer(Modifier.width(6.dp))
      T("Battery ${v.batteryPct?.let { "%.0f%%".format(it) } ?: "–"}", 13.sp, C.soft)
    }
    Row(verticalAlignment = Alignment.Bottom) {
      T(HaViews.kwText(v.solarKw), 34.sp, C.solar, FontWeight.Light)
      Spacer(Modifier.width(6.dp))
      T("kW now", 15.sp, C.solarSoft, modifier = Modifier.padding(bottom = 6.dp))
      Spacer(Modifier.weight(1f))
      T("Today ${v.todayKwh?.let { "%.1f".format(it) } ?: "–"} kWh", 14.sp, C.soft, modifier = Modifier.padding(bottom = 6.dp))
    }
    SolarCurve(history, v.solarKw, reduceMotion, Modifier.fillMaxWidth().height(34.dp))
    PowerSplit(v)
    Box(Modifier.fillMaxWidth().height(1.dp).background(C.line))
    WallboxRow(v.wallbox, reduceMotion)
  }
}

/** Wallbox: status, power, current. Whichever car is plugged in. */
@Composable
private fun WallboxRow(w: WallboxView, reduceMotion: Boolean) {
  Row(verticalAlignment = Alignment.CenterVertically) {
    T("Wallbox", 13.sp, weight = FontWeight.Medium)
    Spacer(Modifier.width(8.dp))
    StatusPill(w, reduceMotion)
    Spacer(Modifier.weight(1f))
    T("${HaViews.kwText(w.kw)} kW", 15.sp, if (w.status == CarStatus.Charging) C.car else C.text, FontWeight.Medium)
    Spacer(Modifier.width(8.dp))
    T(w.amps?.let { "%.0f A".format(it) } ?: "– A", 12.sp, C.muted)
  }
}

@Composable
private fun BatteryIcon(pct: Double?) {
  Canvas(Modifier.size(width = 22.dp, height = 12.dp)) {
    val body = Size(size.width - 3.dp.toPx(), size.height)
    drawRoundRect(C.house, size = body, cornerRadius = CornerRadius(2.dp.toPx()), style = Stroke(1.5.dp.toPx()))
    drawRect(C.house, Offset(body.width + 0.5.dp.toPx(), size.height * 0.3f), Size(2.dp.toPx(), size.height * 0.4f))
    val inset = 2.5.dp.toPx()
    val fill = ((pct ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f)
    drawRect(C.house, Offset(inset, inset), Size((body.width - 2 * inset) * fill, body.height - 2 * inset))
  }
}

/** Solar power since midnight, x = 0..24 h, with the current value marked. */
@Composable
internal fun SolarCurve(history: List<Pair<Long, Float>>, nowKw: Double?, reduceMotion: Boolean, modifier: Modifier) {
  val dayStart = Calendar.getInstance().apply {
    set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
  }.timeInMillis
  val now = System.currentTimeMillis()
  val points = history.filter { it.first >= dayStart } +
    listOfNotNull(nowKw?.let { now to (it * 1000).toFloat() })
  val pulse = if (reduceMotion) 0.3f else {
    val t = rememberInfiniteTransition(label = "now")
    val a by t.animateFloat(0.15f, 0.4f, infiniteRepeatable(tween(1200), RepeatMode.Reverse), label = "a")
    a
  }
  Canvas(modifier) {
    val day = 24 * 3600_000f
    val maxW = max(points.maxOfOrNull { it.second } ?: 0f, 1000f) * 1.1f
    fun x(t: Long) = ((t - dayStart) / day).coerceIn(0f, 1f) * size.width
    fun y(w: Float) = size.height - 2.dp.toPx() - (w / maxW) * (size.height - 6.dp.toPx())
    drawLine(C.line, Offset(0f, size.height - 1f), Offset(size.width, size.height - 1f), 1.dp.toPx())
    if (points.size < 2) return@Canvas
    val line = Path().apply {
      moveTo(x(points.first().first), y(points.first().second))
      // Step line: HA records a value until the next change.
      for (i in 1 until points.size) {
        lineTo(x(points[i].first), y(points[i - 1].second))
        lineTo(x(points[i].first), y(points[i].second))
      }
    }
    val area = Path().apply {
      addPath(line)
      lineTo(x(points.last().first), size.height)
      lineTo(x(points.first().first), size.height)
      close()
    }
    drawPath(area, Brush.verticalGradient(listOf(C.solar.copy(alpha = 0.5f), C.solar.copy(alpha = 0.02f))))
    drawPath(line, C.solar, style = Stroke(2.dp.toPx()))
    val p = Offset(x(points.last().first), y(points.last().second))
    drawCircle(C.solar.copy(alpha = pulse), 9.dp.toPx(), p)
    drawCircle(C.bg, 4.5.dp.toPx(), p)
    drawCircle(C.solar, 4.5.dp.toPx(), p, style = Stroke(2.dp.toPx()))
  }
}

/** Where the power goes right now: house, car, home battery, grid export. */
@Composable
internal fun PowerSplit(v: SolarView) {
  val car = max(v.carKw ?: 0.0, 0.0)
  val house = max((v.houseKw ?: 0.0) - car, 0.0) // house total includes the wallbox
  val batteryCharge = max(-(v.batteryKw ?: 0.0), 0.0)
  val export = max(-(v.gridKw ?: 0.0), 0.0)
  val parts = listOf(house to C.house, car to C.car, batteryCharge to C.battery, export to C.solar).filter { it.first > 0.01 }
  Column {
    Row(
      Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(C.line),
      horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      for ((kw, color) in parts) Box(Modifier.weight(kw.toFloat()).fillMaxHeight().background(color))
    }
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      Legend(C.house, "House ${HaViews.kwText(v.houseKw?.let { house })} kW")
      Legend(C.car, "Wallbox ${HaViews.kwText(v.carKw)} kW")
    }
    Spacer(Modifier.height(2.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      val b = v.batteryKw
      Legend(C.battery, when {
        b == null -> "Battery –"
        b < -0.01 -> "Battery charging ${HaViews.kwText(b)} kW"
        b > 0.01 -> "Battery discharging ${HaViews.kwText(b)} kW"
        else -> "Battery idle"
      })
      val g = v.gridKw
      Legend(if (g != null && g < -0.01) C.solar else C.muted, when {
        g == null -> "Grid –"
        g > 0.01 -> "Grid buying ${HaViews.kwText(g)} kW"
        g < -0.01 -> "Grid selling ${HaViews.kwText(g)} kW"
        else -> "Grid 0.0 kW"
      })
    }
  }
}

@Composable
private fun Legend(color: Color, text: String) {
  Row(verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(7.dp).background(color, CircleShape))
    Spacer(Modifier.width(5.dp))
    T(text, 12.sp, C.soft)
  }
}

// --- Car ----------------------------------------------------------------------------------

/** Compact car strip: battery ring, range, charge target. Charging power is on the wallbox row. */
@Composable
fun CarCard(v: CarView, modifier: Modifier) {
  Row(
    modifier
      .clip(CardShape)
      .background(C.carCard)
      .border(1.dp, C.carLine, CardShape)
      .padding(horizontal = 12.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    SocRing(v.batteryPct, v.minutesToTarget != null, Modifier.size(50.dp))
    Spacer(Modifier.width(10.dp))
    Column(Modifier.weight(1f)) {
      Row(verticalAlignment = Alignment.Bottom) {
        T(Cfg.c.car.name, 13.sp, C.carMuted, FontWeight.Medium)
        Spacer(Modifier.weight(1f))
        T(v.rangeKm?.let { "%.0f km".format(it) } ?: "–", 17.sp, weight = FontWeight.Medium)
      }
      Spacer(Modifier.height(5.dp))
      TargetBar(v.batteryPct, v.targetPct, Modifier.fillMaxWidth().height(7.dp))
      Spacer(Modifier.height(4.dp))
      val target = v.targetPct?.let { "%.0f%%".format(it) }
      T(
        when {
          !v.carOnline -> "Car data unavailable"
          target == null -> "Target –"
          v.minutesToTarget != null -> "$target in ${HaViews.durationText(v.minutesToTarget)}"
          else -> "Target $target"
        },
        11.sp, C.soft,
      )
    }
  }
}

@Composable
internal fun StatusPill(w: WallboxView, reduceMotion: Boolean) {
  val (label, color) = when (w.status) {
    CarStatus.Charging -> "Charging" to C.car
    CarStatus.PluggedIn -> "Plugged in" to C.house
    CarStatus.NotPlugged -> "Free" to C.muted
    CarStatus.Error -> "Error" to C.warn
    CarStatus.Unknown -> (w.statusText ?: "–") to C.muted
  }
  Row(
    Modifier
      .background(color.copy(alpha = 0.16f), RoundedCornerShape(11.dp))
      .padding(horizontal = 8.dp, vertical = 2.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (w.status == CarStatus.Charging) {
      PulseDot(color, reduceMotion)
      Spacer(Modifier.width(5.dp))
    }
    T(label, 11.sp, color, FontWeight.SemiBold)
  }
}

@Composable
internal fun SocRing(pct: Double?, charging: Boolean, modifier: Modifier) {
  Box(modifier, contentAlignment = Alignment.Center) {
    Canvas(Modifier.fillMaxSize()) {
      val w = 6.dp.toPx()
      val d = size.minDimension - w
      val tl = Offset((size.width - d) / 2, (size.height - d) / 2)
      drawArc(C.carTrack, 0f, 360f, false, tl, Size(d, d), style = Stroke(w))
      if (pct != null) {
        drawArc(
          if (charging) C.car else C.car.copy(alpha = 0.8f), -90f, (pct / 100.0 * 360).toFloat().coerceIn(0f, 360f),
          false, tl, Size(d, d), style = Stroke(w, cap = StrokeCap.Round),
        )
      }
    }
    T(pct?.let { "%.0f%%".format(it) } ?: "–", 13.sp, weight = FontWeight.Medium)
  }
}

@Composable
internal fun TargetBar(soc: Double?, target: Double?, modifier: Modifier) {
  Canvas(modifier) {
    val r = CornerRadius(size.height / 2)
    drawRoundRect(C.carTrack, cornerRadius = r)
    if (soc != null) {
      drawRoundRect(C.car, size = Size(size.width * (soc / 100.0).toFloat().coerceIn(0f, 1f), size.height), cornerRadius = r)
    }
    if (target != null) {
      val x = size.width * (target / 100.0).toFloat().coerceIn(0f, 1f)
      drawLine(C.text, Offset(x, -3.dp.toPx()), Offset(x, size.height + 3.dp.toPx()), 2.dp.toPx())
    }
  }
}

// --- Rooms --------------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RoomsPanel(rooms: List<RoomView>, status: HaStatus, reduceMotion: Boolean, onPress: (RoomItem) -> Unit, modifier: Modifier) {
  Column(
    modifier
      .clip(CardShape)
      .background(C.card)
      .border(1.dp, C.line, CardShape)
      .padding(start = 12.dp, end = 12.dp, top = 12.dp),
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      T("Rooms", 15.sp, weight = FontWeight.Medium)
      Spacer(Modifier.weight(1f))
      val (txt, col) = when (status) {
        HaStatus.Connected -> "Live" to C.car
        HaStatus.Connecting, HaStatus.Off -> "Connecting…" to C.muted
        HaStatus.Offline -> "HA offline" to C.warn
        HaStatus.NoToken -> "No HA token" to C.warn
        HaStatus.AuthFailed -> "HA token rejected" to C.warn
      }
      if (status == HaStatus.Connected) PulseDot(col, reduceMotion) else Box(Modifier.size(6.dp).background(col, CircleShape))
      Spacer(Modifier.width(5.dp))
      T(txt, 11.sp, C.muted)
    }
    Spacer(Modifier.height(4.dp))
    // Scrolls when blinds come back online and the list grows; focus keeps the chip in view.
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 12.dp)) {
      for (room in rooms) {
        if (room.items.isEmpty()) continue
        T(room.title, 12.sp, C.muted, FontWeight.Medium, Modifier.padding(top = 6.dp, bottom = 4.dp, start = 2.dp))
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
          maxItemsInEachRow = 2,
        ) {
          for (item in room.items) RoomChip(item, { onPress(item) }, Modifier.weight(1f))
          if (room.items.size % 2 == 1) Spacer(Modifier.weight(1f))
        }
      }
    }
  }
}

/** Brightness / shutter change per up or down press in adjust mode (%). */
private const val ADJUST_STEP = 5

@Composable
internal fun RoomChip(item: RoomItem, onClick: () -> Unit, modifier: Modifier, onCall: HaCall? = null) {
  val shape = RoundedCornerShape(10.dp)
  val active = if (item.isLight) item.on else (item.position ?: 0) > 0 || item.entity.state == "open"
  // Hold OK: adjust mode. Up/down change brightness or roll the shutter, one 5% step per press;
  // OK, Back or moving away ends it, and so do 6 s without a key.
  val canAdjust = onCall != null && !item.offline && item.adjustable
  var adjusting by remember { mutableStateOf(false) }
  var target by remember { mutableStateOf<Int?>(null) }
  var lastKey by remember { mutableLongStateOf(0L) }
  val current = if (item.isLight) item.brightnessPct ?: 0 else item.position ?: 0
  LaunchedEffect(adjusting, lastKey) {
    if (adjusting) { delay(6_000); adjusting = false; target = null }
  }
  fun step(up: Boolean) {
    val next = ((target ?: current) + if (up) ADJUST_STEP else -ADJUST_STEP).coerceIn(0, 100)
    target = next
    lastKey = System.currentTimeMillis()
    val id = item.entity.id
    if (item.isLight) {
      if (next == 0) onCall?.invoke("light", "turn_off", id, null)
      else onCall?.invoke("light", "turn_on", id, JSONObject().put("brightness_pct", next))
    } else onCall?.invoke("cover", "set_cover_position", id, JSONObject().put("position", next))
  }
  val adjustColor = C.solar
  Surface(
    onClick = onClick,
    onLongClick = if (canAdjust) ({ adjusting = true; target = null; lastKey = System.currentTimeMillis() }) else null,
    modifier = modifier.height(36.dp).alpha(if (item.offline) 0.45f else 1f)
      .onFocusChanged { if (!it.isFocused) { adjusting = false; target = null } }
      .onPreviewKeyEvent { e ->
        if (!adjusting) return@onPreviewKeyEvent false
        val down = e.type == KeyEventType.KeyDown
        when (e.key) {
          // One press = one step; holding the key doesn't repeat.
          Key.DirectionUp, Key.DirectionDown -> { if (down && e.nativeKeyEvent.repeatCount == 0) step(e.key == Key.DirectionUp); true }
          // The OK held to enter keeps repeating and is released: only a fresh press leaves.
          Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.Back -> {
            if (down && e.nativeKeyEvent.repeatCount == 0) { adjusting = false; target = null }
            true
          }
          Key.DirectionLeft, Key.DirectionRight -> true
          else -> false
        }
      },
    shape = ClickableSurfaceDefaults.shape(shape),
    colors = ClickableSurfaceDefaults.colors(
      containerColor = if (active && item.isLight) C.solar.copy(alpha = 0.14f) else C.bg.copy(alpha = 0.5f),
      focusedContainerColor = Color(0xFF1C2530),
      contentColor = C.text,
      focusedContentColor = C.text,
    ),
    border = ClickableSurfaceDefaults.border(
      border = Border(BorderStroke(1.dp, C.line), shape = shape),
      focusedBorder = Border(BorderStroke(2.dp, if (adjusting) adjustColor else C.focus), shape = shape),
    ),
    scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
  ) {
    if (adjusting) {
      // Level bar along the bottom of the chip.
      val pct = (target ?: current) / 100f
      Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomStart) {
        Box(Modifier.fillMaxWidth(pct).height(3.dp).background(adjustColor))
      }
    }
    Row(Modifier.fillMaxSize().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
      Image(
        (if (item.isLight) Glyph.Bulb else Glyph.Blind).vector, null, Modifier.size(16.dp),
        colorFilter = ColorFilter.tint(if (item.isLight && item.on) C.solar else C.muted),
      )
      Spacer(Modifier.width(7.dp))
      Column(Modifier.weight(1f)) {
        BasicText(
          item.entity.name,
          style = TextStyle(color = C.text, fontWeight = FontWeight.Medium),
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          autoSize = TextAutoSize.StepBased(minFontSize = 11.sp, maxFontSize = 12.sp, stepSize = 0.5.sp),
        )
        if (adjusting) {
          val v = target ?: current
          T(if (item.isLight) "▲▼ brightness $v%" else "▲▼ open $v%", 11.sp, adjustColor, FontWeight.Medium)
        } else T(stateText(item), 11.sp, if (active) C.soft else C.muted)
      }
    }
  }
}

private fun stateText(item: RoomItem): String {
  val e = item.entity
  if (item.offline) return "Offline"
  if (item.isLight) return if (item.on) item.brightnessPct?.let { "On $it%" } ?: "On" else "Off"
  return when (e.state) {
    "opening" -> "Opening…"
    "closing" -> "Closing…"
    "closed" -> "Closed"
    else -> item.position?.let { if (it >= 100) "Open" else "Open $it%" } ?: "Open"
  }
}

// --- Cameras ------------------------------------------------------------------------------

/** One camera tile: HA snapshot (refreshed every 2 s), LIVE badge, name. OK opens it full screen. */
data class CamTile(val title: String, val entityId: String, val image: ImageBitmap?, val online: Boolean)

@Composable
fun CameraTile(cam: CamTile, reduceMotion: Boolean, onClick: () -> Unit, modifier: Modifier) {
  val shape = RoundedCornerShape(14.dp)
  Card(
    onClick = onClick,
    modifier = modifier,
    shape = CardDefaults.shape(shape),
    colors = CardDefaults.colors(containerColor = Color.Black, focusedContainerColor = Color.Black),
    scale = CardDefaults.scale(focusedScale = if (reduceMotion) 1f else 1.04f),
    border = CardDefaults.border(
      border = Border(BorderStroke(1.dp, C.line), shape = shape),
      focusedBorder = Border(BorderStroke(3.dp, C.focus), shape = shape),
    ),
    glow = CardDefaults.glow(focusedGlow = Glow(C.focus.copy(alpha = 0.25f), 6.dp)),
  ) {
    Box(Modifier.fillMaxSize()) {
      if (cam.image != null) Image(cam.image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
      Box(
        Modifier.fillMaxSize().background(
          Brush.verticalGradient(
            0f to Color.Black.copy(alpha = 0.4f), 0.3f to Color.Transparent,
            0.6f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.7f),
          )
        )
      )
      Row(
        Modifier
          .align(Alignment.TopStart)
          .padding(7.dp)
          .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(9.dp))
          .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        if (cam.online && cam.image != null) {
          PulseDot(Color(0xFFFF4D4D), reduceMotion)
          Spacer(Modifier.width(4.dp))
          T("LIVE", 11.sp, weight = FontWeight.SemiBold)
        } else {
          T(if (cam.online) "Loading…" else "Offline", 11.sp, C.muted, FontWeight.SemiBold)
        }
      }
      T(cam.title, 14.sp, weight = FontWeight.SemiBold, modifier = Modifier.align(Alignment.BottomStart).padding(start = 9.dp, bottom = 6.dp))
    }
  }
}

// --- Weather ------------------------------------------------------------------------------

internal fun weatherGlyph(condition: String?): Glyph = when (condition) {
  "sunny" -> Glyph.Sun
  "clear-night" -> Glyph.Moon
  "partlycloudy" -> Glyph.CloudSun
  "rainy", "pouring", "hail" -> Glyph.Rain
  "snowy", "snowy-rainy" -> Glyph.Snow
  "fog" -> Glyph.Fog
  "lightning", "lightning-rainy", "exceptional" -> Glyph.Storm
  else -> Glyph.Cloud // cloudy, windy, windy-variant
}

internal fun weatherTint(condition: String?): Color = when (condition) {
  "sunny", "partlycloudy" -> Color(0xFFF2C14B)
  "rainy", "pouring", "hail" -> C.house
  "snowy", "snowy-rainy" -> Color(0xFFDCE6F5)
  else -> C.soft
}

internal fun deg(v: Double?) = v?.let { "%.0f°".format(it) } ?: "–"

@Composable
fun WeatherCard(w: WeatherView, reduceMotion: Boolean, modifier: Modifier) {
  Column(
    modifier
      .clip(CardShape)
      .background(C.card)
      .border(1.dp, C.line, CardShape)
      .padding(horizontal = 14.dp, vertical = 10.dp),
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Image(Glyph.Home.vector, null, Modifier.size(22.dp), colorFilter = ColorFilter.tint(C.soft))
      Spacer(Modifier.width(8.dp))
      Column {
        T("Inside", 11.sp, C.muted)
        T(w.insideC?.let { "%.1f°".format(it) } ?: "–", 24.sp, weight = FontWeight.Light)
      }
      Spacer(Modifier.weight(1f))
      Box(Modifier.width(1.dp).height(34.dp).background(C.line))
      Spacer(Modifier.weight(1f))
      // Gentle bob on the current-weather icon; still when animations are off.
      val bob = if (reduceMotion) 0f else {
        val t = rememberInfiniteTransition(label = "bob")
        val y by t.animateFloat(0f, -2f, infiniteRepeatable(tween(1800), RepeatMode.Reverse), label = "y")
        y
      }
      Image(
        weatherGlyph(w.condition).vector, null, Modifier.size(24.dp).offset(y = bob.dp),
        colorFilter = ColorFilter.tint(weatherTint(w.condition)),
      )
      Spacer(Modifier.width(8.dp))
      Column {
        T("Outside", 11.sp, C.muted)
        T(deg(w.outsideC), 24.sp, weight = FontWeight.Light)
      }
    }
    Spacer(Modifier.height(8.dp))
    Box(Modifier.fillMaxWidth().height(1.dp).background(C.line))
    Spacer(Modifier.height(6.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
      val fmt = java.text.SimpleDateFormat("EEE", java.util.Locale.ENGLISH)
      for (d in w.days) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
          T(fmt.format(java.util.Date(d.day)), 11.sp, C.muted)
          Spacer(Modifier.height(2.dp))
          Image(weatherGlyph(d.condition).vector, null, Modifier.size(18.dp), colorFilter = ColorFilter.tint(weatherTint(d.condition)))
          Spacer(Modifier.height(2.dp))
          T(deg(d.high), 13.sp, weight = FontWeight.SemiBold)
          T(deg(d.low), 11.sp, C.muted)
        }
      }
    }
  }
}

// --- Appliances ---------------------------------------------------------------------------

internal fun applianceGlyph(key: String) = when (key) {
  "washing_machine" -> Glyph.Washer
  "dryer" -> Glyph.Dryer
  "oven" -> Glyph.Oven
  else -> Glyph.Dishwasher
}

internal fun applianceColor(key: String) = when (key) {
  "washing_machine" -> C.house
  "dryer" -> C.solar
  "oven" -> C.warn
  else -> C.car
}

/** Only shown while at least one appliance is active. Countdown ticks every 30 s. */
@Composable
fun AppliancesCard(items: List<ApplianceView>, reduceMotion: Boolean, modifier: Modifier) {
  val now by produceState(System.currentTimeMillis()) {
    while (true) {
      delay(30_000L)
      value = System.currentTimeMillis()
    }
  }
  Column(
    modifier
      .clip(CardShape)
      .background(C.card)
      .border(1.dp, C.line, CardShape)
      .padding(horizontal = 14.dp, vertical = 10.dp),
    verticalArrangement = Arrangement.spacedBy(7.dp),
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      T("Appliances", 15.sp, weight = FontWeight.Medium)
      Spacer(Modifier.weight(1f))
      val running = items.count { it.state != "finished" }
      if (running > 0) {
        T("$running active", 11.sp, C.solar, FontWeight.SemiBold,
          Modifier.background(C.solar.copy(alpha = 0.16f), RoundedCornerShape(10.dp)).padding(horizontal = 8.dp, vertical = 2.dp))
      }
    }
    for (a in items) ApplianceRow(a, now, reduceMotion)
  }
}

@Composable
private fun ApplianceRow(a: ApplianceView, now: Long, reduceMotion: Boolean) {
  val color = applianceColor(a.key)
  val minutes = a.finishAt?.let { ((it - now) / 60_000L).toInt() }
  val right = when (a.state) {
    "finished" -> "Done"
    "pause" -> "Paused"
    "actionrequired" -> "Check"
    "delayedstart" -> a.finishAt?.let { "ends " + java.text.SimpleDateFormat("HH:mm", java.util.Locale.ENGLISH).format(java.util.Date(it)) } ?: "Delayed"
    else -> minutes?.let { if (it <= 0) "< 1 min" else HaViews.durationText(it) } ?: "Running"
  }
  Column {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Image(applianceGlyph(a.key).vector, null, Modifier.size(20.dp), colorFilter = ColorFilter.tint(color))
      Spacer(Modifier.width(8.dp))
      Column(Modifier.weight(1f)) {
        T(a.title, 13.sp, weight = FontWeight.Medium)
        T(a.program ?: "", 11.sp, C.muted)
      }
      T(right, 15.sp, if (a.state == "finished") C.car else color, FontWeight.SemiBold)
    }
    if (a.state != "finished") {
      Spacer(Modifier.height(4.dp))
      ProgressBar((a.progressPct ?: 0.0) / 100.0, color, reduceMotion)
    }
  }
}

/** Thin progress bar with a slow shimmer (none when animations are off). */
@Composable
internal fun ProgressBar(fraction: Double, color: Color, reduceMotion: Boolean) {
  val shimmer = if (reduceMotion) -1f else {
    val t = rememberInfiniteTransition(label = "shimmer")
    val x by t.animateFloat(-0.3f, 1.3f, infiniteRepeatable(tween(2400)), label = "x")
    x
  }
  Canvas(Modifier.fillMaxWidth().height(4.dp)) {
    val r = CornerRadius(size.height / 2)
    drawRoundRect(C.line, cornerRadius = r)
    val w = size.width * fraction.toFloat().coerceIn(0f, 1f)
    if (w <= 0f) return@Canvas
    drawRoundRect(color, size = Size(w, size.height), cornerRadius = r)
    if (shimmer >= -0.3f) {
      val cx = shimmer * w
      drawRect(
        Brush.horizontalGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.45f), Color.Transparent), cx - 24f, cx + 24f),
        topLeft = Offset((cx - 24f).coerceAtLeast(0f), 0f),
        size = Size((48f).coerceAtMost(w - (cx - 24f).coerceAtLeast(0f)).coerceAtLeast(0f), size.height),
      )
    }
  }
}

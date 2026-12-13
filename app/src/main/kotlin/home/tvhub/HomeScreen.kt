package home.tvhub

import androidx.compose.foundation.BorderStroke
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import home.tvhub.ha.BinsView
import home.tvhub.ha.CarDetail
import home.tvhub.ha.EnergyDetail
import home.tvhub.ha.EvccView
import home.tvhub.ha.HaConfig
import home.tvhub.ha.HeatingView
import home.tvhub.ha.House
import home.tvhub.ha.RoomState
import org.json.JSONObject
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.Glow
import androidx.tv.material3.Text
import home.tvhub.ha.ApplianceView
import home.tvhub.ha.CarView
import home.tvhub.ha.WeatherView
import home.tvhub.ha.HaStatus
import home.tvhub.ha.MeterDay
import home.tvhub.ha.MeterView
import home.tvhub.ha.RoomItem
import home.tvhub.ha.RoomView
import home.tvhub.ha.SolarView
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Everything the home screen and its pages need, already turned into display data. */
data class HaUi(
  val status: HaStatus,
  val solar: SolarView,
  val solarHistory: List<Pair<Long, Float>>,
  val houseHistory: List<Pair<Long, Float>>,
  val car: CarView,
  val rooms: List<RoomView>,
  val cameras: List<CamTile>,
  val weather: WeatherView,
  val appliances: List<ApplianceView>,
  val house: List<RoomState>,
  val heating: HeatingView,
  val bins: BinsView?,
  val carDetail: CarDetail,
  val energy: EnergyDetail,
  /** Wallbox as evcc sees it; null while evcc isn't reachable. */
  val evcc: EvccView? = null,
  /** Fuse box page: meter readings and the last 14 days. */
  val meter: MeterView? = null,
  val meterDays: List<MeterDay> = emptyList(),
)

enum class Page { Home, Car, Energy, Heating, Meter }

/** Service call from a page: domain, service, entity, optional data. */
typealias HaCall = (String, String, String, JSONObject?) -> Unit

@Composable
fun HomeScreen(
  tiles: List<Tile>,
  ha: HaUi,
  reduceMotion: Boolean,
  onOpen: (Tile) -> Unit,
  onRoomItem: (RoomItem) -> Unit,
  onCamera: (CamTile) -> Unit,
  onCall: HaCall,
) = Box(Modifier.fillMaxSize().background(C.bg)) {
  var page by remember { mutableStateOf(Page.Home) }
  var sheet by remember { mutableStateOf<String?>(null) }
  // Where focus goes back to on the house after a page or the room sheet closes.
  var returnTo by remember { mutableStateOf<String?>(null) }
  BackHandler(enabled = page != Page.Home || sheet != null) {
    if (sheet != null) sheet = null else page = Page.Home
  }
  val back = { page = Page.Home }
  when (page) {
    Page.Home -> HomePage(
      tiles, ha, reduceMotion, onOpen, onCamera,
      sheet = sheet,
      returnTo = returnTo,
      onPage = { p, spot -> returnTo = spot; page = p },
      onRoom = { returnTo = Spot.room(it.room.key); sheet = it.room.key },
    )
    Page.Car -> CarPage(ha, reduceMotion, back, onCall)
    Page.Energy -> EnergyPage(ha, reduceMotion, back)
    Page.Heating -> HeatingPage(ha, back, onCall)
    Page.Meter -> MeterPage(ha, back)
  }
  if (page == Page.Home) {
    ha.house.firstOrNull { it.room.key == sheet }?.let { r ->
      RoomSheet(r, onRoomItem, onCall, Modifier.align(Alignment.CenterEnd))
    }
  }
  // Night mode: dim everything (full-screen camera and video players are separate screens, unaffected).
  if (Night.on) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = Night.DIM)))
}

@Composable
private fun HomePage(
  tiles: List<Tile>,
  ha: HaUi,
  reduceMotion: Boolean,
  onOpen: (Tile) -> Unit,
  onCamera: (CamTile) -> Unit,
  sheet: String?,
  returnTo: String?,
  onPage: (Page, String) -> Unit,
  onRoom: (RoomState) -> Unit,
) {
  val keys = remember(ha.cameras.size) {
    listOf(Spot.ROOF, Spot.CAR, Spot.HEATING, Spot.METER) + House.rooms.map { Spot.room(it.key) } + HaConfig.cameras.map { Spot.cam(it.entityId) }
  }
  val focus = remember(keys) { keys.associateWith { FocusRequester() } }
  val scene = remember { FocusRequester() }
  Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 14.dp)) {
    Header(ha)
    Spacer(Modifier.height(8.dp))
    // Up from the Watch row goes back into the house, to the place last focused there.
    HouseScene(
      ha, reduceMotion, interactive = sheet == null, focus = focus,
      onCamera = onCamera,
      onRoof = { onPage(Page.Energy, Spot.ROOF) },
      onCar = { onPage(Page.Car, Spot.CAR) },
      onRoom = onRoom,
      onHeating = { onPage(Page.Heating, Spot.HEATING) },
      onMeter = { onPage(Page.Meter, Spot.METER) },
      modifier = Modifier.weight(1f).fillMaxWidth().focusRequester(scene).focusRestorer(),
    )
    LauncherRow(tiles, reduceMotion, onOpen, upTo = scene, autoFocus = returnTo == null)
  }
  // Back from a page or the room sheet: focus returns to the spot that opened it.
  LaunchedEffect(returnTo, sheet) {
    if (sheet == null && returnTo != null) runCatching { focus[returnTo]?.requestFocus() }
  }
}

@Composable
private fun Header(ha: HaUi) {
  val now by produceState(Date()) {
    while (true) {
      value = Date()
      delay(1_000L * (60 - Calendar.getInstance().get(Calendar.SECOND)).coerceAtLeast(1))
    }
  }
  Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Text(
      SimpleDateFormat("HH:mm", Locale.ENGLISH).format(now),
      style = TextStyle(color = C.text, fontSize = 32.sp, fontWeight = FontWeight.Light),
    )
    Spacer(Modifier.width(12.dp))
    Text(SimpleDateFormat("EEEE, d MMMM", Locale.ENGLISH).format(now), style = TextStyle(color = C.muted, fontSize = 14.sp))
    // Test builds (home.tvhub.debug) say so, so they can't be mistaken for the release.
    if (BuildConfig.APPLICATION_ID != "home.tvhub") {
      Spacer(Modifier.width(12.dp))
      Text(
        "TEST ${BuildConfig.VERSION_NAME.substringBefore('-')}",
        Modifier.border(1.dp, C.solar, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 2.dp),
        style = TextStyle(color = C.solar, fontSize = 13.sp, fontWeight = FontWeight.Medium),
      )
    }
    Spacer(Modifier.weight(1f))
    ha.bins?.let { BinsChip(it) }
    Spacer(Modifier.width(14.dp))
    if (home.tvhub.ha.Cfg.c.hasWeather) WeatherStrip(ha.weather)
  }
}

/** Next bin collection; stands out the day before and on the day. */
@Composable
private fun BinsChip(b: BinsView) {
  val soon = b.inDays <= 1
  val whenText = when (b.inDays) {
    0 -> "Today"
    1 -> "Tomorrow"
    else -> SimpleDateFormat("EEEE", Locale.ENGLISH).format(Date(b.dateMillis))
  }
  Row(
    Modifier
      .background(if (soon) C.solar.copy(alpha = 0.18f) else C.card, RoundedCornerShape(14.dp))
      .border(1.dp, if (soon) C.solar else C.line, RoundedCornerShape(14.dp))
      .padding(horizontal = 10.dp, vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Image(Glyph.Bin.vector, null, Modifier.size(16.dp), colorFilter = ColorFilter.tint(if (soon) C.solar else C.soft))
    Spacer(Modifier.width(6.dp))
    T("$whenText: ${b.bins.joinToString(" + ")}", 12.sp, if (soon) C.text else C.soft, if (soon) FontWeight.SemiBold else FontWeight.Normal)
  }
}

/** Outside and inside now, then the next days (icon and high). */
@Composable
private fun WeatherStrip(w: WeatherView) {
  Row(verticalAlignment = Alignment.CenterVertically) {
    Image(weatherGlyph(w.condition).vector, null, Modifier.size(22.dp), colorFilter = ColorFilter.tint(weatherTint(w.condition)))
    Spacer(Modifier.width(6.dp))
    T(deg(w.outsideC), 20.sp, weight = FontWeight.Light)
    Spacer(Modifier.width(4.dp))
    T("out", 11.sp, C.muted)
    Spacer(Modifier.width(10.dp))
    T(w.insideC?.let { "%.1f°".format(it) } ?: "–", 20.sp, weight = FontWeight.Light)
    Spacer(Modifier.width(4.dp))
    T("in", 11.sp, C.muted)
    val fmt = SimpleDateFormat("EEE", Locale.ENGLISH)
    for (d in w.days.drop(1).take(3)) {
      Spacer(Modifier.width(12.dp))
      Column(horizontalAlignment = Alignment.CenterHorizontally) {
        T(fmt.format(Date(d.day)), 11.sp, C.muted)
        Row(verticalAlignment = Alignment.CenterVertically) {
          Image(weatherGlyph(d.condition).vector, null, Modifier.size(14.dp), colorFilter = ColorFilter.tint(weatherTint(d.condition)))
          Spacer(Modifier.width(3.dp))
          T(deg(d.high), 12.sp)
        }
      }
    }
  }
}

private val TileGap = 10.dp
private val GroupGap = 14.dp // extra space between apps and HDMI devices
private const val MIN_SLOTS = 8
private val EdgePad = 6.dp // room for the focus scale and glow so they aren't clipped

/** All tiles in one row that always fits the screen width: tile size follows the tile count. */
@Composable
private fun LauncherRow(tiles: List<Tile>, reduceMotion: Boolean, onOpen: (Tile) -> Unit, upTo: FocusRequester?, autoFocus: Boolean) {
  val first = remember { FocusRequester() }
  BoxWithConstraints(Modifier.fillMaxWidth()) {
    val n = tiles.size.coerceAtLeast(1)
    val groups = if (tiles.any { it !is InputTile } && tiles.any { it is InputTile }) 1 else 0
    // Size tiles as if there were at least MIN_SLOTS, so a short list doesn't make huge tiles.
    val slots = maxOf(n, MIN_SLOTS)
    val free = maxWidth - EdgePad * 2 - TileGap * (slots - 1) - GroupGap * groups
    val tileW = free / slots
    Row(
      Modifier.padding(horizontal = EdgePad, vertical = 8.dp),
      horizontalArrangement = Arrangement.spacedBy(TileGap),
    ) {
      tiles.forEachIndexed { i, tile ->
        if (i > 0 && tile is InputTile && tiles[i - 1] !is InputTile) Spacer(Modifier.width(GroupGap - TileGap))
        key(tile.key) {
          TileCard(
            tile, reduceMotion, { onOpen(tile) },
            (if (i == 0) Modifier.focusRequester(first) else Modifier)
              .then(if (upTo != null) Modifier.focusProperties { up = upTo } else Modifier)
              .size(tileW, tileW * 9 / 16),
          )
        }
      }
    }
  }
  LaunchedEffect(tiles.isNotEmpty()) {
    if (autoFocus && tiles.isNotEmpty()) runCatching { first.requestFocus() }
  }
}

@Composable
private fun TileCard(tile: Tile, reduceMotion: Boolean, onClick: () -> Unit, modifier: Modifier) {
  val shape = RoundedCornerShape(12.dp)
  Card(
    onClick = onClick,
    modifier = modifier,
    shape = CardDefaults.shape(shape),
    colors = CardDefaults.colors(containerColor = C.card, focusedContainerColor = C.card),
    scale = CardDefaults.scale(focusedScale = if (reduceMotion) 1f else 1.06f),
    border = CardDefaults.border(
      border = Border(BorderStroke(1.dp, C.line), shape = shape),
      focusedBorder = Border(BorderStroke(3.dp, C.focus), shape = shape),
    ),
    glow = CardDefaults.glow(focusedGlow = Glow(C.focus.copy(alpha = 0.3f), 6.dp)),
  ) {
    Box(Modifier.fillMaxSize()) {
      when (tile) {
        is AppTile -> AppArt(tile)
        is InputTile -> InputArt(tile)
        is ActionTile -> GlyphArt(tile.glyph, true)
      }
      when (tile) {
        // Apps: the banner says it all. HDMI devices: device icon plus an HDMI mark.
        is AppTile -> Unit
        is InputTile -> Image(
          Glyph.Hdmi.vector, null,
          Modifier.align(Alignment.TopEnd).padding(5.dp).size(16.dp),
          colorFilter = ColorFilter.tint(C.muted),
        )
        // TV Hub's own screens (Videos, Fire TV) have no banner, so they keep their name.
        is ActionTile -> {
          Box(
            Modifier
              .fillMaxSize()
              .background(Brush.verticalGradient(0.45f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.78f)))
          )
          BasicText(
            tile.label,
            style = TextStyle(color = C.text, fontWeight = FontWeight.SemiBold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            autoSize = TextAutoSize.StepBased(minFontSize = 11.sp, maxFontSize = 13.sp, stepSize = 0.5.sp),
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 7.dp, end = 7.dp, bottom = 4.dp),
          )
        }
      }
    }
  }
}

@Composable
private fun AppArt(tile: AppTile) {
  when {
    tile.banner != null -> Image(tile.banner, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    tile.icon != null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
      Image(tile.icon, null, Modifier.size(32.dp))
    }
  }
}

@Composable
private fun InputArt(tile: InputTile) = GlyphArt(tile.glyph, tile.detected, labelled = false)

@Composable
private fun GlyphArt(glyph: Glyph, bright: Boolean, labelled: Boolean = true) {
  Box(
    Modifier
      .fillMaxSize()
      .background(Brush.linearGradient(listOf(Color(0xFF1E2935), Color(0xFF10151C))))
      .alpha(if (bright) 1f else 0.55f)
      .padding(bottom = if (labelled) 14.dp else 0.dp),
    contentAlignment = Alignment.Center,
  ) {
    Image(glyph.vector, null, Modifier.size(if (labelled) 24.dp else 34.dp), colorFilter = ColorFilter.tint(C.focus))
  }
}


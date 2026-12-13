package home.tvhub

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Line icons for HDMI devices, drawn on a 24x24 grid in the mockup's stroke style. */
enum class Glyph(private vararg val paths: String) {
  // Small streaming box with a signal arc above it.
  StreamingBox(
    "M4 11h16a1 1 0 0 1 1 1v5a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-5a1 1 0 0 1 1-1z",
    "M8.5 7.5a5 5 0 0 1 7 0",
    "M10.5 9.3a2.2 2.2 0 0 1 3 0",
  ),
  Gamepad(
    "M6.5 8h11a4 4 0 0 1 3.9 4.8l-.8 3.6a2 2 0 0 1-3.5.8L15.5 15h-7l-1.6 2.2a2 2 0 0 1-3.5-.8l-.8-3.6A4 4 0 0 1 6.5 8z",
    "M7.5 10.5v3M6 12h3",
    "M15.5 11h.01M17.5 13h.01",
  ),
  Receiver(
    "M3 7h18a1 1 0 0 1 1 1v8a1 1 0 0 1-1 1H3a1 1 0 0 1-1-1V8a1 1 0 0 1 1-1z",
    "M5 12a2 2 0 1 0 4 0a2 2 0 1 0-4 0",
    "M12 10.5h6M12 13.5h4",
    "M5 17v2M19 17v2",
  ),
  Sun(
    "M8 12a4 4 0 1 0 8 0a4 4 0 1 0-8 0",
    "M12 2v3M12 19v3M2 12h3M19 12h3M5 5l2 2M17 17l2 2M19 5l-2 2M7 17l-2 2",
  ),
  Bulb(
    "M9 18h6M10 21h4",
    "M12 3a6 6 0 0 0-3.6 10.8c.6.5 1.1 1.3 1.1 2.2h5c0-.9.5-1.7 1.1-2.2A6 6 0 0 0 12 3z",
  ),
  Blind(
    "M4 4h16M5 4v16M19 4v16",
    "M5 8h14M5 12h14M5 16h14",
  ),
  // Weather and appliance icons (mockup A, 24-grid line style)
  Home("M3 11l9-7 9 7", "M5 10v10h14V10"),
  Moon("M20 14.5A8 8 0 1 1 9.5 4a6.5 6.5 0 0 0 10.5 10.5z"),
  Cloud("M7 19a4 4 0 0 1 0-8 5 5 0 0 1 9.6 1.4A3.3 3.3 0 0 1 16.5 19z"),
  CloudSun(
    "M7 6.5a2.5 2.5 0 1 0 0.01 0",
    "M7 1.5v1M2 6.5h1M3.5 3l.7.7M10.5 3l-.7.7",
    "M8 19a3.5 3.5 0 0 1 0-7 4.5 4.5 0 0 1 8.6 1.2A3 3 0 0 1 16 19z",
  ),
  Rain("M7 15a4 4 0 0 1 0-8 5 5 0 0 1 9.6 1.4A3.3 3.3 0 0 1 16.5 15z", "M8 18l-1 3M12 18l-1 3M16 18l-1 3"),
  Snow("M7 15a4 4 0 0 1 0-8 5 5 0 0 1 9.6 1.4A3.3 3.3 0 0 1 16.5 15z", "M8 19h.01M12 21h.01M16 19h.01"),
  Fog("M4 9h16M3 13h18M5 17h14"),
  Storm("M7 15a4 4 0 0 1 0-8 5 5 0 0 1 9.6 1.4A3.3 3.3 0 0 1 16.5 15z", "M12 15l-2 4h4l-2 4"),
  Washer("M6 3h12a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z", "M8 13a4 4 0 1 0 8 0a4 4 0 1 0-8 0", "M7 6.5h1"),
  Dryer("M6 3h12a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z", "M8 13a4 4 0 1 0 8 0a4 4 0 1 0-8 0", "M10 13c1-1 3 1 4 0", "M7 6.5h1"),
  Oven("M5 4h14a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2z", "M7 9h10a1 1 0 0 1 1 1v6a1 1 0 0 1-1 1H7a1 1 0 0 1-1-1v-6a1 1 0 0 1 1-1z", "M7 6.5h.01M11 6.5h.01M15 6.5h.01"),
  Dishwasher("M6 3h12a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z", "M4 8h16", "M8 5.5h.01M11 5.5h.01", "M8 12h8M8 15h8M8 18h8"),
  // HDMI plug face: wide top, chamfered bottom corners, contact strip.
  Hdmi("M2 8h20v5l-3 3H5l-3-3z", "M6 11h12"),
  Bin("M4 7h16l-1.5 13h-13z", "M9 4h6M3 7h18"),
  Flame("M12 21c-4 0-6-3-6-6c0-4 4-6 4-10c2 2 3 4 3 6c1-1 2-2 2-3c2 2 3 4 3 7c0 3-2 6-6 6z"),
  Window("M5 4h14v16H5z", "M12 4v16M5 12h14"),
  Folder("M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"),
  Play("M5 5h14a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2z", "M10 9l5 3-5 3z"),
  ;

  val vector: ImageVector by lazy {
    val b = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
    for (p in paths) {
      b.addPath(
        pathData = addPathNodes(p),
        stroke = SolidColor(Color.White),
        strokeLineWidth = 1.6f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
      )
    }
    b.build()
  }
}

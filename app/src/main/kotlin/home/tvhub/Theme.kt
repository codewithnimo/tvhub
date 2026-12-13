package home.tvhub

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/** Night mode after sunset (HA sun.sun below_horizon): warmer accent, screen dimmed by an overlay. */
internal object Night {
  var on by mutableStateOf(false)
  const val DIM = 0.35f
}

// Mockup "TV Hub home screen mockups", direction A. 1 dp = 2 px on this TV (1080p, density 320),
// so the 22 px minimum is 11 sp; nothing in TV Hub is below 11 sp.
internal object C {
  val bg = Color(0xFF0B0F14)
  val card = Color(0xFF151A21)
  val line = Color(0xFF222A33)
  val text = Color(0xFFF3F1EC)
  val muted = Color(0xFF9AA3AE)
  val soft = Color(0xFFB8C0CA)
  // Snapshot state read: composables and Canvas drawing using it update when night mode changes.
  val focus: Color get() = if (Night.on) Color(0xFFFFB86B) else Color(0xFF7DD3FC)
  val solar = Color(0xFFF2A93B)
  val solarSoft = Color(0xFFD9B77A)
  val house = Color(0xFF6CA8FF)
  val car = Color(0xFF4ADE9A)
  val battery = Color(0xFFA78BFA)
  val carCard = Color(0xFF12201B)
  val carLine = Color(0xFF24503F)
  val carMuted = Color(0xFF9FB8AE)
  val carTrack = Color(0xFF1F3A30)
  val warn = Color(0xFFFF7A59)
}

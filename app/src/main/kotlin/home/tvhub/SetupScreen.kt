package home.tvhub

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import home.tvhub.ha.Cfg
import home.tvhub.ha.HaStatus

/** What the setup screen shows about the current state. */
data class SetupInfo(
  val haUrl: String,
  val tokenSet: Boolean,
  val status: HaStatus,
  val streams: Int,
  /** Last problem reading tvhub.yaml (kept the previous config). */
  val note: String?,
)

/**
 * Setup: a link and QR code to the setup page on the TV, and what's configured now.
 * Opened automatically until Home Assistant and a config are set; later with the ☰ menu key.
 */
@Composable
fun SetupScreen(
  info: SetupInfo,
  pending: SetupServer.Received?,
  onApply: () -> Unit,
  onIgnore: () -> Unit,
  onReload: () -> Unit,
  onClose: (() -> Unit)?,
) = Box(Modifier.fillMaxSize().background(C.bg)) {
  val address = remember { SetupServer.address()?.let { "http://$it:${SetupServer.PORT}" } }
  val first = remember { FocusRequester() }
  Column(Modifier.fillMaxSize().padding(horizontal = 40.dp, vertical = 28.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
    T("TV Hub setup", 30.sp, weight = FontWeight.Light)
    Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
      Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (address != null) Qr(address, Modifier.size(220.dp))
        T("On a phone or computer at home, open", 13.sp, C.soft)
        T(address ?: "– (TV not on the network)", 18.sp, C.focus, FontWeight.Medium)
      }
      Column(Modifier.width(520.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Section("Home Assistant")
        Line(if (info.haUrl.isBlank()) "Address not set" else info.haUrl, info.haUrl.isNotBlank())
        Line(if (info.tokenSet) "Token set" else "Token not set", info.tokenSet)
        Line(
          when (info.status) {
            HaStatus.Connected -> "Connected"
            HaStatus.AuthFailed -> "Token refused by Home Assistant"
            HaStatus.NoToken -> "Not connected"
            else -> "Connecting…"
          },
          info.status == HaStatus.Connected,
        )
        Spacer(Modifier.height(6.dp))
        Section("Configuration")
        val c = Cfg.c
        when {
          Cfg.error != null -> Line("Error: ${Cfg.error}", false)
          !Cfg.loaded -> Line("None yet. Put tvhub.yaml in Home Assistant's www folder, or paste it on the setup page.", false)
          else -> {
            Line("From ${Cfg.source}", true)
            T("${c.rooms.size} rooms${if (c.roomsFromHa) " (from HA floors)" else ""} · ${c.apps.size} apps · ${c.inputs.size} inputs · ${c.cameras.size} cameras (${info.streams} streams)", 13.sp, C.soft)
          }
        }
        info.note?.let { T(it, 12.sp, C.warn) }
        for (w in c.warnings.take(3)) T("⚠ $w", 12.sp, C.warn)
      }
    }
    Spacer(Modifier.weight(1f))
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
      PageButton("Reload config", Modifier.focusRequester(first), onClick = onReload)
      onClose?.let { PageButton("Done", onClick = it) }
    }
  }
  if (pending != null) {
    val ok = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.7f)), contentAlignment = Alignment.Center) {
      Column(
        Modifier.width(620.dp).background(C.card, RoundedCornerShape(16.dp)).border(1.dp, C.line, RoundedCornerShape(16.dp)).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        T("Apply settings sent from ${pending.from}?", 20.sp, weight = FontWeight.Medium)
        T("Home Assistant: ${pending.url.ifBlank { "–" }}", 13.sp, C.soft)
        T(if (pending.token.isBlank()) "Token: unchanged" else "Token: new", 13.sp, C.soft)
        T(
          when {
            pending.streams == null -> "Camera streams: unchanged"
            pending.streams.isEmpty() -> "Camera streams: all removed"
            else -> "Camera streams: ${pending.streams.size}"
          },
          13.sp, C.soft,
        )
        T(if (pending.config.isBlank()) "Configuration: tvhub.yaml from Home Assistant" else "Configuration: pasted, ${pending.config.lines().size} lines", 13.sp, C.soft)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
          PageButton("Apply", Modifier.focusRequester(ok), accent = C.car, onClick = onApply)
          PageButton("Ignore", onClick = onIgnore)
        }
      }
    }
    LaunchedEffect(pending) { runCatching { ok.requestFocus() } }
  }
  LaunchedEffect(pending == null) { if (pending == null) runCatching { first.requestFocus() } }
}

@Composable
private fun Section(title: String) = T(title, 13.sp, C.muted, FontWeight.Medium)

@Composable
private fun Line(text: String, ok: Boolean) = T((if (ok) "✓ " else "• ") + text, 15.sp, if (ok) C.text else C.warn)

/** QR code drawn from zxing's bit matrix, dark modules on white with a quiet zone. */
@Composable
private fun Qr(text: String, modifier: Modifier) {
  val matrix = remember(text) { QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0) }
  Canvas(modifier.background(Color.White, RoundedCornerShape(8.dp))) {
    val quiet = 2
    val n = matrix.width + quiet * 2
    val cell = size.width / n
    for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
      if (matrix.get(x, y)) drawRect(Color.Black, Offset((x + quiet) * cell, (y + quiet) * cell), Size(cell + 0.5f, cell + 0.5f))
    }
  }
}

package home.tvhub

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import home.tvhub.dlna.Dlna
import home.tvhub.dlna.DlnaEntry
import home.tvhub.dlna.DlnaServer
import kotlinx.coroutines.launch

/**
 * Network video: DLNA media servers (found by SSDP or listed in tvhub.yaml) -> folders -> videos.
 * Opens each server at its video folder. Back goes up one level; at the top it closes.
 */
class BrowserActivity : ComponentActivity() {
  private data class Level(val server: DlnaServer?, val id: String, val title: String)

  private val stack = mutableStateListOf<Level>()
  private val rows = mutableStateListOf<ListRow>()
  private var servers: List<DlnaServer> = emptyList()
  private var total by mutableStateOf(0)
  private var loading by mutableStateOf(false)
  private var message by mutableStateOf<String?>(null)
  private var focusIndex by mutableStateOf(0)

  /** A line in the list: a server, a folder or a video. */
  private sealed class ListRow(val title: String) {
    class Server(val server: DlnaServer) : ListRow(server.name)
    class Entry(val entry: DlnaEntry) : ListRow(entry.title)
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    setContent { Screen() }
    onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
      override fun handleOnBackPressed() {
        if (stack.size <= 1) finish() else {
          val left = stack.removeAt(stack.lastIndex)
          load(stack.last(), restoreFocusTo = left.id)
        }
      }
    })
    stack += Level(null, "", "Videos")
    load(stack.last())
  }

  private fun load(level: Level, restoreFocusTo: String? = null) {
    rows.clear()
    total = 0
    message = null
    loading = true
    lifecycleScope.launch {
      try {
        if (level.server == null) {
          servers = Dlna.discover()
          rows += servers.map { ListRow.Server(it) }
          total = rows.size
          if (rows.isEmpty()) message = "No media servers found on the network."
        } else {
          val page = Dlna.browse(level.server, level.id, 0, PAGE)
          rows += page.entries.map { ListRow.Entry(it) }
          total = page.total
          if (rows.isEmpty()) message = "No videos in this folder."
        }
        focusIndex = restoreFocusTo?.let { id ->
          rows.indexOfFirst { (it as? ListRow.Entry)?.entry?.id == id || (it is ListRow.Server && level.server == null && it.server.controlUrl == id) }
        }?.coerceAtLeast(0) ?: 0
      } catch (e: Exception) {
        message = "Couldn't read ${level.server?.name ?: "the network"}: ${e.message}"
      } finally {
        loading = false
      }
    }
  }

  /** Large folders (e.g. 3291 videos) load in pages as the list is scrolled. */
  private fun loadMore() {
    val level = stack.last()
    val server = level.server ?: return
    if (loading || rows.size >= total) return
    loading = true
    lifecycleScope.launch {
      try {
        rows += Dlna.browse(server, level.id, rows.size, PAGE).entries.map { ListRow.Entry(it) }
      } catch (_: Exception) {
      } finally {
        loading = false
      }
    }
  }

  private fun open(row: ListRow) {
    when (row) {
      is ListRow.Server -> lifecycleScope.launch {
        // Jump straight to the server's video folder ("Videos" / "Filme") when there is one.
        val root = runCatching { Dlna.browse(row.server, "0", 0, 50).entries }.getOrDefault(emptyList())
        val videos = root.firstOrNull { it.isFolder && it.title.lowercase() in setOf("videos", "video", "filme", "movies") }
        stack += if (videos != null) Level(row.server, videos.id, "${row.server.name} › ${videos.title}") else Level(row.server, "0", row.server.name)
        load(stack.last())
      }
      is ListRow.Entry -> if (row.entry.isFolder) {
        stack += Level(stack.last().server, row.entry.id, row.entry.title)
        load(stack.last())
      } else {
        val e = row.entry
        startActivity(
          Intent(this, VideoActivity::class.java)
            .putExtra(VideoActivity.EXTRA_URL, e.url)
            .putExtra(VideoActivity.EXTRA_TITLE, e.title)
            .putExtra(VideoActivity.EXTRA_MIME, e.mime)
        )
      }
    }
  }

  @Composable
  private fun Screen() {
    Column(Modifier.fillMaxSize().background(C.bg).padding(horizontal = 48.dp, vertical = 28.dp)) {
      BasicText(
        stack.joinToString("  ›  ") { it.title },
        style = TextStyle(color = C.text, fontSize = 22.sp, fontWeight = FontWeight.Light),
        maxLines = 1, overflow = TextOverflow.Ellipsis,
      )
      Spacer(Modifier.height(4.dp))
      BasicText(
        when {
          loading && rows.isEmpty() -> "Loading…"
          message != null -> message!!
          stack.last().server == null -> "Choose a media server"
          else -> "$total items  ·  Back goes up one folder"
        },
        style = TextStyle(color = C.muted, fontSize = 13.sp),
      )
      Spacer(Modifier.height(14.dp))
      val first = remember { FocusRequester() }
      LazyColumn(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = PaddingValues(vertical = 4.dp, horizontal = 4.dp),
      ) {
        itemsIndexed(rows, key = { i, r -> "$i:${r.title}" }) { i, row ->
          if (i >= rows.size - 10) LaunchedEffect(rows.size) { loadMore() }
          RowItem(row, Modifier.then(if (i == focusIndex) Modifier.focusRequester(first) else Modifier)) { open(row) }
        }
      }
      LaunchedEffect(rows.size > 0, stack.size) {
        if (rows.isNotEmpty()) runCatching { first.requestFocus() }
      }
    }
  }

  @Composable
  private fun RowItem(row: ListRow, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Surface(
      onClick = onClick,
      modifier = modifier.fillMaxWidth().height(44.dp),
      shape = ClickableSurfaceDefaults.shape(shape),
      colors = ClickableSurfaceDefaults.colors(
        containerColor = C.card, focusedContainerColor = Color(0xFF1C2530), contentColor = C.text, focusedContentColor = C.text,
      ),
      border = ClickableSurfaceDefaults.border(
        border = Border(BorderStroke(1.dp, C.line), shape = shape),
        focusedBorder = Border(BorderStroke(2.dp, C.focus), shape = shape),
      ),
      scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) {
      Row(Modifier.fillMaxSize().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        val (glyph, tint) = when {
          row is ListRow.Server -> Glyph.Receiver to C.focus
          row is ListRow.Entry && row.entry.isFolder -> Glyph.Folder to C.solar
          else -> Glyph.Play to C.house
        }
        Image(glyph.vector, null, Modifier.size(20.dp), colorFilter = ColorFilter.tint(tint))
        Spacer(Modifier.width(12.dp))
        BasicText(
          row.title, Modifier.weight(1f),
          TextStyle(color = C.text, fontSize = 16.sp), maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        val right = when (row) {
          is ListRow.Server -> ""
          is ListRow.Entry -> if (row.entry.isFolder) row.entry.childCount?.toString() ?: "" else
            listOfNotNull(row.entry.duration?.substringBefore('.')?.removePrefix("0:"), row.entry.sizeBytes?.let(::sizeText)).joinToString("  ·  ")
        }
        BasicText(right, style = TextStyle(color = C.muted, fontSize = 13.sp))
      }
    }
  }

  private fun sizeText(b: Long) = if (b >= 1_000_000_000) "%.1f GB".format(b / 1e9) else "%.0f MB".format(b / 1e6)

  companion object {
    private const val PAGE = 100
  }
}

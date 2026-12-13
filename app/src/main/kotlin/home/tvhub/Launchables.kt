package home.tvhub

import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import android.util.Log
import android.widget.Toast
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap

/** One tile in the launcher row. */
sealed class Tile(val key: String, val label: String, val badge: String?)

class AppTile(
  val pkg: String,
  label: String,
  badge: String?,
  val intent: Intent,
  /** The app's own TV banner (wide), if it has one. */
  val banner: ImageBitmap?,
  /** Fallback when there is no banner. */
  val icon: ImageBitmap?,
) : Tile("app:$pkg", label, badge)

/** A TV Hub screen of its own, e.g. network videos. */
class ActionTile(key: String, label: String, val glyph: Glyph, val open: (Context) -> Unit) : Tile("action:$key", label, null)

class InputTile(
  val inputId: String,
  label: String,
  /** HDMI port, e.g. "HDMI 3". */
  badge: String?,
  val glyph: Glyph,
  /** False when the device isn't announced over HDMI-CEC right now (probably off). */
  val detected: Boolean,
  val wake: HubConfig.CecWake? = null,
) : Tile("input:$inputId", label, badge)

object Launchables {
  private const val TAG = "TVHub"

  /** Builds the row from [HubConfig]: apps that are installed, then HDMI devices. */
  fun load(context: Context): List<Tile> {
    val inputs = loadInputs(context)
    val inputLabels = inputs.map { it.label.lowercase() }.toSet()
    // An app that shares its name with an HDMI device (Apple TV) gets an "App" badge.
    val apps = loadApps(context) { label -> if (label.lowercase() in inputLabels) "App" else null }
    val videos = ActionTile("videos", "Videos", Glyph.Folder) {
      it.startActivity(Intent(it, BrowserActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    val fireTv = ActionTile("firetv", "Fire TV", Glyph.Home) {
      HubService.pauseReturn()
      it.startActivity(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage("com.amazon.tv.launcher")
          .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      )
    }
    return apps + videos + fireTv + inputs
  }

  private fun loadApps(context: Context, badgeFor: (String) -> String?): List<AppTile> {
    val pm = context.packageManager
    return HubConfig.apps.mapNotNull { e ->
      val intent = pm.getLeanbackLaunchIntentForPackage(e.pkg)
        ?: pm.getLaunchIntentForPackage(e.pkg)
        ?: return@mapNotNull null.also { Log.w(TAG, "${e.pkg}: not installed or no launch intent") }
      val banner = runCatching { pm.getActivityBanner(intent) ?: pm.getApplicationBanner(e.pkg) }.getOrNull()
      val icon = if (banner == null) runCatching { pm.getActivityIcon(intent) }.getOrNull() else null
      AppTile(e.pkg, e.label, badgeFor(e.label), intent, banner?.toImage(320, 180), icon?.toImage(192, 192))
    }
  }

  private fun loadInputs(context: Context): List<InputTile> {
    val tim = context.getSystemService(TvInputManager::class.java) ?: return emptyList()
    val all = runCatching { tim.tvInputList }.getOrDefault(emptyList())
    val byId = all.associateBy { it.id }

    // Walk up parentId to the physical port (HW input) and return its label, e.g. "HDMI 3".
    fun portLabel(info: TvInputInfo): String? {
      var cur = info
      repeat(4) {
        val parent = cur.parentId ?: return cur.loadLabel(context).toString()
        cur = byId[parent] ?: return null
      }
      return null
    }

    return HubConfig.inputs.mapNotNull { e ->
      val cec = all.firstOrNull {
        it.type == TvInputInfo.TYPE_HDMI && it.loadLabel(context).toString().equals(e.cecName, ignoreCase = true)
      }
      val info = cec ?: all.firstOrNull { it.type == TvInputInfo.TYPE_HDMI && it.id.endsWith("/${e.fallbackPort}") }
      if (info == null) {
        Log.w(TAG, "${e.label}: no matching TV input")
        return@mapNotNull null
      }
      InputTile(info.id, e.label, portLabel(info), e.glyph, detected = cec != null, wake = e.wake)
    }
  }

  fun open(context: Context, tile: Tile) {
    try {
      when (tile) {
        is AppTile -> context.startActivity(Intent(tile.intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        is InputTile -> openInput(context, tile.inputId)
        is ActionTile -> tile.open(context)
      }
    } catch (e: Exception) {
      Log.w(TAG, "open ${tile.key} failed", e)
      Toast.makeText(context, "Couldn't open ${tile.label}", Toast.LENGTH_LONG).show()
    }
  }

  /**
   * Shows the input full screen in TV Hub's own TvView (InputActivity).
   * Not used, because they don't work for third-party apps on this Fire OS:
   *  - Amazon's input switcher (tvinput://tunenow, PassthroughPlayerActivity) needs
   *    com.amazon.tv.permission.TUNE_INPUT, which is signature|amazon.
   *  - ACTION_VIEW on the passthrough URI opens the Live TV guide, not the input.
   */
  fun openInput(context: Context, inputId: String) {
    context.startActivity(
      Intent(context, InputActivity::class.java)
        .putExtra(InputActivity.EXTRA_INPUT_ID, inputId)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )
  }

  private fun Drawable.toImage(fallbackW: Int, fallbackH: Int): ImageBitmap {
    val w = if (intrinsicWidth > 0) intrinsicWidth else fallbackW
    val h = if (intrinsicHeight > 0) intrinsicHeight else fallbackH
    return toBitmap(w, h).asImageBitmap()
  }
}

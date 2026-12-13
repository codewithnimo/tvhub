package home.tvhub

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.media3.common.C as MC
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView

/**
 * Plays one network video full screen (Media3). Remote: OK shows controls / play-pause,
 * left/right seek. Remembers the position per file and resumes there.
 * If the TV can't decode the file (e.g. DTS audio, some codecs), Menu hands it to another
 * player such as VLC, if one is installed.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class VideoActivity : ComponentActivity() {
  companion object {
    const val EXTRA_URL = "url"
    const val EXTRA_TITLE = "title"
    const val EXTRA_MIME = "mime"
    private const val TAG = "TVHub.Video"
  }

  private lateinit var url: String
  private var mime: String? = null
  private var player: ExoPlayer? = null
  private lateinit var view: PlayerView
  private val prefs by lazy { getSharedPreferences("resume", MODE_PRIVATE) }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    url = intent.getStringExtra(EXTRA_URL) ?: run { finish(); return }
    mime = intent.getStringExtra(EXTRA_MIME)
    view = PlayerView(this).apply {
      keepScreenOn = true
      controllerShowTimeoutMs = 4000
      setShowSubtitleButton(true)
    }
    setContentView(view)
    Toast.makeText(this, intent.getStringExtra(EXTRA_TITLE) ?: "", Toast.LENGTH_SHORT).show()
  }

  override fun onStart() {
    super.onStart()
    val p = ExoPlayer.Builder(this).build().also { player = it }
    view.player = p
    p.addListener(object : Player.Listener {
      override fun onPlayerError(error: PlaybackException) {
        Log.w(TAG, "playback failed: ${error.errorCodeName}")
        offerOtherPlayer("This video can't be played here (${error.errorCodeName}).")
      }

      override fun onTracksChanged(tracks: Tracks) {
        val audio = tracks.groups.filter { it.type == MC.TRACK_TYPE_AUDIO }
        if (audio.isNotEmpty() && audio.none { it.isSupported }) {
          offerOtherPlayer("The audio format isn't supported by the TV. Press Menu to open another player.", handOver = false)
        }
      }
    })
    p.setMediaItem(MediaItem.Builder().setUri(url).apply { mime?.let(::setMimeType) }.build())
    val resume = prefs.getLong(url, 0L)
    if (resume > 30_000L) {
      p.seekTo(resume)
      Toast.makeText(this, "Resuming at ${resume / 60_000} min", Toast.LENGTH_SHORT).show()
    }
    p.prepare()
    p.play()
  }

  override fun onStop() {
    player?.let { p ->
      val pos = p.currentPosition
      val dur = p.duration
      // Forget the position near the end, so the next start is from the beginning.
      if (dur > 0 && pos > dur - 120_000L) prefs.edit().remove(url).apply() else prefs.edit().putLong(url, pos).apply()
      p.release()
    }
    view.player = null
    player = null
    super.onStop()
  }

  override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
    if (keyCode == KeyEvent.KEYCODE_MENU) {
      offerOtherPlayer(null)
      return true
    }
    return super.onKeyDown(keyCode, event)
  }

  /** Hands the file to another installed video player (VLC, Kodi, ...). */
  private fun offerOtherPlayer(reason: String?, handOver: Boolean = true) {
    if (!handOver) {
      Toast.makeText(this, reason, Toast.LENGTH_LONG).show()
      return
    }
    val view = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(url), mime ?: "video/*")
    try {
      startActivity(Intent.createChooser(view, "Open with"))
    } catch (e: ActivityNotFoundException) {
      Toast.makeText(this, (reason?.let { "$it " } ?: "") + "No other video player installed (e.g. VLC from the Appstore).", Toast.LENGTH_LONG).show()
    }
  }
}

package home.tvhub

import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import home.tvhub.ha.HaClient
import home.tvhub.ha.HaConfig
import kotlinx.coroutines.launch

/**
 * One camera full screen. Direct RTSP main stream first (about 1 s delay); if that fails,
 * Home Assistant's HLS stream. Back returns to TV Hub. Letterboxed, never stretched.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class CameraActivity : ComponentActivity() {
  companion object {
    const val EXTRA_ENTITY = "entity_id"
    private const val TAG = "TVHub.Cam"
  }

  private var player: ExoPlayer? = null
  private lateinit var view: PlayerView
  private lateinit var label: TextView
  private lateinit var cam: HaConfig.Camera
  private var triedFallback = false

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val settings = home.tvhub.ha.Settings(this)
    if (!home.tvhub.ha.Cfg.loaded) home.tvhub.ha.Cfg.load(settings)
    HaConfig.streams = settings.streams
    cam = HaConfig.cameras.firstOrNull { it.entityId == intent.getStringExtra(EXTRA_ENTITY) } ?: run {
      finish()
      return
    }
    view = PlayerView(this).apply {
      useController = false
      resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
      setShutterBackgroundColor(Color.BLACK)
      keepScreenOn = true
    }
    label = TextView(this).apply {
      text = "${cam.title}  ·  connecting…"
      setTextColor(Color.WHITE)
      textSize = 15f // sp; 30 px on this TV
      setBackgroundColor(0x99000000.toInt())
      setPadding(24, 10, 24, 10)
    }
    setContentView(FrameLayout(this).apply {
      setBackgroundColor(Color.BLACK)
      addView(view, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
      addView(label, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
        setMargins(48, 32, 0, 0)
      })
    })
  }

  override fun onStart() {
    super.onStart()
    triedFallback = false
    val p = ExoPlayer.Builder(this).build().also { player = it }
    view.player = p
    p.addListener(object : Player.Listener {
      override fun onPlaybackStateChanged(state: Int) {
        if (state == Player.STATE_READY) label.text = "${cam.title}  ·  LIVE${if (triedFallback) " (via HA)" else ""}"
      }

      override fun onPlayerError(error: PlaybackException) {
        Log.w(TAG, "${cam.title}: ${if (triedFallback) "HA stream" else "RTSP"} failed: ${error.errorCodeName}")
        if (!triedFallback) playViaHa() else label.text = "${cam.title}  ·  no video (camera offline?)"
      }
    })
    if (cam.rtsp.isNotEmpty()) {
      Log.i(TAG, "${cam.title}: RTSP")
      p.setMediaSource(RtspMediaSource.Factory().setForceUseRtpTcp(true).createMediaSource(MediaItem.fromUri(cam.rtsp)))
      p.prepare()
      p.play()
    } else {
      playViaHa()
    }
  }

  private fun playViaHa() {
    triedFallback = true
    label.text = "${cam.title}  ·  connecting via Home Assistant…"
    lifecycleScope.launch {
      val settings = home.tvhub.ha.Settings(this@CameraActivity)
      val ha = HaClient(settings.urls, settings.token)
      val url = ha.cameraHlsUrl(cam.entityId)
      val p = player ?: return@launch
      if (url == null) {
        label.text = "${cam.title}  ·  no video (camera offline?)"
        return@launch
      }
      Log.i(TAG, "${cam.title}: HLS via HA")
      p.setMediaSource(HlsMediaSource.Factory(DefaultHttpDataSource.Factory()).createMediaSource(MediaItem.fromUri(url)))
      p.prepare()
      p.play()
    }
  }

  override fun onStop() {
    view.player = null
    player?.release()
    player = null
    super.onStop()
  }

  override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
    if (keyCode == KeyEvent.KEYCODE_BACK) {
      finish()
      return true
    }
    return super.onKeyDown(keyCode, event)
  }
}

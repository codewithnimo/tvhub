package home.tvhub

import android.graphics.Color
import android.media.tv.TvContract
import android.media.tv.TvView
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity

/**
 * Shows one HDMI input full screen in a TvView (proven in the probe).
 * Fire OS's own input switcher needs com.amazon.tv.permission.TUNE_INPUT (signature|amazon),
 * so a third-party app can't use it; this is the supported way instead.
 *
 * Keys go to the input's session, which forwards them to the device over HDMI-CEC
 * (tested with Apple TV). Holding Back returns to TV Hub; see dispatchKeyEvent.
 * The screen is 16:9, so a full-screen TvView isn't distorted.
 */
class InputActivity : ComponentActivity() {
  companion object {
    const val EXTRA_INPUT_ID = "input_id"
    private const val TAG = "TVHub"
    private const val BACK_HOLD_MS = 800L
  }

  private lateinit var tvView: TvView
  private var inputId: String? = null
  private val handler = Handler(Looper.getMainLooper())
  private var backDown: KeyEvent? = null
  private var backHeld = false
  private val leaveOnHold = Runnable {
    backHeld = true
    Log.i(TAG, "input: Back held, leaving")
    finish()
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    inputId = intent.getStringExtra(EXTRA_INPUT_ID)
    if (inputId == null) {
      finish()
      return
    }
    tvView = TvView(this).apply {
      isFocusable = true
      isFocusableInTouchMode = true
      setOnUnhandledInputEventListener { event ->
        if (event is KeyEvent && event.action == KeyEvent.ACTION_DOWN) {
          Log.i(TAG, "input: key not handled by input session: ${KeyEvent.keyCodeToString(event.keyCode)}")
          if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            finish()
            return@setOnUnhandledInputEventListener true
          }
        }
        false
      }
      setCallback(object : TvView.TvInputCallback() {
        // Keep the TV awake while a picture comes in: the device is often controlled with its own
        // remote, so Fire OS sees no input and would start the screensaver and sleep (seen 2026-12-12).
        // Without a signal (device in standby) the TV may sleep as usual.
        override fun onVideoAvailable(inputId: String) {
          Log.i(TAG, "input: video available $inputId, keeping screen on")
          keepScreenOn = true
        }
        override fun onVideoUnavailable(inputId: String, reason: Int) {
          Log.i(TAG, "input: video unavailable reason=$reason, screen may sleep")
          keepScreenOn = false
        }
        override fun onConnectionFailed(inputId: String) { Log.w(TAG, "input: connection failed $inputId") }
        override fun onDisconnected(inputId: String) { Log.w(TAG, "input: disconnected $inputId") }
      })
    }
    setContentView(FrameLayout(this).apply {
      setBackgroundColor(Color.BLACK)
      addView(tvView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    })
    tvView.requestFocus()
    Toast.makeText(this, "Hold Back to return to TV Hub", Toast.LENGTH_LONG).show()
  }

  override fun dispatchKeyEvent(event: KeyEvent): Boolean {
    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
      Log.i(TAG, "input: key ${KeyEvent.keyCodeToString(event.keyCode)}")
    }
    // Short Back goes to the device (the HDMI session forwards keys over CEC, e.g. Apple TV's back).
    // Holding Back returns to TV Hub. A short press the device doesn't handle also returns.
    if (event.keyCode == KeyEvent.KEYCODE_BACK) {
      when (event.action) {
        KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) {
          backDown = event
          backHeld = false
          handler.postDelayed(leaveOnHold, BACK_HOLD_MS)
        }
        KeyEvent.ACTION_UP -> {
          handler.removeCallbacks(leaveOnHold)
          val down = backDown
          backDown = null
          if (!backHeld && down != null && !event.isCanceled) {
            tvView.dispatchKeyEvent(down)
            tvView.dispatchKeyEvent(event)
          }
        }
      }
      return true
    }
    return super.dispatchKeyEvent(event)
  }

  override fun onStart() {
    super.onStart()
    inputId?.let {
      Log.i(TAG, "input: tune $it")
      tvView.tune(it, TvContract.buildChannelUriForPassthroughInput(it))
    }
  }

  override fun onStop() {
    handler.removeCallbacks(leaveOnHold)
    if (::tvView.isInitialized) tvView.reset()
    super.onStop()
  }
}

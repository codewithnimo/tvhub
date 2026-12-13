package home.tvhub

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent

/**
 * Makes TV Hub act as the home screen on stock Fire OS, without touching Amazon's launcher:
 *  - after a reboot and after waking from standby, opens TV Hub if Amazon's home screen is in
 *    front (not if an HDMI device woke the TV and its picture is showing);
 *  - whenever Amazon's home screen comes to the front, opens TV Hub again. After the Home key
 *    Android 9 holds this back ~5 s (app-switch delay; only Amazon-signed apps are exempt).
 * Exception: the "Fire TV" tile pauses the return until another app is opened (max 15 min).
 * Watches only which app is in front; reads no screen content and no keys.
 */
class HubService : AccessibilityService() {
  companion object {
    private const val TAG = "TVHub.Svc"
    /** Amazon's home screen and its recommendation layer (appears first after Home). */
    private val LAUNCHER = setOf("com.amazon.tv.launcher", "com.amazon.media.recommendations")
    private const val PAUSE_MS = 15 * 60_000L

    /** Set by the "Fire TV" tile: no return to TV Hub until this time (elapsedRealtime). */
    @Volatile var pausedUntil = 0L

    fun pauseReturn() {
      pausedUntil = SystemClock.elapsedRealtime() + PAUSE_MS
    }
  }

  private val handler = Handler(Looper.getMainLooper())
  private var front: String? = null
  private var lastOpen = 0L

  private val screenOn = object : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
      Log.i(TAG, "screen on")
      // Give Fire OS a moment: on an HDMI (CEC) wake it switches to that input first.
      handler.postDelayed({ openIfLauncher("wake") }, 3_000L)
    }
  }

  override fun onServiceConnected() {
    Log.i(TAG, "connected")
    registerReceiver(screenOn, IntentFilter(Intent.ACTION_SCREEN_ON))
    // Boot: the service starts with the system. Only right after boot, because on a service
    // restart (app update, setting change) the app in front isn't known yet and the user may be
    // watching something (seen 2026-12-12: pulled TV Hub over the Apple TV).
    if (SystemClock.elapsedRealtime() < 3 * 60_000L) handler.postDelayed({ openIfLauncher("boot") }, 4_000L)
    else Log.i(TAG, "service restart, not opening")
  }

  override fun onAccessibilityEvent(event: AccessibilityEvent) {
    if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
    val pkg = event.packageName?.toString() ?: return
    // Only real app screens count: the keyboard, dialogs and overlays are ignored.
    if (!isActivity(pkg, event.className?.toString())) return
    if (pkg == front) return
    val prev = front
    front = pkg
    // Leaving the launcher for another app ends a "Fire TV" pause.
    if (pkg !in LAUNCHER && pkg != packageName && pkg != "android") pausedUntil = 0L
    if (pkg in LAUNCHER && prev !in LAUNCHER) openIfLauncher("launcher shown after $prev")
  }

  private val activityCache = HashMap<String, Boolean>()

  private fun isActivity(pkg: String, cls: String?): Boolean {
    if (cls == null) return false
    return activityCache.getOrPut("$pkg/$cls") {
      runCatching { packageManager.getActivityInfo(ComponentName(pkg, cls), 0); true }.getOrDefault(false)
    }
  }

  private fun openIfLauncher(why: String) {
    if (front != null && front !in LAUNCHER) {
      Log.i(TAG, "$why: $front in front, not opening")
      return
    }
    val now = SystemClock.elapsedRealtime()
    if (now < pausedUntil) {
      Log.i(TAG, "$why: paused by Fire TV tile")
      return
    }
    if (now - lastOpen < 3_000L) return
    lastOpen = now
    Log.i(TAG, "$why: opening TV Hub")
    try {
      startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Exception) {
      Log.w(TAG, "open failed: $e")
    }
  }

  override fun onInterrupt() = Unit

  override fun onDestroy() {
    runCatching { unregisterReceiver(screenOn) }
    handler.removeCallbacksAndMessages(null)
    super.onDestroy()
  }
}

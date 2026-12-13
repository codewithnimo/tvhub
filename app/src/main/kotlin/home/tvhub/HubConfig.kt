package home.tvhub

/**
 * What the launcher row shows, in order. Apps first, then HDMI devices.
 * Read from tvhub.yaml (launcher:).
 */
object HubConfig {
  /** evcc (wallbox controller) status API; read-only, no login. "" = no evcc. */
  val EVCC_URL get() = home.tvhub.ha.Cfg.c.wallbox.evccUrl

  data class AppEntry(val pkg: String, val label: String)

  /**
   * An HDMI device. [cecName] is the name the device announces over HDMI-CEC (as TvInputManager
   * lists it). If the device isn't announced (e.g. it is off), TV Hub falls back to the HDMI port
   * [fallbackPort], matched by the port input's id suffix (HW4 = HDMI 1 ... HW7 = HDMI 4).
   */
  /**
   * HA entities of a device that can make itself the HDMI-CEC active source. When its tile is
   * opened, TV Hub asks it (via HA) to announce itself; Fire OS then switches to the input in its
   * own player, where the Fire remote controls the device (tested with the Apple TV, 2026-12-12).
   */
  data class CecWake(val player: String, val remote: String)

  data class InputEntry(
    val cecName: String,
    val label: String,
    val glyph: Glyph,
    val fallbackPort: String,
    val wake: CecWake? = null,
  )

  /** Launcher row from tvhub.yaml (launcher: apps / inputs). */
  val apps get() = home.tvhub.ha.Cfg.c.apps
  val inputs get() = home.tvhub.ha.Cfg.c.inputs
}

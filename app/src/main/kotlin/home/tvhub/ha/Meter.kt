package home.tvhub.ha

/**
 * The fuse box: grid meter readings and daily usage, all from tvhub.yaml (meter:):
 * - meter readings (e.g. an optical reader on the utility's smart meter),
 * - live power per phase, and the daily import/export long-term statistics the HA Energy
 *   dashboard uses.
 */
object Meter {
  private val m get() = Cfg.c.meter
  val READING_IN get() = m.readingIn // kWh, bought, meter reading
  val READING_OUT get() = m.readingOut // kWh, sold, meter reading
  val TODAY get() = m.today // kWh bought today (utility meter, last_period = yesterday)
  val YESTERDAY get() = m.yesterday // kWh
  val MONTH get() = m.month // kWh this month (last_period = last month)
  val PHASE_A get() = m.phases.getOrNull(0).orEmpty() // W; sign per meter.phases_buying
  val PHASE_B get() = m.phases.getOrNull(1).orEmpty()
  val PHASE_C get() = m.phases.getOrNull(2).orEmpty()
  val POWER_FACTOR get() = m.powerFactor
  val FREQUENCY get() = m.frequency // Hz

  /** Long-term statistics (daily change) for the bar chart. */
  val STAT_IN get() = m.statisticsIn
  val STAT_OUT get() = m.statisticsOut

  /** Prices per kWh, from tvhub.yaml (energy: prices:). */
  val PRICE_IN get() = Cfg.c.energy.priceBuy
  val PRICE_OUT get() = Cfg.c.energy.priceSell

  val ids get() = listOf(READING_IN, READING_OUT, TODAY, YESTERDAY, MONTH, PHASE_A, PHASE_B, PHASE_C, POWER_FACTOR, FREQUENCY)
}

/** One day of grid exchange, from HA statistics. */
data class MeterDay(val dayMillis: Long, val inKwh: Double, val outKwh: Double)

data class MeterView(
  val readingIn: Double?,
  val readingOut: Double?,
  val todayKwh: Double?,
  val yesterdayKwh: Double?,
  val monthKwh: Double?,
  val lastMonthKwh: Double?,
  /** W per phase, - = selling. */
  val phases: List<Double?>,
  val powerFactor: Double?,
  val frequency: Double?,
) {
  companion object {
    fun of(s: Map<String, HaEntity>): MeterView {
      fun num(id: String) = s[id]?.takeIf { it.available }?.number
      return MeterView(
        readingIn = num(Meter.READING_IN),
        readingOut = num(Meter.READING_OUT),
        todayKwh = num(Meter.TODAY),
        yesterdayKwh = num(Meter.YESTERDAY),
        monthKwh = num(Meter.MONTH),
        lastMonthKwh = s[Meter.MONTH]?.attrs?.optString("last_period")?.toDoubleOrNull(),
        phases = listOf(num(Meter.PHASE_A), num(Meter.PHASE_B), num(Meter.PHASE_C)),
        powerFactor = num(Meter.POWER_FACTOR),
        frequency = num(Meter.FREQUENCY),
      )
    }
  }
}

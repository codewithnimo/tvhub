package home.tvhub.ha

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.roundToInt

/** A room as described in tvhub.yaml or read from HA's floors and areas, before it has a place. */
data class RoomSpec(
  val key: String,
  val title: String,
  val floor: Floor,
  /** For a room over several floors (the stairwell): the lowest floor. */
  val toFloor: Floor? = null,
  /** Fixed position from tvhub.yaml (`x: [left, right]`); null = placed automatically. */
  val x: Pair<Float, Float>? = null,
  /** Share of the floor's width compared with the other rooms (default 1). */
  val size: Float = 1f,
  val areas: List<String> = emptyList(),
  val temp: String? = null,
  val climate: String? = null,
  val windows: List<String> = emptyList(),
  val floorLights: Map<Floor, List<String>> = emptyMap(),
) {
  val tall get() = toFloor != null && toFloor != floor

  fun toJson(): JSONObject = JSONObject()
    .put("key", key).put("title", title).put("floor", floor.name).put("toFloor", toFloor?.name)
    .put("size", size.toDouble()).put("areas", JSONArray(areas)).put("temp", temp).put("climate", climate)
    .put("windows", JSONArray(windows))

  companion object {
    fun fromJson(o: JSONObject) = RoomSpec(
      key = o.getString("key"), title = o.getString("title"), floor = Floor.valueOf(o.getString("floor")),
      toFloor = o.optString("toFloor").takeIf { it.isNotEmpty() && it != "null" }?.let { Floor.valueOf(it) },
      size = o.optDouble("size", 1.0).toFloat(), areas = o.optJSONArray("areas").strings(),
      temp = o.optString("temp").takeIf { it.isNotEmpty() && it != "null" },
      climate = o.optString("climate").takeIf { it.isNotEmpty() && it != "null" },
      windows = o.optJSONArray("windows").strings(),
    )

    fun listToJson(l: List<RoomSpec>) = JSONArray(l.map { it.toJson() }).toString()
    fun listFromJson(s: String): List<RoomSpec>? = runCatching {
      JSONArray(s).let { a -> (0 until a.length()).map { fromJson(a.getJSONObject(it)) } }
    }.getOrNull()

    private fun JSONArray?.strings() = if (this == null) emptyList() else (0 until length()).map { getString(it) }
  }
}

/**
 * Places rooms in the house drawing. Rooms over several floors take the stairwell column on the
 * left; the others share their floor's width in file order. Each room gets at least the width its
 * name needs, the rest is shared by `size`. Rooms with a fixed `x` keep it; the others fill the
 * widest free stretch next to them.
 */
object RoomLayout {
  /** Left part of the cellar, taken by heating and the home battery. */
  private const val LAUNDRY_X0 = 560f
  private const val CELLAR_ROOMS_X0 = 710f
  /** The fuse box hangs on the left wall of the first ground-floor room. */
  const val FUSE_X = 394f
  private const val FUSE_W = 80f
  /** Counter with oven and dishwasher, along the kitchen's right wall. */
  const val KITCHEN_UNITS_W = 128f
  /** About one character of a room name (11 sp) in scene units, plus the label's padding. */
  private const val CHAR_W = 8.5f
  private const val LABEL_PAD = 14f
  private const val MIN_W = 56f

  fun span(f: Floor, laundry: Boolean) = when (f) {
    Floor.Attic -> 430f to 770f
    Floor.Top, Floor.Ground -> House.STAIRS_X1 to House.HOUSE_X1
    Floor.Cellar -> (if (laundry) CELLAR_ROOMS_X0 else LAUNDRY_X0) to House.HOUSE_X1
  }

  fun place(specs: List<RoomSpec>, laundry: Boolean, kitchenUnits: Boolean, warn: MutableList<String>): List<HouseRoom> {
    val pos = arrayOfNulls<Pair<Float, Float>>(specs.size)
    specs.forEachIndexed { i, s ->
      pos[i] = s.x ?: if (s.tall) House.HOUSE_X0 to House.STAIRS_X1 else null
    }
    for (f in Floor.entries) {
      val auto = specs.indices.filter { pos[it] == null && specs[it].floor == f }
      if (auto.isEmpty()) continue
      val (a, b) = widestGap(span(f, laundry), specs.indices.filter { pos[it] != null && !specs[it].tall && specs[it].floor == f }.map { pos[it]!! })
      val firstGround = f == Floor.Ground && a <= FUSE_X
      fun mins(wrap: Boolean, units: Boolean) = auto.mapIndexed { j, i ->
        val s = specs[i]
        // On a crowded floor a long name may wrap: then its longest word sets the width.
        val chars = if (wrap) s.title.split(' ').maxOf { it.length } else s.title.length
        var w = max(MIN_W, chars * CHAR_W + LABEL_PAD)
        if (units && s.key == "kitchen") w = max(w, KITCHEN_UNITS_W)
        if (firstGround && j == 0) w = max(w, FUSE_W)
        w
      }
      // Fall back step by step: names on two lines (not in the low attic), then a kitchen without its counter.
      val mins = listOf(false to kitchenUnits, (f != Floor.Attic) to kitchenUnits, (f != Floor.Attic) to false)
        .map { (wrap, units) -> mins(wrap, units) }
        .firstOrNull { it.sum() <= b - a } ?: mins(f != Floor.Attic, false)
      val widths = share(b - a, auto.map { specs[it].size.coerceIn(0.2f, 10f) }, mins)
      if (mins.sum() > b - a) warn += "${f.name} floor: ${auto.size} rooms are too many to show their full names"
      var x = a
      auto.forEachIndexed { j, i ->
        val x1 = if (j == auto.lastIndex) b else (x + widths[j]).roundToInt().toFloat()
        pos[i] = x to x1
        x = x1
      }
    }
    return specs.mapIndexed { i, s ->
      val (x0, x1) = pos[i]!!
      HouseRoom(s.key, s.title, s.floor, x0, x1, s.areas, s.temp, s.climate, s.windows, s.toFloor, s.floorLights)
    }
  }

  /** The widest stretch of [span] not covered by [taken]. */
  private fun widestGap(span: Pair<Float, Float>, taken: List<Pair<Float, Float>>): Pair<Float, Float> {
    var best = span.first to span.first
    var x = span.first
    for ((t0, t1) in taken.sortedBy { it.first } + (span.second to span.second)) {
      val end = t0.coerceAtMost(span.second)
      if (end - x > best.second - best.first) best = x to end
      x = max(x, t1)
    }
    return if (best.second > best.first) best else span
  }

  /** Splits [total] by [weights], but never below [mins] (all scaled down when even those don't fit). */
  private fun share(total: Float, weights: List<Float>, mins: List<Float>): List<Float> {
    if (mins.sum() >= total) return mins.map { it * total / mins.sum() }
    val w = FloatArray(weights.size)
    val fixed = BooleanArray(weights.size)
    while (true) {
      val left = total - w.indices.filter { fixed[it] }.sumOf { w[it].toDouble() }.toFloat()
      val free = weights.indices.filter { !fixed[it] }
      val sum = free.sumOf { weights[it].toDouble() }.toFloat()
      var changed = false
      for (i in free) {
        w[i] = left * weights[i] / sum
        if (w[i] < mins[i]) { w[i] = mins[i]; fixed[i] = true; changed = true }
      }
      if (!changed) return w.toList()
    }
  }
}

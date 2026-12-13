package home.tvhub

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.geometry.CornerRadius
import home.tvhub.ha.House
import kotlin.math.sin

/** The six looks of the sky. HA weather states are mapped onto them. */
enum class Sky { Sunny, Partly, Cloudy, Rain, Snow, Fog }

fun skyOf(condition: String?): Sky = when (condition) {
  "sunny", "clear-night", null -> Sky.Sunny
  "partlycloudy", "windy-variant" -> Sky.Partly
  "rainy", "pouring", "lightning", "lightning-rainy", "hail" -> Sky.Rain
  "snowy", "snowy-rainy" -> Sky.Snow
  "fog" -> Sky.Fog
  else -> Sky.Cloudy // cloudy, windy, exceptional
}

val Sky.showSun get() = this == Sky.Sunny || this == Sky.Partly

/** Grey veil over the sky for overcast weather (static layer, after sun and stars). */
internal fun DrawScope.drawSkyTint(sky: Sky, night: Boolean) {
  val tint = when (sky) {
    Sky.Sunny, Sky.Partly -> return
    Sky.Cloudy -> Color(0xFF59606B).copy(alpha = if (night) 0.25f else 0.45f)
    Sky.Rain -> Color(0xFF283040).copy(alpha = 0.6f)
    Sky.Snow -> Color(0xFFAEB6C2).copy(alpha = if (night) 0.15f else 0.3f)
    Sky.Fog -> Color(0xFF8C949C).copy(alpha = if (night) 0.2f else 0.4f)
  }
  drawRect(tint, size = Size(House.W, House.GROUND_Y))
}

/** Snow lying on the roof, the carport and the ground (static layer, after the roof). */
internal fun DrawScope.drawSnowCover() {
  val snow = Color(0xFFE6ECF2)
  drawLine(snow, Offset(306f, 158f), Offset(600f, 47f), 5f, StrokeCap.Round)
  drawLine(snow, Offset(600f, 47f), Offset(894f, 158f), 5f, StrokeCap.Round)
  drawRoundRect(snow, Offset(28f, 242f), Size(284f, 5f), CornerRadius(2.5f))
  drawRect(snow, Offset(0f, 350f), Size(330f, 6f))
  drawRect(snow, Offset(870f, 336f), Size(346f, 6f))
  drawCircle(snow.copy(alpha = 0.8f), 20f, Offset(1104f, 204f))
}

private class Cloud(val x: Float, val y: Float, val scale: Float, val speed: Float)

private val cloudsLight = listOf(Cloud(300f, 70f, 0.9f, 6f), Cloud(800f, 120f, 0.7f, 4f))
private val cloudsMany = cloudsLight + listOf(Cloud(60f, 150f, 1.1f, 5f), Cloud(560f, 90f, 1.2f, 7f), Cloud(1000f, 160f, 1f, 5f))

/** Is this point under a roof (house or carport) or below ground? Rain and snow skip it. */
private fun sheltered(x: Float, y: Float): Boolean {
  if (y > House.GROUND_Y - 4f) return true
  if (x in 28f..312f && y > 242f) return true
  if (x in 310f..890f) {
    val roof = if (x < 600f) 160f - (x - 310f) * 110f / 290f else 160f - (890f - x) * 110f / 290f
    if (y > roof) return true
  }
  return false
}

/** Clouds drifting, rain, snow or fog: drawn on the moving layer. [secs] is the scene clock. */
internal fun DrawScope.drawWeather(sky: Sky, secs: Float, night: Boolean) {
  val span = House.W + 240f
  fun cloud(c: Cloud, color: Color) {
    val x = ((c.x + secs * c.speed) % span) - 120f
    val s = c.scale
    drawCircle(color, 22f * s, Offset(x, c.y))
    drawCircle(color, 30f * s, Offset(x + 28f * s, c.y - 10f * s))
    drawCircle(color, 24f * s, Offset(x + 58f * s, c.y))
    drawRoundRect(color, Offset(x - 4f * s, c.y), Size(68f * s, 20f * s), CornerRadius(10f * s))
  }
  val light = if (night) Color(0xFF3A4150) else Color(0xFFC9D0DA)
  val dark = if (night) Color(0xFF262C38) else Color(0xFF6B7380)
  when (sky) {
    Sky.Sunny -> Unit
    Sky.Partly -> cloudsLight.forEach { cloud(it, light.copy(alpha = 0.85f)) }
    Sky.Cloudy -> cloudsMany.forEach { cloud(it, light.copy(alpha = 0.8f)) }
    Sky.Rain -> {
      cloudsMany.forEach { cloud(it, dark.copy(alpha = 0.9f)) }
      val drop = Color(0xFF9DB8D6).copy(alpha = 0.7f)
      for (i in 0 until 70) {
        val x = (i * 173f + secs * 40f) % House.W
        val y = ((i * 89f) % 380f + secs * 320f) % 380f - 20f
        if (!sheltered(x, y + 10f)) drawLine(drop, Offset(x, y), Offset(x - 3f, y + 10f), 1.5f)
      }
    }
    Sky.Snow -> {
      cloudsMany.forEach { cloud(it, light.copy(alpha = 0.7f)) }
      for (i in 0 until 60) {
        val y = ((i * 61f) % 380f + secs * 28f) % 380f - 10f
        val x = (i * 151f) % House.W + 8f * sin(secs * 1.3f + i)
        if (!sheltered(x, y)) drawCircle(Color.White.copy(alpha = 0.85f), if (i % 3 == 0) 2.5f else 1.8f, Offset(x, y))
      }
    }
    Sky.Fog -> {
      val fog = Color(0xFFB4BCC4).copy(alpha = if (night) 0.12f else 0.2f)
      for (i in 0 until 4) {
        val y = 200f + i * 45f
        val x = ((i * 300f + secs * (6f + i * 2f)) % span) - 600f
        drawRoundRect(fog, Offset(x, y), Size(700f, 34f), CornerRadius(17f))
        drawRoundRect(fog, Offset(x + span - 240f, y), Size(700f, 34f), CornerRadius(17f))
      }
    }
  }
}

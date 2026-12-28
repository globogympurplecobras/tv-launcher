package uk.jon.launcher

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import java.io.File
import java.time.LocalDateTime
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** The weather next to the clock: temperature now, what it's doing, and the chance of rain in the next few hours. */
data class Weather(
    val tempC: Int,
    val code: Int,            // WMO weather code (0 = clear … 95+ = thunder)
    val isDay: Boolean,
    val rainChance: Int?,     // highest chance of rain (%) over the next 6 hours
    val fetchedAt: Long,
)

/**
 * Open-Meteo (free, no key) for the same place (app/build.gradle.kts) the wallpaper's sunrise/sunset uses.
 * Fetched at most every 30 minutes and saved, so it shows straight away after a restart;
 * a reading over 3 hours old isn't shown (better nothing than a stale temperature).
 */
object WeatherService {
    private const val STALE_MS = 30L * 60 * 1000
    private const val MAX_AGE_MS = 3L * 60 * 60 * 1000
    private const val RAIN_HOURS = 6

    private fun file(context: Context) = File(context.filesDir, "weather.json")

    fun cached(context: Context): Weather? {
        val w = runCatching { parse(JSONObject(file(context).readText())) }.getOrNull() ?: return null
        return w.takeIf { System.currentTimeMillis() - it.fetchedAt < MAX_AGE_MS }
    }

    /** Fetches a new reading if the saved one is over 30 minutes old. Null if still fresh. Blocking. */
    fun refreshIfStale(context: Context): Weather? {
        val saved = runCatching { JSONObject(file(context).readText()) }.getOrNull()
        if (saved != null && System.currentTimeMillis() - saved.optLong("fetchedAt") < STALE_MS) return null
        val url = "https://api.open-meteo.com/v1/forecast?latitude=$LATITUDE&longitude=$LONGITUDE" +
            "&current=temperature_2m,weather_code,is_day&hourly=precipitation_probability" +
            "&forecast_days=2&timezone=Europe%2FLondon"
        val o = JSONObject(Net.get(url))
        val current = o.getJSONObject("current")
        // Hourly times are local ("2026-12-09T14:00"): take this hour and the next five.
        val hourly = o.optJSONObject("hourly")
        val times = hourly?.optJSONArray("time")
        val probs = hourly?.optJSONArray("precipitation_probability")
        val thisHour = LocalDateTime.now().withMinute(0).withSecond(0).withNano(0)
        var rain: Int? = null
        if (times != null && probs != null) {
            for (i in 0 until minOf(times.length(), probs.length())) {
                val t = runCatching { LocalDateTime.parse(times.getString(i)) }.getOrNull() ?: continue
                if (t.isBefore(thisHour) || !t.isBefore(thisHour.plusHours(RAIN_HOURS.toLong()))) continue
                if (probs.isNull(i)) continue
                val p = probs.optInt(i)
                rain = maxOf(rain ?: 0, p)
            }
        }
        val saveMe = JSONObject()
            .put("fetchedAt", System.currentTimeMillis())
            .put("temp", current.optDouble("temperature_2m"))
            .put("code", current.optInt("weather_code"))
            .put("isDay", current.optInt("is_day", 1) == 1)
            .put("rain", rain ?: -1)
        val tmp = File(context.filesDir, "weather.json.tmp")
        tmp.writeText(saveMe.toString())
        tmp.renameTo(file(context))
        return parse(saveMe)
    }

    private fun parse(o: JSONObject): Weather? {
        val temp = o.optDouble("temp")
        if (temp.isNaN()) return null
        return Weather(
            tempC = temp.roundToInt(),
            code = o.optInt("code"),
            isDay = o.optBoolean("isDay", true),
            rainChance = o.optInt("rain", -1).takeIf { it >= 0 },
            fetchedAt = o.optLong("fetchedAt"),
        )
    }
}

/** Temperature with a small drawn icon, and the chance of rain underneath. */
@Composable
fun WeatherBadge(weather: Weather, dim: Boolean, modifier: Modifier = Modifier) {
    val text = if (dim) Color(0xB8FFFFFF) else Color.White
    val sub = if (dim) Color(0xA6F1F3F7) else Ink
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        WeatherIcon(weather, dim, Modifier.size(34.dp))
        Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
            BasicText(
                "${weather.tempC}°",
                style = TextStyle(color = text, fontSize = 30.sp, fontWeight = FontWeight.Normal, shadow = SoftShadow),
            )
            weather.rainChance?.let {
                BasicText(
                    "$it% rain",
                    style = TextStyle(color = sub, fontSize = 14.sp, fontWeight = FontWeight.Medium, shadow = SoftShadow),
                )
            }
        }
    }
}

private enum class Sky { CLEAR, PARTLY, CLOUD, FOG, RAIN, SNOW, THUNDER }

private fun skyFor(code: Int): Sky = when (code) {
    0, 1 -> Sky.CLEAR
    2 -> Sky.PARTLY
    3 -> Sky.CLOUD
    45, 48 -> Sky.FOG
    in 51..67, in 80..82 -> Sky.RAIN
    in 71..77, 85, 86 -> Sky.SNOW
    in 95..99 -> Sky.THUNDER
    else -> Sky.CLOUD
}

@Composable
private fun WeatherIcon(weather: Weather, dim: Boolean, modifier: Modifier) {
    val sky = skyFor(weather.code)
    val white = if (dim) Color(0xB8FFFFFF) else Color.White
    val sunColour = if (dim) Color(0xB8FFD27A) else Color(0xFFFFD27A)
    val drop = Color(0xFF9CC8F0)
    Canvas(modifier) {
        val w = size.width
        when (sky) {
            Sky.CLEAR -> if (weather.isDay) sun(Offset(w * 0.5f, w * 0.5f), w * 0.2f, sunColour) else moon(Offset(w * 0.5f, w * 0.5f), w * 0.3f, white)
            Sky.PARTLY -> {
                if (weather.isDay) sun(Offset(w * 0.36f, w * 0.34f), w * 0.15f, sunColour) else moon(Offset(w * 0.36f, w * 0.32f), w * 0.2f, white)
                cloud(Offset(w * 0.58f, w * 0.66f), w * 0.72f, white)
            }
            Sky.CLOUD -> cloud(Offset(w * 0.5f, w * 0.56f), w * 0.92f, white)
            Sky.FOG -> {
                cloud(Offset(w * 0.5f, w * 0.4f), w * 0.8f, white)
                for (i in 0..1) {
                    val y = w * (0.74f + i * 0.14f)
                    drawLine(white, Offset(w * 0.18f, y), Offset(w * 0.82f, y), strokeWidth = w * 0.07f, cap = StrokeCap.Round)
                }
            }
            Sky.RAIN, Sky.SNOW, Sky.THUNDER -> {
                cloud(Offset(w * 0.5f, w * 0.38f), w * 0.86f, white)
                for (i in 0..2) {
                    val x = w * (0.3f + i * 0.2f)
                    when (sky) {
                        Sky.RAIN -> drawLine(drop, Offset(x + w * 0.04f, w * 0.7f), Offset(x - w * 0.04f, w * 0.9f), strokeWidth = w * 0.07f, cap = StrokeCap.Round)
                        Sky.SNOW -> drawCircle(white, radius = w * 0.05f, center = Offset(x, w * 0.8f))
                        else -> Unit
                    }
                }
                if (sky == Sky.THUNDER) {
                    val bolt = Path().apply {
                        moveTo(w * 0.54f, w * 0.6f); lineTo(w * 0.4f, w * 0.8f); lineTo(w * 0.52f, w * 0.8f); lineTo(w * 0.44f, w * 0.98f)
                    }
                    drawPath(bolt, sunColour, style = Stroke(width = w * 0.07f, cap = StrokeCap.Round))
                }
            }
        }
    }
}

private fun DrawScope.sun(c: Offset, r: Float, colour: Color) {
    drawCircle(colour, radius = r, center = c)
    for (i in 0 until 8) {
        val a = Math.toRadians(i * 45.0)
        val dx = cos(a).toFloat()
        val dy = sin(a).toFloat()
        drawLine(colour, Offset(c.x + dx * r * 1.45f, c.y + dy * r * 1.45f), Offset(c.x + dx * r * 2.0f, c.y + dy * r * 2.0f),
            strokeWidth = r * 0.35f, cap = StrokeCap.Round)
    }
}

private fun DrawScope.moon(c: Offset, r: Float, colour: Color) {
    val full = Path().apply { addOval(androidx.compose.ui.geometry.Rect(c, r)) }
    val bite = Path().apply { addOval(androidx.compose.ui.geometry.Rect(Offset(c.x + r * 0.55f, c.y - r * 0.35f), r * 0.85f)) }
    drawPath(Path.combine(PathOperation.Difference, full, bite), colour)
}

/** A simple cloud [width] wide, centred on [c]. */
private fun DrawScope.cloud(c: Offset, width: Float, colour: Color) {
    val h = width * 0.32f
    drawRoundRect(colour, topLeft = Offset(c.x - width / 2, c.y - h / 2), size = Size(width, h), cornerRadius = CornerRadius(h / 2, h / 2))
    drawCircle(colour, radius = width * 0.2f, center = Offset(c.x - width * 0.15f, c.y - h * 0.45f))
    drawCircle(colour, radius = width * 0.26f, center = Offset(c.x + width * 0.1f, c.y - h * 0.6f))
}

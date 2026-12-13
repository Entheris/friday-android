package com.friday.assistant.feature.integrations

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

data class WeatherReport(
    val locationLabel: String,
    val temperatureC: Double,
    val apparentTempC: Double,
    val humidityPercent: Int,
    val windKmh: Double,
    val condition: String,
    val todayHighC: Double?,
    val todayLowC: Double?,
    val fetchedAtMs: Long = System.currentTimeMillis(),
) {
    fun toBriefString(): String = buildString {
        append("$locationLabel: ${String.format("%.1f", temperatureC)}°C (feels like ${String.format("%.1f", apparentTempC)}°C), $condition, humidity $humidityPercent%, wind ${String.format("%.1f", windKmh)} km/h.")
        if (todayHighC != null && todayLowC != null) {
            append(" Today's range: ${String.format("%.0f", todayLowC)}°C to ${String.format("%.0f", todayHighC)}°C.")
        }
    }
}

/**
 * Opt-in weather integration powered by Open-Meteo (open, free, no API key required).
 */
class OpenMeteoWeatherClient(
    private val geocodingBaseUrl: String = "https://geocoding-api.open-meteo.com",
    private val forecastBaseUrl: String = "https://api.open-meteo.com",
    private val httpClient: OkHttpClient = defaultIntegrationHttpClient(),
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val cacheLock = Any()
    private val weatherCache = LinkedHashMap<String, Pair<Long, WeatherReport>>()

    suspend fun fetchByCity(city: String, forceRefresh: Boolean = false): Result<WeatherReport> = withContext(Dispatchers.IO) {
        val cleanCity = TRAILING_TEMPORAL_REGEX.replace(city.trim(), "").trim().trimEnd(',', '.', '?')
        if (cleanCity.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("City name cannot be empty."))
        }
        val cacheKey = cleanCity.lowercase()
        if (!forceRefresh) {
            synchronized(cacheLock) {
                weatherCache[cacheKey]?.let { (ts, cached) ->
                    if (System.currentTimeMillis() - ts < CACHE_TTL_MS) {
                        return@withContext Result.success(cached)
                    }
                }
            }
        }
        runCatching {
            val first = geocodeSingle(cleanCity)
                ?: run {
                    // Fallback: if user typed "<Name> City" and geocoder prefers "<Name>", retry cleanly
                    val stripped = cleanCity.replace(Regex("(?i)\\s+city$"), "").trim()
                    if (stripped.isNotEmpty() && !stripped.equals(cleanCity, ignoreCase = true)) {
                        geocodeSingle(stripped)
                    } else {
                        null
                    }
                }
                ?: throw IllegalStateException("No matching city found for '$cleanCity'.")

            val name = first["name"]?.jsonPrimitive?.content ?: cleanCity
            val admin1 = first["admin1"]?.jsonPrimitive?.content.orEmpty()
            val country = first["country"]?.jsonPrimitive?.content.orEmpty()
            val lat = first["latitude"]?.jsonPrimitive?.doubleOrNull
                ?: throw IllegalStateException("Missing latitude from geocoding response.")
            val lon = first["longitude"]?.jsonPrimitive?.doubleOrNull
                ?: throw IllegalStateException("Missing longitude from geocoding response.")

            val label = listOf(name, admin1, country)
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(", ")
            val report = fetchByCoordinates(lat, lon, label).getOrThrow()
            synchronized(cacheLock) {
                weatherCache[cacheKey] = System.currentTimeMillis() to report
                if (weatherCache.size > 10) {
                    weatherCache.keys.firstOrNull()?.let { weatherCache.remove(it) }
                }
            }
            report
        }
    }

    private fun geocodeSingle(query: String): kotlinx.serialization.json.JsonObject? {
        val geoUrl = "${geocodingBaseUrl.trimEnd('/')}/v1/search".toHttpUrl().newBuilder()
            .addQueryParameter("name", query)
            .addQueryParameter("count", "1")
            .addQueryParameter("language", "en")
            .addQueryParameter("format", "json")
            .build()

        val geoBody = httpClient.newCall(Request.Builder().url(geoUrl).get().build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("Geocoding failed (HTTP ${resp.code})")
            resp.body?.string().orEmpty()
        }
        return json.parseToJsonElement(geoBody).jsonObject["results"]?.jsonArray?.firstOrNull()?.jsonObject
    }

    suspend fun reverseGeocodeCity(latitude: Double, longitude: Double): String? = withContext(Dispatchers.IO) {
        runCatching {
            val url = "https://api.bigdatacloud.net/data/reverse-geocode-client".toHttpUrl().newBuilder()
                .addQueryParameter("latitude", latitude.toString())
                .addQueryParameter("longitude", longitude.toString())
                .addQueryParameter("localityLanguage", "en")
                .build()
            val body = httpClient.newCall(Request.Builder().url(url).get().build()).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                resp.body?.string().orEmpty()
            }
            val root = json.parseToJsonElement(body).jsonObject
            val city = root["city"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                ?: root["locality"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                ?: root["principalSubdivision"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                ?: return@runCatching null
            val country = root["countryName"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
            listOfNotNull(city, country).distinct().joinToString(", ")
        }.getOrNull()
    }

    suspend fun fetchByCoordinates(
        latitude: Double,
        longitude: Double,
        label: String = "Current Location",
    ): Result<WeatherReport> = withContext(Dispatchers.IO) {
        runCatching {
            val url = "${forecastBaseUrl.trimEnd('/')}/v1/forecast".toHttpUrl().newBuilder()
                .addQueryParameter("latitude", latitude.toString())
                .addQueryParameter("longitude", longitude.toString())
                .addQueryParameter("current", "temperature_2m,relative_humidity_2m,apparent_temperature,weather_code,wind_speed_10m")
                .addQueryParameter("daily", "temperature_2m_max,temperature_2m_min")
                .addQueryParameter("timezone", "auto")
                .addQueryParameter("forecast_days", "1")
                .build()

            val body = httpClient.newCall(Request.Builder().url(url).get().build()).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("Weather API failed (HTTP ${resp.code})")
                resp.body?.string().orEmpty()
            }
            val root = json.parseToJsonElement(body).jsonObject
            val current = root["current"]?.jsonObject ?: throw IllegalStateException("Missing current weather block.")
            val daily = root["daily"]?.jsonObject

            val temp = current["temperature_2m"]?.jsonPrimitive?.doubleOrNull ?: 0.0
            val feels = current["apparent_temperature"]?.jsonPrimitive?.doubleOrNull ?: temp
            val humidity = current["relative_humidity_2m"]?.jsonPrimitive?.intOrNull ?: 0
            val wind = current["wind_speed_10m"]?.jsonPrimitive?.doubleOrNull ?: 0.0
            val code = current["weather_code"]?.jsonPrimitive?.intOrNull ?: -1
            val high = daily?.get("temperature_2m_max")?.jsonArray?.firstOrNull()?.jsonPrimitive?.doubleOrNull
            val low = daily?.get("temperature_2m_min")?.jsonArray?.firstOrNull()?.jsonPrimitive?.doubleOrNull

            WeatherReport(
                locationLabel = label,
                temperatureC = temp,
                apparentTempC = feels,
                humidityPercent = humidity,
                windKmh = wind,
                condition = describeWmoCode(code),
                todayHighC = high,
                todayLowC = low,
            )
        }
    }

    companion object {
        private const val CACHE_TTL_MS = 300_000L
        private val TRAILING_TEMPORAL_REGEX = Regex(
            """(?i)(?:\s+(?:right\s+now|currently|today|tonight|tomorrow|this\s+morning|this\s+afternoon|this\s+evening|now|please|po))+\s*$""",
        )

        fun describeWmoCode(code: Int): String = when (code) {
            0 -> "Clear sky"
            1, 2 -> "Partly cloudy"
            3 -> "Overcast"
            45, 48 -> "Foggy"
            51, 53, 55 -> "Drizzle"
            61, 63, 65 -> "Rain"
            66, 67 -> "Freezing rain"
            71, 73, 75, 77 -> "Snow"
            80, 81, 82 -> "Rain showers"
            85, 86 -> "Snow showers"
            95 -> "Thunderstorm"
            96, 99 -> "Severe thunderstorm"
            else -> "Variable conditions"
        }
    }
}

fun defaultIntegrationHttpClient(): OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(12, TimeUnit.SECONDS)
    .readTimeout(20, TimeUnit.SECONDS)
    .writeTimeout(15, TimeUnit.SECONDS)
    .followRedirects(true)
    .build()

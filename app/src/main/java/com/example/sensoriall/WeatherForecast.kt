package com.example.sensoriall

import android.location.Location
import android.os.SystemClock
import org.json.JSONObject
import java.net.URL
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Locale
import javax.net.ssl.HttpsURLConnection

// Agrupo os dados de cada dia; valores opcionais ficam null quando o provedor não os informa.
internal data class ForecastDay(val date: LocalDate, val code: Int, val min: Double?, val max: Double?, val rain: Double?)
/** Estimativa da Open-Meteo; pode completar os campos meteorológicos ausentes no envio à API. */
internal data class WeatherForecast(
    val time: LocalDateTime, val timezone: String, val temperature: Double,
    val feelsLike: Double?, val humidity: Double?, val wind: Double?, val code: Int,
    val days: List<ForecastDay>, val pressure: Double? = null
) {
    companion object {
        fun fetch(latitude: Double, longitude: Double): WeatherForecast {
            require(latitude.isFinite() && latitude in -90.0..90.0 && longitude.isFinite() && longitude in -180.0..180.0)
            // Arredondo as coordenadas para duas casas e envio só a posição, sem identificação da instalação.
            // Locale.US mantém o ponto decimal esperado na URL, mesmo com o celular em português.
            val coordinates = String.format(Locale.US, "latitude=%.2f&longitude=%.2f", latitude, longitude)
            val url = "https://api.open-meteo.com/v1/forecast?$coordinates" +
                "&current=temperature_2m,apparent_temperature,relative_humidity_2m,wind_speed_10m,weather_code,surface_pressure" +
                "&daily=weather_code,temperature_2m_min,temperature_2m_max,precipitation_probability_max" +
                "&temperature_unit=celsius&wind_speed_unit=kmh&timezone=auto&forecast_days=5"
            val connection = URL(url).openConnection() as HttpsURLConnection
            try {
                connection.connectTimeout = 10_000
                connection.readTimeout = 10_000
                connection.instanceFollowRedirects = false
                check(connection.responseCode == 200) { "Clima indisponível" }
                val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    val result = StringBuilder()
                    val buffer = CharArray(4096)
                    while (true) {
                        // Verifico o cancelamento entre leituras e limito a resposta a 65.536 caracteres.
                        if (Thread.currentThread().isInterrupted) throw InterruptedException()
                        val count = reader.read(buffer)
                        if (count < 0) break
                        check(result.length + count <= 65_536) { "Resposta muito grande" }
                        result.append(buffer, 0, count)
                    }
                    result.toString()
                }
                return parse(JSONObject(body))
            } finally { connection.disconnect() }
        }

        fun parse(json: JSONObject): WeatherForecast {
            // takeIf mantém apenas números finitos; campos opcionais ausentes continuam null.
            fun JSONObject.number(key: String) = optDouble(key, Double.NaN).takeIf { it.isFinite() }
            val current = json.getJSONObject("current")
            val daily = json.getJSONObject("daily")
            val dates = daily.getJSONArray("time")
            require(dates.length() in 1..5)
            fun dailyNumber(key: String, index: Int) = daily.optJSONArray(key)?.optDouble(index, Double.NaN)?.takeIf { it.isFinite() }
            return WeatherForecast(
                // A API fornece a hora local da região; guardo também o nome do fuso que veio na resposta.
                LocalDateTime.parse(current.getString("time")), json.getString("timezone"),
                requireNotNull(current.number("temperature_2m")), current.number("apparent_temperature"),
                current.number("relative_humidity_2m"), current.number("wind_speed_10m"), current.optInt("weather_code", -1),
                // Os arrays diários se correspondem pelo índice: data, mínima, máxima e chuva do mesmo dia.
                (0 until dates.length()).map { i ->
                    ForecastDay(LocalDate.parse(dates.getString(i)), daily.optJSONArray("weather_code")?.optInt(i, -1) ?: -1,
                        dailyNumber("temperature_2m_min", i), dailyNumber("temperature_2m_max", i), dailyNumber("precipitation_probability_max", i))
                }, current.number("surface_pressure")?.takeIf { it > 0 }
            )
        }

        // Traduzo os códigos meteorológicos em textos para a tela, com uma alternativa para códigos desconhecidos.
        fun description(code: Int): String = when (code) {
            0 -> "Céu limpo"
            1, 2 -> "Parcialmente nublado"
            3 -> "Nublado"
            45, 48 -> "Nevoeiro"
            51, 53, 55 -> "Garoa"
            56, 57 -> "Garoa congelante"
            61, 63, 65 -> "Chuva"
            66, 67 -> "Chuva congelante"
            71, 73, 75, 77 -> "Neve"
            80, 81, 82 -> "Pancadas de chuva"
            85, 86 -> "Pancadas de neve"
            95, 96, 99 -> "Trovoadas"
            else -> "Condição indisponível"
        }
    }
}

/** A previsão só serve para a região consultada e por até 15 minutos, sem persistir coordenadas. */
internal class WeatherReading(
    val forecast: WeatherForecast, location: Location,
    private val receivedAt: Long = SystemClock.elapsedRealtime()
) {
    private val position = Location(location)
    fun forLocation(location: Location, now: Long = SystemClock.elapsedRealtime()): WeatherForecast? =
        forecast.takeIf { now - receivedAt in 0..900_000 && position.distanceTo(location) <= 10_000 }
}

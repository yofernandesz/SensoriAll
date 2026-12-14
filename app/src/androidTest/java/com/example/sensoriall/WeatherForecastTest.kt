package com.example.sensoriall

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

// Executo estes testes no Android para usar a implementação de JSONObject da plataforma.
@RunWith(AndroidJUnit4::class)
class WeatherForecastTest {
    @Test fun liveWeatherEndpointWhenExplicitlyRequested() {
        // A consulta externa só roda quando o argumento liveWeather=true é fornecido ao teste.
        org.junit.Assume.assumeTrue(androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("liveWeather") == "true")
        // Uso coordenadas públicas da cidade, sem buscar a posição do aparelho nem fazer pedidos à API Socorro.
        val forecast = WeatherForecast.fetch(-23.55, -46.63)
        assertTrue(forecast.temperature.isFinite())
        assertTrue(forecast.pressure!! > 0)
        assertEquals(5, forecast.days.size)
        assertEquals("America/Sao_Paulo", forecast.timezone)
    }
    // Esta resposta fixa permite testar a leitura do JSON, inclusive campos null, sem depender da internet.
    private fun response() = JSONObject("""{
      "timezone":"America/Sao_Paulo",
      "current":{"time":"2026-10-14T15:15","temperature_2m":23.4,"apparent_temperature":null,"relative_humidity_2m":78,"wind_speed_10m":12.5,"weather_code":63,"surface_pressure":1008.2},
      "daily":{"time":["2026-10-14","2026-10-15"],"weather_code":[63,0],"temperature_2m_min":[18.5,null],"temperature_2m_max":[25,27],"precipitation_probability_max":[80,null]}
    }""")

    @Test fun parsesLocalTimeUnitsAndMissingValuesWithoutFabricatingReadings() {
        val forecast = WeatherForecast.parse(response())
        assertEquals(23.4, forecast.temperature, .001)
        assertEquals(1008.2, forecast.pressure!!, .001)
        assertEquals(12.5, forecast.wind!!, .001)
        assertEquals(15, forecast.time.hour)
        assertEquals("America/Sao_Paulo", forecast.timezone)
        assertNull(forecast.feelsLike)
        assertEquals(2, forecast.days.size)
        assertEquals(80.0, forecast.days.first().rain!!, .001)
        assertNull(forecast.days.last().rain)
        assertNull(forecast.days.last().min)
        assertEquals("Chuva", WeatherForecast.description(forecast.code))
        assertEquals("Condição indisponível", WeatherForecast.description(-1))
    }

    @Test fun rejectsMissingTemperatureAndMalformedResponses() {
        val missing = response().apply { getJSONObject("current").put("temperature_2m", JSONObject.NULL) }
        assertTrue(runCatching { WeatherForecast.parse(missing) }.isFailure)
        assertTrue(runCatching { WeatherForecast.parse(JSONObject("""{"error":true}""")) }.isFailure)
        for (pressure in listOf(JSONObject.NULL, -1, 0)) {
            assertNull(WeatherForecast.parse(response().apply { getJSONObject("current").put("surface_pressure", pressure) }).pressure)
        }
    }
}

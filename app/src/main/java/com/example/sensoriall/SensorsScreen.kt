package com.example.sensoriall

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.method.LinkMovementMethod
import android.view.View
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.text.HtmlCompat
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlin.math.sqrt

/**
 * Nesta aba, coleto sensores só enquanto a tela está visível e consulto o clima sob demanda.
 * As leituras dos gráficos são independentes: não altero ProtectionState nem inicio a proteção aqui.
 */
internal class SensorsScreen(
    context: Context, private val askMicrophone: () -> Unit = {}, private val askLocation: () -> Unit
) : LinearLayout(context), SensorEventListener {
    private val purple = Color.rgb(174, 143, 255)
    private val muted = Color.rgb(154, 150, 171)
    private val white = Color.rgb(245, 242, 255)
    private val blue = Color.rgb(158, 204, 240)
    private val locale = Locale.forLanguageTag("pt-BR")
    private val manager = context.getSystemService(SensorManager::class.java)
    private val locations = context.getSystemService(LocationManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private var weatherTask: Future<*>? = null
    // Cada consulta recebe uma versão para eu poder ignorar resultados de consultas antigas ou canceladas.
    private var request = 0
    private var running = false
    private var locating = false
    private var busy = false
    private val weatherStatus = text("Use sua localização para consultar as condições atuais e os próximos dias.", 13).apply {
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val weatherProgress = ProgressBar(context).apply {
        indeterminateTintList = ColorStateList.valueOf(purple)
        visibility = GONE
    }
    private val weatherIntro = LinearLayout(context).apply { orientation = VERTICAL }
    private val weatherDetails = LinearLayout(context).apply { orientation = VERTICAL }
    private val ambientTemperature = text("—", 28, white, true)
    private val relativeHumidity = text("—", 28, white, true)
    private val microphone = MicrophoneLevel()
    private var microphoneEnabled = false
    private var microphonePermissionDenied = false
    private val audioValue = text("Microfone desativado", 14, muted, true)
    private val audioChart = SensorChart(context, "%")
    private val audioButton = action("Ativar microfone") {
        when {
            microphoneEnabled -> {
                microphoneEnabled = false
                microphone.stop()
                audioStatus("Microfone desativado")
            }
            hasMicrophonePermission() -> onMicrophonePermissionResult(true)
            microphonePermissionDenied -> context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}")))
            else -> askMicrophone()
        }
    }
    private val weatherButton = action("Usar localização para ver clima", true) {
        if (hasLocation()) requestWeather() else askLocation()
    }
    // Reúno o sensor, sua última leitura e os componentes usados para mostrar esse valor.
    private data class Reading(
        val type: Int, val name: String, val unit: String, val sensor: Sensor?,
        val label: TextView, val chart: SensorChart,
        var value: Double? = null, var time: Long = 0, var registered: Boolean = false
    )
    private val readings = mutableListOf<Reading>()
    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            val now = SystemClock.elapsedRealtime()
            readings.forEach { reading ->
                val continuous = reading.sensor?.reportingMode == Sensor.REPORTING_MODE_CONTINUOUS
                // Sensores contínuos vencem após 2 segundos sem evento; sensores de mudança mantêm o último valor.
                val value = reading.value?.takeUnless { continuous && now - reading.time > 2_000 }
                reading.label.text = when {
                    reading.sensor == null -> "Não disponível neste aparelho"
                    !reading.registered -> "Sensor indisponível no momento"
                    value == null -> "Aguardando leitura…"
                    else -> String.format(locale, "%.2f %s", value, reading.unit)
                }
                reading.label.setTextColor(if (value != null && reading.registered) white else muted)
                reading.label.textSize = if (value != null && reading.registered) 28f else 14f
                if (reading.registered) {
                    reading.chart.history.add(now, value)
                    reading.chart.invalidate()
                }
            }
            if (microphoneEnabled) {
                if (!hasMicrophonePermission()) onMicrophonePermissionResult(false)
                else runCatching { microphone.read() }.fold({ value ->
                    audioValue.text = value?.let { String.format(locale, "%.2f %%", it) } ?: "Aguardando áudio…"
                    audioValue.textSize = if (value != null) 28f else 14f
                    audioValue.setTextColor(if (value != null) white else muted)
                    audioChart.history.add(now, value)
                    audioChart.invalidate()
                }, {
                    microphoneEnabled = false
                    microphone.stop()
                    audioStatus("Microfone indisponível. Tente novamente.")
                })
            }
            // Desenho quatro vezes por segundo, independentemente da frequência dos eventos do hardware.
            handler.postDelayed(this, 250)
        }
    }
    private val locationTimeout = Runnable {
        endLocation()
        finishWeather("Não foi possível obter a localização. Verifique o sinal e tente novamente.")
    }
    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            if (locating && validLocation(location)) loadWeather(location)
        }
        override fun onProviderDisabled(provider: String) {
            if (locating && !locations.isLocationEnabled) {
                endLocation()
                finishWeather("Ative a localização do aparelho e tente novamente.")
            }
        }
    }

    init {
        orientation = VERTICAL
        add(text("SEU APARELHO, AO VIVO", 11, purple, true).apply { letterSpacing = .14f })
        add(text("Sensores", 31, white, true), 10)
        add(text("Explore o movimento e o ambiente ao seu redor.", 14), 8)
        val weather = card().apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(42, 31, 65), Color.rgb(22, 24, 38))).apply {
                cornerRadius = dp(26).toFloat()
                setStroke(dp(1), Color.rgb(76, 61, 104))
            }
        }
        weather.add(text("CLIMA LOCAL  ·  OPEN-METEO", 10, purple, true).apply { letterSpacing = .1f })
        weather.add(text("Tempo na sua região", 22, white, true), 10)
        weatherIntro.addView(WeatherIcon(context), LayoutParams(dp(88), dp(76)).apply { topMargin = dp(18) })
        weatherIntro.add(text("Um olhar para o dia lá fora.", 20, white, true), 8)
        weather.add(weatherIntro)
        val status = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        status.addView(weatherProgress, LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(12) })
        status.addView(weatherStatus, LayoutParams(0, -2, 1f))
        weather.add(status, 12)
        weather.add(weatherDetails, 8)
        weather.add(weatherButton, 20)
        weather.add(text("Ao consultar, coordenadas arredondadas são enviadas à Open-Meteo. Localização aproximada é suficiente. Requer internet.", 11), 12)
        weather.add(text("Fonte: <a href='https://open-meteo.com/'>Open-Meteo</a> · <a href='https://creativecommons.org/licenses/by/4.0/'>CC BY 4.0</a>", 12).apply {
            text = HtmlCompat.fromHtml(text.toString(), HtmlCompat.FROM_HTML_MODE_LEGACY)
            movementMethod = LinkMovementMethod.getInstance()
            setLinkTextColor(purple)
        }, 8)
        add(weather, 24)

        // Deixo os ajustes de acesso em um grupo secundário para a previsão ser o foco do cartão.
        val access = card()
        access.add(text("LOCALIZAÇÃO E ACESSO", 10, muted, true).apply { letterSpacing = .1f })
        access.add(action("Configurações de localização") {
            context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        }, 12)
        access.add(action("Permissão de localização") {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
        }, 8)
        add(access, 12)
        add(text("LEITURAS DO APARELHO", 10, purple, true).apply { letterSpacing = .12f }, 28)
        add(text("Gráficos em tempo real", 22, white, true), 8)
        add(text("Últimos 30 segundos · escala automática · atualização a cada 250 ms. A coleta funciona nesta aba, mesmo com a proteção pausada.", 13), 8)
        // A mesma estrutura cria um cartão para cada tipo; a disponibilidade depende do hardware do aparelho.
        listOf(
            Triple(Sensor.TYPE_ACCELEROMETER, "Acelerômetro", "g"),
            Triple(Sensor.TYPE_GYROSCOPE, "Giroscópio", "rad/s"),
            Triple(Sensor.TYPE_MAGNETIC_FIELD, "Campo magnético", "µT"),
            Triple(Sensor.TYPE_LIGHT, "Luminosidade", "lux"),
            Triple(Sensor.TYPE_PROXIMITY, "Proximidade", "cm")
        ).forEach { (type, name, unit) ->
            val sensor = manager.getDefaultSensor(type)
            val panel = card()
            panel.add(text(name, 17, white, true))
            panel.add(text(if (sensor == null) "SEM SENSOR" else "SENSOR LOCAL  ·  $unit", 10, if (sensor == null) muted else purple, true).apply { letterSpacing = .08f }, 6)
            val value = text(if (sensor == null) "Não disponível neste aparelho" else "Aguardando leitura…", 14, muted, true).apply {
                minHeight = dp(42)
                gravity = Gravity.CENTER_VERTICAL
            }
            panel.add(value, 10)
            val chart = SensorChart(context, unit)
            if (sensor != null) {
                panel.addView(chart, LayoutParams(-1, dp(132)).apply { topMargin = dp(8) })
            }
            val hint = when (type) {
                Sensor.TYPE_ACCELEROMETER -> "Intensidade total dos eixos X, Y e Z, incluindo a gravidade (~1 g em repouso)."
                Sensor.TYPE_GYROSCOPE, Sensor.TYPE_MAGNETIC_FIELD -> "Intensidade total dos eixos X, Y e Z."
                Sensor.TYPE_PROXIMITY -> "Distância informada pelo sensor; alguns aparelhos indicam apenas perto ou longe."
                else -> null
            }
            if (hint != null) panel.add(text(hint, 12), 8)
            readings.add(Reading(type, name, unit, sensor, value, chart))
            add(panel, 12)
        }
        val audioPanel = card()
        audioPanel.add(text("Áudio ambiente", 17, white, true))
        audioPanel.add(text("MICROFONE  ·  %", 10, purple, true).apply { letterSpacing = .08f }, 6)
        audioPanel.add(audioValue.apply { minHeight = dp(42); gravity = Gravity.CENTER_VERTICAL }, 10)
        audioPanel.addView(audioChart, LayoutParams(-1, dp(132)).apply { topMargin = dp(8) })
        audioPanel.add(text("Nível relativo do som. O áudio não é salvo nem enviado.", 12), 8)
        audioPanel.add(audioButton, 12)
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_MICROPHONE)) {
            audioValue.text = "Não disponível neste aparelho"
            audioButton.isEnabled = false
        }
        add(audioPanel, 12)
        listOf("Temperatura ambiente" to ambientTemperature, "Umidade relativa" to relativeHumidity).forEach { (name, value) ->
            val panel = card()
            panel.add(text(name, 17, white, true))
            panel.add(text("CLIMA LOCAL  ·  OPEN-METEO", 10, purple, true).apply { letterSpacing = .08f }, 6)
            panel.add(value, 10)
            panel.add(text("Mesmos dados do clima acima. Use a consulta de clima para atualizar.", 12), 8)
            add(panel, 12)
        }
        add(text("As leituras desta aba ficam apenas em memória e são interrompidas ao sair dela. A proteção mantém seu funcionamento independente.", 12), 20)
    }

    // Ao entrar na aba, começo um histórico novo e registro apenas os sensores presentes.
    fun start() {
        if (running) return
        running = true
        readings.forEach { reading ->
            reading.value = null
            reading.chart.history.clear()
            reading.registered = reading.sensor?.let { sensor ->
                // Aqui o intervalo é em microssegundos: 100.000 µs pede aproximadamente uma leitura a cada 100 ms.
                runCatching { manager.registerListener(this, sensor, 100_000) }.getOrDefault(false)
            } ?: false
        }
        audioChart.history.clear()
        audioChart.invalidate()
        if (microphoneEnabled) startMicrophone()
        handler.post(tick)
    }

    // Ao sair, removo as inscrições, interrompo a busca de posição e invalido a consulta meteorológica pendente.
    fun stop() {
        running = false
        manager.unregisterListener(this)
        handler.removeCallbacks(tick)
        microphone.stop()
        audioValue.text = "Microfone desativado"
        endLocation()
        request++
        weatherTask?.cancel(true)
        if (busy) finishWeather("Consulta interrompida. Toque para tentar novamente.")
    }

    // Uso dispose quando a tela será descartada; além de parar a coleta, encerro seu executor de rede.
    fun dispose() { stop(); worker.shutdownNow() }

    override fun onSensorChanged(event: SensorEvent) {
        if (!running) return
        val reading = readings.firstOrNull { it.type == event.sensor.type } ?: return
        val vector = reading.type in listOf(Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_GYROSCOPE, Sensor.TYPE_MAGNETIC_FIELD)
        val count = if (vector) 3 else 1
        if (event.values.size < count) return
        val values = event.values.take(count).map { it.toDouble() }
        // Para sensores de três eixos, mostro a magnitude sqrt(x² + y² + z²); os demais usam um único valor.
        var value = if (vector) sqrt(values.sumOf { it * it }) else values[0]
        if (reading.type == Sensor.TYPE_ACCELEROMETER) value /= SensorManager.GRAVITY_EARTH
        val valid = value.isFinite() && value >= 0
        reading.value = value.takeIf { valid }
        reading.time = SystemClock.elapsedRealtime()
    }
    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun hasMicrophonePermission() = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun onMicrophonePermissionResult(granted: Boolean) {
        microphonePermissionDenied = !granted
        microphoneEnabled = granted
        if (granted) {
            if (running) startMicrophone()
        } else {
            microphone.stop()
            audioStatus("Permita o microfone nas configurações para captar o áudio.")
        }
    }

    private fun startMicrophone() {
        if (!hasMicrophonePermission()) { onMicrophonePermissionResult(false); return }
        runCatching { microphone.start() }.fold({
            audioChart.history.clear()
            audioChart.invalidate()
            audioStatus("Aguardando áudio…")
        }, {
            microphoneEnabled = false
            audioStatus("Microfone indisponível. Tente novamente.")
        })
    }

    private fun audioStatus(message: String) {
        audioValue.text = message
        audioValue.textSize = 14f
        audioValue.setTextColor(muted)
        audioButton.text = when {
            microphoneEnabled -> "Parar microfone"
            microphonePermissionDenied -> "Abrir permissões do microfone"
            else -> "Ativar microfone"
        }
        audioChart.history.add(SystemClock.elapsedRealtime(), null)
        audioChart.invalidate()
    }

    private fun hasLocation() = listOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
        .any { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    // Evito consultar o clima com coordenadas inválidas ou uma posição com mais de 5 minutos.
    private fun validLocation(location: Location): Boolean {
        val age = SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos
        return age in 0..300_000_000_000L && location.latitude.isFinite() && location.latitude in -90.0..90.0 &&
            location.longitude.isFinite() && location.longitude in -180.0..180.0
    }

    // Primeiro tento uma posição recente; se não houver, aguardo uma nova por até 20 segundos.
    @SuppressLint("MissingPermission") // Confiro a permissão, aproximada ou precisa, antes de solicitar a localização.
    fun requestWeather() {
        if (!running || busy) return
        if (!hasLocation()) { finishWeather("Localização não permitida. Autorize nas permissões do aplicativo ou tente novamente."); return }
        if (!locations.isLocationEnabled) { finishWeather("Ative a localização do aparelho e tente novamente."); return }
        busy = true
        weatherButton.isEnabled = false
        weatherButton.alpha = .55f
        weatherProgress.visibility = VISIBLE
        weatherIntro.visibility = GONE
        weatherStatus.setTextColor(muted)
        weatherStatus.text = "Buscando localização…"
        weatherDetails.removeAllViews()
        ambientTemperature.text = "—"
        relativeHumidity.text = "—"
        try {
            val providers = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
                .filter { locations.isProviderEnabled(it) }
            val recent = providers.mapNotNull { locations.getLastKnownLocation(it) }
                .filter { validLocation(it) }.maxByOrNull { it.elapsedRealtimeNanos }
            if (recent != null) { loadWeather(recent); return }
            locating = true
            var subscribed = false
            providers.forEach { provider ->
                if (runCatching { locations.requestLocationUpdates(provider, 1_000L, 0f, locationListener, Looper.getMainLooper()) }.isSuccess) subscribed = true
            }
            if (subscribed) handler.postDelayed(locationTimeout, 20_000)
            else { endLocation(); finishWeather("Localização indisponível. Verifique as configurações e tente novamente.") }
        } catch (_: SecurityException) {
            endLocation()
            finishWeather("Permissão de localização removida. Autorize e tente novamente.")
        }
    }

    private fun endLocation() {
        locating = false
        handler.removeCallbacks(locationTimeout)
        runCatching { locations.removeUpdates(locationListener) }
    }

    private fun loadWeather(location: Location) {
        // Basta uma posição válida para a consulta; não preciso continuar recebendo atualizações de localização.
        endLocation()
        weatherStatus.text = "Consultando o tempo…"
        val version = ++request
        // Faço a rede fora da thread principal e volto pelo Handler para alterar os componentes da tela.
        weatherTask = worker.submit {
            val result = runCatching { WeatherForecast.fetch(location.latitude, location.longitude) }
            handler.post {
                // Uma resposta atrasada não deve preencher uma tela que já foi fechada ou uma consulta mais nova.
                if (!running || version != request) return@post
                if (!hasLocation()) { finishWeather("Permissão de localização removida."); return@post }
                result.fold({ forecast ->
                    finishWeather("Condições atuais · ${forecast.time.format(DateTimeFormatter.ofPattern("dd/MM, HH:mm"))}", failed = false)
                    showForecast(forecast, location)
                }, { finishWeather("Não foi possível consultar o clima. Verifique a internet e tente novamente.") })
            }
        }
    }

    private fun finishWeather(message: String, failed: Boolean = true) {
        busy = false
        weatherStatus.text = message
        weatherStatus.setTextColor(if (failed) Color.rgb(255, 177, 188) else blue)
        weatherIntro.visibility = GONE
        weatherButton.text = "Atualizar clima pela localização"
        weatherButton.isEnabled = true
        weatherButton.alpha = 1f
        weatherProgress.visibility = GONE
    }

    // Mudo só a apresentação: os valores e os campos ausentes continuam vindo da mesma previsão.
    private fun showForecast(forecast: WeatherForecast, location: Location) {
        weatherDetails.removeAllViews()
        ambientTemperature.text = format(forecast.temperature, "°C")
        relativeHumidity.text = format(forecast.humidity, "%")
        val spacious = resources.configuration.screenWidthDp >= 380 && resources.configuration.fontScale <= 1.2f
        val current = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        val temperature = LinearLayout(context).apply { orientation = VERTICAL }
        temperature.add(text(format(forecast.temperature, "°C"), if (spacious) 48 else 36, white, true).apply { letterSpacing = -.04f })
        temperature.add(text(WeatherForecast.description(forecast.code), 17, white), 2)
        current.addView(temperature, LayoutParams(0, -2, 1f))
        if (spacious) current.addView(WeatherIcon(context, forecast.code), LayoutParams(dp(80), dp(80)).apply { marginStart = dp(8) })
        weatherDetails.add(current, 8)

        val metrics = LinearLayout(context).apply { orientation = if (spacious) HORIZONTAL else VERTICAL }
        listOf("Sensação" to format(forecast.feelsLike, "°C"), "Umidade" to format(forecast.humidity, "%"),
            "Vento" to format(forecast.wind, "km/h")).forEachIndexed { index, (name, value) ->
            val metric = LinearLayout(context).apply {
                orientation = VERTICAL
                setPadding(dp(10), dp(12), dp(10), dp(12))
                background = surface(Color.argb(70, 12, 11, 20), 14)
                add(text(name, 11), 0)
                add(text(value, 16, white, true), 6)
            }
            metrics.addView(metric, LayoutParams(if (spacious) 0 else -1, if (spacious) -1 else -2, if (spacious) 1f else 0f).apply {
                if (index > 0) { if (spacious) marginStart = dp(8) else topMargin = dp(8) }
            })
        }
        weatherDetails.add(metrics, 20)
        weatherDetails.add(text("Previsão de 5 dias", 17, white, true), 24)
        forecast.days.forEach { day ->
            val row = LinearLayout(context).apply {
                orientation = if (spacious) HORIZONTAL else VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(14), dp(12), dp(14))
                background = surface(Color.argb(60, 12, 11, 20), 14)
            }
            val description = LinearLayout(context).apply { orientation = VERTICAL }
            description.add(text(day.date.format(DateTimeFormatter.ofPattern("EEE, dd/MM", locale)), 13, white, true))
            description.add(text(WeatherForecast.description(day.code), 11), 4)
            if (spacious) row.addView(WeatherIcon(context, day.code), LayoutParams(dp(30), dp(32)).apply { marginEnd = dp(10) })
            row.addView(description, LayoutParams(if (spacious) 0 else -1, -2, if (spacious) 1f else 0f))
            val values = LinearLayout(context).apply { orientation = VERTICAL }
            values.add(text("${format(day.max, "°")} / ${format(day.min, "°")}", 13, white, true).apply {
                gravity = if (spacious) Gravity.END else Gravity.START
                contentDescription = "Máxima ${format(day.max, "°C")}, mínima ${format(day.min, "°C")}"
            })
            values.add(text("Chuva ${format(day.rain, "%")}", 11, blue).apply { gravity = if (spacious) Gravity.END else Gravity.START }, 4)
            row.addView(values, LayoutParams(if (spacious) -2 else -1, -2).apply {
                if (spacious) marginStart = dp(8) else topMargin = dp(10)
            })
            weatherDetails.add(row, 8)
        }
        weatherDetails.add(text("Temperaturas: máxima / mínima · Chuva: probabilidade", 10), 10)
        weatherDetails.add(text("Região: %.2f, %.2f\nDados de %s (%s)\nEstimativa meteorológica; atualize para uma nova consulta.".format(locale,
            location.latitude, location.longitude, forecast.time.format(DateTimeFormatter.ofPattern("dd/MM HH:mm")), forecast.timezone), 11), 16)
    }

    private fun format(value: Double?, unit: String) = value?.let { String.format(locale, "%.1f %s", it, unit) } ?: "—"
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun action(title: String, primary: Boolean = false, onClick: () -> Unit) = Button(context).apply {
        text = title; textSize = 14f; isAllCaps = false; minHeight = dp(48)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(if (primary) Color.rgb(12, 11, 16) else purple)
        setPadding(dp(12), dp(12), dp(12), dp(12))
        backgroundTintList = null
        background = GradientDrawable().apply {
            setColor(if (primary) purple else Color.rgb(23, 22, 31))
            cornerRadius = dp(16).toFloat()
            setStroke(dp(1), if (primary) purple else Color.rgb(44, 41, 58))
        }
        setOnClickListener { onClick() }
    }
    private fun text(value: String, size: Int, color: Int = muted, bold: Boolean = false) = TextView(context).apply {
        text = value; textSize = size.toFloat(); setTextColor(color)
        typeface = Typeface.create(if (bold) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
        setLineSpacing(dp(2).toFloat(), 1f)
    }
    private fun LinearLayout.add(view: View, top: Int = 0) {
        addView(view, LayoutParams(-1, -2).apply { topMargin = dp(top) })
    }
    private fun card() = LinearLayout(context).apply {
        orientation = VERTICAL
        setPadding(dp(18), dp(18), dp(18), dp(18))
        background = surface(Color.rgb(23, 22, 31), 22).apply { setStroke(dp(1), Color.rgb(44, 41, 58)) }
    }
    private fun surface(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat()
    }
}

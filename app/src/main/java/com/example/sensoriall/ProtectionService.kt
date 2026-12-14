package com.example.sensoriall

import android.Manifest
import android.annotation.SuppressLint
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.*
import android.location.*
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.*
import androidx.core.app.NotificationCompat
import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlin.math.ceil
import kotlin.math.sqrt

/** Compartilho aqui o estado em memória que o serviço atualiza e a interface/API consultam. */
object ProtectionState {
    var active = false
    var startedAt = 0L
    var deadline = 0L
    var simulation = false
    var acceleration = Double.NaN
    var temperature: Float? = null
    var pressure: Float? = null
    internal var weather: WeatherReading? = null
    var sensorContext = SensorContext()
    var location: Location? = null
    var speedLocation: Location? = null
    var message = "Proteção em pausa"
    // Arredondo para cima para só exibir zero quando o prazo realmente terminou.
    fun seconds() = ceil((deadline - SystemClock.elapsedRealtime()) / 1000.0).toInt().coerceAtLeast(0)
    // Aceito coordenadas válidas com até 5 minutos, sem datas futuras e apenas durante uma sessão ativa.
    fun freshLocation(value: Location?, now: Long = SystemClock.elapsedRealtimeNanos()): Location? = value?.takeIf {
        active && now - it.elapsedRealtimeNanos in 0..300_000_000_000L &&
            it.latitude.isFinite() && it.latitude in -90.0..90.0 &&
            it.longitude.isFinite() && it.longitude in -180.0..180.0
    }
    // O Android entrega velocidade em m/s; multiplicar por 3,6 converte para km/h.
    fun speedKmh(): Double? = freshLocation(speedLocation)?.takeIf {
        it.hasSpeed() && it.speed.isFinite() && it.speed >= 0
    }?.speed?.times(3.6)
    // Ao reiniciar a sessão, não reaproveito leituras que pertencem ao monitoramento anterior.
    fun clearReadings() {
        acceleration = Double.NaN
        temperature = null
        pressure = null
        weather = null
        sensorContext = SensorContext()
        location = null
        speedLocation = null
    }
}

/** O serviço mantém a proteção independente da tela e recebe os eventos de sensores e localização. */
class ProtectionService : Service(), SensorEventListener, LocationListener {
    private lateinit var sensors: SensorManager
    private lateinit var locations: LocationManager
    private lateinit var store: SafetyStore
    private lateinit var detector: FallDetector
    private val handler = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null
    private var ringtone: Ringtone? = null
    private var vibrator: Vibrator? = null
    private var monitoring = false
    private var threshold = 0.0
    private var alertImpactG: Double? = null
    private val weatherWorker = Executors.newSingleThreadExecutor()
    private var weatherTask: Future<*>? = null
    private var lastWeatherAttempt: Long? = null
    private val notificationLogo by lazy {
        val original = android.graphics.BitmapFactory.decodeResource(resources, R.drawable.sensoriall_logo)
        android.graphics.Bitmap.createScaledBitmap(original, 128, 128, true)
    }
    // Depois da primeira tentativa, verifico a cada minuto se posso enviar uma leitura de rotina.
    private val telemetry = object : Runnable {
        override fun run() {
            if (!monitoring) return
            if (store.apiEnabled && ProtectionState.deadline == 0L) {
                SocorroApi.send(this@ProtectionService, SocorroApi.snapshot(this@ProtectionService, 1), automatic = true)
            }
            handler.postDelayed(this, 60_000)
        }
    }
    // Atualizo a notificação a cada meio segundo; o prazo absoluto decide quando encerrar o alerta.
    private val tick = object : Runnable {
        override fun run() {
            if (ProtectionState.deadline == 0L) return
            if (ProtectionState.seconds() == 0) finishAlert()
            else {
                getSystemService(NotificationManager::class.java).notify(1, notification())
                handler.postDelayed(this, 500)
            }
        }
    }
    override fun onBind(intent: Intent?) = null
    override fun onCreate() {
        super.onCreate()
        store = SafetyStore(this)
        sensors = getSystemService(SensorManager::class.java)
        locations = getSystemService(LocationManager::class.java)
        detector = FallDetector(store.threshold())
        // Separo o canal discreto de monitoramento do canal de maior importância para alertas.
        getSystemService(NotificationManager::class.java).apply {
            createNotificationChannel(NotificationChannel("protection", "Monitoramento", NotificationManager.IMPORTANCE_LOW))
            createNotificationChannel(NotificationChannel("alert", "Possível acidente", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Alertas e contagem regressiva de emergência"
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            })
        }
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // A tela e os botões da notificação enviam estas ações por Intent para controlar o serviço.
        when (intent?.action) {
            STOP -> { cancelAlert(false); stopSelf() }
            CANCEL -> cancelAlert(true)
            START, DEMO, ALERT -> {
                val demo = intent.action == DEMO
                if (!monitoring) {
                    try {
                        var types = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH else 0
                        if (!demo && hasLocation()) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                        // Associo a notificação ao serviço antes de iniciar a coleta em segundo plano.
                        startForeground(1, notification(), types)
                        if (!demo) startMonitoring()
                    } catch (error: RuntimeException) {
                        ProtectionState.message = "Não foi possível iniciar a proteção"
                        store.log("Monitoramento indisponível", error.javaClass.simpleName)
                        stopSelf()
                        return START_NOT_STICKY
                    }
                }
                if (intent.action == DEMO || intent.action == ALERT) beginAlert(demo)
            }
        }
        // Peço que o Android não recrie o serviço automaticamente depois de encerrá-lo.
        return START_NOT_STICKY
    }
    private fun granted(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    private fun hasLocation() = granted(Manifest.permission.ACCESS_COARSE_LOCATION) || granted(Manifest.permission.ACCESS_FINE_LOCATION)

    @SuppressLint("MissingPermission", "WakelockTimeout")
    private fun startMonitoring() {
        // O acelerômetro é obrigatório para detectar quedas; os outros sensores só complementam a análise.
        val sensor = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            ?: throw IllegalStateException("Acelerômetro indisponível")
        if (!sensors.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)) throw IllegalStateException("Sensor indisponível")
        monitoring = true
        ProtectionState.active = true
        ProtectionState.startedAt = SystemClock.elapsedRealtime()
        ProtectionState.message = "Monitoramento ativo"
        ProtectionState.clearReadings()
        for ((type, name) in listOf(Sensor.TYPE_AMBIENT_TEMPERATURE to "Temperatura ambiente", Sensor.TYPE_PRESSURE to "Pressão atmosférica",
                Sensor.TYPE_GYROSCOPE to "Giroscópio", Sensor.TYPE_PROXIMITY to "Proximidade", Sensor.TYPE_LIGHT to "Luminosidade")) {
            val optionalSensor = sensors.getDefaultSensor(type)
            val delay = if (type == Sensor.TYPE_GYROSCOPE) SensorManager.SENSOR_DELAY_GAME else SensorManager.SENSOR_DELAY_NORMAL
            if (optionalSensor == null || !sensors.registerListener(this, optionalSensor, delay)) {
                store.log("Sensor indisponível", "$name sem leitura local.")
            }
        }
        // Dou 10 segundos para a sessão começar a receber leituras antes da primeira tentativa de envio.
        handler.postDelayed(telemetry, 10_000)
        // Mantenho a CPU acordada durante a proteção, mesmo com a tela apagada; libero em onDestroy.
        wakeLock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sensoriall:monitoring").apply { acquire() }
        if (hasLocation()) {
            for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
                try {
                    if (locations.isProviderEnabled(provider)) {
                        locations.getLastKnownLocation(provider)?.let { onLocationChanged(it) }
                        // Não exijo deslocamento mínimo, para também receber velocidade zero quando o usuário parar.
                        locations.requestLocationUpdates(provider, 5_000, 0f, this)
                    }
                } catch (_: RuntimeException) { /* Continuo monitorando os sensores mesmo sem localização. */ }
            }
        }
        store.log("Proteção ativada", "Monitoramento de movimento iniciado.")
    }
    override fun onSensorChanged(event: SensorEvent) {
        if (!monitoring) return
        // SensorEvent usa nanossegundos; o detector e o contexto trabalham em milissegundos.
        val now = event.timestamp / 1_000_000
        val context = ProtectionState.sensorContext
        when (event.sensor.type) {
            Sensor.TYPE_AMBIENT_TEMPERATURE -> { ProtectionState.temperature = event.values.firstOrNull()?.takeIf { it.isFinite() && it >= -273.15f }; return }
            Sensor.TYPE_PRESSURE -> {
                ProtectionState.pressure = event.values.firstOrNull()?.takeIf { it.isFinite() && it > 0 }
                // Converto pressão em altitude estimada para observar a variação em uma janela curta.
                context.updateAltitude(ProtectionState.pressure?.let {
                    SensorManager.getAltitude(SensorManager.PRESSURE_STANDARD_ATMOSPHERE, it).toDouble()
                } ?: Double.NaN, now)
                return
            }
            Sensor.TYPE_GYROSCOPE -> {
                val v = event.values
                context.updateRotation(if (v.size >= 3) sqrt(v[0].toDouble() * v[0] + v[1].toDouble() * v[1] + v[2].toDouble() * v[2]) else Double.NaN, now)
                return
            }
            Sensor.TYPE_PROXIMITY -> { context.updateProximity(event.values.firstOrNull()?.toDouble() ?: Double.NaN, event.sensor.maximumRange.toDouble(), now); return }
            Sensor.TYPE_LIGHT -> { context.updateLight(event.values.firstOrNull()?.toDouble() ?: Double.NaN, now); return }
            Sensor.TYPE_ACCELEROMETER -> Unit
            else -> return
        }
        val v = event.values
        if (v.size < 3 || v.take(3).any { !it.isFinite() }) return
        // Combino X, Y e Z pela magnitude do vetor e divido pela gravidade para obter a intensidade em g.
        val g = sqrt(v[0].toDouble() * v[0] + v[1].toDouble() * v[1] + v[2].toDouble() * v[2]) / SensorManager.GRAVITY_EARTH
        ProtectionState.acceleration = g
        if (threshold != store.threshold()) {
            // Uma mudança de sensibilidade cria um detector novo, sem misturar a análise feita com o limite antigo.
            threshold = store.threshold()
            detector = FallDetector(threshold)
        }
        if (ProtectionState.deadline == 0L && detector.sample(g, now, context.rotation(now), context.near, context.altitudeChange(now))) beginAlert(false, detector.lastImpactG)
    }
    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    override fun onLocationChanged(location: Location) {
        if (ProtectionState.freshLocation(location) == null) return
        if (ProtectionState.location == null || location.elapsedRealtimeNanos > ProtectionState.location!!.elapsedRealtimeNanos) ProtectionState.location = Location(location)
        // Guardo a velocidade à parte: uma posição de rede sem velocidade não apaga a última medida válida do GPS.
        if (location.hasSpeed() && location.speed.isFinite() && location.speed >= 0 &&
            (ProtectionState.speedLocation == null || location.elapsedRealtimeNanos > ProtectionState.speedLocation!!.elapsedRealtimeNanos)) {
            ProtectionState.speedLocation = Location(location)
        }
        if (monitoring) refreshWeather()
    }

    private fun refreshWeather() {
        if (!hasLocation()) return
        if (ProtectionState.temperature != null && ProtectionState.pressure != null) return
        val location = ProtectionState.freshLocation(ProtectionState.location)?.let { Location(it) } ?: return
        if (ProtectionState.weather?.forLocation(location) != null || weatherTask?.isDone == false) return
        val now = SystemClock.elapsedRealtime()
        if (lastWeatherAttempt?.let { now - it < 60_000 } == true) return
        lastWeatherAttempt = now
        // Consulto em paralelo: o registro de queda nunca precisa aguardar a rede do clima.
        weatherTask = weatherWorker.submit {
            val result = runCatching { WeatherForecast.fetch(location.latitude, location.longitude) }
            handler.post {
                if (!monitoring || !hasLocation()) return@post
                result.onSuccess { ProtectionState.weather = WeatherReading(it, location) }
            }
        }
    }
    private fun beginAlert(demo: Boolean, impactG: Double? = null) {
        // Evito abrir dois alertas ao mesmo tempo e calculo o instante em que a contagem deve terminar.
        if (ProtectionState.deadline != 0L) return
        alertImpactG = impactG
        ProtectionState.simulation = demo
        ProtectionState.deadline = SystemClock.elapsedRealtime() + store.countdown * 1000L
        ProtectionState.message = if (demo) "Simulação em andamento" else "Possível acidente detectado"
        store.log(if (demo) "Simulação iniciada" else "Alerta iniciado", if (demo) "Teste do alerta neste aparelho." else "Aguardando resposta por ${store.countdown} segundos.")
        ringtone = RingtoneManager.getRingtone(this, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM))?.apply {
            isLooping = true
            play()
        }
        @Suppress("DEPRECATION")
        vibrator = getSystemService(VIBRATOR_SERVICE) as Vibrator
        vibrator?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 500, 500), 0))
        handler.post(tick)
    }
    private fun silence() {
        // Paro som, vibração e atualização do alerta; o reset do detector evita disparos repetidos imediatos.
        handler.removeCallbacks(tick)
        ringtone?.stop()
        ringtone = null
        vibrator?.cancel()
        ProtectionState.deadline = 0
        detector.reset(SystemClock.elapsedRealtime())
    }
    private fun cancelAlert(record: Boolean) {
        if (ProtectionState.deadline == 0L) return
        silence()
        if (record) store.log("Alerta cancelado", "O usuário confirmou que está bem. Alerta local encerrado.")
        ProtectionState.message = if (monitoring) "Monitoramento ativo" else "Simulação encerrada"
        if (!monitoring) stopSelf() else getSystemService(NotificationManager::class.java).notify(1, notification())
    }
    private fun finishAlert() {
        // Ao terminar sem resposta, separo os três destinos: simulação local, envio autorizado ou histórico local.
        val demo = ProtectionState.simulation
        silence()
        if (demo) {
            store.log("Simulação concluída", "O fluxo de alerta local foi concluído.")
            ProtectionState.message = "Simulação local concluída"
        } else if (store.apiEnabled) {
            store.log("Queda sem resposta", "Contagem encerrada. Envio do registro de queda para a API iniciado; aguarde a confirmação no histórico.")
            SocorroApi.send(this, SocorroApi.snapshot(this, 2, impactG = alertImpactG), automatic = true)
            ProtectionState.message = "Enviando registro de queda à API"
        } else {
            store.log("Alerta local sem resposta", "O prazo terminou sem confirmação. Avisos externos desativados; nenhuma pessoa ou central foi acionada.")
            ProtectionState.message = "Alerta registrado somente neste aparelho"
        }
        if (!monitoring) stopSelf() else getSystemService(NotificationManager::class.java).notify(1, notification())
    }
    private fun notification(): Notification {
        val alert = ProtectionState.deadline > 0
        // PendingIntent permite que o Android abra a tela ou envie uma ação mesmo sem a Activity visível.
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val action = PendingIntent.getService(this, if (alert) 1 else 2, Intent(this, ProtectionService::class.java).setAction(if (alert) CANCEL else STOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(this, if (alert) "alert" else "protection")
            .setSmallIcon(R.drawable.ic_sensoriall_notification)
            .setLargeIcon(notificationLogo)
            .setContentTitle(if (alert) "${if (ProtectionState.simulation) "Simulação" else "Você está bem?"} • ${ProtectionState.seconds()}s" else "SensoriAll • proteção ativa")
            .setContentText(if (alert) "${if (ProtectionState.simulation) "Simulação local." else if (store.apiEnabled) "Sem resposta, a queda será enviada à API." else "Registro somente local."} Toque para abrir." else "Sensores em monitoramento. Toque para acompanhar.")
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
            .setCategory(if (alert) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(0, if (alert) "Estou bem • cancelar" else "Pausar proteção", action).build()
    }
    override fun onDestroy() {
        // Desfaço as inscrições e libero os recursos para não continuar coletando nem gastar bateria após parar.
        val wasActive = monitoring
        if (ProtectionState.deadline > 0) store.log("Alerta interrompido", "Serviço encerrado durante a contagem regressiva.")
        silence()
        handler.removeCallbacks(telemetry)
        weatherTask?.cancel(true)
        weatherWorker.shutdownNow()
        sensors.unregisterListener(this)
        locations.removeUpdates(this)
        if (wakeLock?.isHeld == true) wakeLock?.release()
        monitoring = false
        ProtectionState.active = false
        ProtectionState.clearReadings()
        if (wasActive) {
            ProtectionState.message = "Proteção em pausa"
            store.log("Proteção pausada", "Monitoramento de sensores encerrado.")
        }
        super.onDestroy()
    }
    companion object {
        const val START = "sensoriall.START"
        const val STOP = "sensoriall.STOP"
        const val CANCEL = "sensoriall.CANCEL"
        const val DEMO = "sensoriall.DEMO"
        const val ALERT = "sensoriall.ALERT"
    }
}

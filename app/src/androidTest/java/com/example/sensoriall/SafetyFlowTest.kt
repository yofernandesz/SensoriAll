package com.example.sensoriall

import android.app.Activity
import android.content.Intent
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.SystemClock
import android.location.Location
import org.json.JSONObject
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.*
import androidx.test.espresso.assertion.ViewAssertions.*
import androidx.test.espresso.matcher.ViewMatchers.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

/** Testo os fluxos no Android e adianto o prazo em memória para não esperar toda a duração do alarme. */
@RunWith(AndroidJUnit4::class)
class SafetyFlowTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val prefs get() = context.getSharedPreferences("sensoriall", 0)
    private lateinit var savedPreferences: Map<String, *>
    private lateinit var activity: Activity
    private lateinit var store: SafetyStore

    @Before fun setup() {
        // Guardo as preferências existentes e preparo um estado conhecido antes de cada teste.
        savedPreferences = prefs.all.toMap()
        prefs.edit().clear().commit()
        store = SafetyStore(context)
        activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        instrumentation.waitForIdleSync()
        instrumentation.runOnMainSync {
            activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            ProtectionState.active = false
            ProtectionState.clearReadings()
        }
    }
    @After fun cleanup() {
        // Encerro o serviço e a tela de teste; depois restauro os valores que estavam salvos antes da execução.
        instrumentation.runOnMainSync {
            context.stopService(Intent(context, ProtectionService::class.java))
            activity.finish()
        }
        instrumentation.waitForIdleSync()
        instrumentation.runOnMainSync {
            ProtectionState.active = false
            ProtectionState.clearReadings()
        }
        val edit = prefs.edit().clear()
        savedPreferences.forEach { (key, value) ->
            when (value) {
                is String -> edit.putString(key, value)
                is Int -> edit.putInt(key, value)
                is Long -> edit.putLong(key, value)
                is Boolean -> edit.putBoolean(key, value)
                is Float -> edit.putFloat(key, value)
                is Set<*> -> edit.putStringSet(key, value.filterIsInstance<String>().toSet())
            }
        }
        edit.commit()
    }
    private fun waitFor(condition: () -> Boolean) {
        // Como sensores e envios são assíncronos, verifico a condição na thread principal por até 10 segundos.
        val until = SystemClock.elapsedRealtime() + 10_000
        do {
            var reached = false
            instrumentation.runOnMainSync { reached = condition() }
            if (reached) return
            Thread.sleep(50)
        } while (SystemClock.elapsedRealtime() < until)
        fail("Expected state not reached. Acceleration=${ProtectionState.acceleration}, temperature=${ProtectionState.temperature}, pressure=${ProtectionState.pressure}, speed=${ProtectionState.speedKmh()}. Events: ${store.events().map { it.title }}")
    }
    private fun startAlert(action: String) {
        instrumentation.runOnMainSync { context.startForegroundService(Intent(context, ProtectionService::class.java).setAction(action)) }
        waitFor { ProtectionState.deadline > 0 }
    }
    private fun expireAlert() {
        // Coloco o prazo no passado para o próximo tick do serviço concluir o alerta normalmente.
        instrumentation.runOnMainSync { ProtectionState.deadline = SystemClock.elapsedRealtime() - 1 }
        waitFor { ProtectionState.deadline == 0L }
    }
    @Test fun navigationHasProtectionSettingsAndSensors() {
        onView(withText("PERFIL DE USO")).check(doesNotExist())
        onView(withText("Ciclista")).check(doesNotExist())
        onView(withText("Sensores locais")).perform(scrollTo()).check(matches(isDisplayed()))
        onView(withContentDescription("Histórico")).check(doesNotExist())
        onView(withContentDescription("Contatos")).check(doesNotExist())
        onView(withContentDescription("Ajustes")).perform(click())
        instrumentation.runOnMainSync {
            val root = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
            val bars = ViewCompat.getRootWindowInsets(root)!!.getInsets(WindowInsetsCompat.Type.systemBars())
            assertEquals(bars.top, root.paddingTop)
            assertEquals(bars.bottom, root.paddingBottom)
        }
        onView(withText("Ajustes de proteção")).check(matches(isDisplayed()))
        onView(withText("Ver histórico")).perform(scrollTo(), click())
        onView(withText("Ocultar histórico")).perform(scrollTo(), click())
        onView(withText("Ver histórico")).check(matches(isDisplayed()))
        onView(withContentDescription("Sensores")).perform(click())
        onView(withText("Tempo na sua região")).check(matches(isDisplayed()))
        onView(withText("Gráficos em tempo real")).perform(scrollTo()).check(matches(isDisplayed()))
        assertFalse(ProtectionState.active)
        assertEquals("Nenhum envio realizado", store.apiStatus)
        onView(withContentDescription("Proteção")).perform(click())
        onView(withText("Pronto para cuidar")).check(matches(isDisplayed()))
    }
    @Test fun sensorsTabCollectsWithoutStartingProtectionAndReleasesListeners() {
        onView(withContentDescription("Sensores")).perform(click())
        fun screenshot(name: String) {
            if (InstrumentationRegistry.getArguments().getString("captureSensors") != "true") return
            Thread.sleep(3_500) // Let transient toasts finish and collect a visible graph segment.
            val bitmap = instrumentation.uiAutomation.takeScreenshot()
            java.io.File(context.getExternalFilesDir(null), name).outputStream().use {
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
            bitmap.recycle()
        }
        screenshot("sensors-weather.png")
        lateinit var screen: SensorsScreen
        fun findScreen(view: android.view.View): SensorsScreen? {
            if (view is SensorsScreen) return view
            if (view is ViewGroup) for (i in 0 until view.childCount) findScreen(view.getChildAt(i))?.let { return it }
            return null
        }
        fun charts(view: android.view.View): List<SensorChart> = when (view) {
            is SensorChart -> listOf(view)
            is ViewGroup -> (0 until view.childCount).flatMap { charts(view.getChildAt(it)) }
            else -> emptyList()
        }
        instrumentation.runOnMainSync { screen = findScreen(activity.findViewById(android.R.id.content))!! }
        if (context.getSystemService(SensorManager::class.java).getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null) {
            waitFor { charts(screen).first().history.samples.any { it.value != null } }
        }
        assertFalse(ProtectionState.active)
        assertTrue(ProtectionState.acceleration.isNaN())
        onView(withText("Giroscópio")).perform(scrollTo())
        screenshot("sensors-charts.png")
        onView(withContentDescription("Ajustes")).perform(click())
        var previous: List<Int> = emptyList()
        instrumentation.runOnMainSync { previous = charts(screen).map { it.history.samples.size } }
        Thread.sleep(600)
        instrumentation.runOnMainSync { assertEquals(previous, charts(screen).map { it.history.samples.size }) }
    }
    @Test fun sensorsWeatherPermissionDenialLeavesProtectionUntouched() {
        instrumentation.runOnMainSync {
            val denied = object : ContextWrapper(activity) {
                override fun checkSelfPermission(permission: String) = PackageManager.PERMISSION_DENIED
            }
            val screen = SensorsScreen(denied) { fail("Should not ask for permission from a result callback") }
            try {
                screen.start()
                screen.requestWeather()
                fun hasDenial(view: android.view.View): Boolean =
                    (view is android.widget.TextView && view.text.startsWith("Localização não permitida")) ||
                        (view is ViewGroup && (0 until view.childCount).any { hasDenial(view.getChildAt(it)) })
                assertTrue(hasDenial(screen))
                assertFalse(ProtectionState.active)
                assertEquals("Nenhum envio realizado", store.apiStatus)
            } finally { screen.dispose() }
        }
    }
    @Test fun sensorsMicrophoneDenialKeepsOtherReadingsAvailable() {
        instrumentation.runOnMainSync {
            val denied = object : ContextWrapper(activity) {
                override fun checkSelfPermission(permission: String) = PackageManager.PERMISSION_DENIED
            }
            val screen = SensorsScreen(denied) {}
            fun texts(view: android.view.View): List<String> = when (view) {
                is android.widget.TextView -> listOf(view.text.toString())
                is ViewGroup -> (0 until view.childCount).flatMap { texts(view.getChildAt(it)) }
                else -> emptyList()
            }
            try {
                screen.start()
                screen.onMicrophonePermissionResult(false)
                val labels = texts(screen)
                assertTrue(labels.contains("Abrir permissões do microfone"))
                assertTrue(labels.contains("Acelerômetro"))
                assertTrue(labels.contains("Temperatura ambiente"))
                assertTrue(labels.contains("Umidade relativa"))
                assertFalse(labels.contains("Pressão atmosférica"))
                val sensors = context.getSystemService(SensorManager::class.java)
                for (type in listOf(Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_GYROSCOPE,
                    Sensor.TYPE_MAGNETIC_FIELD, Sensor.TYPE_LIGHT, Sensor.TYPE_PROXIMITY)) {
                    sensors.getDefaultSensor(type)?.let { assertFalse(labels.contains(it.name)) }
                }
                assertFalse(ProtectionState.active)
            } finally { screen.dispose() }
        }
    }

    @Test fun microphoneCapturesAndCanBeReleasedAndRestarted() {
        // A permissão deve ser concedida no emulador antes deste teste de hardware.
        Assume.assumeTrue(context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
        val microphone = MicrophoneLevel()
        try {
            repeat(2) {
                microphone.start()
                waitFor { microphone.read()?.let { it in 0.0..100.0 } == true }
                microphone.stop()
                assertNull(microphone.read())
            }
        } finally { microphone.stop() }
    }

    @Test fun packageHasNoMessagingPermissionOrReceiver() {
        @Suppress("DEPRECATION")
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS or PackageManager.GET_RECEIVERS)
        assertFalse(info.requestedPermissions.orEmpty().contains("android.permission.SEND_SMS"))
        assertFalse(info.receivers.orEmpty().any { it.name == "com.example.sensoriall.SmsResultReceiver" })
    }
    @Test fun permissionsExplainSensorAccessAndLocationForSpeed() {
        onView(withContentDescription("Ajustes")).perform(click())
        onView(withText("Permissões do aparelho")).perform(scrollTo()).check(matches(isDisplayed()))
        val sensors = context.getSystemService(SensorManager::class.java)
        for ((type, name) in listOf(Sensor.TYPE_ACCELEROMETER to "Acelerômetro (g)", Sensor.TYPE_GYROSCOPE to "Giroscópio (rad/s)",
                Sensor.TYPE_PROXIMITY to "Proximidade", Sensor.TYPE_LIGHT to "Luminosidade (lux)",
                Sensor.TYPE_AMBIENT_TEMPERATURE to "Temperatura ambiente (°C)", Sensor.TYPE_PRESSURE to "Pressão atmosférica (hPa)")) {
            val marker = if (sensors.getDefaultSensor(type) != null) "✓" else "○"
            onView(withText("$marker  $name")).perform(scrollTo()).check(matches(isDisplayed()))
        }
        val precise = context.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        onView(withText("${if (precise) "✓" else "○"}  Velocidade (km/h)")).perform(scrollTo()).check(matches(isDisplayed()))
        if (precise) {
            onView(withText("Localização precisa permitida. A leitura depende do GPS e de um sinal válido.")).perform(scrollTo()).check(matches(isDisplayed()))
            onView(withText("Permitir localização e velocidade")).check(doesNotExist())
        } else {
            onView(withText("Permitir localização e velocidade")).perform(scrollTo(), click())
            val automation = instrumentation.uiAutomation
            automation.serviceInfo = automation.serviceInfo.apply {
                flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            }
            waitFor { automation.rootInActiveWindow?.packageName?.toString()?.contains("permissioncontroller") == true }
            assertFalse(ProtectionState.active)
            waitFor {
                automation.rootInActiveWindow?.findAccessibilityNodeInfosByViewId("com.android.permissioncontroller:id/permission_deny_button")
                    ?.firstOrNull()?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK) == true
            }
            waitFor { automation.rootInActiveWindow?.packageName?.toString() == context.packageName }
            onView(withText("Permitir localização e velocidade")).perform(scrollTo()).check(matches(isDisplayed()))
        }
        assertFalse(ProtectionState.active)
    }
    @Test fun migrationRemovesRetiredDeliveryDataButPreservesHistoryAndSettings() {
        store.sensitivity = 2
        store.log("Proteção ativada", "Registro anterior")
        prefs.edit().remove("local_only_migrated").putString("contacts", "[]")
            .putInt("parts_old", 2).putInt("ok_old", 1).putBoolean("failed_old", true)
            .putBoolean("done_old_0", true).putInt("error_old", 1).commit()
        val migrated = SafetyStore(context)
        assertEquals(2, migrated.sensitivity)
        assertEquals("Registro anterior", migrated.events().single().detail)
        listOf("contacts", "parts_old", "ok_old", "failed_old", "done_old_0", "error_old").forEach { assertFalse(prefs.contains(it)) }
        assertEquals(migrated.events(), SafetyStore(context).events())
    }
    @Test fun sensitivityControlsThresholdRegardlessOfRetiredProfile() {
        for (profile in listOf("Ciclista", "Motociclista", "Pessoa idosa", "Em campo")) {
            prefs.edit().putString("profile", profile).commit()
            val existing = SafetyStore(context)
            for ((sensitivity, expected) in listOf(3.4, 3.0, 2.6).withIndex()) {
                existing.sensitivity = sensitivity
                assertEquals(expected, existing.threshold(), 0.0001)
            }
        }
    }
    @Test fun demoCanBeCancelled() {
        startAlert(ProtectionService.DEMO)
        Thread.sleep(750) // Allow the activity's next 500 ms UI refresh.
        instrumentation.waitForIdleSync()
        onView(withText("Estou bem • cancelar alerta")).perform(click())
        waitFor { ProtectionState.deadline == 0L && store.events().any { it.title == "Alerta cancelado" } }
        assertFalse(store.events().any { it.title == "Simulação concluída" })
    }
    @Test fun demoCompletesAndHistoryRemainsUsable() {
        store.countdown = 15
        onView(withContentDescription("Ajustes")).perform(click())
        onView(withText("Ver histórico")).perform(scrollTo(), click())
        startAlert(ProtectionService.DEMO)
        Thread.sleep(750)
        expireAlert()
        waitFor { store.events().any { it.title == "Simulação concluída" } }
        Thread.sleep(750)
        onView(withText("Simulação concluída")).perform(scrollTo()).check(matches(isDisplayed()))
    }
    @Test fun unansweredAlertIsLocalAndMonitoringDoesNotRequireContacts() {
        startAlert(ProtectionService.ALERT)
        assertTrue(ProtectionState.active)
        expireAlert()
        waitFor { store.events().any { it.title == "Alerta local sem resposta" } }
        assertTrue(store.events().first().detail.contains("nenhuma pessoa ou central foi acionada"))
        assertTrue(ProtectionState.active)
    }
    @Test fun apiPayloadUsesContractUnitsAndOmitsUnavailableValues() {
        instrumentation.runOnMainSync {
            store.apiUser = "Aluno João"
            ProtectionState.active = true
            ProtectionService().onLocationChanged(Location("test").apply {
                latitude = -23.55; longitude = -46.63; speed = 5f
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            })
            ProtectionState.temperature = 22.5f
            ProtectionState.pressure = 1013.25f
            val payload = SocorroApi.snapshot(locationPermission(true), 2, impactG = 4.2)
            assertEquals(2, payload.getInt("tipo_registro"))
            assertEquals("Aluno João", payload.getString("usuario"))
            assertEquals(store.deviceId, payload.getString("device_id"))
            assertEquals(4.2, payload.getDouble("nivel_queda"), 0.001)
            assertEquals(22.5, payload.getDouble("temperatura"), 0.001)
            assertEquals(1013.25, payload.getDouble("pressao"), 0.001)
            assertEquals(18.0, payload.getDouble("velocidade"), 0.001)
            assertEquals(-23.55, payload.getDouble("latitude"), 0.001)
            assertEquals(-46.63, payload.getDouble("longitude"), 0.001)
            ProtectionState.location!!.elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() - 301_000_000_000L
            assertFalse(SocorroApi.snapshot(context, 1).has("latitude"))
            ProtectionState.active = false
            ProtectionState.location = null
            ProtectionState.temperature = null
            ProtectionState.pressure = null
            val demo = SocorroApi.snapshot(context, 2, demo = true, impactG = 4.2)
            assertTrue(demo.getString("usuario").startsWith("[DEMO]"))
            listOf("nivel_queda", "temperatura", "pressao", "latitude", "longitude", "velocidade").forEach { assertFalse(demo.has(it)) }
        }
    }
    private fun locationPermission(allowed: Boolean) = object : ContextWrapper(context) {
        override fun checkSelfPermission(permission: String): Int =
            if (permission == android.Manifest.permission.ACCESS_FINE_LOCATION || permission == android.Manifest.permission.ACCESS_COARSE_LOCATION)
                if (allowed) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
            else super.checkSelfPermission(permission)
    }
    @Test fun networkFixDoesNotEraseGpsSpeedAndZeroMeansStopped() {
        instrumentation.runOnMainSync {
            ProtectionState.active = true
            val service = ProtectionService()
            val now = SystemClock.elapsedRealtimeNanos()
            val gps = Location("gps").apply {
                latitude = -23.55; longitude = -46.63; speed = 5f
                elapsedRealtimeNanos = now - 2_000_000_000L
            }
            service.onLocationChanged(gps)
            service.onLocationChanged(Location("network").apply {
                latitude = -23.56; longitude = -46.64
                elapsedRealtimeNanos = now - 1_000_000_000L
            })
            val payload = SocorroApi.snapshot(locationPermission(true), 1)
            assertEquals(-23.56, payload.getDouble("latitude"), 0.001)
            assertEquals(18.0, payload.getDouble("velocidade"), 0.001)
            // Posições inválidas, antigas ou futuras não podem substituir as leituras válidas.
            service.onLocationChanged(Location(gps).apply { speed = 20f; elapsedRealtimeNanos -= 1 })
            service.onLocationChanged(Location(gps).apply { latitude = 91.0; elapsedRealtimeNanos = now })
            service.onLocationChanged(Location(gps).apply { elapsedRealtimeNanos = now + 60_000_000_000L })
            assertEquals(18.0, ProtectionState.speedKmh()!!, 0.001)
            service.onLocationChanged(Location(gps).apply { speed = 0f; elapsedRealtimeNanos = now })
            assertEquals(0.0, SocorroApi.snapshot(locationPermission(true), 1).getDouble("velocidade"), 0.0)
        }
    }
    @Test fun invalidUnavailableExpiredAndUnpermittedReadingsAreOmitted() {
        instrumentation.runOnMainSync {
            ProtectionState.active = true
            val now = SystemClock.elapsedRealtimeNanos()
            val gps = Location("gps").apply {
                latitude = -23.55; longitude = -46.63; speed = 5f
                elapsedRealtimeNanos = now
            }
            ProtectionService().onLocationChanged(gps)
            val denied = SocorroApi.snapshot(locationPermission(false), 1)
            listOf("latitude", "longitude", "velocidade").forEach { assertFalse(denied.has(it)) }
            for (invalid in listOf(Float.NaN, Float.POSITIVE_INFINITY, -1e30f)) {
                ProtectionState.temperature = invalid
                ProtectionState.pressure = invalid
                val payload = SocorroApi.snapshot(locationPermission(true), 1)
                assertFalse(payload.has("temperatura"))
                assertFalse(payload.has("pressao"))
            }
            ProtectionState.temperature = -5f // Real subzero ambient temperatures remain valid.
            ProtectionState.pressure = 0f
            val cold = SocorroApi.snapshot(locationPermission(true), 1)
            assertEquals(-5.0, cold.getDouble("temperatura"), 0.0)
            assertFalse(cold.has("pressao"))
            for (invalidSpeed in listOf(Float.NaN, Float.POSITIVE_INFINITY, -1f)) {
                ProtectionState.speedLocation = Location(gps).apply { speed = invalidSpeed }
                assertFalse(SocorroApi.snapshot(locationPermission(true), 1).has("velocidade"))
            }
            ProtectionState.speedLocation = Location(gps).apply { removeSpeed() }
            assertFalse(SocorroApi.snapshot(locationPermission(true), 1).has("velocidade"))
            for (timestamp in listOf(now - 301_000_000_000L, now + 60_000_000_000L)) {
                ProtectionState.location = Location(gps).apply { elapsedRealtimeNanos = timestamp }
                ProtectionState.speedLocation = Location(ProtectionState.location!!)
                val payload = SocorroApi.snapshot(locationPermission(true), 1)
                listOf("latitude", "longitude", "velocidade").forEach { assertFalse(payload.has(it)) }
            }
            ProtectionState.location = gps
            ProtectionState.speedLocation = gps
            ProtectionState.temperature = 22f
            ProtectionState.pressure = 1013f
            ProtectionState.active = false
            val stopped = SocorroApi.snapshot(locationPermission(true), 1)
            listOf("latitude", "longitude", "velocidade", "temperatura", "pressao").forEach { assertFalse(stopped.has(it)) }
        }
    }
    @Test fun weatherCompletesMissingSensorsInBothRecordTypesAndRespectsFreshnessAndPermission() {
        instrumentation.runOnMainSync {
            ProtectionState.active = true
            val now = SystemClock.elapsedRealtime()
            val position = Location("gps").apply {
                latitude = -23.55; longitude = -46.63; speed = 0f
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            }
            ProtectionService().onLocationChanged(position)
            val forecast = WeatherForecast(java.time.LocalDateTime.now(), "America/Sao_Paulo",
                25.0, null, 70.0, null, 0, emptyList(), 1008.2)
            val reading = WeatherReading(forecast, position, now)
            ProtectionState.weather = reading
            for (type in listOf(1, 2)) {
                val payload = SocorroApi.snapshot(locationPermission(true), type)
                assertEquals(0.0, payload.getDouble("velocidade"), .001)
                assertEquals(25.0, payload.getDouble("temperatura"), .001)
                assertEquals(1008.2, payload.getDouble("pressao"), .001)
                assertTrue(SocorroApi.send(context, payload) { json ->
                    val sent = JSONObject(json)
                    assertEquals(0.0, sent.getDouble("velocidade"), .001)
                    assertEquals(25.0, sent.getDouble("temperatura"), .001)
                    assertEquals(1008.2, sent.getDouble("pressao"), .001)
                    SocorroTransport.Response(200, """{"status":"sucesso","id":105}""")
                })
            }
            assertNull(reading.forLocation(position, now + 900_001))
            assertNull(reading.forLocation(position, now - 1))
            assertNull(reading.forLocation(Location(position).apply { latitude = -22.0 }, now))
            for (allowed in listOf(false, true)) {
                if (allowed) ProtectionState.weather = WeatherReading(forecast, position, now - 900_001)
                val payload = SocorroApi.snapshot(locationPermission(allowed), 1)
                assertFalse(payload.has("temperatura"))
                assertFalse(payload.has("pressao"))
            }
            ProtectionState.weather = reading
            ProtectionState.temperature = 22f
            ProtectionState.pressure = 1010f
            val local = SocorroApi.snapshot(locationPermission(true), 1)
            assertEquals(22.0, local.getDouble("temperatura"), .001)
            assertEquals(1010.0, local.getDouble("pressao"), .001)
            ProtectionState.active = false
            val stopped = SocorroApi.snapshot(locationPermission(true), 1)
            listOf("velocidade", "temperatura", "pressao").forEach { assertFalse(stopped.has(it)) }
        }
        waitFor { SocorroApi.pending == 0 }
    }

    @Test fun allThreeLocalReadingsReachSerializedApiTransport() {
        instrumentation.runOnMainSync {
            ProtectionState.active = true
            ProtectionService().onLocationChanged(Location("gps").apply {
                latitude = -23.55; longitude = -46.63; speed = 5f
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            })
            ProtectionState.temperature = 24.5f
            ProtectionState.pressure = 1008.25f
            for (type in listOf(1, 2)) {
                assertTrue(SocorroApi.send(context, SocorroApi.snapshot(locationPermission(true), type)) { json ->
                    val sent = JSONObject(json)
                    assertEquals(type, sent.getInt("tipo_registro"))
                    assertEquals(18.0, sent.getDouble("velocidade"), 0.001)
                    assertEquals(24.5, sent.getDouble("temperatura"), 0.001)
                    assertEquals(1008.25, sent.getDouble("pressao"), 0.001)
                    SocorroTransport.Response(200, """{"status":"sucesso","id":105}""")
                })
            }
        }
        waitFor { SocorroApi.pending == 0 }
        assertEquals(2, store.events().count { it.title.startsWith("API •") && it.detail.contains("#105") })
    }
    @Test fun serviceCollectsAvailableLocalSensorsAndClearsThemOnStop() {
        val sensors = context.getSystemService(SensorManager::class.java)
        val emulatorCheck = InstrumentationRegistry.getArguments().getString("emulatorSensorCheck") == "true"
        if (emulatorCheck) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.ACCESS_COARSE_LOCATION)
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.ACCESS_FINE_LOCATION)
        }
        instrumentation.runOnMainSync {
            context.startForegroundService(Intent(context, ProtectionService::class.java).setAction(ProtectionService.START))
        }
        waitFor {
            ProtectionState.active && ProtectionState.acceleration.isFinite() &&
                (sensors.getDefaultSensor(Sensor.TYPE_AMBIENT_TEMPERATURE) == null || ProtectionState.temperature != null) &&
                (sensors.getDefaultSensor(Sensor.TYPE_PRESSURE) == null || ProtectionState.pressure != null) &&
                (sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE) == null || ProtectionState.sensorContext.rotation(SystemClock.elapsedRealtime()) != null) &&
                (sensors.getDefaultSensor(Sensor.TYPE_PROXIMITY) == null || ProtectionState.sensorContext.near != null) &&
                (sensors.getDefaultSensor(Sensor.TYPE_LIGHT) == null || ProtectionState.sensorContext.lux != null)
        }
        Thread.sleep(750)
        for ((type, name) in listOf(Sensor.TYPE_GYROSCOPE to "Giroscópio", Sensor.TYPE_PROXIMITY to "Proximidade", Sensor.TYPE_LIGHT to "Luminosidade")) {
            if (sensors.getDefaultSensor(type) != null) {
                onView(withText(org.hamcrest.Matchers.startsWith("●  $name"))).perform(scrollTo()).check(matches(isDisplayed()))
            }
        }
        if (emulatorCheck) {
            // Para fornecer dados pelo console do emulador, uso: geo fix -46.63 -23.55 760 8 10,
            // sensor set temperature 24.5 e sensor set pressure 1008.25.
            waitFor {
                ProtectionState.speedKmh()?.let { kotlin.math.abs(it - 18.52) < 0.02 } == true &&
                    ProtectionState.temperature == 24.5f
            }
            instrumentation.runOnMainSync {
                val payload = SocorroApi.snapshot(context, 1)
                assertEquals(-23.55, payload.getDouble("latitude"), 0.001)
                assertEquals(-46.63, payload.getDouble("longitude"), 0.001)
                assertEquals(18.52, payload.getDouble("velocidade"), 0.02)
                assertEquals(24.5, payload.getDouble("temperatura"), 0.001)
                assertEquals(1008.25, payload.getDouble("pressao"), 0.001)
                assertTrue(ProtectionState.acceleration in 0.9..1.1)
            }
            Thread.sleep(750)
            for (name in listOf("Acelerômetro", "Velocidade", "Temperatura ambiente", "Pressão atmosférica")) {
                onView(withText(org.hamcrest.Matchers.startsWith("●  $name"))).perform(scrollTo()).check(matches(isDisplayed()))
            }
        }
        instrumentation.runOnMainSync {
            val payload = SocorroApi.snapshot(context, 1)
            if (sensors.getDefaultSensor(Sensor.TYPE_AMBIENT_TEMPERATURE) != null) {
                assertTrue(payload.getDouble("temperatura") >= -273.15)
            }
            if (sensors.getDefaultSensor(Sensor.TYPE_PRESSURE) != null) assertTrue(payload.getDouble("pressao") > 0)
            assertEquals("Nenhum envio realizado", store.apiStatus)
            context.stopService(Intent(context, ProtectionService::class.java))
        }
        waitFor { !ProtectionState.active }
        assertTrue(ProtectionState.acceleration.isNaN())
        assertNull(ProtectionState.temperature)
        assertNull(ProtectionState.pressure)
        assertNull(ProtectionState.location)
        assertNull(ProtectionState.speedLocation)
        assertNull(ProtectionState.sensorContext.rotation(SystemClock.elapsedRealtime()))
        assertNull(ProtectionState.sensorContext.near)
        assertNull(ProtectionState.sensorContext.lux)
        assertNull(ProtectionState.sensorContext.altitudeChange(SystemClock.elapsedRealtime()))
        assertFalse(ProtectionState.sensorContext.nightMode)
    }
    @Test fun nightModeDimsOnlyDuringMonitoringAndRestoresBrightnessForAlertsAndStop() {
        fun light(lux: Double) = instrumentation.runOnMainSync {
            ProtectionState.sensorContext.updateLight(lux, SystemClock.elapsedRealtime())
        }
        try {
            instrumentation.runOnMainSync { ProtectionState.active = true }
            light(5.0)
            waitFor { activity.window.attributes.screenBrightness == 0.1f }
            onView(withText(org.hamcrest.Matchers.containsString("modo noturno"))).perform(scrollTo()).check(matches(isDisplayed()))
            light(25.0)
            waitFor { activity.window.attributes.screenBrightness == -1f }
            light(5.0)
            waitFor { activity.window.attributes.screenBrightness == 0.1f }
            instrumentation.runOnMainSync {
                ProtectionState.simulation = true
                ProtectionState.deadline = SystemClock.elapsedRealtime() + 60_000
            }
            waitFor { activity.window.attributes.screenBrightness == -1f }
            onView(withText("Estou bem • cancelar alerta")).check(matches(isDisplayed()))
            instrumentation.runOnMainSync { ProtectionState.deadline = 0 }
            waitFor { activity.window.attributes.screenBrightness == 0.1f }
            instrumentation.runOnMainSync { ProtectionState.active = false; ProtectionState.clearReadings() }
            waitFor { activity.window.attributes.screenBrightness == -1f }
        } finally {
            instrumentation.runOnMainSync { ProtectionState.deadline = 0; ProtectionState.simulation = false }
        }
    }
    @Test fun apiOnlyConfirmsValidSuccessfulResponses() {
        assertTrue(SocorroApi.confirmation(200, """{"status":"sucesso","id":105}""").contains("#105"))
        listOf(500 to """{"status":"erro"}""", 200 to "<html>painel</html>",
            200 to """{"status":"erro","id":105}""", 200 to """{"status":"sucesso"}""",
            200 to """{"status":"sucesso","id":1.5}""").forEach { (code, body) ->
            assertTrue(runCatching { SocorroApi.confirmation(code, body) }.isFailure)
        }
    }
    @Test fun apiConsentAndAsyncOutcomesAreRecordedWithoutProductionCalls() {
        instrumentation.runOnMainSync {
            assertFalse(store.apiEnabled)
            val payload = SocorroApi.snapshot(context, 1)
            assertFalse(SocorroApi.send(context, payload, automatic = true) { error("Must not call network") })
            assertTrue(SocorroApi.send(context, payload) { json ->
                assertEquals(1, JSONObject(json).getInt("tipo_registro"))
                SocorroTransport.Response(200, """{"status":"sucesso","id":105}""")
            })
        }
        waitFor { SocorroApi.pending == 0 }
        assertTrue(store.apiStatus.contains("#105"))
        assertTrue(store.events().any { it.title == "API • Leitura" && it.detail.contains("#105") })
        instrumentation.runOnMainSync {
            SocorroApi.send(context, SocorroApi.snapshot(context, 2, demo = true)) { throw java.net.SocketTimeoutException() }
        }
        waitFor { SocorroApi.pending == 0 }
        assertTrue(store.apiStatus.contains("Envio não confirmado"))
        assertTrue(store.events().first().title.contains("Demonstração"))
    }
    @Test fun localDemoDoesNotSendEvenWhenApiEnabled() {
        store.apiEnabled = true
        startAlert(ProtectionService.DEMO)
        expireAlert()
        waitFor { store.events().any { it.title == "Simulação concluída" } }
        assertEquals("Nenhum envio realizado", store.apiStatus)
        assertEquals(0, SocorroApi.pending)
    }
}

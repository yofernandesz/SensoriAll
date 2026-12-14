package com.example.sensoriall

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorManager
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.text.InputType
import android.view.*
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Centralizo as cores usadas nos componentes desta tela para manter o mesmo padrão visual.
private val BG = Color.rgb(12, 11, 16)
private val SURFACE = Color.rgb(23, 22, 31)
private val BORDER = Color.rgb(44, 41, 58)
private val PURPLE = Color.rgb(174, 143, 255)
private val MUTED = Color.rgb(154, 150, 171)
private val WHITE = Color.rgb(245, 242, 255)
private val GREEN = Color.rgb(136, 221, 180)
private val RED = Color.rgb(255, 141, 164)

/**
 * Aqui monto as telas com Views em Kotlin e encaminho as ações do usuário.
 * O ProtectionService cuida do monitoramento; o SafetyStore guarda configurações e histórico.
 */
class MainActivity : AppCompatActivity() {
    private lateinit var store: SafetyStore
    private lateinit var root: LinearLayout
    private lateinit var content: LinearLayout
    // Uso 0 para Proteção, 1 para Ajustes e 2 para Sensores.
    private var page = 0
    private var sensorsScreen: SensorsScreen? = null
    private val microphonePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        sensorsScreen?.onMicrophonePermissionResult(granted)
    }
    // Se a permissão voltar antes de a Activity estar visível, retomo a consulta no onResume.
    private var weatherPermissionReturned = false
    private val weatherPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        weatherPermissionReturned = true
        if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
            weatherPermissionReturned = false
            sensorsScreen?.requestWeather()
        }
    }
    private var historyExpanded = false
    private var historyContent: LinearLayout? = null
    // Guardo a ação escolhida enquanto o Android mostra o pedido de permissões.
    private var pendingAction = ProtectionService.START
    // Estas referências podem ser null porque cada aba cria apenas os componentes que utiliza.
    private var statusLabel: TextView? = null
    private var statusDetail: TextView? = null
    private var monitorButton: TextView? = null
    private var timerLabel: TextView? = null
    private var sensorLabel: TextView? = null
    private var gpsLabel: TextView? = null
    private var speedLabel: TextView? = null
    private var temperatureLabel: TextView? = null
    private var pressureLabel: TextView? = null
    private var rotationLabel: TextView? = null
    private var proximityLabel: TextView? = null
    private var lightLabel: TextView? = null
    private var altitudeLabel: TextView? = null
    private var apiLabel: TextView? = null
    private var alertDialog: androidx.appcompat.app.AlertDialog? = null
    private var alertTimer: TextView? = null
    private var wasAlert = false
    private val handler = Handler(Looper.getMainLooper())
    // Atualizo os valores visíveis a cada 500 ms, sem reconstruir a tela inteira.
    private val refresh = object : Runnable {
        override fun run() {
            updateLiveState()
            handler.postDelayed(this, 500)
        }
    }
    // Localização é opcional para a proteção, mas exijo notificações para acompanhar e cancelar os alertas.
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (notificationsAllowed()) launchProtection(pendingAction)
        else MaterialAlertDialogBuilder(this).setTitle("Permissões necessárias")
            .setMessage("Permita as notificações para acompanhar o monitoramento e cancelar alertas neste aparelho.")
            .setPositiveButton("Abrir configurações") { _, _ -> startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }
            .setNegativeButton("Agora não", null).show()
    }
    private val locationPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        render()
        if (!hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)) {
            toast("Para medir a velocidade, permita localização precisa em Gerenciar permissões.")
        } else if (ProtectionState.active) {
            toast("Pause e ative a proteção novamente para iniciar a coleta de localização e velocidade.")
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        store = SafetyStore(this)
        // Recupero a aba e o histórico expandido quando o Android recria a Activity, como ao girar a tela.
        page = (savedInstanceState?.getInt("page") ?: 0).coerceIn(0, 2)
        historyExpanded = savedInstanceState?.getBoolean("historyExpanded") ?: false
        render()
    }
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("page", page)
        outState.putBoolean("historyExpanded", historyExpanded)
        super.onSaveInstanceState(outState)
    }
    // Retomo as atualizações da interface e, se estiver aberta, a coleta da aba Sensores.
    override fun onResume() {
        super.onResume()
        if (page == 1) render()
        sensorsScreen?.start()
        if (weatherPermissionReturned) { weatherPermissionReturned = false; sensorsScreen?.requestWeather() }
        handler.post(refresh)
    }
    // Ao sair da tela, paro a coleta dos gráficos; a proteção continua sendo responsabilidade do serviço.
    override fun onPause() { sensorsScreen?.stop(); handler.removeCallbacks(refresh); setNightBrightness(false); super.onPause() }
    override fun onDestroy() { sensorsScreen?.dispose(); alertDialog?.dismiss(); super.onDestroy() }
    // Converto dp para pixels para manter os tamanhos proporcionais em telas com densidades diferentes.
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    // Estes auxiliares montam fundos, linhas, colunas e textos reutilizados nas três abas.
    private fun shape(color: Int, radius: Int = 22, stroke: Int = BORDER) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat(); setStroke(dp(1), stroke)
    }
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private fun logo() = ImageView(this).apply {
        setImageResource(R.drawable.sensoriall_logo)
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = "Logotipo SensoriAll"
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.BLACK) }
        outlineProvider = ViewOutlineProvider.BACKGROUND
        clipToOutline = true
    }
    private fun label(value: String, size: Int = 14, color: Int = WHITE, bold: Boolean = false) = TextView(this).apply {
        text = value; textSize = size.toFloat(); setTextColor(color)
        typeface = Typeface.create(if (bold) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
        setLineSpacing(dp(2).toFloat(), 1f)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
    }
    // A extensão permite escrever container.add(...); -1 preenche o espaço e -2 ajusta ao conteúdo.
    private fun LinearLayout.add(view: View, height: Int = -2, top: Int = 0) {
        addView(view, LinearLayout.LayoutParams(-1, if (height >= 0) dp(height) else height).apply { topMargin = dp(top) })
    }
    private fun card() = column().apply { background = shape(SURFACE); setPadding(dp(20), dp(20), dp(20), dp(20)) }
    private fun button(text: String, filled: Boolean = true, color: Int = PURPLE, action: () -> Unit) = label(text, 15, if (filled) BG else color, true).apply {
        gravity = Gravity.CENTER; minHeight = dp(52); setPadding(dp(12), dp(12), dp(12), dp(12))
        background = shape(if (filled) color else SURFACE, 16, if (filled) color else BORDER)
        isClickable = true; isFocusable = true
        val typed = android.util.TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackground, typed, true)
        foreground = getDrawable(typed.resourceId)
        setOnClickListener { action() }
        // Embora desenhado com TextView, este componente deve ser anunciado como botão pelo leitor de tela.
        accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info); info.className = "android.widget.Button"
            }
        }
    }
    private fun section(title: String, hint: String? = null) {
        val r = row()
        r.addView(label(title, 18, WHITE, true), LinearLayout.LayoutParams(0, -2, 1f))
        if (hint != null) r.addView(label(hint, 11, MUTED))
        content.add(r, top = 26)
    }
    // Distribuo as ações relacionadas com o mesmo espaço; em telas estreitas ou com fonte grande, empilho os botões.
    private fun buttonGroup(vararg buttons: TextView) = LinearLayout(this).apply {
        val stacked = resources.configuration.screenWidthDp < 360 || resources.configuration.fontScale > 1.2f
        orientation = if (stacked) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        buttons.forEachIndexed { index, view ->
            addView(view, LinearLayout.LayoutParams(if (stacked) -1 else 0, if (stacked) -2 else -1, if (stacked) 0f else 1f).apply {
                if (index > 0) {
                    if (stacked) topMargin = dp(8) else marginStart = dp(8)
                }
            })
        }
    }
    private fun render() {
        // Descarto a aba antiga e suas referências antes de construir os componentes da página selecionada.
        sensorsScreen?.dispose()
        sensorsScreen = null
        historyContent = null
        apiLabel = null
        statusLabel = null; statusDetail = null; monitorButton = null; timerLabel = null; sensorLabel = null; gpsLabel = null
        speedLabel = null; temperatureLabel = null; pressureLabel = null
        rotationLabel = null; proximityLabel = null; lightLabel = null; altitudeLabel = null
        root = column().apply { setBackgroundColor(BG) }
        ViewCompat.getRootWindowInsets(window.decorView)?.getInsets(WindowInsetsCompat.Type.systemBars())?.let {
            root.setPadding(it.left, it.top, it.right, it.bottom)
        }
        // Reservo o espaço das barras do sistema para elas não cobrirem os botões ou o conteúdo.
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom); insets
        }
        setContentView(root)
        val scroll = ScrollView(this).apply { isFillViewport = true; clipToPadding = false; overScrollMode = View.OVER_SCROLL_NEVER }
        content = column().apply { setPadding(dp(24), dp(24), dp(24), dp(28)) }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        when (page) {
            0 -> home()
            1 -> settings()
            2 -> {
                sensorsScreen = SensorsScreen(this,
                    askMicrophone = { microphonePermission.launch(Manifest.permission.RECORD_AUDIO) }
                ) { weatherPermission.launch(Manifest.permission.ACCESS_COARSE_LOCATION) }
                content.add(sensorsScreen!!)
                if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) sensorsScreen?.start()
            }
        }
        navigation()
        ViewCompat.requestApplyInsets(root)
        updateLiveState()
    }
    private fun header(kicker: String, title: String, description: String) {
        content.add(label(kicker, 11, PURPLE, true).apply { letterSpacing = .16f })
        content.add(label(title, 31, WHITE, true), top = 10)
        content.add(label(description, 14, MUTED), top = 8)
    }
    // Na tela inicial, reúno o controle da proteção, o tempo da sessão e as leituras do serviço.
    private fun home() {
        val brand = row()
        brand.addView(logo(), LinearLayout.LayoutParams(dp(42), dp(42)))
        brand.addView(label(getString(R.string.app_name), 25, WHITE, true).apply { setPadding(dp(9), 0, 0, 0); letterSpacing = -.04f }, LinearLayout.LayoutParams(0, -2, 1f))
        brand.addView(SymbolView(this, "settings", PURPLE).apply {
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = shape(0xFF272036.toInt(), 16); contentDescription = "Abrir ajustes"
            isFocusable = true; setOnClickListener { page = 1; render() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        content.add(brand)
        content.add(label("Vá mais longe.", 30, WHITE, true), top = 28)
        content.add(label("A gente cuida do caminho com você.", 14, MUTED), top = 5)

        val hero = card().apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF251B3C.toInt(), 0xFF15131F.toInt())).apply {
                cornerRadius = dp(26).toFloat(); setStroke(dp(1), 0xFF413151.toInt())
            }
        }
        hero.add(label("SUA COMPANHIA DE SEGURANÇA", 10, PURPLE, true).apply { letterSpacing = .12f; gravity = Gravity.CENTER })
        hero.addView(logo(), LinearLayout.LayoutParams(dp(175), dp(175)).apply {
            gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(8); bottomMargin = dp(12)
        })
        statusLabel = label("", 24, WHITE, true).apply { gravity = Gravity.CENTER }
        hero.add(statusLabel!!)
        statusDetail = label("", 13, MUTED).apply { gravity = Gravity.CENTER }
        hero.add(statusDetail!!, top = 8)
        monitorButton = button("Ativar proteção") {
            if (ProtectionState.active) {
                MaterialAlertDialogBuilder(this).setTitle("Pausar proteção?").setMessage("A detecção de quedas ficará desligada até você ativá-la novamente.")
                    .setPositiveButton("Pausar") { _, _ -> startService(Intent(this, ProtectionService::class.java).setAction(ProtectionService.STOP)) }
                    .setNegativeButton("Continuar", null).show()
            } else prepareProtection(ProtectionService.START)
        }
        hero.add(monitorButton!!, top = 22)
        hero.add(label("Você no controle, em cada trajeto.", 11, MUTED).apply { gravity = Gravity.CENTER }, top = 12)
        content.add(hero, top = 24)

        val metrics = row()
        val left = card().apply { setPadding(dp(16), dp(16), dp(12), dp(16)) }
        left.add(label("TEMPO PROTEGIDO", 9, MUTED, true).apply { letterSpacing = .07f })
        timerLabel = label("00:00:00", 22, WHITE, true)
        left.add(timerLabel!!, top = 7)
        val right = card().apply { setPadding(dp(16), dp(16), dp(12), dp(16)) }
        right.add(label("MODO DE ALERTA", 9, MUTED, true).apply { letterSpacing = .07f })
        right.add(label(if (store.apiEnabled) "API ativa" else "Local", 22, WHITE, true), top = 7)
        right.setOnClickListener { page = 1; render() }; right.isFocusable = true
        metrics.addView(left, LinearLayout.LayoutParams(0, -1, 1f).apply { rightMargin = dp(6) })
        metrics.addView(right, LinearLayout.LayoutParams(0, -1, 1f).apply { leftMargin = dp(6) })
        content.add(metrics, top = 12)
        section("Sensores locais", "AO VIVO")
        val health = card()
        sensorLabel = label("", 13, MUTED)
        gpsLabel = label("", 13, MUTED)
        health.add(sensorLabel!!)
        rotationLabel = label("", 13, MUTED).also { health.add(it, top = 12) }
        proximityLabel = label("", 13, MUTED).also { health.add(it, top = 12) }
        lightLabel = label("", 13, MUTED).also { health.add(it, top = 12) }
        health.add(gpsLabel!!, top = 12)
        speedLabel = label("", 13, MUTED).also { health.add(it, top = 12) }
        temperatureLabel = label("", 13, MUTED).also { health.add(it, top = 12) }
        pressureLabel = label("", 13, MUTED).also { health.add(it, top = 12) }
        altitudeLabel = label("", 13, MUTED).also { health.add(it, top = 12) }
        health.add(label("Proximidade indica um objeto junto ao aparelho, sem confirmar bolso ou mochila. A variação de altitude é uma estimativa local do barômetro.", 12, MUTED), top = 12)
        apiLabel = label("", 13, PURPLE)
        health.add(apiLabel!!, top = 12)
        health.add(button("API Socorro • configurar", false) { page = 1; render() }, top = 16)
        content.add(health, top = 12)
        val localAlert = card().apply { background = shape(0xFF291A25.toInt(), 22, 0xFF50313F.toInt()) }
        localAlert.add(label("Precisa registrar um alerta?", 18, WHITE, true))
        localAlert.add(label(alertDestination(), 13, MUTED), top = 6)
        localAlert.add(button("Iniciar alerta", false, RED) { confirmLocalAlert() }, top = 16)
        content.add(localAlert, top = 18)
        content.add(button("Conhecer o alerta  →", false) { startDemo() }, top = 14)
        content.add(label("Feito para cuidar de quem segue em frente.", 11, MUTED).apply { gravity = Gravity.CENTER }, top = 24)
    }
    // Refaço só a lista de eventos; o SafetyStore já entrega os registros do mais novo para o mais antigo.
    private fun history(container: LinearLayout) {
        container.removeAllViews()
        val events = store.events()
        if (events.isEmpty()) {
            val c = card()
            c.add(SymbolView(this, "history", PURPLE), 70)
            c.add(label("Um novo caminho começa aqui", 20, WHITE, true).apply { gravity = Gravity.CENTER }, top = 16)
            c.add(label("Ativações, simulações e resultados dos alertas aparecerão aqui.", 14, MUTED).apply { gravity = Gravity.CENTER }, top = 8)
            c.add(button("Experimentar uma simulação", false) { startDemo() }, top = 20)
            container.add(c, top = 14)
        }
        val format = SimpleDateFormat("dd MMM • HH:mm", Locale.forLanguageTag("pt-BR"))
        events.forEach { event ->
            val c = card()
            c.add(label(format.format(Date(event.time)).uppercase(), 10, PURPLE, true).apply { letterSpacing = .08f })
            c.add(label(event.title, 18, WHITE, true), top = 10)
            c.add(label(event.detail, 13, MUTED), top = 6)
            container.add(c, top = 14)
        }
        container.add(button("Atualizar histórico", false) { history(container) }, top = 20)
        container.add(label("Os últimos 100 eventos ficam neste aparelho. Envios à API aparecem com sua confirmação ou falha; os registros recebidos também ficam no servidor.", 12, MUTED), top = 20)
    }
    // As escolhas ficam no SafetyStore; bloqueio mudanças de tempo e sensibilidade durante um alerta.
    private fun settings() {
        header("DO SEU JEITO", "Ajustes de proteção", "Mais tranquilidade começa com a configuração certa.")
        section("Alerta e detecção")
        val protection = card()
        protection.add(label("Tempo para responder", 16, WHITE, true))
        protection.add(label("Após um possível acidente, este é o tempo para confirmar que está bem.", 13, MUTED), top = 6)
        val times = listOf(15, 30, 60).map { seconds ->
            button("${seconds}s", store.countdown == seconds) {
                if (ProtectionState.deadline > 0) toast("Aguarde o fim do alerta") else { store.countdown = seconds; render() }
            }.apply {
                isSelected = store.countdown == seconds
                contentDescription = "$seconds segundos"
                ViewCompat.setStateDescription(this, if (isSelected) "Selecionado" else "Não selecionado")
            }
        }
        protection.add(buttonGroup(*times.toTypedArray()), top = 12)
        protection.add(label("Sensibilidade", 16, WHITE, true), top = 24)
        protection.add(label("Maior sensibilidade identifica impactos menores, mas pode aumentar falsos alertas.", 13, MUTED), top = 6)
        val levels = listOf("Baixa", "Padrão", "Alta").mapIndexed { index, value ->
            button(value, store.sensitivity == index) {
                if (ProtectionState.deadline > 0) toast("Aguarde o fim do alerta") else { store.sensitivity = index; render() }
            }.apply {
                isSelected = store.sensitivity == index
                ViewCompat.setStateDescription(this, if (isSelected) "Selecionado" else "Não selecionado")
            }
        }
        protection.add(buttonGroup(*levels.toTypedArray()), top = 12)
        protection.add(label("Experimente o som e a contagem sem enviar dados à API.", 12, MUTED), top = 24)
        protection.add(button("Testar alerta local", false) { startDemo() }, top = 12)
        content.add(protection, top = 12)
        apiSettings()
        section("Permissões do aparelho")
        val checks = card()
        checks.add(label("${if (hasLocation()) "✓" else "○"}  Localização", 14, WHITE), top = 14)
        val preciseLocation = hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
        checks.add(label("${if (preciseLocation) "✓" else "○"}  Velocidade (km/h)", 14, WHITE), top = 14)
        checks.add(label(if (preciseLocation) "Localização precisa permitida. A leitura depende do GPS e de um sinal válido."
            else "Permita localização precisa para obter a velocidade pelo GPS.", 12, MUTED), top = 6)
        // Deixo as ações de permissão junto da localização, antes da lista de sensores do aparelho.
        if (!preciseLocation) checks.add(button("Permitir localização e velocidade") {
            locationPermissions.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }, top = 16)
        checks.add(button("Gerenciar permissões", false) { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }, top = 8)
        checks.add(label("Sensores disponíveis", 16, WHITE, true), top = 24)
        val sensors = getSystemService(SensorManager::class.java)
        for ((type, name) in listOf(Sensor.TYPE_ACCELEROMETER to "Acelerômetro (g)", Sensor.TYPE_GYROSCOPE to "Giroscópio (rad/s)",
                Sensor.TYPE_PROXIMITY to "Proximidade", Sensor.TYPE_LIGHT to "Luminosidade (lux)",
                Sensor.TYPE_AMBIENT_TEMPERATURE to "Temperatura ambiente (°C)", Sensor.TYPE_PRESSURE to "Pressão atmosférica (hPa)")) {
            val available = sensors.getDefaultSensor(type) != null
            checks.add(label("${if (available) "✓" else "○"}  $name", 14, WHITE), top = 14)
            checks.add(label(if (available) "Sensor disponível. Não exige permissão do Android."
                else "Sensor ausente neste aparelho. Não há permissão que habilite esta leitura.", 12, MUTED), top = 6)
        }
        checks.add(label("${if (notificationsAllowed()) "✓" else "○"}  Notificações locais", 14, WHITE), top = 14)
        checks.add(label("Ative a proteção para coletar as leituras disponíveis. Se alterar a permissão de localização durante o monitoramento, pause e ative a proteção novamente.", 12, MUTED), top = 14)
        content.add(checks, top = 12)
        section("Histórico de proteção")
        val records = column().apply { visibility = if (historyExpanded) View.VISIBLE else View.GONE }
        historyContent = records
        content.add(button(if (historyExpanded) "Ocultar histórico" else "Ver histórico", false) {}.apply {
            ViewCompat.setStateDescription(this, if (historyExpanded) "Expandido" else "Recolhido")
            setOnClickListener {
                historyExpanded = !historyExpanded
                text = if (historyExpanded) "Ocultar histórico" else "Ver histórico"
                ViewCompat.setStateDescription(this, if (historyExpanded) "Expandido" else "Recolhido")
                records.visibility = if (historyExpanded) View.VISIBLE else View.GONE
                if (historyExpanded) history(records)
            }
        }, top = 12)
        content.add(records)
        if (historyExpanded) history(records)
        section("Conheça sua proteção")
        val info = card()
        info.add(label("01  Movimento é observado", 16, WHITE, true))
        info.add(label("O acelerômetro procura impacto seguido de imobilidade. Quando disponível, o giroscópio verifica a rotação e ajuda a confirmar o repouso. A sensibilidade ajusta o limiar de impacto.", 13, MUTED), top = 6)
        info.add(label("Com o sensor de proximidade coberto, uma batida isolada não gera alerta: é necessário também detectar queda livre, rotação brusca ou descida, seguida de 3 segundos de repouso. Isso reduz alertas por movimentos no bolso, mas pode deixar de identificar quedas sem esses indícios. No escuro, a luminosidade reduz o brilho desta tela durante a proteção; alertas recuperam o brilho normal.", 13, MUTED), top = 10)
        info.add(label("02  Você tem tempo para cancelar", 16, WHITE, true), top = 20)
        info.add(label("Um alerta sonoro e uma notificação permitem confirmar que está bem.", 13, MUTED), top = 6)
        info.add(label("03  O evento é registrado", 16, WHITE, true), top = 20)
        info.add(label("Sem resposta, o evento fica no histórico e, se você habilitar a integração, é enviado como queda à API Socorro. O servidor registra os dados; não confirma resgate.", 13, MUTED), top = 6)
        content.add(info, top = 12)
        section("Uso responsável")
        content.add(label("A detecção é experimental: pode não identificar um acidente ou gerar um falso alerta. Não substitui um serviço de emergência. Mantenha o celular junto ao corpo e valide o funcionamento no seu aparelho, sem provocar quedas reais.\n\nO monitoramento usa bateria. Se o Android encerrar o app, se o aparelho reiniciar ou se você forçar a parada, abra o SensoriAll e ative novamente. A simulação verifica o fluxo de alerta; ela não valida a detecção física nem o atendimento de emergência.", 13, MUTED), top = 10)
        content.add(label("SensoriAll  /  API SOCORRO 1.0\nSua segurança em movimento.\n Developed by Arthur Fernandes", 11, PURPLE, true).apply { gravity = Gravity.CENTER; letterSpacing = .08f }, top = 28)
    }
    // Separo o consentimento para envio automático dos botões de envio único e da consulta ao painel.
    private fun apiSettings() {
        section("API Socorro", "PROJETO B1 Arthur")
        val api = card()
        api.add(label("Seu trajeto, seus registros", 20, WHITE, true))
        api.add(label("ideaberta.com.br • conexão HTTPS\nLeituras e quedas no painel.", 13, MUTED), top = 8)
        api.add(label("Identificação: ${store.apiUser.ifBlank { "não definida" }}", 14), top = 16)
        api.add(button("Editar identificação", false) { editApiUser() }, top = 10)
        api.add(button(if (store.apiEnabled) "Desativar envio automático" else "Ativar envio automático", !store.apiEnabled) {
            if (store.apiEnabled) {
                store.apiEnabled = false
                render()
                toast("Envio automático desativado. Requisições já iniciadas podem terminar.")
            } else if (store.apiUser.isBlank()) editApiUser()
            else MaterialAlertDialogBuilder(this).setTitle("Compartilhar com a API Socorro?")
                .setMessage("Durante a proteção, enviaremos uma leitura a cada 60 segundos e um registro de queda se o alerta terminar sem resposta. A primeira leitura ocorre após cerca de 10 segundos.\n\nSerão compartilhados identificação, ID desta instalação, modelo, bateria e, quando disponíveis, localização, velocidade e sensores. Os dados poderão aparecer no painel web da API.\n\nO servidor registra eventos; não há confirmação de acionamento de emergência.")
                .setPositiveButton("Ativar envio") { _, _ -> store.apiEnabled = true; render() }
                .setNegativeButton("Cancelar", null).show()
        }, top = 12)
        api.add(label("${if (store.apiEnabled) "● Automático habilitado" else "○ Automático desativado"} • funciona enquanto a proteção estiver ativa", 12, MUTED), top = 10)
        content.add(api, top = 12)

        // Separo configuração, envios e consultas para não misturar ações diferentes numa única lista de botões.
        val sends = card()
        sends.add(label("Envios manuais", 16, WHITE, true))
        sends.add(label("Cada envio pede confirmação e cria um único registro.", 12, MUTED), top = 6)
        sends.add(buttonGroup(
            button("Enviar leitura agora", false) { confirmApiSend(false) },
            button("Demonstrar queda na API", false) { confirmApiSend(true) }
        ), top = 12)
        sends.add(label("Ative a proteção e permita localização precisa para enviar velocidade (km/h). Temperatura (°C) e pressão (hPa) usam os sensores locais; sem leitura, usamos estimativas recentes do Open-Meteo para sua região. Aguarde o GPS e a consulta do clima antes de enviar. Sem dados válidos, o campo é omitido. A simulação local nunca envia uma queda à API.", 12, MUTED), top = 14)
        content.add(sends, top = 12)

        val results = card()
        results.add(label("Consultar registros", 16, WHITE, true))
        apiLabel = label(store.apiStatus, 13, PURPLE)
        results.add(apiLabel!!, top = 10)
        results.add(buttonGroup(
            button("Painel web", false) { openDashboard(0) },
            button("Só quedas", false) { openDashboard(2) }
        ), top = 16)
        results.add(button("Ver última requisição e resposta", false) {
            val text = label("POST ${SocorroApi.ENDPOINT}\n\n${store.apiRequest}\n\nRESPOSTA\n${store.apiResponse}", 12).apply {
                typeface = Typeface.MONOSPACE; setTextIsSelectable(true); setPadding(dp(20), dp(12), dp(20), dp(12))
            }
            MaterialAlertDialogBuilder(this).setTitle("Detalhes da integração")
                .setView(ScrollView(this).apply { addView(text) }).setPositiveButton("Fechar", null).show()
        }, top = 8)
        content.add(results, top = 12)
    }
    private fun editApiUser() {
        val field = EditText(this).apply {
            hint = "Seu nome / identificação do aluno"
            setText(store.apiUser); setTextColor(WHITE); setHintTextColor(MUTED)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            filters = arrayOf(android.text.InputFilter.LengthFilter(150))
            setPadding(dp(24), dp(12), dp(24), dp(12))
        }
        MaterialAlertDialogBuilder(this).setTitle("Identificação na API").setView(field)
            .setPositiveButton("Salvar") { _, _ ->
                store.apiUser = field.text.toString()
                if (store.apiUser.isBlank()) store.apiEnabled = false
                render()
            }.setNegativeButton("Cancelar", null).show()
    }
    // Esta demonstração cria um registro real marcado [DEMO], por isso peço confirmação antes do POST.
    private fun confirmApiSend(demo: Boolean) {
        if (store.apiUser.isBlank()) { editApiUser(); return }
        if (SocorroApi.pending > 0) { toast("Aguarde o envio em andamento"); return }
        MaterialAlertDialogBuilder(this).setTitle(if (demo) "Enviar demonstração de queda?" else "Enviar uma leitura?")
            .setMessage("Será criado um registro ${if (demo) "de queda (tipo 2), identificado como [DEMO] ${store.apiUser}" else "normal (tipo 1)"} em ideaberta.com.br. Serão enviados identificação, ID da instalação, modelo, bateria e sensores/localização disponíveis. Os dados poderão aparecer no painel web.\n\n${if (demo) "Não há queda real: o nível de impacto será omitido. " else ""}Este envio é único e não ativa o envio automático.")
            .setPositiveButton("Enviar registro") { _, _ ->
                val sent = SocorroApi.send(this, SocorroApi.snapshot(this, if (demo) 2 else 1, demo))
                toast(if (sent) "Enviando; acompanhe o resultado no cartão da API" else "Aguarde o envio em andamento")
            }.setNegativeButton("Cancelar", null).show()
    }
    private fun openDashboard(filter: Int) {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("${SocorroApi.ENDPOINT}?pagina=1&filtro=$filter"))) }
        catch (_: android.content.ActivityNotFoundException) { toast("Nenhum navegador disponível") }
    }
    private fun alertDestination() = if (store.apiEnabled)
        "Sem resposta, será enviado um registro de queda à API. Isso não confirma acionamento de resgate."
    else "Envio automático desativado. O evento fica neste aparelho; nenhuma pessoa ou central é acionada."
    // Trocar de aba altera page e chama render(); a coleta da tela anterior é encerrada nessa reconstrução.
    private fun navigation() {
        val nav = row().apply { setPadding(dp(10), dp(8), dp(10), dp(8)); background = shape(0xFF121117.toInt(), 0) }
        listOf("Proteção", "Ajustes", "Sensores").forEachIndexed { index, name ->
            val selected = page == index
            val item = column().apply {
                gravity = Gravity.CENTER; minimumHeight = dp(60)
                if (selected) background = shape(0xFF251D35.toInt(), 16, 0xFF251D35.toInt())
                isFocusable = true; contentDescription = "$name${if (selected) ", selecionado" else ""}"
                setOnClickListener { page = index; render() }
            }
            val icon = if (index == 0) logo().apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
                else SymbolView(this, if (index == 1) "settings" else "sensors", if (selected) PURPLE else MUTED)
            item.addView(icon, LinearLayout.LayoutParams(dp(28), dp(28)))
            item.addView(label(name, 10, if (selected) PURPLE else MUTED, selected).apply { gravity = Gravity.CENTER; setPadding(0, dp(5), 0, 0) })
            nav.addView(item, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
        }
        root.add(nav)
    }
    // Leio o estado atual do serviço e atualizo apenas as Views que existem na aba aberta.
    private fun updateLiveState() {
        val active = ProtectionState.active
        val context = ProtectionState.sensorContext
        val now = SystemClock.elapsedRealtime()
        val night = active && context.nightMode && ProtectionState.deadline == 0L
        setNightBrightness(night)
        statusLabel?.text = if (active) "Monitoramento ativo" else "Pronto para cuidar"
        statusDetail?.text = if (active) { if (store.apiEnabled) "Sensores atentos. Envio à API habilitado." else "Sensores atentos. Registros locais." } else "Ative o monitoramento antes de sair."
        apiLabel?.text = "${if (SocorroApi.pending > 0) "● Envio em andamento\n" else ""}${store.apiStatus}"
        monitorButton?.text = if (active) "Ⅱ   Pausar proteção" else "Ativar proteção   →"
        val seconds = if (active) (SystemClock.elapsedRealtime() - ProtectionState.startedAt) / 1000 else 0L
        timerLabel?.text = "%02d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
        fun reading(view: TextView?, name: String, value: Double?, unit: String) {
            val available = active && value != null && value.isFinite()
            view?.text = if (available) "●  $name   •   %.2f $unit".format(value) else "○  $name   •   ${if (active) "sem leitura local" else "em espera"}"
            view?.setTextColor(if (available) GREEN else MUTED)
        }
        reading(sensorLabel, "Acelerômetro", ProtectionState.acceleration, "g")
        reading(rotationLabel, "Giroscópio", context.rotation(now), "rad/s")
        reading(lightLabel, "Luminosidade", context.lux, "lux")
        if (night) lightLabel?.append(" • modo noturno")
        reading(altitudeLabel, "Variação de altitude (até 3 s)", context.altitudeChange(now), "m")
        proximityLabel?.text = when {
            !active -> "○  Proximidade   •   em espera"
            context.near == true -> "●  Proximidade   •   objeto próximo / possível bolso ou mochila"
            context.near == false -> "●  Proximidade   •   sensor descoberto"
            else -> "○  Proximidade   •   sem leitura local"
        }
        proximityLabel?.setTextColor(if (active && context.near != null) GREEN else MUTED)
        reading(speedLabel, "Velocidade", if (hasLocation()) ProtectionState.speedKmh() else null, "km/h")
        reading(temperatureLabel, "Temperatura ambiente", ProtectionState.temperature?.toDouble(), "°C")
        reading(pressureLabel, "Pressão atmosférica", ProtectionState.pressure?.toDouble(), "hPa")
        val location = if (hasLocation()) ProtectionState.freshLocation(ProtectionState.location) else null
        val fresh = location != null
        gpsLabel?.text = when { fresh -> "●  Localização disponível${if (location!!.hasAccuracy()) "   •   ~${location.accuracy.toInt()} m" else ""}"; active -> "○  Localização indisponível"; else -> "○  Localização em espera" }
        gpsLabel?.setTextColor(if (fresh) GREEN else MUTED)
        val alert = ProtectionState.deadline > 0
        if (alert && alertDialog == null) showAlert()
        alertTimer?.text = ProtectionState.seconds().toString().padStart(2, '0')
        if (!alert && wasAlert) {
            wasAlert = false
            alertDialog?.dismiss(); alertDialog = null
            toast(ProtectionState.message)
            if (historyExpanded) historyContent?.let { history(it) }
        }
        wasAlert = alert
    }
    // Ajusto só o brilho desta janela; ao desativar, devolvo o controle à configuração normal do Android.
    private fun setNightBrightness(enabled: Boolean) {
        val brightness = if (enabled) 0.1f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        if (window.attributes.screenBrightness != brightness) {
            window.attributes = window.attributes.apply { screenBrightness = brightness }
        }
    }
    // O diálogo mostra a contagem do serviço; cancelar envia uma ação ao serviço, que também desliga som e vibração.
    private fun showAlert() {
        val panel = column().apply { setPadding(dp(24), dp(12), dp(24), dp(12)) }
        panel.add(label(if (ProtectionState.simulation) "SIMULAÇÃO LOCAL" else "POSSÍVEL EMERGÊNCIA", 12, RED, true).apply { gravity = Gravity.CENTER })
        alertTimer = label("", 76, PURPLE, true).apply { gravity = Gravity.CENTER }
        panel.add(alertTimer!!, top = 12)
        panel.add(label("segundos para responder", 14, MUTED).apply { gravity = Gravity.CENTER })
        panel.add(label(if (ProtectionState.simulation) "Este é um teste do alerta neste aparelho." else alertDestination(), 15, WHITE).apply { gravity = Gravity.CENTER }, top = 20)
        panel.add(button("Estou bem • cancelar alerta") { startService(Intent(this, ProtectionService::class.java).setAction(ProtectionService.CANCEL)) }, top = 24)
        val scroll = ScrollView(this).apply { addView(panel) }
        alertDialog = MaterialAlertDialogBuilder(this).setTitle("Você está bem?").setView(scroll).setCancelable(false).create()
        alertDialog?.show()
    }
    // Esta simulação testa som, vibração e contagem localmente, sem enviar uma queda à API.
    private fun startDemo() {
        if (ProtectionState.deadline > 0) return
        MaterialAlertDialogBuilder(this).setTitle("Conheça o alerta")
            .setMessage("O celular vai tocar e vibrar durante ${store.countdown} segundos. O evento fica somente neste aparelho.")
            .setPositiveButton("Iniciar simulação") { _, _ -> launchProtection(ProtectionService.DEMO) }.setNegativeButton("Voltar", null).show()
    }
    private fun confirmLocalAlert() {
        MaterialAlertDialogBuilder(this).setTitle("Iniciar alerta?")
            .setMessage("O celular vai tocar e vibrar por ${store.countdown} segundos. ${alertDestination()}")
            .setPositiveButton("Iniciar alerta") { _, _ -> prepareProtection(ProtectionService.ALERT) }.setNegativeButton("Cancelar", null).show()
    }
    // Antes de iniciar, verifico o acelerômetro, explico o monitoramento e solicito as permissões necessárias.
    private fun prepareProtection(action: String) {
        if (getSystemService(SensorManager::class.java).getDefaultSensor(Sensor.TYPE_ACCELEROMETER) == null) { toast("Acelerômetro indisponível neste aparelho"); return }
        MaterialAlertDialogBuilder(this).setTitle("Ativar monitoramento")
            .setMessage("Ao detectar um possível acidente, o SensoriAll emitirá um alerta com tempo para cancelar. ${alertDestination()} A localização é opcional; permita localização precisa para obter também a velocidade (km/h). Temperatura ambiente (°C) e pressão atmosférica (hPa) usam os sensores disponíveis. Sem leitura local, consultamos o Open-Meteo com coordenadas arredondadas para completar esses dados; isso requer localização e internet. Com a integração ativa, essas leituras serão compartilhadas quando disponíveis.\n\nA detecção é experimental e pode falhar. Para funcionar com a tela apagada, o monitoramento usa uma notificação contínua e consome bateria.")
            .setPositiveButton("Concordo e ativar") { _, _ ->
                pendingAction = action
                val required = mutableListOf<String>()
                // Solicito as duas permissões juntas para o Android permitir a troca de localização aproximada para precisa.
                if (!hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)) required.addAll(listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                if (Build.VERSION.SDK_INT >= 33 && !hasPermission(Manifest.permission.POST_NOTIFICATIONS)) required.add(Manifest.permission.POST_NOTIFICATIONS)
                if (required.isEmpty()) {
                    if (notificationsAllowed()) launchProtection(action)
                    else {
                        toast("Ative as notificações do SensoriAll para continuar")
                        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                    }
                } else permissions.launch(required.toTypedArray())
            }.setNegativeButton("Agora não", null).show()
    }
    // Envio a ação ao serviço em primeiro plano, que precisa manter uma notificação durante a execução.
    private fun launchProtection(action: String) {
        try { startForegroundService(Intent(this, ProtectionService::class.java).setAction(action)) }
        catch (_: RuntimeException) { toast("Não foi possível iniciar. Abra o aplicativo e tente novamente.") }
    }
    private fun hasPermission(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    private fun hasLocation() = hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) || hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
    private fun notificationsAllowed() = getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled()
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
}

/** Desenho os símbolos como vetores para poder redimensioná-los sem perder nitidez. */
class SymbolView(context: android.content.Context, private val symbol: String, private val tint: Int) : View(context) {
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val size = minOf(width - paddingLeft - paddingRight, height - paddingTop - paddingBottom).toFloat()
        // Uso uma base de 24 × 24 e ajusto a escala ao espaço disponível; save/restore isolam a transformação.
        canvas.save(); canvas.translate(paddingLeft + (width - paddingLeft - paddingRight - size) / 2, paddingTop + (height - paddingTop - paddingBottom - size) / 2); canvas.scale(size / 24, size / 24)
        drawSymbol(canvas, symbol, tint)
        canvas.restore()
    }
}

private fun drawSymbol(c: Canvas, symbol: String, color: Int) {
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = Paint.Style.STROKE; strokeWidth = 1.65f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    fun line(a: Float, b: Float, x: Float, y: Float) = c.drawLine(a, b, x, y, p)
    fun circle(x: Float, y: Float, r: Float) = c.drawCircle(x, y, r, p)
    fun path(vararg points: Float) {
        val path = Path(); path.moveTo(points[0], points[1]); for (i in 2 until points.size step 2) path.lineTo(points[i], points[i + 1]); c.drawPath(path, p)
    }
    when (symbol) {
        "sensors" -> { path(3f, 12f, 7f, 12f, 10f, 5f, 14f, 19f, 17f, 12f, 21f, 12f) }
        "history" -> { c.drawArc(3f, 3f, 21f, 21f, -135f, 315f, false, p); path(3f, 3f, 3f, 8f, 8f, 8f); path(12f, 7f, 12f, 12f, 16f, 14f) }
        "settings" -> { line(4f, 6f, 20f, 6f); line(4f, 12f, 20f, 12f); line(4f, 18f, 20f, 18f); p.style = Paint.Style.FILL; circle(9f, 6f, 2.8f); circle(16f, 12f, 2.8f); circle(8f, 18f, 2.8f) }
    }
}

package com.example.sensoriall

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.util.concurrent.Executors

/** Monto os registros da API Socorro e salvo o resultado de cada tentativa no histórico. */
internal object SocorroApi {
    const val ENDPOINT = "https://ideaberta.com.br/socorro/"
    // Uma única thread executa os envios em sequência sem bloquear a interface.
    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    var pending = 0
        private set

    // Monto uma fotografia das leituras na thread principal, onde o serviço também atualiza os sensores.
    // Tipo 1 é rotina; tipo 2 é queda/alerta ou demonstração identificada com [DEMO].
    fun snapshot(context: Context, type: Int, demo: Boolean = false, impactG: Double? = null): JSONObject {
        require(type == 1 || type == 2)
        val store = SafetyStore(context)
        val payload = JSONObject()
            .put("usuario", ((if (demo) "[DEMO] " else "") + store.apiUser).take(150))
            .put("tipo_registro", type)
            .put("device_id", store.deviceId)
            .put("modelo", "${Build.MANUFACTURER} ${Build.MODEL}".take(100))
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        if (scale > 0 && level in 0..scale) payload.put("bateria", level * 100.0 / scale)
        val locationAllowed = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            .any { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        // Só incluo localização com permissão e leitura recente; campos ausentes não recebem valores inventados.
        if (locationAllowed) {
            ProtectionState.freshLocation(ProtectionState.location)?.let {
                payload.put("latitude", it.latitude).put("longitude", it.longitude)
            }
            ProtectionState.speedKmh()?.let { payload.put("velocidade", it) }
        }
        // Prioridade ao hardware; sem leitura local, uso a previsão recente da mesma região.
        if (ProtectionState.active) {
            val weather = if (locationAllowed) ProtectionState.freshLocation(ProtectionState.location)?.let {
                ProtectionState.weather?.forLocation(it)
            } else null
            val temperature = ProtectionState.temperature?.toDouble()?.takeIf { it.isFinite() && it >= -273.15 }
                ?: weather?.temperature?.takeIf { it.isFinite() && it >= -273.15 }
            val pressure = ProtectionState.pressure?.toDouble()?.takeIf { it.isFinite() && it > 0 }
                ?: weather?.pressure?.takeIf { it.isFinite() && it > 0 }
            temperature?.let { payload.put("temperatura", it) }
            pressure?.let { payload.put("pressao", it) }
        }
        // O pico só existe quando veio do detector; uma demonstração não tem impacto real para informar.
        if (type == 2 && !demo) impactG?.takeIf { it.isFinite() && it >= 0 }?.let { payload.put("nivel_queda", it) }
        return payload
    }

    fun confirmation(code: Int, body: String): String {
        // HTTP 200 sozinho não basta: também exijo status de sucesso e ID inteiro positivo no JSON.
        require(code == 200) { "HTTP $code" }
        val result = JSONObject(body)
        require(result.optString("status") == "sucesso") { "API não confirmou sucesso" }
        val id = result.opt("id") as? Number ?: error("Resposta sem ID válido")
        require(id.toLong() > 0 && id.toDouble() == id.toLong().toDouble()) { "Resposta sem ID válido" }
        return "Registro #$id recebido pela API" + result.optString("data_hora").take(40).let { if (it.isBlank()) "" else " • $it" }
    }

    // true significa que aceitei o envio para execução; a confirmação do servidor vem depois.
    // Recebo o transporte como função para os testes poderem simular a resposta sem acessar a API real.
    fun send(
        context: Context,
        payload: JSONObject,
        automatic: Boolean = false,
        transport: (String) -> SocorroTransport.Response = { SocorroTransport.post(ENDPOINT, it) }
    ): Boolean {
        check(Looper.myLooper() == Looper.getMainLooper())
        val store = SafetyStore(context.applicationContext)
        if (automatic && !store.apiEnabled) return false
        val fall = payload.getInt("tipo_registro") == 2
        // Pulo leituras comuns se já houver envio pendente; uma queda pode aguardar na fila do executor.
        if (pending > 0 && !fall) return false
        val json = payload.toString()
        val label = if (payload.optString("usuario").startsWith("[DEMO]")) "Demonstração" else if (fall) "Queda" else "Leitura"
        pending++
        store.apiStatus = "Enviando $label…"
        store.apiRequest = payload.toString(2)
        store.apiResponse = "Aguardando resposta"
        executor.execute {
            var response = "Sem resposta do servidor"
            val message = try {
                val result = transport(json)
                response = "HTTP ${result.code}\n${result.body}"
                confirmation(result.code, result.body)
            } catch (error: Exception) {
                // O servidor pode ter salvo o registro antes de a conexão falhar; repetir sozinho pode duplicá-lo.
                "Envio não confirmado (${error.javaClass.simpleName}). Confira o painel antes de enviar novamente."
            }
            // Volto à thread principal para atualizar o contador e os dados que a interface consulta.
            main.post {
                pending--
                store.apiRequest = JSONObject(json).toString(2)
                store.apiResponse = response
                store.apiStatus = message
                store.log("API • $label", message)
            }
        }
        return true
    }
}

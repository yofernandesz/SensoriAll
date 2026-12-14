package com.example.sensoriall

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

// Cada evento tem um identificador próprio e a data/hora para aparecer no histórico.
data class SafetyEvent(val id: String, val time: Long, val title: String, val detail: String)

/** Centralizo as configurações e o histórico no armazenamento privado do aplicativo. */
class SafetyStore(context: Context) {
    private val prefs = context.getSharedPreferences("sensoriall", Context.MODE_PRIVATE)
    init {
        // Faço esta limpeza uma única vez para instalações que ainda têm dados da antiga função de envio.
        if (!prefs.getBoolean("local_only_migrated", false)) {
            val obsoletePrefixes = listOf("parts_", "ok_", "failed_", "done_", "error_")
            val edit = prefs.edit().remove("contacts")
            prefs.all.keys.filter { key -> obsoletePrefixes.any { key.startsWith(it) } }.forEach { edit.remove(it) }
            // Preservo o histórico; removo somente os dados de entrega desativados e a lista de telefones.
            edit.putBoolean("local_only_migrated", true).apply()
        }
    }
    // Os getters leem as preferências; os setters atualizam o valor em memória e agendam a gravação com apply().
    var apiUser: String
        get() = prefs.getString("api_user", "")!!
        set(value) { prefs.edit().putString("api_user", value.trim().take(150)).apply() }
    var apiEnabled: Boolean
        get() = prefs.getBoolean("api_enabled", false)
        set(value) { prefs.edit().putBoolean("api_enabled", value).apply() }
    // Gero o UUID só no primeiro acesso e reutilizo o mesmo identificador enquanto os dados do app existirem.
    val deviceId: String
        get() = prefs.getString("device_id", null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString("device_id", it).apply()
        }
    var apiStatus: String
        get() = prefs.getString("api_status", "Nenhum envio realizado")!!
        set(value) { prefs.edit().putString("api_status", value).apply() }
    var apiRequest: String
        get() = prefs.getString("api_request", "Nenhum envio realizado")!!
        set(value) { prefs.edit().putString("api_request", value).apply() }
    var apiResponse: String
        get() = prefs.getString("api_response", "Nenhuma resposta recebida")!!
        set(value) { prefs.edit().putString("api_response", value).apply() }
    var countdown: Int
        get() = prefs.getInt("countdown", 30).coerceIn(15, 60)
        set(value) { prefs.edit().putInt("countdown", value).apply() }
    var sensitivity: Int
        get() = prefs.getInt("sensitivity", 1).coerceIn(0, 2)
        set(value) { prefs.edit().putInt("sensitivity", value).apply() }
    // Converto Baixa/Padrão/Alta (0/1/2) em limites de impacto de 3,4 / 3,0 / 2,6 g.
    fun threshold(): Double = 3.0 + (1 - sensitivity) * 0.4
    // Reconstruo os objetos Kotlin a partir do JSON salvo nas preferências.
    fun events(): List<SafetyEvent> {
        val array = JSONArray(prefs.getString("events", "[]"))
        return List(array.length()) { array.getJSONObject(it).let { item ->
            SafetyEvent(item.getString("id"), item.getLong("time"), item.getString("title"), item.getString("detail"))
        } }
    }
    fun log(title: String, detail: String) {
        // Coloco o evento novo no início e salvo no máximo 100 para limitar o tamanho do histórico.
        val events = listOf(SafetyEvent(UUID.randomUUID().toString(), System.currentTimeMillis(), title, detail)) + events()
        val array = JSONArray()
        events.take(100).forEach { array.put(JSONObject().put("id", it.id).put("time", it.time).put("title", it.title).put("detail", it.detail)) }
        prefs.edit().putString("events", array.toString()).apply()
    }
}

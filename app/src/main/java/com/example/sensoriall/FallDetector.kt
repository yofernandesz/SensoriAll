package com.example.sensoriall

import kotlin.math.abs

/**
 * Aqui procuro a sequência impacto → repouso para sinalizar uma possível queda.
 * Recebo a aceleração em g (aproximadamente 1 g parado) e o tempo em milissegundos.
 * O relógio é monotônico: mede o tempo decorrido sem depender da hora ajustada no celular.
 */
class FallDetector(private val impactG: Double = 3.0) {
    // Guardo o andamento da análise entre amostras; um impacto sozinho não confirma a queda.
    private var freeFallAt = -10_000L
    private var impactAt: Long? = null
    private var stillSince: Long? = null
    private var cooldownUntil = 0L
    private var peakG = 0.0
    private var rotationAt = -10_000L
    private var coveredImpact = false
    private var corroborated = false
    var lastImpactG: Double? = null
        private set
    // Limpo a análise e espero 30 segundos antes de aceitar outro possível acidente.
    // Mantenho lastImpactG para o serviço conseguir consultar o pico já confirmado.
    fun reset(now: Long) {
        impactAt = null
        stillSince = null
        freeFallAt = -10_000L
        rotationAt = -10_000L
        coveredImpact = false
        corroborated = false
        cooldownUntil = now + 30_000
    }
    fun sample(g: Double, now: Long, rotation: Double? = null, near: Boolean? = null, altitudeChange: Double? = null): Boolean {
        // NaN/infinito não são leituras úteis; durante o intervalo de espera também ignoro amostras.
        if (!g.isFinite() || now < cooldownUntil) return false
        val angularSpeed = rotation?.takeIf { it.isFinite() && it >= 0 }
        if (angularSpeed != null && angularSpeed >= 2.0) rotationAt = now
        if (g < 0.45) freeFallAt = now
        // Se houve queda livre nos últimos 900 ms, aceito um impacto de 75% do limite normal.
        if (impactAt == null && (g >= impactG || (now - freeFallAt in 0..900 && g >= impactG * 0.75))) {
            impactAt = now
            peakG = g
            stillSince = null
            coveredImpact = near == true
            corroborated = now - freeFallAt in 0..900 || now - rotationAt in 0..1_000
        }
        val impact = impactAt ?: return false
        // Incluo proximidade recebida logo depois do impacto; descobrir o sensor não libera o candidato.
        if (now - impact <= 1_000 && near == true) coveredImpact = true
        // Rotação recente ou descida de pelo menos 0,8 m reforçam a análise, mas não iniciam um alerta sozinhas.
        if (now - impact <= 1_000 && (now - rotationAt in 0..1_000 ||
                (altitudeChange?.isFinite() == true && altitudeChange <= -0.8))) corroborated = true
        peakG = maxOf(peakG, g)
        // Descarto o candidato se ele não chegar ao repouso necessário dentro de 7 segundos.
        if (now - impact > 7_000) {
            impactAt = null
            stillSince = null
            return false
        }
        // ponytail: uso uma heurística experimental; a calibração exige dados reais rotulados por aparelho e posição.
        // Espero 400 ms após o impacto. Repouso aqui significa aceleração perto de 1 g e pouca rotação.
        // Se o movimento voltar, o else zera o início do repouso para exigir um novo período contínuo.
        if (now - impact >= 400 && abs(g - 1.0) < 0.18 && (angularSpeed == null || angularSpeed < 0.8)) {
            if (stillSince == null) stillSince = now
            // Uma batida isolada com sensor coberto não basta: exijo queda livre, rotação ou descida.
            // A queda livre continua disponível pelo acelerômetro quando não há giroscópio/barômetro.
            if (coveredImpact && !corroborated) return false
            val requiredStillness = if (coveredImpact) 3_000 else 2_000
            if (now - stillSince!! >= requiredStillness) {
                lastImpactG = peakG
                reset(now)
                return true
            }
        } else stillSince = null
        return false
    }
}

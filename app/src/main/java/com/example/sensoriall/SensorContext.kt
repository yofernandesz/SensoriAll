package com.example.sensoriall

/** Guardo aqui as leituras auxiliares de uma sessão, com o tempo monotônico em milissegundos. */
class SensorContext {
    private var rotationValue: Double? = null
    private var rotationAt = -1L
    private var proximityAt = -1L
    private var lightAt = -1L
    private var altitudeAt = -1L
    private val altitudes = ArrayDeque<Pair<Long, Double>>()
    private var altitudeDelta: Double? = null
    var near: Boolean? = null
        private set
    var lux: Double? = null
        private set
    var nightMode = false
        private set

    fun updateRotation(value: Double, now: Long) {
        // Não deixo uma amostra atrasada substituir uma mais recente; valor inválido vira null.
        if (now < 0 || now < rotationAt) return
        rotationAt = now
        rotationValue = value.takeIf { it.isFinite() && it >= 0 }
    }
    // Só uso rotação com até 1 segundo de idade para avaliar o movimento atual.
    fun rotation(now: Long): Double? = rotationValue?.takeIf { now - rotationAt in 0..1_000 }

    // Proximidade e luz avisam quando o valor muda; mantenho o último estado durante a sessão.
    fun updateProximity(distance: Double, maximum: Double, now: Long) {
        if (now < 0 || now < proximityAt) return
        proximityAt = now
        // "Perto" significa abaixo de 5 cm ou do alcance máximo do sensor, caso ele seja menor.
        near = if (distance.isFinite() && maximum.isFinite() && maximum > 0 && distance in 0.0..maximum)
            distance < minOf(5.0, maximum) else null
    }
    fun updateLight(value: Double, now: Long) {
        if (now < 0 || now < lightAt) return
        lightAt = now
        lux = value.takeIf { it.isFinite() && it >= 0 }
        // Uso limites diferentes para ligar (10 lux) e desligar (20 lux) o modo noturno.
        // Entre eles, mantenho o estado anterior para o brilho não ficar oscilando.
        nightMode = when {
            lux == null -> false
            value <= 10 -> true
            value >= 20 -> false
            else -> nightMode
        }
    }
    fun updateAltitude(meters: Double, now: Long) {
        if (now < 0 || now < altitudeAt) return
        altitudeAt = now
        if (!meters.isFinite()) {
            altitudes.clear()
            altitudeDelta = null
            return
        }
        while (altitudes.isNotEmpty() && now - altitudes.first().first > 3_000) altitudes.removeFirst()
        altitudes.addLast(now to meters)
        // Comparo a altitude atual com a mais antiga da janela de 3 segundos, com pelo menos 500 ms de intervalo.
        // O resultado negativo indica descida; uso essa variação curta, não uma altitude absoluta calibrada.
        altitudeDelta = if (now - altitudes.first().first >= 500) meters - altitudes.first().second else null
    }
    // Assim como a rotação, a variação de altitude deixa de servir como indício após 1 segundo.
    fun altitudeChange(now: Long): Double? = altitudeDelta?.takeIf { now - altitudeAt in 0..1_000 }
}

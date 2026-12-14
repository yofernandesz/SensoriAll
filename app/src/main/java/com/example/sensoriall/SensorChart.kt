package com.example.sensoriall

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import java.util.ArrayDeque
import java.util.Locale
import kotlin.math.abs

/** Mantenho só uma janela recente do gráfico; null representa falta de leitura, e não valor zero. */
internal class SensorHistory {
    data class Sample(val time: Long, val value: Double?)
    val samples = ArrayDeque<Sample>()
    fun add(time: Long, value: Double?) {
        samples.addLast(Sample(time, value?.takeIf { it.isFinite() }))
        // Com uma amostra a cada 250 ms, 121 pontos cobrem 30 segundos incluindo as duas pontas.
        while (samples.size > 121 || samples.first.time < time - 30_000) samples.removeFirst()
    }
    fun clear() = samples.clear()
    fun range(): Pair<Double, Double> {
        val values = samples.mapNotNull { it.value }
        val low = values.minOrNull() ?: 0.0
        val high = values.maxOrNull() ?: 1.0
        // Deixo uma margem na escala, inclusive quando todos os pontos têm o mesmo valor.
        // Isso também evita dividir por zero na hora de converter o valor em posição na tela.
        val margin = maxOf((high - low) * .1, abs(high) * .01, .01)
        return low - margin to high + margin
    }
}

/** Desenho o histórico diretamente no Canvas; quem recebe os sensores é a SensorsScreen. */
internal class SensorChart(context: Context, private val unit: String) : View(context) {
    val history = SensorHistory()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val density = resources.displayMetrics.density
    private val locale = Locale.forLanguageTag("pt-BR")
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val left = 0f
        val right = width.toFloat()
        val top = 24 * density
        val bottom = height - 24 * density
        val (low, high) = history.range()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = density
        paint.color = Color.rgb(44, 41, 58)
        for (i in 0..2) {
            val y = top + (bottom - top) * i / 2
            canvas.drawLine(left, y, right, y, paint)
        }
        paint.style = Paint.Style.FILL
        paint.textSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 10f, resources.displayMetrics)
        paint.color = Color.rgb(154, 150, 171)
        canvas.drawText(String.format(locale, "Máx. %.2f %s", high, unit), left, top - 7 * density, paint)
        val minimum = String.format(locale, "Mín. %.2f %s", low, unit)
        canvas.drawText(minimum, right - paint.measureText(minimum), top - 7 * density, paint)
        canvas.drawText("−30 s", left, height - 4 * density, paint)
        canvas.drawText("agora", right - paint.measureText("agora"), height - 4 * density, paint)
        val now = history.samples.lastOrNull()?.time ?: return
        val path = Path()
        var connected = false
        paint.color = Color.rgb(174, 143, 255)
        for (sample in history.samples) {
            val value = sample.value
            // Interrompo o traço quando falta uma leitura para não sugerir continuidade onde não há dados.
            if (value == null) { connected = false; continue }
            // O tempo vai da esquerda para a direita; valores maiores ficam mais acima no Canvas.
            val x = right * (1 - (now - sample.time) / 30_000f)
            val y = (bottom - (value - low) / (high - low) * (bottom - top)).toFloat()
            if (connected) path.lineTo(x, y) else { path.moveTo(x, y); canvas.drawCircle(x, y, 2 * density, paint) }
            connected = true
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2 * density
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        canvas.drawPath(path, paint)
    }
}

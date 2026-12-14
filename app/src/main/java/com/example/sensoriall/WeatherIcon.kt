package com.example.sensoriall

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.View

/** Desenho os ícones do clima como vetores; a descrição em texto continua sendo a informação principal. */
internal class WeatherIcon(context: Context, private val code: Int = 2) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        // Uso a mesma base de 80 × 80 no destaque da temperatura e nas linhas da previsão.
        val size = minOf(width, height).toFloat()
        canvas.save()
        canvas.translate((width - size) / 2, (height - size) / 2)
        canvas.scale(size / 80, size / 80)
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        paint.strokeWidth = 3f
        if (code in 0..2) {
            val x = if (code == 0) 40f else 28f
            val y = if (code == 0) 39f else 28f
            paint.style = Paint.Style.FILL
            paint.color = Color.argb(24, 247, 210, 146)
            canvas.drawCircle(x, y, 26f, paint)
            paint.color = Color.rgb(247, 210, 146)
            canvas.drawCircle(x, y, 13f, paint)
            repeat(8) {
                canvas.save()
                canvas.rotate(it * 45f, x, y)
                canvas.drawLine(x, y - 20, x, y - 24, paint)
                canvas.restore()
            }
        }
        if (code != 0) {
            paint.style = Paint.Style.FILL
            paint.color = Color.rgb(200, 195, 235)
            // Uma única silhueta evita sobrepor contornos nas partes arredondadas da nuvem.
            val cloud = Path().apply {
                moveTo(21f, 56f)
                cubicTo(4f, 56f, 4f, 33f, 22f, 33f)
                cubicTo(25f, 12f, 55f, 13f, 59f, 34f)
                cubicTo(77f, 31f, 83f, 56f, 62f, 56f)
                close()
            }
            canvas.drawPath(cloud, paint)
            paint.color = Color.rgb(158, 204, 240)
            when (code) {
                45, 48 -> {
                    canvas.drawLine(17f, 64f, 65f, 64f, paint)
                    canvas.drawLine(25f, 72f, 57f, 72f, paint)
                }
                71, 73, 75, 77, 85, 86 -> {
                    for (x in listOf(24f, 42f, 60f)) {
                        canvas.drawCircle(x, 65f, 2.5f, paint)
                        canvas.drawCircle(x - 4f, 74f, 2f, paint)
                    }
                }
                95, 96, 99 -> {
                    paint.color = Color.rgb(247, 210, 146)
                    canvas.drawPath(Path().apply {
                        moveTo(41f, 58f); lineTo(32f, 69f); lineTo(42f, 69f)
                        lineTo(37f, 79f); lineTo(54f, 64f); lineTo(44f, 64f); close()
                    }, paint)
                }
                51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82 -> {
                    for (x in listOf(24f, 42f, 60f)) canvas.drawLine(x, 64f, x - 4f, 73f, paint)
                }
            }
        }
        canvas.restore()
    }
}

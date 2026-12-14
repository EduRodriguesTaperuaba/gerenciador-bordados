package com.eduardo.arquivos

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable

/**
 * Ícones desenhados em código, com traço fino e cantos arredondados.
 * Substituem os emojis e símbolos de texto da tela, que mudavam de aparência
 * de um aparelho para outro. Cada ícone é desenhado numa grade de 24 x 24
 * e depois escalado para o tamanho pedido.
 */
object Icons {

    /** Desenha o ícone [name] em [px] pixels, na cor [color]. */
    fun bitmap(name: String, px: Int, color: Int): Bitmap {
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val s = px / 24f
        c.scale(s, s)

        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = 2f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.FILL
        }

        when (name) {
            "home" -> {
                // Telhado e corpo da casa
                c.drawPath(poly(false, 3f, 11f, 12f, 3f, 21f, 11f), stroke)
                c.drawPath(poly(false, 5f, 10f, 5f, 20f, 10f, 20f, 10f, 14f, 14f, 14f, 14f, 20f, 19f, 20f, 19f, 10f), stroke)
            }
            "search" -> {
                c.drawCircle(10.5f, 10.5f, 6.5f, stroke)
                c.drawLine(15.5f, 15.5f, 21f, 21f, stroke)
            }
            "check" -> {
                c.drawCircle(12f, 12f, 9f, stroke)
                c.drawPath(poly(false, 8f, 12.5f, 11f, 15.5f, 16f, 9.5f), stroke)
            }
            "sort" -> {
                c.drawPath(poly(false, 8f, 4f, 8f, 20f), stroke)
                c.drawPath(poly(false, 4f, 16f, 8f, 20f, 12f, 16f), stroke)
                c.drawPath(poly(false, 16f, 20f, 16f, 4f), stroke)
                c.drawPath(poly(false, 12f, 8f, 16f, 4f, 20f, 8f), stroke)
            }
            "grid" -> {
                c.drawRoundRect(RectF(3f, 3f, 10f, 10f), 2f, 2f, stroke)
                c.drawRoundRect(RectF(14f, 3f, 21f, 10f), 2f, 2f, stroke)
                c.drawRoundRect(RectF(3f, 14f, 10f, 21f), 2f, 2f, stroke)
                c.drawRoundRect(RectF(14f, 14f, 21f, 21f), 2f, 2f, stroke)
            }
            "more" -> {
                c.drawCircle(5f, 12f, 1.8f, fill)
                c.drawCircle(12f, 12f, 1.8f, fill)
                c.drawCircle(19f, 12f, 1.8f, fill)
            }
            "up" -> {
                c.drawPath(poly(false, 12f, 20f, 12f, 4f), stroke)
                c.drawPath(poly(false, 5f, 11f, 12f, 4f, 19f, 11f), stroke)
            }
            "close" -> {
                c.drawPath(poly(false, 6f, 6f, 18f, 18f), stroke)
                c.drawPath(poly(false, 18f, 6f, 6f, 18f), stroke)
            }
            "tick" -> c.drawPath(poly(false, 5f, 12.5f, 10f, 17f, 19f, 7f), stroke)
            "folder" -> c.drawPath(folderPath(), fill)
        }
        return bmp
    }

    /** Mesmo ícone como drawable pronto para ImageView, Button ou barra. */
    fun drawable(context: Context, name: String, px: Int, color: Int): BitmapDrawable =
        BitmapDrawable(context.resources, bitmap(name, px, color)).apply { setBounds(0, 0, px, px) }

    /** Linha ligando os pontos (x, y) em sequência; [close] fecha o contorno. */
    private fun poly(close: Boolean, vararg xy: Float): Path {
        val p = Path()
        var i = 0
        while (i < xy.size) {
            if (i == 0) p.moveTo(xy[0], xy[1]) else p.lineTo(xy[i], xy[i + 1])
            i += 2
        }
        if (close) p.close()
        return p
    }

    /** Contorno de pasta com cantos suaves. */
    private fun folderPath(): Path = Path().apply {
        moveTo(3f, 6f)
        quadTo(3f, 4f, 5f, 4f)
        lineTo(9.5f, 4f)
        lineTo(11.5f, 6.5f)
        lineTo(19f, 6.5f)
        quadTo(21f, 6.5f, 21f, 8.5f)
        lineTo(21f, 18f)
        quadTo(21f, 20f, 19f, 20f)
        lineTo(5f, 20f)
        quadTo(3f, 20f, 3f, 18f)
        close()
    }
}

package com.eduardo.arquivos

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import java.io.File
import java.io.FileOutputStream
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/**
 * Gera a ficha de produção de um bordado DST em PDF no formato A4.
 *
 * Usa apenas recursos do próprio Android (PdfDocument), sem bibliotecas externas.
 * A ficha tem: nome do arquivo, miniatura grande, dados do bordado e um espaço
 * para observações.
 */
object DstSheet {

    // Tamanho A4 em pontos (1 ponto = 1/72 de polegada).
    private const val PAGE_W = 595
    private const val PAGE_H = 842

    // Margem lateral, em pontos.
    private const val MARGIN = 40f

    /**
     * Escreve a ficha em [out].
     * Devolve null se deu certo, ou a mensagem de erro se algo falhou.
     */
    fun write(design: DstDesign, fileName: String, out: File): String? {
        val doc = PdfDocument()
        return try {
            val info = PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, 1).create()
            val page = doc.startPage(info)
            draw(page.canvas, design, fileName)
            doc.finishPage(page)
            FileOutputStream(out).use { doc.writeTo(it) }
            null
        } catch (e: Exception) {
            e.message ?: "Erro ao gerar a ficha."
        } finally {
            // Libera o documento, com ou sem erro.
            doc.close()
        }
    }

    /** Desenha a ficha inteira em uma página. */
    private fun draw(canvas: Canvas, design: DstDesign, fileName: String) {
        val s = design.summary
        val pt = Locale("pt", "BR")

        // Cores e pincéis usados no desenho.
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(43, 43, 43) }
        val muted = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(102, 102, 102) }
        val line = Paint().apply {
            color = Color.rgb(190, 190, 190)
            strokeWidth = 1f
            style = Paint.Style.STROKE
        }

        // 1) Cabeçalho: nome do arquivo e o tipo da ficha.
        ink.textSize = 22f
        ink.isFakeBoldText = true
        canvas.drawText(fileName, MARGIN, 60f, ink)
        muted.textSize = 11f
        canvas.drawText("Ficha de bordado DST", MARGIN, 78f, muted)

        // 2) Miniatura grande, centralizada, com uma moldura fina.
        val thumbSide = 380f
        val left = (PAGE_W - thumbSide) / 2f
        val top = 100f
        val frame = RectF(left, top, left + thumbSide, top + thumbSide)
        val bitmap: Bitmap = DstRenderer.render(design, 760)
        canvas.drawBitmap(bitmap, null, frame, null)
        canvas.drawRect(frame, line)

        // 3) Dados do bordado, uma linha por informação, com um separador entre elas.
        val rows = listOf(
            "Pontos de costura" to s.stitches.toString(),
            "Saltos" to s.jumps.toString(),
            "Trocas de cor" to s.colorChanges.toString(),
            "Largura" to String.format(pt, "%.1f mm", s.widthMm),
            "Altura" to String.format(pt, "%.1f mm", s.heightMm)
        )
        var y = top + thumbSide + 40f
        for ((label, value) in rows) {
            muted.textSize = 14f
            muted.isFakeBoldText = false
            canvas.drawText(label, MARGIN, y, muted)
            ink.textSize = 14f
            ink.isFakeBoldText = true
            canvas.drawText(value, MARGIN + 180f, y, ink)
            canvas.drawLine(MARGIN, y + 10f, PAGE_W - MARGIN, y + 10f, line)
            y += 30f
        }

        // 4) Caixa de observações, em branco para escrever à mão.
        val notesTop = y + 20f
        muted.textSize = 12f
        muted.isFakeBoldText = true
        canvas.drawText("Observações", MARGIN, notesTop, muted)
        canvas.drawRect(RectF(MARGIN, notesTop + 10f, PAGE_W - MARGIN, notesTop + 130f), line)

        // 5) Rodapé: data e hora da impressão.
        val stamp = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, pt).format(Date())
        muted.textSize = 9f
        muted.isFakeBoldText = false
        canvas.drawText("Impresso em $stamp", MARGIN, PAGE_H - 30f, muted)
    }
}

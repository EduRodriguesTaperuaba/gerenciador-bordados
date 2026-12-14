package com.eduardo.arquivos

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

/**
 * Gera a galeria de uma pasta em PDF A4, em retrato ou paisagem.
 *
 * Retrato: 3 colunas x 5 linhas = 15 itens por página.
 * Paisagem: 5 colunas x 4 linhas = 20 itens por página.
 * Cada cartão mostra a miniatura (DST) ou um bloco com o tipo, o nome e os dados.
 * Continua em novas páginas quando não cabe em uma. Usa só recursos do Android.
 */
object DstList {

    /**
     * Medidas de uma orientação. A altura das células é calculada para que
     * o número de linhas caiba na página, e a miniatura usa o espaço que sobra.
     */
    private class Layout(val pageW: Int, val pageH: Int, val cols: Int, val rows: Int) {
        val margin = 40f
        val gap = 12f
        val firstTop = 115f                              // onde a grade começa na primeira página
        val laterTop = 60f                               // onde começa nas páginas seguintes
        val bottom = pageH - 40f                         // limite inferior do conteúdo
        val cellW = (pageW - 2 * margin - (cols - 1) * gap) / cols
        val cellH = (bottom - firstTop) / rows           // altura de cada linha de cartões
        val textH = 36f                                  // espaço para nome e dados embaixo da miniatura
        val thumbMax = minOf(cellW, cellH - textH)       // lado da miniatura
        val perPage = cols * rows
    }

    // A4 em pontos (1 ponto = 1/72 de polegada).
    private val PORTRAIT = Layout(pageW = 595, pageH = 842, cols = 3, rows = 5)   // 15 por página
    private val LANDSCAPE = Layout(pageW = 842, pageH = 595, cols = 5, rows = 4)  // 20 por página

    /**
     * Escreve a galeria em [out], em paisagem se [landscape] for true.
     * Devolve null se deu certo, ou a mensagem de erro se algo falhou.
     */
    fun write(files: List<File>, folderName: String, folderPath: String, out: File, landscape: Boolean = false): String? {
        val pt = Locale("pt", "BR")
        val lay = if (landscape) LANDSCAPE else PORTRAIT

        // Primeira passada: lê só o resumo de cada DST, que é leve.
        // As miniaturas são geradas depois, uma a uma, para não guardar tudo na memória.
        val summaries = files.map { summaryOrNull(it) }

        val doc = PdfDocument()
        return try {
            // Pincéis: texto principal, texto secundário, linhas e fundo dos blocos.
            val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(43, 43, 43) }
            val muted = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(102, 102, 102) }
            val line = Paint().apply {
                color = Color.rgb(210, 210, 210)
                strokeWidth = 0.8f
                style = Paint.Style.STROKE
            }
            val placeholder = Paint().apply { color = Color.rgb(240, 240, 237) }

            // Primeira página: título, caminho e contagem. A grade começa abaixo do cabeçalho.
            var pageNumber = 1
            var page = doc.startPage(PdfDocument.PageInfo.Builder(lay.pageW, lay.pageH, pageNumber).create())
            var canvas = page.canvas
            drawHeader(canvas, lay, folderName, folderPath, files, summaries, ink, muted)

            var pageTop = lay.firstTop
            var rowInPage = 0
            var rowY = pageTop
            for ((i, file) in files.withIndex()) {
                val col = i % lay.cols

                // Ao começar uma nova linha de cartões: se a página já tem todas as linhas, abre outra.
                if (col == 0 && i > 0) {
                    rowInPage++
                    if (rowInPage == lay.rows) {
                        drawFooter(canvas, lay, pageNumber, muted)
                        doc.finishPage(page)
                        pageNumber++
                        page = doc.startPage(PdfDocument.PageInfo.Builder(lay.pageW, lay.pageH, pageNumber).create())
                        canvas = page.canvas
                        pageTop = lay.laterTop
                        rowInPage = 0
                    }
                    rowY = pageTop + rowInPage * lay.cellH
                }

                val x = lay.margin + col * (lay.cellW + lay.gap)
                drawCell(canvas, lay, file, summaries[i], x, rowY, ink, muted, line, placeholder, pt)
            }
            drawFooter(canvas, lay, pageNumber, muted)
            doc.finishPage(page)
            FileOutputStream(out).use { doc.writeTo(it) }
            null
        } catch (e: Exception) {
            e.message ?: "Erro ao gerar a galeria."
        } finally {
            // Libera o documento, com ou sem erro.
            doc.close()
        }
    }

    /** Resumo do DST (pontos, medidas), ou null para pastas e outros arquivos. */
    private fun summaryOrNull(file: File): DstSummary? {
        if (file.isDirectory || !file.name.endsWith(".dst", ignoreCase = true)) return null
        return try {
            DstReader.read(file)?.summary
        } catch (e: Exception) {
            null
        }
    }

    /** Título, caminho e contagem no topo da primeira página. */
    private fun drawHeader(
        canvas: Canvas,
        lay: Layout,
        folderName: String,
        folderPath: String,
        files: List<File>,
        summaries: List<DstSummary?>,
        ink: Paint,
        muted: Paint
    ) {
        val width = lay.pageW - 2 * lay.margin

        ink.textSize = 18f
        ink.isFakeBoldText = true
        canvas.drawText(fitText(ink, folderName, width), lay.margin, 50f, ink)

        muted.textSize = 10f
        muted.isFakeBoldText = false
        canvas.drawText(fitText(muted, folderPath, width), lay.margin, 68f, muted)

        val dstCount = summaries.count { it != null }
        muted.textSize = 10f
        canvas.drawText("${files.size} itens · $dstCount arquivos DST", lay.margin, 84f, muted)
    }

    /**
     * Desenha um cartão: miniatura (ou bloco com o tipo), nome e linha de dados.
     * [x] e [y] são o canto superior esquerdo do cartão.
     */
    private fun drawCell(
        canvas: Canvas,
        lay: Layout,
        file: File,
        summary: DstSummary?,
        x: Float,
        y: Float,
        ink: Paint,
        muted: Paint,
        line: Paint,
        placeholder: Paint,
        pt: Locale
    ) {
        // Área da miniatura: quadrado centralizado no cartão.
        val side = lay.thumbMax
        val thumbLeft = x + (lay.cellW - side) / 2f
        val frame = RectF(thumbLeft, y, thumbLeft + side, y + side)

        if (summary != null) {
            // DST: gera a miniatura agora e libera logo depois.
            val design = try { DstReader.read(file) } catch (e: Exception) { null }
            if (design != null) {
                val bitmap: Bitmap = DstRenderer.render(design, 300)
                canvas.drawBitmap(bitmap, null, frame, null)
                bitmap.recycle()
            }
            canvas.drawRect(frame, line)
        } else {
            // Pasta ou outro arquivo: bloco de cor com o tipo escrito no meio.
            canvas.drawRect(frame, placeholder)
            muted.textSize = 11f
            muted.isFakeBoldText = true
            muted.textAlign = Paint.Align.CENTER
            val label = if (file.isDirectory) "PASTA" else (file.extension.uppercase().ifEmpty { "ARQUIVO" })
            canvas.drawText(label, frame.centerX(), frame.centerY() + 4f, muted)
            muted.textAlign = Paint.Align.LEFT
            muted.isFakeBoldText = false
        }

        // Nome do arquivo, cortado se for longo.
        ink.textSize = 9f
        ink.isFakeBoldText = true
        canvas.drawText(fitText(ink, file.name, lay.cellW), x, y + side + 14f, ink)

        // Dados: pontos e medidas para DST; tamanho para os demais; "Pasta" para pastas.
        muted.textSize = 8f
        muted.isFakeBoldText = false
        val detail = when {
            summary != null -> String.format(
                pt, "%,d pontos · %.0f × %.0f mm", summary.stitches, summary.widthMm, summary.heightMm
            )
            file.isDirectory -> "Pasta"
            else -> sizeText(file.length(), pt)
        }
        canvas.drawText(fitText(muted, detail, lay.cellW), x, y + side + 27f, muted)
    }

    /** Número da página, no canto inferior direito. */
    private fun drawFooter(canvas: Canvas, lay: Layout, pageNumber: Int, muted: Paint) {
        muted.textSize = 9f
        muted.textAlign = Paint.Align.RIGHT
        canvas.drawText("Página $pageNumber", lay.pageW - lay.margin, lay.pageH - 25f, muted)
        muted.textAlign = Paint.Align.LEFT
    }

    /** Tamanho em KB ou MB, no formato do Brasil. */
    private fun sizeText(bytes: Long, pt: Locale): String =
        if (bytes >= 1048576) String.format(pt, "%.1f MB", bytes / 1048576.0)
        else String.format(pt, "%.0f KB", bytes / 1024.0)

    /** Corta o texto com "…" se ele não couber na largura dada. */
    private fun fitText(paint: Paint, text: String, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        var shown = text
        while (shown.isNotEmpty() && paint.measureText(shown + "…") > maxWidth) {
            shown = shown.dropLast(1)
        }
        return shown + "…"
    }
}

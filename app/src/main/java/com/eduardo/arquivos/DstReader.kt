package com.eduardo.arquivos

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import java.io.File
import java.util.Locale

/** Resumo de um desenho DST (sem o trajeto dos pontos, para ocupar pouca memória). */
class DstSummary(
    val name: String,
    val headerStitches: Int,   // valor "ST:" do cabeçalho (-1 se não existir)
    val stitches: Int,         // pontos de costura contados no arquivo
    val jumps: Int,
    val colorChanges: Int,
    val widthMm: Double,
    val heightMm: Double
) {
    private val br = Locale("pt", "BR")

    /** Linha curta para a lista de arquivos. */
    fun shortText(): String =
        String.format(br, "%,d pontos · %.1f × %.1f mm · %d trocas", stitches, widthMm, heightMm, colorChanges)

    /** Texto completo para a tela de detalhes. */
    fun detailText(): String {
        val sb = StringBuilder()
        sb.append(String.format(br, "Pontos: %,d\n", stitches))
        sb.append(String.format(br, "Trocas de cor: %d\n", colorChanges))
        sb.append(String.format(br, "Tamanho: %.1f × %.1f mm\n", widthMm, heightMm))
        sb.append(String.format(br, "Saltos: %,d\n", jumps))
        if (headerStitches >= 0) {
            sb.append(String.format(br, "Contagem no cabeçalho (ST): %,d\n", headerStitches))
        }
        if (name.isNotEmpty()) sb.append("Nome interno: ").append(name)
        return sb.toString().trimEnd()
    }
}

/** Desenho completo: resumo + trajeto (x, y em décimos de milímetro). */
class DstDesign(
    val summary: DstSummary,
    val xs: IntArray,
    val ys: IntArray,
    val kinds: ByteArray,
    val count: Int,
    val minX: Int,
    val maxX: Int,
    val minY: Int,
    val maxY: Int
)

object DstReader {
    const val KIND_STITCH: Byte = 0
    const val KIND_JUMP: Byte = 1
    const val KIND_COLOR: Byte = 2

    private const val HEADER_SIZE = 512
    private const val MAX_FILE_BYTES = 20L * 1024 * 1024

    /** Lê um arquivo DST. Devolve null se o arquivo for inválido ou grande demais. */
    fun read(file: File): DstDesign? {
        if (!file.isFile || file.length() > MAX_FILE_BYTES) return null
        val bytes = file.readBytes()
        if (bytes.size < HEADER_SIZE + 3) return null

        // Cabeçalho: campos "XX:valor" separados por \r
        var name = ""
        var headerStitches = -1
        val header = String(bytes, 0, HEADER_SIZE, Charsets.ISO_8859_1)
        for (line in header.split('\r', '\n')) {
            if (line.length < 3 || line[2] != ':') continue
            val value = line.substring(3).trim { it <= ' ' }
            when (line.substring(0, 2)) {
                "LA" -> name = value
                "ST" -> headerStitches = value.toIntOrNull() ?: -1
            }
        }

        // Dados: registros de 3 bytes
        val capacity = (bytes.size - HEADER_SIZE) / 3
        val xs = IntArray(capacity)
        val ys = IntArray(capacity)
        val kinds = ByteArray(capacity)
        var count = 0
        var x = 0
        var y = 0
        var minX = Int.MAX_VALUE
        var maxX = Int.MIN_VALUE
        var minY = Int.MAX_VALUE
        var maxY = Int.MIN_VALUE
        var stitches = 0
        var jumps = 0
        var colors = 0

        var i = HEADER_SIZE
        while (i + 2 < bytes.size) {
            val b0 = bytes[i].toInt() and 0xFF
            val b1 = bytes[i + 1].toInt() and 0xFF
            val b2 = bytes[i + 2].toInt() and 0xFF
            i += 3

            if ((b2 and 0xF3) == 0xF3) break // fim do desenho

            x += decodeDx(b0, b1, b2)
            y += decodeDy(b0, b1, b2)

            val kind: Byte = when {
                (b2 and 0xC3) == 0xC3 -> KIND_COLOR
                (b2 and 0x83) == 0x83 || (b2 and 0x43) == 0x43 -> KIND_JUMP
                else -> KIND_STITCH
            }
            when (kind) {
                KIND_COLOR -> colors++
                KIND_JUMP -> jumps++
                else -> stitches++
            }

            xs[count] = x
            ys[count] = y
            kinds[count] = kind
            count++

            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
        }

        if (count == 0) return null

        val summary = DstSummary(
            name = name,
            headerStitches = headerStitches,
            stitches = stitches,
            jumps = jumps,
            colorChanges = colors,
            widthMm = (maxX - minX) / 10.0,
            heightMm = (maxY - minY) / 10.0
        )
        return DstDesign(summary, xs, ys, kinds, count, minX, maxX, minY, maxY)
    }

    private fun has(value: Int, mask: Int): Boolean = (value and mask) != 0

    private fun decodeDx(b0: Int, b1: Int, b2: Int): Int {
        var d = 0
        if (has(b0, 0x01)) d += 1
        if (has(b0, 0x02)) d -= 1
        if (has(b0, 0x04)) d += 9
        if (has(b0, 0x08)) d -= 9
        if (has(b1, 0x01)) d += 3
        if (has(b1, 0x02)) d -= 3
        if (has(b1, 0x04)) d += 27
        if (has(b1, 0x08)) d -= 27
        if (has(b2, 0x04)) d += 81
        if (has(b2, 0x08)) d -= 81
        return d
    }

    private fun decodeDy(b0: Int, b1: Int, b2: Int): Int {
        var d = 0
        if (has(b0, 0x80)) d += 1
        if (has(b0, 0x40)) d -= 1
        if (has(b0, 0x20)) d += 9
        if (has(b0, 0x10)) d -= 9
        if (has(b1, 0x80)) d += 3
        if (has(b1, 0x40)) d -= 3
        if (has(b1, 0x20)) d += 27
        if (has(b1, 0x10)) d -= 27
        if (has(b2, 0x20)) d += 81
        if (has(b2, 0x10)) d -= 81
        return d
    }
}

/** Desenha o trajeto dos pontos numa imagem quadrada. */
object DstRenderer {
    // O DST não guarda as cores reais dos fios; usamos uma paleta para distinguir as trocas.
    private val palette = intArrayOf(
        0xFF1565C0.toInt(), 0xFFC62828.toInt(), 0xFF2E7D32.toInt(), 0xFFEF6C00.toInt(),
        0xFF6A1B9A.toInt(), 0xFF00838F.toInt(), 0xFF4E342E.toInt(), 0xFFAD1457.toInt()
    )

    fun render(design: DstDesign, size: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)

        val w = maxOf(design.maxX - design.minX, 1)
        val h = maxOf(design.maxY - design.minY, 1)
        val margin = size * 0.06f
        val area = size - 2 * margin
        val scale = area / maxOf(w, h).toFloat()
        val offX = margin + (area - w * scale) / 2f
        val offY = margin + (area - h * scale) / 2f

        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = if (size >= 400) 1.5f else 1f
        paint.color = palette[0]

        val buffer = FloatArray(design.count * 4)
        var used = 0
        var colorIndex = 0
        var prevX = offX + (0 - design.minX) * scale
        var prevY = offY + (design.maxY - 0) * scale

        for (i in 0 until design.count) {
            // No DST o eixo Y cresce para cima; na tela, para baixo.
            val px = offX + (design.xs[i] - design.minX) * scale
            val py = offY + (design.maxY - design.ys[i]) * scale
            when (design.kinds[i]) {
                DstReader.KIND_COLOR -> {
                    if (used > 0) {
                        canvas.drawLines(buffer, 0, used, paint)
                        used = 0
                    }
                    colorIndex++
                    paint.color = palette[colorIndex % palette.size]
                }
                DstReader.KIND_STITCH -> {
                    buffer[used++] = prevX
                    buffer[used++] = prevY
                    buffer[used++] = px
                    buffer[used++] = py
                }
                else -> { /* salto: só move a agulha, não desenha */ }
            }
            prevX = px
            prevY = py
        }
        if (used > 0) canvas.drawLines(buffer, 0, used, paint)
        return bitmap
    }
}

package com.eduardo.arquivos

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.graphics.Canvas
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.provider.Settings
import android.text.InputType
import android.text.TextUtils
import android.text.format.Formatter
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.AdapterView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Versão 4: navegação, miniatura e detalhes de DST, seleção em lote, lixeira,
 * favoritos, busca, ordenação, filtro, visualização em lista ou grade e modo escuro.
 * Sem bibliotecas externas, para compilar leve no AndroidIDE.
 */
class MainActivity : Activity() {

    // Resultado da leitura de um DST para a lista (bitmap null = não foi possível ler)
    private class Thumb(val bitmap: Bitmap?, val summary: DstSummary?)

    // Constantes de ordenação, filtro, visualização e cores dos botões.
    companion object {
        // Modos de ordenação (guardados em SharedPreferences como número).
        private const val ORDER_NAME = 0
        private const val ORDER_DATE = 1
        private const val ORDER_SIZE = 2
        private const val ORDER_TYPE = 3

        // Modos de filtro: tudo, só pastas ou só arquivos DST.
        private const val FILTER_ALL = 0
        private const val FILTER_FOLDERS = 1
        private const val FILTER_DST = 2

        // Modos de visualização: lista ou grade.
        private const val VIEW_LIST = 0
        private const val VIEW_GRID = 1
        // Tamanhos das miniaturas na grade: pequena, média e grande (em dp).
        private val GRID_SIZES = intArrayOf(96, 128, 160)

        // Cores pastel dos botões
        private const val PILL_PRIMARY = 0xFF9A6418.toInt()
        private const val PILL_SECOND = 0xFFE4E4E0.toInt()
        private const val PILL_OK = 0xFF2F6B4F.toInt()
        private const val PILL_CANCEL = 0xFFEDEDEA.toInt()
        private const val PILL_DANGER = 0xFFA33A32.toInt()
    }

    // Referências às telas criadas em onCreate. Ficam "lateinit" porque são preenchidas lá.
    private lateinit var rootLayout: LinearLayout
    private lateinit var pathView: TextView
    private lateinit var folderNameView: TextView
    private lateinit var btnUp: Button
    private lateinit var bottomBar: LinearLayout
    private lateinit var messageView: TextView
    private lateinit var grantButton: Button
    private lateinit var selectionBar: HorizontalScrollView
    private lateinit var selectionLabel: TextView
    private lateinit var btnCopy: Button
    private lateinit var btnMove: Button
    private lateinit var btnDelete: Button
    private lateinit var btnRename: Button
    private lateinit var btnRestore: Button
    private lateinit var btnCompare: Button
    private lateinit var btnBatchRename: Button
    private lateinit var btnMore: Button
    private lateinit var btnShare: Button
    private lateinit var btnCancelSel: Button
    private lateinit var listView: ListView
    private lateinit var gridView: GridView

    // Preferências salvas no celular (ordem, filtro, visão, tema, favoritos, etiquetas).
    private val prefs by lazy { getSharedPreferences("config", MODE_PRIVATE) }

    // Valores lidos das preferências. São relidos a cada uso, então sempre refletem o último ajuste.
    private val orderMode: Int get() = prefs.getInt("ordem", ORDER_NAME)
    private val filterMode: Int get() = prefs.getInt("filtro", FILTER_ALL)
    private val viewMode: Int get() = prefs.getInt("visao", VIEW_LIST)
    private val gridSize: Int get() = prefs.getInt("tamanhoGrade", 1).coerceIn(0, GRID_SIZES.size - 1)
    private val darkMode: Boolean get() = prefs.getBoolean("escuro", systemDark())

    /** Sem escolha salva, o app segue o modo escuro do sistema. */
    private fun systemDark(): Boolean =
        (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES

    // null = tela inicial (armazenamentos e favoritos)
    private var current: File? = null
    private var entries: List<File> = emptyList()
    private var roots: List<File> = emptyList()

    // Itens marcados. No modo seleção, cada toque marca ou desmarca um item
    private val selected = LinkedHashSet<File>()
    private var selectMode = false

    // Itens copiados ou recortados, esperando a colagem em outra pasta

    // Busca: searchQuery != null enquanto a busca está ativa
    private var searchQuery: String? = null
    private var searchResults: List<File>? = null
    private var searchToken = 0

    // Cache lido uma vez por atualização da lista (evita ler as preferências em cada linha)
    private var trashIndex: Map<String, String> = emptyMap()

    // Cache de miniaturas (guarda até 80) e controle de miniaturas em geração.
    private val thumbCache = LruCache<String, Thumb>(80)
    /** Ícones de pasta já desenhados, por tamanho em dp. Limpo ao trocar de tema. */
    private val folderIcons = HashMap<Int, android.graphics.Bitmap>()
    private val pending = HashSet<String>()
    // Dois threads para trabalho pesado, sem travar a tela.
    private val executor = Executors.newFixedThreadPool(2)
    private val mainHandler = Handler(Looper.getMainLooper())

    // Toque simples: abre a pasta, ou seleciona o item se a seleção estiver ligada.
    private val onEntryClick = AdapterView.OnItemClickListener { _, _, position, _ ->
        onEntryTap(position)
    }
    // Toque longo: liga a seleção e marca o item (ou remove favorito, na tela inicial).
    private val onEntryLong = AdapterView.OnItemLongClickListener { _, _, position, _ ->
        onEntryHold(position)
        true
    }

    /** Posições do adaptador que são cabeçalhos ("PASTAS", "ARQUIVOS"), não arquivos. */
    private var headerRows: Map<Int, String> = emptyMap()

    /** Índice em [entries] correspondente a uma posição do adaptador (cabeçalhos deslocam tudo). */
    private fun entryIndex(position: Int): Int = position - headerRows.keys.count { it < position }

    /** Arquivo da posição tocada, ou null se for um cabeçalho. */
    private fun entryAt(position: Int): File? =
        if (headerRows.containsKey(position)) null else entries.getOrNull(entryIndex(position))

    /**
     * Adaptador que desenha cada linha da lista ou célula da grade.
     * Cada item tem: miniatura (filho 0) e textos (filho 1, com título e detalhe).
     */
    private val fileAdapter = object : BaseAdapter() {
        // Total de linhas: arquivos mais os cabeçalhos.
        override fun getCount(): Int = entries.size + headerRows.size
        override fun getItem(position: Int): Any? = entryAt(position)
        override fun getViewTypeCount(): Int = 2
        // Cabeçalho e arquivo usam tipos de view diferentes, para não reaproveitar um no lugar do outro.
        override fun getItemViewType(position: Int): Int = if (headerRows.containsKey(position)) 1 else 0
        override fun getItemId(position: Int): Long = position.toLong()

        /** Preenche uma linha (ou célula) com os dados do arquivo na posição indicada. */
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            headerRows[position]?.let { return headerView(it, convertView) }
            val file = entryAt(position) ?: return View(this@MainActivity)
            val grid = viewMode == VIEW_GRID
            val item = if (convertView is LinearLayout && convertView.tag == grid) {
                convertView
            } else {
                newItemView(grid)
            }
            val thumb = item.getChildAt(0) as ImageView
            val texts = item.getChildAt(1) as LinearLayout
            val title = texts.getChildAt(0) as TextView
            val detail = texts.getChildAt(1) as TextView

            val size = if (file.isDirectory) (if (grid) 56 else 48) else if (grid) gridThumbDp() else 80
            thumb.layoutParams = if (grid) {
                LinearLayout.LayoutParams(dp(size), dp(size)).apply { bottomMargin = dp(4) }
            } else {
                LinearLayout.LayoutParams(dp(size), dp(size)).apply { rightMargin = dp(12) }
            }
            thumb.setImageBitmap(null)
            thumb.visibility = View.GONE
            thumb.background = if (file.isDirectory) null else thumbFrame()
            val pad = if (file.isDirectory) 0 else dp(4)
            thumb.setPadding(pad, pad, pad, pad)
            if (file.isDirectory) {
                thumb.visibility = View.VISIBLE
                thumb.setImageBitmap(folderIcon(size))
            }

            title.setTextColor(textColor())
            detail.setTextColor(subColor())
            item.background = cardBg(selected.contains(file))

            val dir = current
            val query = searchQuery
            if (dir == null) {
                title.text = if (roots.contains(file)) rootLabel(file) else "★ " + file.name
                detail.text = file.absolutePath
            } else if (query != null) {
                title.text = file.name
                detail.text = file.parentFile?.absolutePath ?: ""
            } else if (file.isDirectory) {
                title.text = file.name
                detail.text = formatDate(file)
            } else {
                title.text = file.name
                var info = Formatter.formatFileSize(this@MainActivity, file.length()) +
                    "  ·  " + formatDate(file)
                if (dir == Trash.dir) {
                    info = "Origem: " + (trashIndex[file.name] ?: "desconhecida")
                }
                if (isDst(file)) {
                    thumb.visibility = View.VISIBLE
                    val key = cacheKey(file)
                    val cached = thumbCache.get(key)
                    if (cached == null) {
                        requestThumb(file, key)
                    } else {
                        cached.bitmap?.let { thumb.setImageBitmap(it) }
                        cached.summary?.let { info = it.shortText() + "\n" + info }
                    }
                }
                detail.text = info
            }
            return item
        }
    }

    /** Monta a tela, carrega as preferências e pede acesso aos arquivos se necessário. */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Layout principal: tudo fica em uma coluna, de cima para baixo.
        rootLayout = LinearLayout(this)
        rootLayout.orientation = LinearLayout.VERTICAL
        rootLayout.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            }
            insets
        }

        // Barra do topo: botão "↑ Subir", nome da pasta em destaque e o caminho em letra pequena.
        pathView = TextView(this)
        pathView.textSize = 12f
        pathView.setPadding(0, 0, dp(8), 0)
        folderNameView = TextView(this)
        folderNameView.textSize = 20f
        folderNameView.setTypeface(null, android.graphics.Typeface.BOLD)
        btnUp = Button(this)
        btnUp.text = "Subir"
        btnUp.setOnClickListener { goUp() }


        val pathBar = LinearLayout(this)
        pathBar.orientation = LinearLayout.HORIZONTAL
        pathBar.gravity = Gravity.CENTER_VERTICAL
        pathBar.setPadding(dp(12), dp(10), dp(12), dp(10))
        pathBar.elevation = dp(2).toFloat()
        pathBar.addView(btnUp)
        val titleColumn = LinearLayout(this)
        titleColumn.orientation = LinearLayout.VERTICAL
        titleColumn.setPadding(dp(8), 0, 0, 0)
        titleColumn.addView(folderNameView)
        titleColumn.addView(pathView)
        pathBar.addView(titleColumn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        messageView = TextView(this)
        messageView.textSize = 15f
        messageView.setPadding(dp(16), dp(16), dp(16), dp(16))
        messageView.visibility = View.GONE

        grantButton = Button(this)
        grantButton.text = "Conceder acesso aos arquivos"
        grantButton.visibility = View.GONE
        grantButton.setOnClickListener { requestAccess() }


        // Barra de seleção (aparece com itens marcados)
        selectionLabel = TextView(this)
        selectionLabel.textSize = 14f
        selectionLabel.setPadding(dp(12), 0, dp(8), 0)
        btnCopy = Button(this)
        btnCopy.text = "Copiar"
        btnCopy.setOnClickListener { askDestination(takeSelection(), moving = false) }
        btnMove = Button(this)
        btnMove.text = "Mover"
        btnMove.setOnClickListener { askDestination(takeSelection(), moving = true) }
        btnDelete = Button(this)
        btnDelete.text = "Excluir"
        btnDelete.setOnClickListener { deleteSelection() }
        btnRename = Button(this)
        btnRename.text = "Renomear"
        btnRename.setOnClickListener {
            val file = takeSelection().firstOrNull()
            if (file != null) askRename(file)
        }
        btnRestore = Button(this)
        btnRestore.text = "Restaurar"
        btnRestore.setOnClickListener { restoreItems(takeSelection()) }
        btnCancelSel = Button(this)
        btnCancelSel.text = ""
        btnCancelSel.contentDescription = "Cancelar seleção"
        btnCancelSel.minWidth = dp(46)
        btnCancelSel.setOnClickListener {
            clearSelection()
            fileAdapter.notifyDataSetChanged()
        }
        // Barra de seleção: ações sobre os itens marcados. Só aparece com itens selecionados.
        val selectionRow = LinearLayout(this)
        selectionRow.orientation = LinearLayout.HORIZONTAL
        selectionRow.gravity = Gravity.CENTER_VERTICAL
        selectionRow.setPadding(0, dp(4), 0, dp(4))
        selectionRow.addView(selectionLabel)
        selectionRow.addView(btnCopy)
        selectionRow.addView(btnMove)
        selectionRow.addView(btnDelete)
        btnCompare = Button(this)
        btnCompare.text = "Comparar"
        btnCompare.setOnClickListener {
            val files = takeSelection()
            if (files.size == 2) showCompare(files[0], files[1])
        }
        btnShare = Button(this)
        btnShare.text = "Compartilhar"
        btnShare.setOnClickListener { shareFiles(takeSelection()) }
        btnBatchRename = Button(this)
        btnBatchRename.text = "Renomear lote"
        btnBatchRename.setOnClickListener { askBatchRename(takeSelection()) }
        selectionRow.addView(btnRestore)
        btnMore = Button(this)
        btnMore.text = "Mais"
        btnMore.setOnClickListener { showMoreActions() }
        selectionRow.addView(btnMore)
        selectionRow.addView(btnCancelSel)
        selectionBar = HorizontalScrollView(this)
        selectionBar.visibility = View.GONE
        selectionBar.addView(selectionRow)

        // Lista e grade usam o mesmo adapter; a visualização escolhida fica visível
        listView = ListView(this)
        listView.adapter = fileAdapter
        listView.setOnItemClickListener(onEntryClick)
        listView.setOnItemLongClickListener(onEntryLong)

        gridView = GridView(this)
        gridView.setNumColumns(GridView.AUTO_FIT)
        gridView.setStretchMode(GridView.STRETCH_COLUMN_WIDTH)
        gridView.setHorizontalSpacing(dp(8))
        gridView.setVerticalSpacing(dp(8))
        gridView.setPadding(dp(10), dp(6), dp(10), dp(8))
        gridView.clipToPadding = false
        gridView.adapter = fileAdapter
        gridView.setOnItemClickListener(onEntryClick)
        gridView.setOnItemLongClickListener(onEntryLong)

        // Área da lista e da grade, uma por vez.
        val content = FrameLayout(this)
        content.addView(listView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        content.addView(gridView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val match = ViewGroup.LayoutParams.MATCH_PARENT
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        rootLayout.addView(pathBar, LinearLayout.LayoutParams(match, wrap))
        rootLayout.addView(messageView, LinearLayout.LayoutParams(match, wrap))
        rootLayout.addView(grantButton, LinearLayout.LayoutParams(match, wrap))
        rootLayout.addView(content, LinearLayout.LayoutParams(match, 0, 1f))

        // Barra de seleção logo acima da barra inferior: fica na altura do polegar com o celular na vertical.
        rootLayout.addView(selectionBar, LinearLayout.LayoutParams(match, wrap))

        // Barra inferior: ações principais, sempre no mesmo lugar, com nome embaixo de cada ícone
        bottomBar = LinearLayout(this)
        bottomBar.orientation = LinearLayout.HORIZONTAL
        bottomBar.gravity = Gravity.CENTER_VERTICAL
        bottomBar.elevation = dp(8).toFloat()
        bottomBar.addView(bottomItem("home", "Início") { goHome() })
        bottomBar.addView(bottomItem("search", "Buscar") { if (current != null) askSearch() })
        bottomBar.addView(bottomItem("check", "Selecionar") { if (current != null) setSelectMode(!selectMode) })
        bottomBar.addView(bottomItem("sort", "Ordenar") { showOrderDialog() })
        bottomBar.addView(bottomItem("grid", "Visualização") { showViewDialog() })
        bottomBar.addView(bottomItem("more", "Mais") { showMenu() })
        rootLayout.addView(bottomBar, LinearLayout.LayoutParams(match, wrap))
        // Barra de seleção: os botões dividem a largura igualmente, sem precisar rolar.
        selectionBar.setFillViewport(true)
        for (b in listOf(btnCopy, btnMove, btnDelete, btnRestore, btnMore)) {
            b.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(3), dp(4), dp(3), dp(4))
            }
        }
        btnCancelSel.layoutParams = LinearLayout.LayoutParams(dp(46), dp(46)).apply { setMargins(dp(3), dp(4), dp(3), dp(4)) }
        listView.setDivider(null)
        listView.setDividerHeight(dp(8))
        listView.setPadding(dp(12), dp(4), dp(12), dp(8))
        listView.clipToPadding = false
        selectionLabel.setTypeface(null, android.graphics.Typeface.BOLD)

        styleButton(btnUp, PILL_SECOND)
        styleButton(grantButton, PILL_PRIMARY)
        styleButton(btnCopy, PILL_PRIMARY)
        styleButton(btnMove, PILL_PRIMARY)
        styleButton(btnDelete, PILL_DANGER)
        styleButton(btnRestore, PILL_OK)
        styleButton(btnMore, PILL_SECOND)
        styleButton(btnCancelSel, PILL_CANCEL)
        for (extra in listOf(btnRename, btnCompare, btnBatchRename, btnShare)) {
            styleButton(extra, PILL_SECOND)
        }
        setContentView(rootLayout)

        applyViewMode()
        applyTheme()
    }

    /** Ao voltar para o app, confere se a permissão foi concedida e atualiza a lista. */
    override fun onResume() {
        super.onResume()
        refresh()
    }

    /** Encerra os threads de trabalho ao fechar o app. */
    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    /** Nome grande da pasta atual; o caminho completo fica embaixo, em letra menor. */
    private fun folderTitle(): String {
        val dir = current ?: return "Bordado DST"
        return when {
            searchQuery != null -> "Busca"
            dir == Trash.dir -> "Lixeira"
            roots.contains(dir) -> rootLabel(dir)
            else -> dir.name.ifEmpty { dir.absolutePath }
        }
    }

    /** Botão Início: volta para a tela com os armazenamentos, sem seleção nem busca. */
    private fun goHome() {
        leaveSearch()
        if (selectMode) setSelectMode(false)
        current = null
        refresh()
    }

    /** Botão "Subir": mesma regra do botão Voltar do sistema. */
    private fun goUp() {
        if (searchQuery != null) {
            clearSearch()
            return
        }
        val dir = current ?: return
        current = if (roots.contains(dir)) null else dir.parentFile
        refresh()
    }

    /** Botão Voltar: sai da seleção, fecha a busca ou sobe uma pasta. */
    override fun onBackPressed() {
        if (selectMode) {
            setSelectMode(false)
            return
        }
        if (searchQuery != null) {
            clearSearch()
            return
        }
        val dir = current
        if (dir == null) {
            super.onBackPressed()
            return
        }
        current = if (roots.contains(dir)) null else dir.parentFile
        refresh()
    }

    // ---------- aparência ----------

    /** Botões que já receberam estilo; são repintados quando o tema muda. */
    private val styledButtons = ArrayList<Pair<Button, Int>>()

    /** Registra o botão com o estilo [kind] (uma das constantes PILL_) e pinta. */
    private fun styleButton(button: Button, kind: Int) {
        styledButtons.removeAll { it.first === button }
        styledButtons.add(button to kind)
        paintButton(button, kind)
    }

    /** Ação principal vem preenchida; as secundárias ficam brancas com borda fina. */
    private fun paintButton(button: Button, kind: Int) {
        val filled = kind != PILL_SECOND && kind != PILL_CANCEL
        val shape = GradientDrawable()
        shape.cornerRadius = dp(12).toFloat()
        shape.setColor(if (filled) kind else surfaceColor())
        shape.setStroke(dp(1), if (filled) kind else lineColor())
        button.background = shape
        button.setTextColor(if (filled) 0xFFFFFFFF.toInt() else textColor())
        button.isAllCaps = false
        button.textSize = 14f
        button.setTypeface(null, android.graphics.Typeface.BOLD)
        button.minHeight = dp(46)
        button.setPadding(dp(14), dp(8), dp(14), dp(8))
    }

    // Cores do tema. Clara: fundo creme e cartões brancos. Escura: fundo grafite.
    // O âmbar aparece só em ações e no que está selecionado.
    private fun bgColor(): Int = if (darkMode) 0xFF111418.toInt() else 0xFFF5F3EE.toInt()
    private fun surfaceColor(): Int = if (darkMode) 0xFF1A1F26.toInt() else 0xFFFFFFFF.toInt()
    private fun barColor(): Int = surfaceColor()
    private fun lineColor(): Int = if (darkMode) 0xFF2C333C.toInt() else 0xFFE6E2DA.toInt()
    private fun textColor(): Int = if (darkMode) 0xFFEDEFF2.toInt() else 0xFF1F2328.toInt()
    private fun subColor(): Int = if (darkMode) 0xFF9AA3AD.toInt() else 0xFF6B6F76.toInt()
    private fun accentColor(): Int = if (darkMode) 0xFFE0A93B.toInt() else 0xFF9A6418.toInt()
    private fun selColor(): Int = if (darkMode) 0xFF3A3018.toInt() else 0xFFFBF1DE.toInt()
    private fun thumbBg(): Int = if (darkMode) 0xFF262B33.toInt() else 0xFFF1EEE7.toInt()
    /** Fundo do quadrado da pasta: um tom âmbar suave, que indica o que se abre. */
    private fun folderBg(): Int = if (darkMode) 0xFF3A3224.toInt() else 0xFFF6E7C0.toInt()

    /** Moldura branca com borda fina em volta das miniaturas DST, como uma foto impressa. */
    private fun thumbFrame(): GradientDrawable = GradientDrawable().apply {
        cornerRadius = dp(10).toFloat()
        setColor(if (darkMode) 0xFF20262E.toInt() else 0xFFFFFFFF.toInt())
        setStroke(dp(1), lineColor())
    }

    /** Campo de texto com cores explícitas do tema, para o texto digitado sempre aparecer. */
    private fun inputField(): EditText = EditText(this).apply {
        setTextColor(textColor())
        setHintTextColor(subColor())
        background = GradientDrawable().apply {
            cornerRadius = dp(10).toFloat()
            setColor(bgColor())
            setStroke(dp(1), lineColor())
        }
    }

    /** Diálogo no tema do momento (claro ou escuro), com a cor de destaque do app. */
    private fun dialogBuilder(): AlertDialog.Builder =
        AlertDialog.Builder(this, if (darkMode) R.style.DialogDark else R.style.DialogLight)

    /** Fundo da folha que sobe de baixo: cantos de cima arredondados. */
    private fun sheetShape(): GradientDrawable = GradientDrawable().apply {
        val r = dp(20).toFloat()
        cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        setColor(surfaceColor())
    }

    /** Cartão de cada item. Selecionado ganha borda e tom de destaque. */
    private fun cardBg(selected: Boolean): GradientDrawable = GradientDrawable().apply {
        cornerRadius = dp(14).toFloat()
        setColor(if (selected) selColor() else surfaceColor())
        if (selected) {
            setStroke(dp(2), accentColor())
        } else if (!darkMode) {
            setStroke(dp(1), lineColor())
        }
    }

    /** Aplica o tema a todas as partes da tela: fundos, textos, botões, ícones e barra do sistema. */
    private fun applyTheme() {
        rootLayout.setBackgroundColor(bgColor())
        // Faixa do topo (primeiro filho do layout principal) usa a cor de barra
        rootLayout.getChildAt(0).setBackgroundColor(barColor())
        folderNameView.setTextColor(textColor())
        pathView.setTextColor(subColor())
        messageView.setTextColor(textColor())
        selectionBar.setBackgroundColor(barColor())
        selectionLabel.setTextColor(accentColor())
        bottomBar.setBackgroundColor(barColor())
        for (i in 0 until bottomBar.childCount) {
            val box = bottomBar.getChildAt(i) as LinearLayout
            val name = box.tag as String
            (box.getChildAt(0) as ImageView).setImageDrawable(Icons.drawable(this, name, dp(22), textColor()))
            (box.getChildAt(1) as TextView).setTextColor(subColor())
        }
        btnUp.setCompoundDrawables(Icons.drawable(this, "up", dp(18), textColor()), null, null, null)
        btnUp.compoundDrawablePadding = dp(6)
        btnCancelSel.setCompoundDrawables(Icons.drawable(this, "close", dp(18), textColor()), null, null, null)
        for ((button, kind) in styledButtons) paintButton(button, kind)
        listView.setBackgroundColor(bgColor())
        gridView.setBackgroundColor(bgColor())
        // Barra de status e de navegação acompanham o tema; ícones escuros só no tema claro
        window.statusBarColor = bgColor()
        window.navigationBarColor = barColor()
        if (Build.VERSION.SDK_INT >= 23) {
            val flags = window.decorView.systemUiVisibility
            window.decorView.systemUiVisibility = if (darkMode) {
                flags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
            } else {
                flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            }
        }
        folderIcons.clear()
        fileAdapter.notifyDataSetChanged()
    }

    /** Mostra a lista ou a grade, conforme a preferência salva. */
    private fun applyViewMode() {
        val grid = viewMode == VIEW_GRID
        listView.visibility = if (grid) View.GONE else View.VISIBLE
        gridView.visibility = if (grid) View.VISIBLE else View.GONE
        gridView.setColumnWidth(dp(gridThumbDp() + 16))
        headerRows = computeHeaders()
        fileAdapter.notifyDataSetChanged()
    }

    /** Tamanho da miniatura na grade, em dp, escolhido pelo usuário. */
    private fun gridThumbDp(): Int = GRID_SIZES[gridSize]

    // ---------- permissão ----------

    /** Diz se o app pode ler os arquivos (permissão de acesso a todos os arquivos no Android 11+). */
    private fun hasAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= 30) {
            Environment.isExternalStorageManager()
        } else {
            checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        }

    /** Abre a tela do sistema para conceder acesso aos arquivos. */
    private fun requestAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )
            } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        } else {
            requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), 1)
        }
    }

    // ---------- listagem ----------

    /**
     * Recarrega a lista conforme o estado atual (pasta, busca, lixeira ou armazenamentos).
     * É chamada depois de quase toda ação, para a tela refletir o que mudou no disco.
     */
    private fun refresh() {
        selected.clear()
        // Sem permissão de acesso aos arquivos (por exemplo, logo após reinstalar), não lê a lixeira.
        trashIndex = if (hasAccess()) {
            try { Trash.index() } catch (e: Exception) { emptyMap() }
        } else {
            emptyMap()
        }
        btnUp.visibility = if (current == null) View.GONE else View.VISIBLE

        if (!hasAccess()) {
            grantButton.visibility = View.VISIBLE
            showMessage("Para listar seus arquivos, o app precisa de acesso a todos os arquivos.")
            entries = emptyList()
            pathView.text = ""
        } else {
            grantButton.visibility = View.GONE
            val dir = current
            val query = searchQuery
            if (dir == null) {
                roots = storageRoots()
                entries = roots + favoriteFiles()
                pathView.text = "Armazenamentos"
                showMessage(if (roots.isEmpty()) "Nenhum armazenamento encontrado." else "Gerenciador de arquivos de bordado DST: abra uma pasta para ver miniaturas, pontos e tamanho dos seus arquivos.")
            } else if (query != null) {
                pathView.text = "Busca \"" + query + "\" em " + dir.absolutePath
                val results = searchResults
                if (results == null) {
                    entries = emptyList()
                    showMessage("Buscando…")
                } else {
                    entries = results
                    showMessage(if (results.isEmpty()) "Nenhum resultado." else null)
                }
            } else if (dir == Trash.dir) {
                pathView.text = "Lixeira"
                entries = sortFiles(Trash.items())
                showMessage(if (entries.isEmpty()) "A lixeira está vazia." else null)
            } else {
                pathView.text = dir.absolutePath
                val children = dir.listFiles()
                if (children == null) {
                    entries = emptyList()
                    showMessage("Não foi possível ler esta pasta.")
                } else {
                    entries = sortFiles(children.filter { it != Trash.dir && passesFilter(it) })
                    showMessage(if (entries.isEmpty()) "Pasta vazia." else countLine(entries))
                }
            }
        }

        folderNameView.text = folderTitle()
        updateSelectionBar()
        headerRows = computeHeaders()
        fileAdapter.notifyDataSetChanged()
        listView.setSelection(0)
    }

    /** Abre uma pasta, mostra os detalhes de um DST, descompacta um ZIP ou mostra o tamanho de outro arquivo. */
    private fun openEntry(file: File) {
        if (file.isDirectory) {
            leaveSearch()
            current = file
            refresh()
        } else if (isDst(file)) {
            showDstDetails(file)
        } else {
            toast(file.name + "\n" + Formatter.formatFileSize(this, file.length()))
        }
    }

    /** Trata o toque simples em uma linha ou célula. */
    private fun onEntryTap(position: Int) {
        val file = entryAt(position) ?: return
        if (selectMode && current != null) {
            toggleSelect(file)
        } else {
            openEntry(file)
        }
    }

    /** Trata o toque longo em uma linha ou célula. */
    private fun onEntryHold(position: Int) {
        val file = entryAt(position) ?: return
        if (current == null) {
            if (!roots.contains(file)) confirmRemoveFavorite(file)
        } else {
            if (!selectMode) setSelectMode(true)
            toggleSelect(file)
        }
    }

    /** Lista os armazenamentos disponíveis: o interno e os cartões SD ou pendrives. */
    private fun storageRoots(): List<File> {
        val result = LinkedHashSet<File>()
        result.add(Environment.getExternalStorageDirectory())
        for (dir in getExternalFilesDirs(null)) {
            if (dir == null) continue
            val path = dir.absolutePath
            val index = path.indexOf("/Android/data")
            if (index > 0) result.add(File(path.substring(0, index)))
        }
        return result.filter { it.exists() }
    }

    /** Nome amigável de um armazenamento, por exemplo "Armazenamento interno". */
    private fun rootLabel(file: File): String =
        if (file == Environment.getExternalStorageDirectory()) {
            "Armazenamento interno"
        } else {
            "Cartão SD (" + file.name + ")"
        }

    // ---------- ordenação e filtro ----------

    /** Cabeçalhos só na lista de uma pasta normal; busca, lixeira, raiz e grade ficam sem eles. */
    private fun computeHeaders(): Map<Int, String> {
        if (current == null || searchQuery != null || current == Trash.dir || viewMode == VIEW_GRID) {
            return emptyMap()
        }
        val folders = entries.count { it.isDirectory }
        val files = entries.size - folders
        val result = LinkedHashMap<Int, String>()
        if (folders > 0) result[0] = "PASTAS"
        if (files > 0) result[if (folders > 0) folders + 1 else 0] = "ARQUIVOS"
        return result
    }

    /** Ícone de pasta: quadrado arredondado com a pasta desenhada no centro, em tamanho fixo. */
    private fun folderIcon(dpSize: Int): android.graphics.Bitmap = folderIcons.getOrPut(dpSize) {
        val px = dp(dpSize)
        val bmp = android.graphics.Bitmap.createBitmap(px, px, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG)
        bg.color = folderBg()
        canvas.drawRoundRect(RectF(0f, 0f, px.toFloat(), px.toFloat()), px * 0.2f, px * 0.2f, bg)
        val inner = (px * 0.56f).toInt()
        val offset = (px - inner) / 2f
        canvas.drawBitmap(Icons.bitmap("folder", inner, accentColor()), offset, offset, null)
        bmp
    }

    /** Um item da barra inferior: ícone desenhado em cima, nome embaixo, mesma largura que os outros. */
    private fun bottomItem(icon: String, label: String, action: () -> Unit): LinearLayout {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.gravity = Gravity.CENTER
        box.setPadding(dp(4), dp(8), dp(4), dp(8))
        box.tag = icon
        box.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        val iconView = ImageView(this)
        iconView.setImageDrawable(Icons.drawable(this, icon, dp(22), textColor()))
        val labelView = TextView(this)
        labelView.text = label
        labelView.textSize = 12f
        labelView.gravity = Gravity.CENTER
        labelView.maxLines = 1
        labelView.ellipsize = TextUtils.TruncateAt.END
        box.addView(iconView, LinearLayout.LayoutParams(dp(22), dp(22)).apply { bottomMargin = dp(4) })
        box.addView(labelView)
        box.setOnClickListener {
            action()
        }
        return box
    }

    /** Cabeçalho de seção ("PASTAS" ou "ARQUIVOS") mostrado na lista. */
    private fun headerView(label: String, convertView: View?): View {
        val tv = (convertView as? TextView) ?: TextView(this)
        tv.text = label.uppercase()
        tv.setLetterSpacing(0.12f)
        tv.setTextColor(subColor())
        tv.textSize = 12f
        tv.setTypeface(null, android.graphics.Typeface.BOLD)
        tv.setPadding(dp(16), dp(10), dp(16), dp(8))
        tv.setBackgroundColor(bgColor())
        return tv
    }

    /** Resumo fixo no topo: quantas pastas e arquivos existem aqui. */
    private fun countLine(list: List<File>): String {
        val folders = list.count { it.isDirectory }
        val files = list.size - folders
        val f = if (folders == 1) "1 pasta" else "$folders pastas"
        val a = if (files == 1) "1 arquivo" else "$files arquivos"
        return "$f  ·  $a"
    }

    /** Ordena os arquivos: pastas primeiro, depois pelo critério escolhido. */
    private fun sortFiles(list: List<File>): List<File> {
        // Data e tamanho são lidos uma vez antes de ordenar. Se um arquivo mudasse no meio
        // da ordenação, a comparação ficaria inconsistente e o Android lançaria erro.
        val date = list.associateWith { it.lastModified() }
        val size = list.associateWith { it.length() }
        return list.sortedWith(Comparator { a, b -> compareFiles(a, b, date, size) })
    }

    /** Compara dois arquivos pelo critério de ordenação atual. */
    private fun compareFiles(a: File, b: File, date: Map<File, Long>, size: Map<File, Long>): Int {
        // Pastas sempre primeiro
        if (a.isDirectory != b.isDirectory) return if (a.isDirectory) -1 else 1
        return when (orderMode) {
            ORDER_DATE -> (date[b] ?: 0L).compareTo(date[a] ?: 0L)
            ORDER_SIZE -> (size[b] ?: 0L).compareTo(size[a] ?: 0L)
            ORDER_TYPE -> {
                val byExt = a.extension.lowercase().compareTo(b.extension.lowercase())
                if (byExt != 0) byExt else a.name.lowercase().compareTo(b.name.lowercase())
            }
            else -> a.name.lowercase().compareTo(b.name.lowercase())
        }
    }

    /** Diz se o arquivo aparece com o filtro atual (tudo, pastas ou DST). */
    private fun passesFilter(file: File): Boolean = when (filterMode) {
        FILTER_FOLDERS -> file.isDirectory
        FILTER_DST -> file.isDirectory || isDst(file)
        else -> true
    }

    /** Abre a janela para escolher a ordenação. */
    private fun showOrderDialog() {
        choose("Ordenar por", arrayOf("Nome", "Data", "Tamanho", "Tipo"), orderMode, "ordem")
    }

    /** Abre a janela para escolher o filtro. */
    private fun showFilterDialog() {
        choose("Mostrar", arrayOf("Todos", "Só pastas", "Pastas e DST"), filterMode, "filtro")
    }

    /** Abre a janela para escolher lista ou grade e o tamanho das miniaturas. */
    private fun showViewDialog() {
        val names = arrayOf("Lista", "Grade pequena", "Grade média", "Grade grande")
        val checked = if (viewMode == VIEW_LIST) 0 else 1 + gridSize
        val rows = names.mapIndexed { which, name -> name to {
            val editor = prefs.edit()
            if (which == 0) {
                editor.putInt("visao", VIEW_LIST)
            } else {
                editor.putInt("visao", VIEW_GRID)
                editor.putInt("tamanhoGrade", which - 1)
            }
            editor.apply()
            applyViewMode()
        } }
        showSheet("Visualização", rows, checked)
    }

    /** Janela genérica de escolha única: salva a opção na preferência indicada. */
    private fun choose(title: String, options: Array<String>, checked: Int, key: String) {
        val rows = options.mapIndexed { i, name -> name to { prefs.edit().putInt(key, i).apply(); refresh() } }
        showSheet(title, rows, checked)
    }

    // ---------- menu ----------

    /** Menu "⋯ Mais": ações que não estão na barra inferior. */
    private fun showMenu() {
        val dir = current
        val groups = mutableListOf<Pair<String, List<Pair<String, () -> Unit>>>>()

        // Grupo "Esta pasta": só aparece dentro de uma pasta normal.
        if (dir != null && dir != Trash.dir) {
            val folder = mutableListOf<Pair<String, () -> Unit>>()
            if (searchQuery == null) folder.add("Criar pastas" to { askNewFolders() })
            folder.add("Filtrar a lista" to { showFilterDialog() })
            folder.add("Buscar DST por pontos" to { askStitchSearch() })
            if (entries.isNotEmpty()) folder.add("Selecionar tudo" to { selectAll() })
            folder.add((if (isFavorite(dir)) "Remover dos favoritos" else "Adicionar aos favoritos") to { toggleFavorite(dir) })
            groups.add("Esta pasta" to folder)

            // Grupo "Ferramentas": relatórios e limpeza de duplicados.
            val tools = listOf(
                "Imprimir galeria desta pasta" to { printFolderList(dir) },
                "Encontrar duplicados" to { findDuplicates() }
            )
            groups.add("Ferramentas" to tools)
        }

        // Grupo "Lixeira".
        val trash = mutableListOf<Pair<String, () -> Unit>>()
        trash.add("Abrir a lixeira" to { openTrash() })
        if (dir == Trash.dir) trash.add("Esvaziar a lixeira" to { confirmEmptyTrash() })
        groups.add("Lixeira" to trash)

        // Grupo "Aparência".
        val look = listOf((if (darkMode) "Desativar modo escuro" else "Ativar modo escuro") to { toggleDark() })
        groups.add("Aparência" to look)

        showSheet("Mais", groups.map { (name, actions) -> name to { showGroup(name, actions) } })
    }

    /** Mostra as ações de um grupo. "Voltar" reabre a lista de grupos. */
    private fun showGroup(title: String, actions: List<Pair<String, () -> Unit>>) {
        showSheet(title, actions, onBack = { showMenu() })
    }

    /** Liga ou desliga o modo escuro e salva a escolha. */
    private fun toggleDark() {
        prefs.edit().putBoolean("escuro", !darkMode).apply()
        applyTheme()
    }

    // ---------- busca ----------

    /** Escolhe como criar pastas: uma só, uma lista de nomes ou uma sequência numerada. */
    private fun askNewFolders() {
        showSheet("Criar pastas", listOf(
            "Uma pasta" to { askNewFolder() },
            "Lista de nomes (um por linha)" to { askFolderList() },
            "Sequência numerada" to { askFolderSequence() }
        ), onBack = { showMenu() })
    }

    /** Cria as pastas [names] dentro da pasta atual, de uma vez, e informa o resultado. */
    private fun makeFolders(names: List<String>) {
        val dir = current ?: return
        var created = 0
        val problems = mutableListOf<String>()
        for (name in names.map { it.trim() }.filter { it.isNotEmpty() }.distinct()) {
            when {
                name.contains('/') || name.startsWith(".") -> problems.add("\"$name\" (nome inválido)")
                File(dir, name).exists() -> problems.add("\"$name\" (já existe)")
                File(dir, name).mkdir() -> created++
                else -> problems.add("\"$name\" (erro)")
            }
        }
        refresh()
        toast(
            if (problems.isEmpty()) "$created pasta(s) criada(s)."
            else "$created criada(s). Não criadas: " + problems.joinToString(", ")
        )
    }

    /** Uma pasta por linha: cria todas de uma vez. */
    private fun askFolderList() {
        val input = inputField()
        input.hint = "Frente\nVerso\nMangas"
        input.setSingleLine(false)
        input.minLines = 5
        input.gravity = Gravity.TOP or Gravity.START
        input.setPadding(dp(20), dp(12), dp(20), dp(12))
        dialogBuilder()
            .setTitle("Criar pastas")
            .setView(input)
            .setPositiveButton("Criar") { _, _ -> makeFolders(input.text.toString().split("\n")) }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** Modelo com {n} e um intervalo de números: cria Lote 1, Lote 2, e assim por diante. */
    private fun askFolderSequence() {
        val pattern = inputField()
        pattern.hint = "Modelo, ex.: Lote {n}"
        pattern.setText("Pasta {n}")
        val start = inputField()
        start.hint = "Do número"
        start.setText("1")
        start.inputType = android.text.InputType.TYPE_CLASS_NUMBER
        val end = inputField()
        end.hint = "Até o número"
        end.setText("10")
        end.inputType = android.text.InputType.TYPE_CLASS_NUMBER
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(12), dp(20), 0)
        for (field in listOf(pattern, start, end)) {
            box.addView(field, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            })
        }
        dialogBuilder()
            .setTitle("Sequência numerada")
            .setView(box)
            .setPositiveButton("Criar") { _, _ ->
                val model = pattern.text.toString().trim()
                val from = start.text.toString().toIntOrNull()
                val to = end.text.toString().toIntOrNull()
                when {
                    !model.contains("{n}") -> toast("O modelo precisa conter {n}.")
                    from == null || to == null || to < from -> toast("Confira os números inicial e final.")
                    to - from > 199 -> toast("Crie no máximo 200 pastas por vez.")
                    else -> makeFolders((from..to).map { model.replace("{n}", it.toString()) })
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** Cria uma pasta dentro da pasta atual e move para ela os itens selecionados. */
    private fun askMoveToNewFolder(files: List<File>) {
        val dir = current ?: return
        val input = inputField()
        input.hint = "Nome da nova pasta"
        input.setPadding(dp(20), dp(12), dp(20), dp(12))
        dialogBuilder()
            .setTitle("Mover " + files.size + " item(ns) para pasta nova")
            .setView(input)
            .setPositiveButton("Criar e mover") { _, _ ->
                val name = input.text.toString().trim()
                val target = File(dir, name)
                when {
                    name.isEmpty() || name.contains('/') || name.startsWith(".") -> toast("Nome inválido.")
                    target.exists() -> toast("Já existe um item com esse nome.")
                    !target.mkdir() -> toast("Não foi possível criar a pasta.")
                    else -> {
                        clearSelection()
                        fileAdapter.notifyDataSetChanged()
                        runBatch(files, "Movendo") { FileOps.move(it, target) }
                    }
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** Pede o nome e cria uma pasta dentro da pasta atual. */
    private fun askNewFolder() {
        val dir = current ?: return
        val input = inputField()
        input.hint = "Nome da pasta"
        input.setPadding(dp(20), dp(12), dp(20), dp(12))
        dialogBuilder()
            .setTitle("Nova pasta")
            .setView(input)
            .setPositiveButton("Criar") { _, _ ->
                val name = input.text.toString().trim()
                when {
                    name.isEmpty() -> toast("Digite um nome.")
                    name.contains('/') || name.startsWith(".") ->
                        toast("Use um nome sem barras e sem ponto no início.")
                    File(dir, name).exists() -> toast("Já existe um item com esse nome.")
                    File(dir, name).mkdir() -> {
                        toast("Pasta criada.")
                        refresh()
                    }
                    else -> toast("Não foi possível criar a pasta.")
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** Pede o nome a buscar dentro da pasta atual. */
    private fun askSearch() {
        val input = inputField()
        input.hint = "Nome do arquivo"
        input.setPadding(dp(20), dp(12), dp(20), dp(12))
        dialogBuilder()
            .setTitle("Buscar nesta pasta")
            .setView(input)
            .setPositiveButton("Buscar") { _, _ ->
                val query = input.text.toString().trim()
                if (query.isNotEmpty()) startSearch(query)
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** Inicia a busca em segundo plano. Resultados antigos são descartados. */
    private fun startSearch(query: String) {
        val dir = current ?: return
        searchQuery = query
        searchResults = null
        searchToken += 1
        val token = searchToken
        refresh()
        executor.execute {
            val found = findFiles(dir, query.lowercase())
            mainHandler.post {
                // Ignora resultados antigos se o usuário mudou a busca ou saiu dela
                if (token == searchToken && searchQuery != null) {
                    searchResults = found
                    refresh()
                }
            }
        }
    }

    /** Busca recursiva pelo nome, com limite para não travar em pastas enormes. */
    private fun findFiles(dir: File, query: String): List<File> {
        val out = ArrayList<File>()
        val stack = ArrayDeque<File>()
        stack.add(dir)
        var visited = 0
        while (stack.isNotEmpty() && out.size < 3000 && visited < 20000) {
            val folder = stack.removeLast()
            val children = folder.listFiles() ?: continue
            for (child in children) {
                visited++
                if (child.name.lowercase().contains(query)) out.add(child)
                if (child.isDirectory) stack.add(child)
            }
        }
        return out.sortedBy { it.name.lowercase() }
    }

    /** Sai do modo busca, sem recarregar a lista. */
    private fun leaveSearch() {
        searchQuery = null
        searchResults = null
        searchToken += 1
    }

    /** Sai da busca e recarrega a pasta normal. */
    private fun clearSearch() {
        leaveSearch()
        refresh()
    }

    // ---------- seleção ----------

    /** Marca ou desmarca um item. */
    private fun toggleSelect(file: File) {
        if (!selected.remove(file)) selected.add(file)
        updateSelectionBar()
        fileAdapter.notifyDataSetChanged()
    }

    /** Liga ou desliga o modo de seleção. Ao desligar, limpa a seleção. */
    private fun setSelectMode(on: Boolean) {
        selectMode = on
        if (!on) clearSelection()
        fileAdapter.notifyDataSetChanged()
    }

    // ---------- ZIP e tamanho de pasta ----------

    // ---------- compartilhar ----------

    /** Compartilha os itens escolhidos com outros apps (WhatsApp, e-mail, etc.). */
    private fun shareFiles(files: List<File>) {
        if (files.isEmpty()) return
        if (files.any { it.isDirectory }) {
            toast("Pastas não podem ser compartilhadas. Selecione só arquivos.")
            return
        }
        try {
            val uris = ArrayList<Uri>()
            for (file in files) {
                uris.add(FileProvider.getUriForFile(this, "$packageName.fileprovider", file))
            }
            val intent = Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE)
            intent.type = "*/*"
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (uris.size == 1) {
                intent.putExtra(Intent.EXTRA_STREAM, uris[0])
            } else {
                intent.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            }
            startActivity(Intent.createChooser(intent, "Compartilhar"))
        } catch (e: Exception) {
            toast("Não consegui preparar o compartilhamento: " + (e.message ?: "erro"))
        }
    }

    // ---------- renomear em lote ----------

    /** Pede o padrão de nome e o número inicial para renomear vários arquivos. */
    private fun askBatchRename(files: List<File>) {
        if (files.size < 2) return
        val pattern = inputField()
        pattern.setText("item_{n}")
        pattern.hint = "Padrão: {n} = número, {nome} = nome original"
        val start = inputField()
        start.setText("1")
        start.hint = "Começar em"
        start.inputType = InputType.TYPE_CLASS_NUMBER
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(8), dp(20), 0)
        box.addView(pattern)
        box.addView(start)
        val sorted = files.sortedBy { it.name.lowercase() }
        dialogBuilder()
            .setTitle("Renomear " + sorted.size + " itens")
            .setView(box)
            .setPositiveButton("Renomear") { _, _ ->
                applyBatchRename(sorted, pattern.text.toString(), start.text.toString().toIntOrNull() ?: 1)
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /**
     * Renomeia vários arquivos usando o padrão: {nome} vira o nome original e {n} vira o número.
     * Faz em duas etapas, com nomes temporários, para não sobrescrever um arquivo que ainda será renomeado.
     */
    private fun applyBatchRename(files: List<File>, pattern: String, start: Int) {
        if (pattern.isBlank()) {
            toast("Digite um padrão.")
            return
        }
        val dir = files[0].parentFile ?: return
        if (files.any { it.parentFile != dir }) {
            toast("Os itens precisam estar na mesma pasta.")
            return
        }
        val digits = (start + files.size - 1).toString().length
        val plans = files.mapIndexed { i, file ->
            val dot = file.name.lastIndexOf('.')
            val base = if (dot > 0) file.name.substring(0, dot) else file.name
            val ext = if (dot > 0) file.name.substring(dot) else ""
            val number = (start + i).toString().padStart(digits, '0')
            Pair(file, pattern.replace("{nome}", base).replace("{n}", number) + ext)
        }
        val names = plans.map { it.second }
        if (names.any { it.contains('/') || it.isBlank() }) {
            toast("Nome inválido gerado pelo padrão.")
            return
        }
        if (names.toSet().size != names.size) {
            toast("Dois itens ficariam com o mesmo nome. Mude o padrão.")
            return
        }
        val sources = files.map { it.absolutePath }.toSet()
        for (name in names) {
            val target = File(dir, name)
            if (target.exists() && !sources.contains(target.absolutePath)) {
                toast("Já existe \"" + name + "\" nesta pasta.")
                return
            }
        }
        runFileOp {
            // Primeiro passo: nomes temporários, para um item não bater no nome de outro
            val temps = ArrayList<Pair<File, File>>()
            for ((i, plan) in plans.withIndex()) {
                val tmp = File(dir, "__tmp_" + i + "_" + System.currentTimeMillis())
                if (!plan.first.renameTo(tmp)) {
                    return@runFileOp "Não consegui renomear " + plan.first.name + "."
                }
                temps.add(Pair(tmp, File(dir, plan.second)))
            }
            for ((tmp, target) in temps) {
                if (!tmp.renameTo(target)) {
                    return@runFileOp "Não consegui concluir o renomear de " + target.name + "."
                }
            }
            null
        }
    }

    // ---------- duplicados (SHA-256, manda as cópias para a lixeira) ----------

    /** Procura arquivos duplicados na pasta atual, em segundo plano. */
    private fun findDuplicates() {
        val dir = current ?: return
        showMessage("Procurando duplicados… pode demorar em pastas grandes.")
        executor.execute {
            val groups = Duplicates.find(dir)
            mainHandler.post {
                refresh()
                showDuplicates(groups)
            }
        }
    }

    /** Mostra os grupos de duplicados e oferece mandar as cópias para a lixeira. */
    private fun showDuplicates(groups: List<List<File>>) {
        if (groups.isEmpty()) {
            toast("Nenhum arquivo duplicado encontrado.")
            return
        }
        val extras = Duplicates.extras(groups)
        val savedMb = String.format(Locale("pt", "BR"), "%.1f", extras.sumOf { it.length() } / 1048576.0)
        val sb = StringBuilder()
        sb.append(groups.size).append(" grupos de arquivos iguais.\n")
        sb.append(extras.size).append(" cópias podem ir para a lixeira, liberando cerca de ")
            .append(savedMb).append(" MB.\n\n")
        sb.append("Em cada grupo, o arquivo mais antigo é mantido:\n")
        for (group in groups.take(15)) {
            sb.append("• ").append(group[0].name).append(" (").append(group.size).append(" cópias)\n")
        }
        if (groups.size > 15) sb.append("… e mais ").append(groups.size - 15).append(" grupos\n")

        dialogBuilder()
            .setTitle("Duplicados encontrados")
            .setMessage(sb.toString())
            .setPositiveButton("Continuar") { _, _ -> confirmTrash(extras) }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    // ---------- etiquetas (cliente ou tipo de peça) ----------

    // ---------- recursos de bordado ----------

    /** Lê o resumo de um arquivo DST (pontos, medidas, trocas de cor). Devolve null se não for DST. */
    private fun summaryOf(file: File): DstSummary? =
        try {
            DstReader.read(file)?.summary
        } catch (e: Exception) {
            null
        }

    /** Pede o intervalo de pontos para buscar DSTs. */
    private fun askStitchSearch() {
        val minInput = inputField()
        minInput.hint = "Mínimo de pontos"
        minInput.inputType = InputType.TYPE_CLASS_NUMBER
        val maxInput = inputField()
        maxInput.hint = "Máximo de pontos"
        maxInput.inputType = InputType.TYPE_CLASS_NUMBER
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(8), dp(20), 0)
        box.addView(minInput)
        box.addView(maxInput)
        dialogBuilder()
            .setTitle("Buscar DST por pontos")
            .setView(box)
            .setPositiveButton("Buscar") { _, _ ->
                val min = minInput.text.toString().toIntOrNull() ?: 0
                val max = maxInput.text.toString().toIntOrNull() ?: Int.MAX_VALUE
                startStitchSearch(min, max)
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** Usa a mesma tela de busca: lista só os DST da pasta dentro da faixa de pontos. */
    private fun startStitchSearch(min: Int, max: Int) {
        val dir = current ?: return
        val upper = if (max == Int.MAX_VALUE) "∞" else max.toString()
        searchQuery = "pontos " + min + " a " + upper
        searchResults = null
        searchToken += 1
        val token = searchToken
        refresh()
        executor.execute {
            val found = (dir.listFiles() ?: emptyArray<File>())
                .filter { isDst(it) }
                .filter { f ->
                    val s = summaryOf(f)
                    s != null && s.stitches >= min && s.stitches <= max
                }
                .sortedBy { it.name.lowercase() }
            mainHandler.post {
                if (token == searchToken && searchQuery != null) {
                    searchResults = found
                    refresh()
                }
            }
        }
    }

    /** Dois DST lado a lado: desenho e detalhes de cada um. */
    private fun showCompare(a: File, b: File) {
        val side = dp(150)

        val colA = LinearLayout(this)
        colA.orientation = LinearLayout.VERTICAL
        colA.setPadding(dp(4), 0, dp(4), 0)
        val imgA = ImageView(this)
        imgA.setBackgroundColor(Color.WHITE)
        val txtA = TextView(this)
        txtA.textSize = 13f
        txtA.text = "Carregando…"
        colA.addView(imgA, LinearLayout.LayoutParams(side, side))
        colA.addView(txtA)

        val colB = LinearLayout(this)
        colB.orientation = LinearLayout.VERTICAL
        colB.setPadding(dp(4), 0, dp(4), 0)
        val imgB = ImageView(this)
        imgB.setBackgroundColor(Color.WHITE)
        val txtB = TextView(this)
        txtB.textSize = 13f
        txtB.text = "Carregando…"
        colB.addView(imgB, LinearLayout.LayoutParams(side, side))
        colB.addView(txtB)

        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.setPadding(dp(8), dp(8), dp(8), dp(8))
        row.addView(colA, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(colB, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val scroll = ScrollView(this)
        scroll.addView(row)

        dialogBuilder()
            .setTitle("Comparar")
            .setView(scroll)
            .setPositiveButton("Fechar", null)
            .show()

        executor.execute {
            val designA = try { DstReader.read(a) } catch (e: Exception) { null }
            val designB = try { DstReader.read(b) } catch (e: Exception) { null }
            val bitmapA = designA?.let { DstRenderer.render(it, 360) }
            val bitmapB = designB?.let { DstRenderer.render(it, 360) }
            mainHandler.post {
                imgA.setImageBitmap(bitmapA)
                txtA.text = a.name + "\n" + (designA?.summary?.detailText() ?: "Não foi possível ler.")
                imgB.setImageBitmap(bitmapB)
                txtB.text = b.name + "\n" + (designB?.summary?.detailText() ?: "Não foi possível ler.")
            }
        }
    }

    /** Mostra as ações que não cabem na barra, com base no que está visível agora. */
    private fun showMoreActions() {
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        // Botões da barra de seleção que estão escondidos por falta de espaço.
        for (button in listOf(btnRename, btnCompare, btnBatchRename, btnShare)) {
            if (button.visibility == View.VISIBLE) actions.add(button.text.toString() to { button.performClick() })
        }
        // Galeria dos itens marcados: imprimir ou compartilhar em PDF.
        val dir = current
        if (dir != null && dir != Trash.dir && selected.isNotEmpty()) {
            actions.add("Imprimir galeria da seleção" to { printSelection() })
            actions.add("Compartilhar galeria em PDF" to { shareSelection() })
            actions.add("Mover seleção para pasta nova" to { askMoveToNewFolder(selected.toList()) })
        }
        if (actions.isEmpty()) {
            toast("Nenhuma ação extra para a seleção atual.")
            return
        }
        showSheet("Mais ações", actions)
    }

    /**
     * Folha que sobe de baixo da tela. Cada linha é uma ação; [checked] marca a opção atual
     * (-1 = nenhuma). [onBack] acrescenta um "Voltar" embaixo, quando há para onde voltar.
     */
    private fun showSheet(
        title: String,
        rows: List<Pair<String, () -> Unit>>,
        checked: Int = -1,
        onBack: (() -> Unit)? = null
    ) {
        val dialog = android.app.Dialog(this)
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)

        val panel = LinearLayout(this)
        panel.orientation = LinearLayout.VERTICAL
        panel.setPadding(dp(20), dp(10), dp(20), dp(20))
        panel.background = sheetShape()
        val match = ViewGroup.LayoutParams.MATCH_PARENT
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT

        // Pequena barra no topo, sinal visual de que a folha pode ser arrastada/fechada
        val handle = View(this)
        handle.background = GradientDrawable().apply {
            cornerRadius = dp(2).toFloat()
            setColor(lineColor())
        }
        panel.addView(handle, LinearLayout.LayoutParams(dp(40), dp(4)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(14)
        })

        val head = TextView(this)
        head.text = title
        head.textSize = 18f
        head.setTypeface(null, android.graphics.Typeface.BOLD)
        head.setTextColor(textColor())
        panel.addView(head, LinearLayout.LayoutParams(match, wrap).apply { bottomMargin = dp(12) })

        rows.forEachIndexed { i, row ->
            val line = TextView(this)
            line.text = row.first
            line.textSize = 16f
            line.setTextColor(textColor())
            line.gravity = Gravity.CENTER_VERTICAL
            line.minHeight = dp(52)
            line.setPadding(dp(16), 0, dp(16), 0)
            line.background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(if (i == checked) selColor() else surfaceColor())
            }
            if (i == checked) {
                line.setCompoundDrawables(null, null, Icons.drawable(this, "tick", dp(20), accentColor()), null)
                line.compoundDrawablePadding = dp(8)
            }
            line.setOnClickListener {
                dialog.dismiss()
                row.second()
            }
            panel.addView(line, LinearLayout.LayoutParams(match, wrap).apply { bottomMargin = dp(6) })
        }

        if (onBack != null) {
            val back = TextView(this)
            back.text = "Voltar"
            back.textSize = 15f
            back.setTypeface(null, android.graphics.Typeface.BOLD)
            back.setTextColor(accentColor())
            back.gravity = Gravity.CENTER
            back.setPadding(0, dp(12), 0, dp(4))
            back.setOnClickListener {
                dialog.dismiss()
                onBack()
            }
            panel.addView(back, LinearLayout.LayoutParams(match, wrap))
        }

        dialog.setContentView(panel)
        dialog.window?.apply {
            setLayout(match, wrap)
            setGravity(Gravity.BOTTOM)
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        }
        dialog.show()
    }

    /** Seleciona todos os itens da pasta atual. */
    private fun selectAll() {
        selected.clear()
        selected.addAll(entries)
        updateSelectionBar()
        fileAdapter.notifyDataSetChanged()
    }

    /** Limpa a seleção. */
    private fun clearSelection() {
        selected.clear()
        updateSelectionBar()
    }

    /** Pega os itens marcados e limpa a seleção. */
    private fun takeSelection(): List<File> {
        val list = selected.toList()
        clearSelection()
        fileAdapter.notifyDataSetChanged()
        return list
    }

    /** Diz se o item está dentro da lixeira. */
    private fun isTrashItem(file: File): Boolean =
        file.parentFile?.absolutePath == Trash.dir.absolutePath

    /** Mostra ou esconde os botões da barra de seleção, conforme os itens marcados. */
    private fun updateSelectionBar() {
        if (selected.isEmpty()) {
            selectionBar.visibility = View.GONE
            return
        }
        selectionBar.visibility = View.VISIBLE
        val n = selected.size
        val trashMode = selected.all { isTrashItem(it) }
        selectionLabel.text = n.toString() + if (n > 1) " selecionados" else " selecionado"
        btnCopy.visibility = if (trashMode) View.GONE else View.VISIBLE
        btnMove.visibility = if (trashMode) View.GONE else View.VISIBLE
        btnDelete.text = if (trashMode) "Apagar" else "Excluir"
        btnDelete.visibility = View.VISIBLE
        btnRename.visibility = if (!trashMode && n == 1) View.VISIBLE else View.GONE
        btnRestore.visibility = if (trashMode) View.VISIBLE else View.GONE
        btnCompare.visibility = if (!trashMode && n == 2 && selected.all { isDst(it) }) View.VISIBLE else View.GONE
        btnBatchRename.visibility = if (!trashMode && n >= 2) View.VISIBLE else View.GONE
        btnShare.visibility = if (trashMode) View.GONE else View.VISIBLE
    }

    /** Apaga os itens: manda para a lixeira, ou exclui de vez se já estiverem nela. */
    private fun deleteSelection() {
        val files = takeSelection()
        if (files.isEmpty()) return
        if (files.all { isTrashItem(it) }) {
            confirmForever(files)
        } else {
            confirmTrash(files)
        }
    }

    // ---------- copiar, mover e colar ----------

    /**
     * Abre a janela para escolher onde copiar ou mover os itens.
     * Começa pelos armazenamentos e pelos favoritos, e vai descendo pelas pastas.
     */
    private fun askDestination(files: List<File>, moving: Boolean) {
        if (files.isEmpty()) return
        showPicker(null, files, moving)
    }

    /**
     * Mostra o nível atual da escolha de destino.
     * [dir] é a pasta em que o usuário está; null mostra os armazenamentos e favoritos.
     */
    private fun showPicker(dir: File?, files: List<File>, moving: Boolean) {
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        val title: String
        if (dir == null) {
            title = if (moving) "Mover para…" else "Copiar para…"
            for (root in storageRoots()) actions.add(rootLabel(root) to { showPicker(root, files, moving) })
            for (fav in favoriteFiles()) actions.add("★ " + fav.name to { showPicker(fav, files, moving) })
        } else {
            title = (if (moving) "Mover para: " else "Copiar para: ") + dir.name
            actions.add("✔ Usar esta pasta" to { pasteTo(dir, files, moving) })
            actions.add("↑ Subir" to { showPicker(if (roots.contains(dir)) null else dir.parentFile, files, moving) })
            val subs = (dir.listFiles() ?: emptyArray<File>())
                .filter { it.isDirectory && it != Trash.dir }
                .sortedBy { it.name.lowercase() }
            for (sub in subs) actions.add(sub.name to { showPicker(sub, files, moving) })
        }
        if (actions.isEmpty()) {
            toast("Nenhum local disponível.")
            return
        }
        dialogBuilder()
            .setTitle(title)
            .setItems(actions.map { it.first }.toTypedArray()) { _, which -> actions[which].second() }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** Copia ou move os itens para a pasta escolhida, em segundo plano. */
    private fun pasteTo(target: File, files: List<File>, moving: Boolean) {
        // Não deixa colocar uma pasta dentro dela mesma.
        val inside = files.firstOrNull { f ->
            f.isDirectory && (target.absolutePath == f.absolutePath || target.absolutePath.startsWith(f.absolutePath + "/"))
        }
        if (inside != null) {
            toast("Não é possível colocar \"" + inside.name + "\" dentro dele mesmo.")
            return
        }
        runBatch(files, if (moving) "Movendo" else "Copiando") { file ->
            if (moving) FileOps.move(file, target) else FileOps.copy(file, target)
        }
    }

    // ---------- lixeira ----------

    /** Abre a lixeira. */
    private fun openTrash() {
        leaveSearch()
        current = Trash.dir
        refresh()
    }

    /** Pede confirmação antes de mandar itens para a lixeira. */
    private fun confirmTrash(files: List<File>) {
        dialogBuilder()
            .setTitle("Mover para a lixeira?")
            .setMessage(files.size.toString() + " item(ns). Você pode restaurar depois, na Lixeira.")
            .setPositiveButton("Mover") { _, _ ->
                runBatch(files, "Movendo para a lixeira") { Trash.moveToTrash(it) }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** Devolve os itens da lixeira para a pasta de origem. */
    private fun restoreItems(files: List<File>) {
        runBatch(files, "Restaurando") { Trash.restore(it) }
    }

    /** Pede confirmação antes de excluir de vez. Não tem como desfazer. */
    private fun confirmForever(files: List<File>) {
        dialogBuilder()
            .setTitle("Apagar definitivamente?")
            .setMessage(files.size.toString() + " item(ns). Isso não pode ser desfeito.")
            .setPositiveButton("Apagar") { _, _ ->
                runBatch(files, "Excluindo") { Trash.deleteForever(it) }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** Pede confirmação antes de esvaziar a lixeira. */
    private fun confirmEmptyTrash() {
        dialogBuilder()
            .setTitle("Esvaziar a lixeira?")
            .setMessage("Todos os itens da lixeira serão apagados de vez.")
            .setPositiveButton("Esvaziar") { _, _ ->
                runFileOp("Esvaziando a lixeira") { Trash.empty() }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    // ---------- favoritos ----------

    /** Lista de pastas favoritas, salva nas preferências. */
    private fun favoritePaths(): MutableList<String> =
        (prefs.getString("favoritos", "") ?: "")
            .split("\n")
            .filter { it.isNotBlank() }
            .toMutableList()

    /** Favoritos que ainda existem, para mostrar na tela inicial. */
    private fun favoriteFiles(): List<File> =
        favoritePaths().map { File(it) }.filter { it.exists() }

    /** Diz se uma pasta está nos favoritos. */
    private fun isFavorite(dir: File): Boolean = favoritePaths().contains(dir.absolutePath)

    /** Adiciona ou remove uma pasta dos favoritos. */
    private fun toggleFavorite(dir: File) {
        val list = favoritePaths()
        if (list.contains(dir.absolutePath)) {
            list.remove(dir.absolutePath)
            toast("Removido dos favoritos")
        } else {
            list.add(dir.absolutePath)
            toast("Adicionado aos favoritos")
        }
        prefs.edit().putString("favoritos", list.joinToString("\n")).apply()
        refresh()
    }

    /** Pede confirmação antes de tirar uma pasta dos favoritos. */
    private fun confirmRemoveFavorite(dir: File) {
        dialogBuilder()
            .setTitle("Remover dos favoritos?")
            .setMessage(dir.name)
            .setPositiveButton("Remover") { _, _ -> toggleFavorite(dir) }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    // ---------- operações de arquivo ----------

    /** Pede o novo nome de um arquivo ou pasta. */
    private fun askRename(file: File) {
        val input = inputField()
        input.setText(file.name)
        input.setSelectAllOnFocus(true)
        input.setPadding(dp(20), dp(12), dp(20), dp(12))
        dialogBuilder()
            .setTitle("Renomear")
            .setView(input)
            .setPositiveButton("OK") { _, _ ->
                val err = FileOps.rename(file, input.text.toString())
                if (err != null) toast(err)
                refresh()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** Roda uma operação por item em segundo plano e mostra um resumo dos erros. */
    private fun runBatch(files: List<File>, label: String? = null, op: (File) -> String?) {
        runFileOp(label) {
            var errors = 0
            var last: String? = null
            for (file in files) {
                val err = op(file)
                if (err != null) {
                    errors++
                    last = err
                }
            }
            when {
                errors == 0 -> null
                files.size == 1 -> last
                else -> errors.toString() + " de " + files.size + " itens não foram processados. Último erro: " + last
            }
        }
    }

    /** Roda a operação fora da tela principal (cópias grandes podem demorar). */
    private fun runFileOp(label: String? = null, work: () -> String?) {
        if (label != null) toast(label + "…")
        executor.execute {
            val err = try {
                work()
            } catch (e: Exception) {
                e.message ?: "Erro inesperado."
            }
            mainHandler.post {
                if (err != null) toast(err)
                refresh()
            }
        }
    }

    // ---------- arquivos DST ----------

    /** Diz se o arquivo é um bordado DST, pela extensão .dst. */
    private fun isDst(file: File): Boolean =
        file.isFile && file.extension.equals("dst", ignoreCase = true)

    /** Chave do cache: caminho e data de modificação. Se o arquivo mudar, a miniatura é refeita. */
    private fun cacheKey(file: File): String = file.absolutePath + "|" + file.lastModified()

    /** Lê o DST em segundo plano e atualiza a lista quando a miniatura ficar pronta. */
    private fun requestThumb(file: File, key: String) {
        if (!pending.add(key)) return
        executor.execute {
            val thumb = try {
                val design = DstReader.read(file)
                if (design == null) {
                    Thumb(null, null)
                } else {
                    Thumb(DstRenderer.render(design, 256), design.summary)
                }
            } catch (t: Throwable) {
                Thumb(null, null)
            }
            mainHandler.post {
                pending.remove(key)
                thumbCache.put(key, thumb)
                fileAdapter.notifyDataSetChanged()
            }
        }
    }

    /** Janela com o desenho maior e todos os detalhes do DST. */
    private fun showDstDetails(file: File) {
        val side = minOf(resources.displayMetrics.widthPixels - dp(80), dp(340))

        val image = ImageView(this)
        image.setBackgroundColor(Color.WHITE)
        val imageParams = LinearLayout.LayoutParams(side, side)
        imageParams.gravity = Gravity.CENTER_HORIZONTAL

        val text = TextView(this)
        text.textSize = 15f
        text.setPadding(0, dp(12), 0, 0)
        text.text = "Carregando…"

        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(20), dp(8), dp(20), 0)
        box.addView(image, imageParams)
        box.addView(text)

        dialogBuilder()
            .setTitle(file.name)
            .setView(box)
            .setNeutralButton("Imprimir ficha") { _, _ -> printDstSheet(file) }
            .setPositiveButton("Fechar", null)
            .show()

        executor.execute {
            var design: DstDesign? = null
            var bitmap: Bitmap? = null
            try {
                design = DstReader.read(file)
                if (design != null) bitmap = DstRenderer.render(design, 720)
            } catch (t: Throwable) {
                design = null
            }
            val summary = design?.summary
            mainHandler.post {
                if (summary == null) {
                    text.text = "Não foi possível ler este arquivo DST."
                } else {
                    image.setImageBitmap(bitmap)
                    text.text = summary.detailText()
                }
            }
        }
    }

    // ---------- impressão ----------

    /**
     * Gera a ficha do DST em PDF (em segundo plano) e abre a tela de impressão do Android.
     */
    private fun printDstSheet(file: File) {
        toast("Preparando a ficha…")
        executor.execute {
            val design = try { DstReader.read(file) } catch (e: Exception) { null }
            if (design == null) {
                mainHandler.post { toast("Não foi possível ler este arquivo DST.") }
                return@execute
            }
            val pdf = File(cacheDir, "ficha_" + file.nameWithoutExtension + ".pdf")
            val err = DstSheet.write(design, file.name, pdf)
            mainHandler.post {
                if (err != null) toast(err) else printPdf(pdf, "Ficha " + file.name)
            }
        }
    }

    /**
     * Gera a galeria em PDF (em segundo plano) e entrega o resultado.
     * Sem [selection], usa todos os arquivos da pasta (ignora o filtro da tela).
     * Com [selection], usa só os itens marcados. Por padrão abre a impressão;
     * [onReady] permite outro destino, como compartilhar.
     */
    private fun printFolderList(dir: File, selection: List<File>? = null, onReady: ((File, File) -> Unit)? = null) {
        toast(if (selection == null) "Preparando a galeria…" else "Preparando a galeria da seleção…")
        executor.execute {
            // Lê a pasta inteira (sem a lixeira) ou usa a seleção, sempre na ordem da tela.
            val items = sortFiles(selection ?: (dir.listFiles() ?: emptyArray<File>()).filter { it != Trash.dir })
            if (items.isEmpty()) {
                mainHandler.post { toast("Pasta vazia, nada para imprimir.") }
                return@execute
            }
            val title = if (selection == null) dir.name else "Seleção · " + dir.name
            val base = if (selection == null) "galeria_" + dir.name else "galeria_selecao_" + dir.name
            // Gera as duas orientações; a escolhida na impressão decide qual vai para a impressora.
            val portrait = File(cacheDir, "$base.pdf")
            val landscape = File(cacheDir, "${base}_paisagem.pdf")
            val err = DstList.write(items, title, dir.absolutePath, portrait, false)
                ?: DstList.write(items, title, dir.absolutePath, landscape, true)
            mainHandler.post {
                if (err != null) toast(err)
                else if (onReady != null) onReady(portrait, landscape)
                else printPdfs(portrait, landscape, "Galeria " + title)
            }
        }
    }

    /** Imprime a galeria só dos itens marcados. */
    private fun printSelection() {
        val dir = current ?: return
        printFolderList(dir, selected.toList())
    }

    /** Gera a galeria dos itens marcados (em retrato) e abre o compartilhamento do PDF. */
    private fun shareSelection() {
        val dir = current ?: return
        printFolderList(dir, selected.toList()) { portrait, _ -> sharePdf(portrait) }
    }

    /** Abre o compartilhamento de um PDF gerado no cache (WhatsApp, e-mail, etc.). */
    private fun sharePdf(pdf: File) {
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", pdf)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "Compartilhar PDF"))
    }

    /** Imprime um PDF só (ficha). */
    private fun printPdf(pdf: File, jobName: String) = printPdfs(pdf, null, jobName)

    /**
     * Entrega ao serviço de impressão do Android um PDF em retrato e, se houver, outro em paisagem.
     * Quando o usuário muda a orientação na janela de impressão, envia a versão correspondente.
     */
    private fun printPdfs(portrait: File, landscape: File?, jobName: String) {
        val manager = getSystemService(Context.PRINT_SERVICE) as PrintManager
        var chosen = portrait
        val adapter = object : PrintDocumentAdapter() {
            // Escolhe a versão da orientação pedida e informa quantas páginas ela tem.
            override fun onLayout(
                oldAttributes: PrintAttributes?,
                newAttributes: PrintAttributes?,
                cancel: CancellationSignal?,
                callback: PrintDocumentAdapter.LayoutResultCallback,
                extras: Bundle?
            ) {
                if (cancel?.isCanceled == true) {
                    callback.onLayoutCancelled()
                    return
                }
                val wantLandscape = newAttributes?.mediaSize?.isPortrait == false
                chosen = if (wantLandscape && landscape != null) landscape else portrait
                val info = PrintDocumentInfo.Builder(chosen.name)
                    .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                    .setPageCount(pageCountOf(chosen))
                    .build()
                callback.onLayoutFinished(info, true)
            }

            // Copia o PDF escolhido para o destino que o sistema forneceu.
            override fun onWrite(
                pages: Array<out PageRange>?,
                destination: ParcelFileDescriptor,
                cancel: CancellationSignal?,
                callback: PrintDocumentAdapter.WriteResultCallback
            ) {
                try {
                    FileInputStream(chosen).use { input ->
                        FileOutputStream(destination.fileDescriptor).use { output -> input.copyTo(output) }
                    }
                    callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                } catch (e: Exception) {
                    callback.onWriteFailed(e.message ?: "Erro ao imprimir.")
                }
            }
        }
        val attributes = PrintAttributes.Builder()
            .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
            .build()
        manager.print(jobName, adapter, attributes)
    }

    /** Número de páginas de um PDF. Se não der para ler, devolve "desconhecido" e o sistema lida com isso. */
    private fun pageCountOf(pdf: File): Int =
        try {
            ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd).use { it.pageCount }
            }
        } catch (e: Exception) {
            PrintDocumentInfo.PAGE_COUNT_UNKNOWN
        }

    // ---------- utilidades ----------

    /** Mostra uma mensagem no meio da lista, ou esconde a mensagem se o texto for null. */
    private fun showMessage(text: String?) {
        if (text == null) {
            messageView.visibility = View.GONE
        } else {
            messageView.text = text
            messageView.setTextColor(textColor())
            messageView.visibility = View.VISIBLE
        }
    }

    /** Mostra um aviso rápido na parte de baixo da tela. */
    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    /** Data de modificação do arquivo, no formato do celular. */
    private fun formatDate(file: File): String =
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
            .format(Date(file.lastModified()))

    /** Item da lista (horizontal) ou da grade (vertical). */
    private fun newItemView(grid: Boolean): LinearLayout {
        val item = LinearLayout(this)
        item.tag = grid
        item.orientation = if (grid) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        item.gravity = if (grid) Gravity.CENTER_HORIZONTAL else Gravity.CENTER_VERTICAL
        val pad = if (grid) 8 else 12
        item.setPadding(dp(pad), dp(12), dp(pad), dp(12))

        val thumb = ImageView(this)
        item.addView(thumb, LinearLayout.LayoutParams(dp(64), dp(64)))

        val texts = LinearLayout(this)
        texts.orientation = LinearLayout.VERTICAL
        val title = TextView(this)
        title.textSize = if (grid) 13f else 16f
        title.setTypeface(null, android.graphics.Typeface.BOLD)
        title.maxLines = if (grid) 2 else 3
        title.ellipsize = TextUtils.TruncateAt.END
        if (grid) title.gravity = Gravity.CENTER_HORIZONTAL
        val detail = TextView(this)
        detail.textSize = 13f
        detail.maxLines = 1
        detail.ellipsize = TextUtils.TruncateAt.END
        if (grid) detail.gravity = Gravity.CENTER_HORIZONTAL
        texts.addView(title)
        texts.addView(detail)

        val textParams = if (grid) {
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        } else {
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        item.addView(texts, textParams)
        return item
    }

    /** Converte dp (medida independente de tela) em pixels. */
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}

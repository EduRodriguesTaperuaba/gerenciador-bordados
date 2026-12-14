package com.eduardo.arquivos

import android.os.Environment
import java.io.File

/**
 * Lixeira da versão 4. Itens apagados vão para uma pasta oculta no armazenamento interno.
 * Um arquivo de índice guarda o caminho original de cada item, para poder restaurar.
 */
object Trash {
    val dir: File by lazy { File(Environment.getExternalStorageDirectory(), ".Lixeira-Arquivos") }

    private const val INDEX_NAME = "indice.txt"

    private fun indexFile(): File = File(dir, INDEX_NAME)

    private fun readIndex(): Map<String, String> {
        val f = indexFile()
        if (!f.exists()) return emptyMap()
        val map = HashMap<String, String>()
        for (line in f.readLines()) {
            val tab = line.indexOf('\t')
            if (tab > 0) map[line.substring(0, tab)] = line.substring(tab + 1)
        }
        return map
    }

    private fun writeIndex(map: Map<String, String>) {
        val text = map.entries.joinToString("") { it.key + "\t" + it.value + "\n" }
        indexFile().writeText(text)
    }

    /** Itens da lixeira, do mais recente para o mais antigo. */
    fun items(): List<File> {
        val files = dir.listFiles()?.filter { it.name != INDEX_NAME } ?: return emptyList()
        // A data é lida uma só vez por arquivo, antes de ordenar. Se ela mudasse no meio
        // da ordenação, a comparação ficaria inconsistente e o Android lançaria erro.
        val dates = files.associateWith { it.lastModified() }
        return files.sortedByDescending { dates[it] ?: 0L }
    }

    fun originalOf(item: File): String? = readIndex()[item.name]

    /** Índice completo (nome na lixeira -> caminho original), lido uma vez por atualização. */
    fun index(): Map<String, String> = readIndex()

    /** Move o item para a lixeira. Devolve null se deu certo. */
    fun moveToTrash(file: File): String? {
        if (!dir.exists() && !dir.mkdirs()) return "Não consegui criar a lixeira."
        val target = File(dir, System.currentTimeMillis().toString() + "_" + file.name)
        return try {
            if (!relocate(file, target)) return "Não consegui mover para a lixeira."
            val map = LinkedHashMap(readIndex())
            map[target.name] = file.absolutePath
            writeIndex(map)
            null
        } catch (e: Exception) {
            target.deleteRecursively()
            "Falha ao mover para a lixeira: " + (e.message ?: "erro desconhecido")
        }
    }

    /** Devolve o item à pasta original. Se já existir algo com o mesmo nome, cria "nome (2)". */
    fun restore(item: File): String? {
        val original = originalOf(item) ?: return "Não encontrei a pasta original deste item."
        val dest = File(original)
        val parent = dest.parentFile ?: return "Caminho original inválido."
        if (!parent.exists() && !parent.mkdirs()) return "A pasta original não existe mais."
        val target = if (dest.exists()) FileOps.uniqueTarget(parent, dest.name) else dest
        return try {
            if (!relocate(item, target)) return "Não consegui restaurar " + item.name + "."
            val map = LinkedHashMap(readIndex())
            map.remove(item.name)
            writeIndex(map)
            null
        } catch (e: Exception) {
            "Falha ao restaurar: " + (e.message ?: "erro desconhecido")
        }
    }

    /** Apaga de vez, sem volta. */
    fun deleteForever(item: File): String? {
        if (!item.deleteRecursively()) return "Não consegui apagar " + item.name + "."
        val map = LinkedHashMap(readIndex())
        map.remove(item.name)
        writeIndex(map)
        return null
    }

    /** Esvazia a lixeira inteira. */
    fun empty(): String? {
        var errors = 0
        for (item in items()) {
            if (!item.deleteRecursively()) errors++
        }
        writeIndex(readIndex().filterKeys { File(dir, it).exists() })
        return if (errors == 0) null else errors.toString() + " item(ns) não puderam ser apagados."
    }

    /** Renomeia se estiver no mesmo disco; senão copia e apaga o original. */
    private fun relocate(src: File, target: File): Boolean {
        if (src.renameTo(target)) return true
        if (src.isDirectory) {
            src.copyRecursively(target, overwrite = false)
        } else {
            src.copyTo(target, overwrite = false)
        }
        if (src.deleteRecursively()) return true
        target.deleteRecursively()
        return false
    }
}

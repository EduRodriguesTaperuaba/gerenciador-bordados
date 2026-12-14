package com.eduardo.arquivos

import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

/** Procura arquivos com o mesmo conteúdo (primeiro pelo tamanho, depois pelo SHA-256). */
object Duplicates {
    private const val TRASH_NAME = ".Lixeira-Arquivos"

    /**
     * Devolve grupos de cópias idênticas, cada grupo com 2 ou mais arquivos.
     * Dentro de cada grupo, o primeiro é o mais antigo (é o que se mantém).
     */
    fun find(root: File, limit: Int = 50000): List<List<File>> {
        val bySize = HashMap<Long, MutableList<File>>()
        var count = 0
        val stack = ArrayDeque<File>()
        stack.add(root)
        while (stack.isNotEmpty() && count < limit) {
            val dir = stack.removeLast()
            val children = dir.listFiles() ?: continue
            for (child in children) {
                if (child.isDirectory) {
                    if (child.name != TRASH_NAME) stack.add(child)
                } else if (child.isFile && child.length() > 0) {
                    bySize.getOrPut(child.length()) { mutableListOf() }.add(child)
                    count++
                }
            }
        }

        val groups = ArrayList<List<File>>()
        for (sameSize in bySize.values) {
            if (sameSize.size < 2) continue
            val byHash = HashMap<String, MutableList<File>>()
            for (file in sameSize) {
                val hash = hashOf(file) ?: continue
                byHash.getOrPut(hash) { mutableListOf() }.add(file)
            }
            for (group in byHash.values) {
                if (group.size >= 2) {
                    // Data lida uma vez por arquivo, para a ordenação não ver valores mudando.
                    val dates = group.associateWith { it.lastModified() }
                    groups.add(group.sortedWith(compareBy<File>({ dates[it] }, { it.absolutePath.length })))
                }
            }
        }
        return groups
    }

    /** Cópias que podem ser apagadas: tudo do grupo, menos o primeiro (o mais antigo). */
    fun extras(groups: List<List<File>>): List<File> = groups.flatMap { it.drop(1) }

    private fun hashOf(file: File): String? =
        try {
            val md = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    md.update(buffer, 0, read)
                }
            }
            md.digest().joinToString("") { "%02x".format(it) }
        } catch (e: Exception) {
            null
        }
}

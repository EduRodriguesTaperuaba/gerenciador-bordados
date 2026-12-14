package com.eduardo.arquivos

import java.io.File

/**
 * Operações de arquivo da versão 3: copiar, mover, renomear e apagar.
 * Cada função devolve null se deu certo, ou a mensagem de erro para mostrar ao usuário.
 */
object FileOps {

    /** Nome livre na pasta: "foto.dst" vira "foto (2).dst" se já existir. */
    fun uniqueTarget(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var n = 2
        while (true) {
            candidate = File(dir, "$base ($n)$ext")
            if (!candidate.exists()) return candidate
            n++
        }
    }

    private fun isInside(child: File, parent: File): Boolean =
        child.canonicalPath == parent.canonicalPath ||
            child.canonicalPath.startsWith(parent.canonicalPath + File.separator)

    fun copy(src: File, dstDir: File): String? {
        if (src.isDirectory && isInside(dstDir, src)) {
            return "Não dá para copiar uma pasta para dentro dela mesma."
        }
        val target = uniqueTarget(dstDir, src.name)
        return try {
            if (src.isDirectory) {
                src.copyRecursively(target, overwrite = false)
            } else {
                src.copyTo(target, overwrite = false)
            }
            null
        } catch (e: Exception) {
            target.deleteRecursively()
            "Falha ao copiar: " + (e.message ?: "erro desconhecido")
        }
    }

    fun move(src: File, dstDir: File): String? {
        if (src.isDirectory && isInside(dstDir, src)) {
            return "Não dá para mover uma pasta para dentro dela mesma."
        }
        // Mesmo disco: basta renomear o caminho (rápido e seguro)
        val target = uniqueTarget(dstDir, src.name)
        if (src.renameTo(target)) return null

        // Outro disco (ex.: interno para o SD): copia e depois apaga a origem
        val err = copy(src, dstDir)
        if (err != null) return err
        return if (src.deleteRecursively()) {
            null
        } else {
            "Copiado, mas não consegui apagar o original."
        }
    }

    fun rename(file: File, newName: String): String? {
        val name = newName.trim()
        if (name.isEmpty() || name.contains('/')) return "Nome inválido."
        val target = File(file.parentFile, name)
        if (target.exists()) return "Já existe um item com esse nome."
        return if (file.renameTo(target)) null else "Não consegui renomear."
    }

    fun delete(file: File): String? =
        if (file.deleteRecursively()) null else "Não consegui apagar."
}

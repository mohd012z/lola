package com.msa.lola.model

import java.io.File
import java.io.InputStream

class GgufModelStore(private val root: File) {
    data class StoredModel(val file: File, val sizeBytes: Long)

    init { root.mkdirs() }

    fun import(name: String, input: InputStream, onProgress: (Long) -> Unit = {}): StoredModel {
        require(name.endsWith(".gguf", ignoreCase = true)) { "Select a .gguf model" }
        val safeName = name.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
        require(safeName.isNotBlank() && safeName != ".gguf") { "Invalid GGUF filename" }
        val tmp = File(root, "$safeName.part")
        val target = File(root, safeName)
        try {
            input.use { source ->
                tmp.outputStream().use { output ->
                    val buffer = ByteArray(1024 * 1024)
                    var copied = 0L
                    var reported = 0L
                    while (true) {
                        val n = source.read(buffer)
                        if (n < 0) break
                        if (n == 0) continue
                        output.write(buffer, 0, n)
                        copied += n
                        if (copied - reported >= 4L * 1024 * 1024) {
                            onProgress(copied)
                            reported = copied
                        }
                    }
                    onProgress(copied)
                }
            }
            require(tmp.length() >= 4) { "GGUF file is empty" }
            val magic = ByteArray(4).also { header -> java.io.DataInputStream(tmp.inputStream()).use { it.readFully(header) } }
            require(magic.contentEquals(byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte()))) {
                "Invalid GGUF header"
            }
            if (target.exists()) target.delete()
            check(tmp.renameTo(target)) { "Unable to store GGUF model" }
            setActive(target)
            return StoredModel(target, target.length())
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }
    }

    fun active(): File? {
        val name = File(root, ".active").takeIf { it.isFile }?.readText()?.trim().orEmpty()
        if (name.isBlank()) return null
        return File(root, name).takeIf { it.isFile && it.extension.equals("gguf", true) }
    }

    fun setActive(file: File) {
        require(file.parentFile?.canonicalFile == root.canonicalFile) { "Model must be inside LOLA model store" }
        require(file.isFile && file.extension.equals("gguf", true)) { "Active model must be GGUF" }
        File(root, ".active").writeText(file.name)
    }
}
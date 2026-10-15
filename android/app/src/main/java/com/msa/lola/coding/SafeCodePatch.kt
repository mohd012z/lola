package com.msa.lola.coding

import java.io.File
import java.nio.charset.CodingErrorAction
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * User-approved whole-file patch transaction. Never executes source code.
 * Rejects stale proposals, symlinks, paths outside the workspace and secrets.
 */
class SafeCodePatch(private val workspace: File, private val maxBytes: Int = 1_000_000) {
    data class Proposal(val relativePath: String, val oldSha256: String, val original: String, val replacement: String)
    data class Receipt(val relativePath: String, val beforeSha256: String, val afterSha256: String, val backup: File)

    private val secretNames = setOf(".env", "local.properties", "google-services.json", "secrets.properties", "credentials.json")
    private val allowed = setOf("kt","kts","java","py","js","ts","tsx","jsx","c","h","cpp","hpp","rs","go","swift","html","css","json","xml","yaml","yml","toml","md","sql","sh","gradle")
    private fun sha(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun target(relativePath: String): File {
        require(relativePath.isNotBlank() && !relativePath.startsWith('/') && '\\' !in relativePath)
        require(relativePath.split('/').all { it.isNotEmpty() && it != "." && it != ".." && !it.startsWith('.') })
        require(relativePath.split('/').none { it.lowercase() in secretNames || it in setOf("build","node_modules",".gradle") })
        require(relativePath.substringAfterLast('.',"").lowercase() in allowed)
        val base = workspace.canonicalFile
        require(base.isDirectory && !Files.isSymbolicLink(workspace.toPath()))
        val candidate = File(base, relativePath)
        require(candidate.canonicalFile.toPath().startsWith(base.toPath()))
        require(candidate.isFile && !Files.isSymbolicLink(candidate.toPath()))
        require(candidate.length() in 0..maxBytes.toLong())
        return candidate
    }

    private fun read(file: File): String {
        val bytes = file.readBytes()
        require(bytes.size <= maxBytes && bytes.none { it == 0.toByte() })
        return StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
    }

    fun propose(path: String, replacement: String): Proposal {
        require(replacement.toByteArray(Charsets.UTF_8).size <= maxBytes)
        val file = target(path)
        val original = read(file)
        return Proposal(path, sha(file.readBytes()), original, replacement)
    }

    @Synchronized
    fun applyApproved(proposal: Proposal, approved: Boolean): Receipt {
        require(approved) { "User approval required" }
        val file = target(proposal.relativePath)
        val current = file.readBytes()
        require(sha(current) == proposal.oldSha256 && read(file) == proposal.original) { "Source changed since preview" }
        val replacement = proposal.replacement.toByteArray(Charsets.UTF_8)
        require(replacement.size <= maxBytes && !proposal.replacement.contains('\u0000'))
        val backup = File.createTempFile("lola-code-backup-", ".bak", workspace)
        val staged = File.createTempFile("lola-code-stage-", ".tmp", file.parentFile)
        try {
            backup.writeBytes(current)
            staged.writeBytes(replacement)
            Files.move(staged.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            return Receipt(proposal.relativePath, sha(current), sha(replacement), backup)
        } catch (t: Throwable) {
            if (sha(file.readBytes()) != sha(current)) file.writeBytes(current)
            throw t
        } finally {
            staged.delete()
        }
    }

    @Synchronized
    fun rollback(receipt: Receipt, approved: Boolean) {
        require(approved) { "User approval required" }
        val file = target(receipt.relativePath)
        require(sha(file.readBytes()) == receipt.afterSha256) { "Refusing rollback: file has changed" }
        require(receipt.backup.parentFile.canonicalFile == workspace.canonicalFile)
        val original = receipt.backup.readBytes()
        require(sha(original) == receipt.beforeSha256)
        val staged = File.createTempFile("lola-code-restore-", ".tmp", file.parentFile)
        try {
            staged.writeBytes(original)
            Files.move(staged.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            receipt.backup.delete()
        } finally {
            staged.delete()
        }
    }
}

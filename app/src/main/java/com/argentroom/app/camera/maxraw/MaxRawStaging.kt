// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.maxraw

import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.Properties

/**
 * A dedicated maximum-resolution exposure has exactly one private staging
 * identity. The DngCreator stream is hashed as it writes; the completion
 * record is committed only after the writer's frame/RAW validation and fsync.
 * On restart re-read the sealed source, never infer completeness from length.
 * Incomplete, conflicting or unproved bytes stay private and are not moved
 * into either the normal RAW archive or a public develop queue.
 *
 * The maximum-resolution adapter requires API 31, so its app-private
 * filesystem supports the API 26 NIO calls. No hard-link operation replaces a
 * destination. Directory-force errors leave the recovery record in place.
 */
internal class MaxRawStaging(
    private val destination: File,
    private val syncDirectory: (File) -> Unit = { directory ->
        FileChannel.open(directory.toPath(), StandardOpenOption.READ).use { it.force(true) }
    },
    private val publishOwned:((File,File)->Unit)?=null,
) {
    private fun publishName(source:File,target:File){
        if(publishOwned!=null)publishOwned.invoke(source,target)
        else Files.createLink(target.toPath(),source.toPath())
    }
    private val directory = requireNotNull(destination.parentFile)
    private val stem = destination.nameWithoutExtension
    val part = File(directory, "$stem.maxraw-part")
    val seal = File(directory, "$stem.maxraw-seal")
    private val temporarySeal = File(directory, "$stem.maxraw-seal-tmp")
    fun exists(): Boolean = part.exists() || seal.exists() || temporarySeal.exists()
    private var sealedByWriter = false

    private data class Completion(val size: RawSize, val length: Long, val sha: String) {
        fun valid() = size.valid && length >= size.pixels * 2 && sha.matches(Regex("[0-9a-f]{64}"))
    }

    fun begin() {
        check(!destination.exists() && !exists() && part.createNewFile()) { "maximum RAW staging occupied" }
    }

    /** Only the validated, synced writer may call this. A normal capture
     * does not read back the large raw file solely for the receipt. */
    fun sealVerified(size: RawSize, sha: String) {
        val completed = Completion(size, part.length(), sha)
        check(part.isFile && completed.valid() && !seal.exists() && temporarySeal.createNewFile())
        Properties().apply {
            setProperty("version", "1")
            setProperty("width", size.width.toString())
            setProperty("height", size.height.toString())
            setProperty("length", completed.length.toString())
            setProperty("sha256", sha)
        }.let { properties ->
            temporarySeal.outputStream().use {
                properties.store(it, null)
                it.fd.sync()
            }
        }
        publishName(temporarySeal,seal)
        syncDirectory(directory)
        temporarySeal.delete()
        sealedByWriter = true
    }

    /** The same writer that just sealed this part has exclusive ownership.
     * The recovery entry point instead revalidates the file's content. */
    fun publish(keepProof:Boolean=false): File {
        check(sealedByWriter && seal.isFile && part.isFile)
        publishName(part,destination)
        syncDirectory(directory)
        // Ordinary one-frame captures retain their historical lifecycle.
        // Burst files keep the writer's durable proof until a *separate*
        // per-frame receipt was committed; process death between them must
        // not create a complete but unrecognised photographer's original.
        if(!keepProof)clearProven()
        return destination
    }

    internal data class RetainedProof(val file:File,val length:Long,val sha256:String)

    /** Recovery only, with no live writer. Verify exact bytes before
     * reconstructing a private retained original. Never grants fusion. */
    fun recoverRetained(expectedSize:RawSize):RetainedProof?=runCatching{
        val completion=readCompletion()?.takeIf{it.size==expectedSize}?:return null
        if(Files.isSymbolicLink(destination.toPath())||Files.isSymbolicLink(part.toPath())||Files.isSymbolicLink(seal.toPath()))return null
        if(destination.exists()){
            if(!matches(destination,completion))return null
            if(part.exists()&&!Files.isSameFile(destination.toPath(),part.toPath())&&!matches(part,completion))return null
        }else{
            if(!matches(part,completion))return null
            Files.createLink(destination.toPath(),part.toPath())
        }
        syncDirectory(directory)
        RetainedProof(destination,completion.length,completion.sha)
    }.getOrNull()

    /** Drop only redundant staging artifacts after an independently
     * synced receipt agrees with this file. Unknown remnants stay private. */
    fun confirmRetained(size:RawSize,length:Long,sha256:String){
        val completion=checkNotNull(readCompletion())
        check(completion.size==size&&completion.length==length&&completion.sha==sha256&&destination.isFile&&
            !Files.isSymbolicLink(destination.toPath())&&destination.length()==length)
        // Direct writer or recovery whose file was rehashed. No second large
        // read in the normal successful path.
        syncDirectory(directory)
        clearProven()
    }

    /** Called only with a valid dedicated-RAW shutter admission and no live
     * writer. A surviving file is verified against its writer's exact receipt.
     * Never retain a conflicting target or silently discard a damaged part. */
    fun recover(archived: File, expectedSize: RawSize): Boolean {
        val completed = readCompletion()?.takeIf { it.size == expectedSize } ?: return false
        val current = listOf(destination, archived).filter(File::exists)
        if (current.size > 1) return false
        if (current.isNotEmpty()) {
            val existing = current.single()
            if (!matches(existing, completed)) return false
            if (part.exists() && !Files.isSameFile(existing.toPath(), part.toPath()) && !matches(part, completed)) return false
            syncDirectory(directory)
            clearProven()
            return true
        }
        if (!matches(part, completed)) return false
        publishName(part,destination)
        syncDirectory(directory)
        clearProven()
        return true
    }

    private fun readCompletion(): Completion? = runCatching {
        if (!seal.isFile || seal.length() !in 1..4096) return null
        val p = Properties().apply { seal.inputStream().use(::load) }
        if (p.getProperty("version") != "1") return null
        Completion(
            RawSize(p.getProperty("width").toInt(), p.getProperty("height").toInt()),
            p.getProperty("length").toLong(), p.getProperty("sha256"),
        ).takeIf(Completion::valid)
    }.getOrNull()

    private fun matches(file: File, completion: Completion): Boolean {
        if (!file.isFile || file.length() != completion.length) return false
        return runCatching {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024)
            var read = 0L
            file.inputStream().use {
                while (true) {
                    val n = it.read(buffer)
                    if (n < 0) break
                    if (n == 0) throw IOException("maximum RAW read stalled")
                    digest.update(buffer, 0, n)
                    read += n
                    if (read > completion.length) return false
                }
            }
            read == completion.length && file.length() == read && digest.digest().rawDigestHex() == completion.sha
        }.getOrDefault(false)
    }

    private fun clearProven() {
        // Don't remove the proof if unlinking a redundant source failed.
        // If process death occurs after unlinking the part, the surviving
        // archive/destination will be verified against the same proof.
        if (part.exists() && !part.delete()) return
        if (temporarySeal.exists() && !temporarySeal.delete()) return
        seal.delete()
    }

}

internal fun ByteArray.rawDigestHex(): String = joinToString("") { "%02x".format(it.toInt() and 255) }

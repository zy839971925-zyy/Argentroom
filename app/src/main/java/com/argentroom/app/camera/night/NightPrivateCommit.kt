// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.night

import com.argentroom.app.camera.CameraOriginalPromotion
import com.argentroom.app.camera.cameraOriginalIo
import java.io.File
import java.nio.file.Files

/** The only writers operate in one app process and in an exclusively allocated
 * app-private UUID burst directory. A reopened journal uses the same gate as
 * the live camera callback. A gate is not an arbitrary public-file rename:
 * callers own the exact record/RAW part or the UUID derivative temporary.
 * Android SELinux denies hard-link creation even within that private directory.
 */
internal object NightPrivateCommit {
    private val gates = Array(128) { Any() }

    fun <T> inGroup(directory: File, block: () -> T): T {
        require(directory.isDirectory && !Files.isSymbolicLink(directory.toPath()))
        val canonical = directory.canonicalPath
        return synchronized(gates[(canonical.hashCode() and Int.MAX_VALUE) % gates.size]) {
            check(directory.isDirectory && !Files.isSymbolicLink(directory.toPath()) &&
                directory.canonicalPath == canonical)
            block()
        }
    }

    /** The caller holds its group gate and has already fsynced this exact
     * exclusive temporary; no name is ever replaced, and inode identity is
     * checked by the same Android-safe primitive used by the native camera. */
    fun publish(directory: File, source: File, target: File, sync: (File) -> Unit) =
        inGroup(directory) {
            check(source.parentFile == directory && target.parentFile == directory &&
                source != target && !Files.isSymbolicLink(source.toPath()) &&
                !Files.isSymbolicLink(target.toPath()))
            CameraOriginalPromotion(cameraOriginalIo()).publishClaimedPrivate(source,target,sync)
        }
}

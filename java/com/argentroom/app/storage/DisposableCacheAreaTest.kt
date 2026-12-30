// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.storage

import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DisposableCacheAreaTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun onlyOwnedCompletedRegularLeavesAreRemovedThroughARealisticSymlinkedParent() {
        val actual = tmp.newFolder("actual")
        val alias = tmp.root.resolve("alias")
        Files.createSymbolicLink(alias.toPath(), actual.toPath())
        val root = actual.resolve("cache").also { it.mkdir() }
        val owned = root.resolve("preview.bin").also { it.writeBytes(ByteArray(83)) }
        val original = tmp.root.resolve("original.dng").also { it.writeBytes(ByteArray(1007)) }
        Files.createSymbolicLink(root.resolve("linked.bin").toPath(), original.toPath())
        val folder = root.resolve("folder.bin").also { it.mkdir() }
        val nested = folder.resolve("preview.bin").also { it.writeBytes(ByteArray(3)) }
        val pending = root.resolve("active.tmp").also { it.writeBytes(ByteArray(99)) }
        val fromAlias = alias.resolve(root.name)
        assertEquals(83L, DisposableCacheArea.inspect(fromAlias, false) { it.endsWith(".bin") }.bytes)
        assertTrue(owned.exists())
        assertEquals(83L, DisposableCacheArea.inspect(fromAlias, true) { it.endsWith(".bin") }.bytes)
        assertFalse(owned.exists())
        assertEquals(1007L, original.length())
        assertTrue(root.resolve("linked.bin").exists())
        assertTrue(nested.exists())
        assertTrue(pending.exists())
    }

    @Test fun refusesRedirectedCacheRoot() {
        val outside = tmp.newFolder("elsewhere")
        val sentinel = File(outside, "payload.bin").also { it.writeBytes(ByteArray(7)) }
        val redirected = tmp.root.resolve("cache")
        Files.createSymbolicLink(redirected.toPath(), outside.toPath())
        assertThrows(IOException::class.java) { DisposableCacheArea.inspect(redirected, true) { true } }
        assertTrue(sentinel.exists())
    }
}

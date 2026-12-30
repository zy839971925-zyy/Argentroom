// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import com.argentroom.app.render.RetiredSkinCache
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

class RetiredSkinCacheTest {
    private fun hash(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)}
    @Test fun clearsOnlyExactVerifiedOldModel() {
        val root=java.nio.file.Files.createTempDirectory("retired-model").toFile()
        try {
            val folder=File(root,"skinmodel").apply{mkdirs()}
            val target=File(folder,"selfie_multiclass_256x256.tflite")
            val unknown=File(folder,"unrelated.raw").apply{writeText("camera original")}
            val partial=File(folder,target.name+".part").apply{writeText("unfinished")}
            val owned=byteArrayOf(1,3,5,7)
            target.writeBytes(byteArrayOf(1,2,5,7))
            assertFalse(RetiredSkinCache.clear(root,owned.size.toLong(),hash(owned)))
            assertTrue(target.isFile)
            target.writeBytes(owned)
            assertTrue(RetiredSkinCache.clear(root,owned.size.toLong(),hash(owned)))
            assertFalse(target.exists())
            assertEquals("camera original",unknown.readText())
            assertEquals("unfinished",partial.readText())
        }finally{root.deleteRecursively()}
    }
}

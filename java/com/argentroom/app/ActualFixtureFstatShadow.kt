// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app

import android.os.ParcelFileDescriptor
import android.system.StructStat
import java.io.FileDescriptor
import java.nio.file.Files
import java.nio.file.Paths
import java.nio.file.attribute.FileTime
import java.util.WeakHashMap
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowLinux

/**
 * The locked Robolectric 4.17 Linux shadow calls stat(null) for actual fstat,
 * returning zero size/device/inode. That is correctly refused by production.
 * In these exact fixture-provider integration tests only, supply the actual
 * Linux host's stat of the **open** file description, not guessed metadata or
 * attributes of a path which may already refer to a different file. Unknown
 * descriptors retain the ordinary shadow and cannot authorize a durable hit.
 *
 * This is host evidence through a real descriptor and real file content, not
 * instrumentation of Android's physical provider or MediaStore version hints.
 */
@Implements(className="libcore.io.Linux",minSdk=26,isInAndroidSdk=false)
class ActualFixtureFstatShadow:ShadowLinux(){
    companion object{
        private val registered=WeakHashMap<FileDescriptor,Int>()
        internal fun register(pfd:ParcelFileDescriptor){
            check(pfd.fd>=0)
            synchronized(registered){registered[pfd.fileDescriptor]=pfd.fd}
        }
    }

    @Implementation
    protected override fun fstat(fd:FileDescriptor):StructStat{
        val number=synchronized(registered){registered[fd]} ?: return super.fstat(fd)
        val attrs=Files.readAttributes(Paths.get("/proc/self/fd/$number"),
            "unix:dev,ino,mode,nlink,uid,gid,size,lastAccessTime,lastModifiedTime,ctime")
        fun num(key:String)=attrs.getValue(key) as Number
        fun seconds(key:String)=(attrs.getValue(key) as FileTime).toInstant().epochSecond
        val dev=num("dev").toLong();val inode=num("ino").toLong()
        check(dev!=0L&&inode!=0L&&fd.valid())
        return StructStat(dev,inode,num("mode").toInt(),num("nlink").toLong(),
            num("uid").toInt(),num("gid").toInt(),0L,num("size").toLong(),
            seconds("lastAccessTime"),seconds("lastModifiedTime"),seconds("ctime"),
            0L,0L)
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes

/** Path identity, not the name or a guessed checksum. No symlinks are admitted.
 * The live owner must have finished its writer before promotion; a same-inode
 * hard link is also the durable recovery proof after an interrupted promotion. */
internal data class OriginalPathState(val key:Any, val size:Long, val regular:Boolean)

internal interface CameraOriginalIo{
    fun state(path:File):OriginalPathState?
    fun syncFile(path:File)
    fun linkNoReplace(source:File,target:File)
    fun syncDirectory(path:File)
    fun unlink(path:File)
}

/** On Android use the API21 POSIX primitives (including directory fsync).
 * JVM host tests use their real filesystem, not simulated Android OS calls. */
internal object AndroidCameraOriginalIo:CameraOriginalIo{
    override fun state(path:File):OriginalPathState?=try{
        Os.lstat(path.absolutePath).let{OriginalPathState(it.st_dev to it.st_ino,it.st_size,OsConstants.S_ISREG(it.st_mode))}
    }catch(e:ErrnoException){if(e.errno==OsConstants.ENOENT)null else throw IOException("camera original stat",e)}
    override fun syncFile(path:File){
        val fd=Os.open(path.absolutePath,OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW,0)
        try{Os.fsync(fd)}finally{Os.close(fd)}
    }
    override fun linkNoReplace(source:File,target:File)=Os.link(source.absolutePath,target.absolutePath)
    override fun syncDirectory(path:File){
        val fd=Os.open(path.absolutePath,OsConstants.O_RDONLY or OsConstants.O_DIRECTORY or OsConstants.O_NOFOLLOW,0)
        try{Os.fsync(fd)}finally{Os.close(fd)}
    }
    override fun unlink(path:File)=Os.unlink(path.absolutePath)
}

internal object JvmCameraOriginalIo:CameraOriginalIo{
    override fun state(path:File):OriginalPathState?=try{
        Files.readAttributes(path.toPath(),BasicFileAttributes::class.java,LinkOption.NOFOLLOW_LINKS).let{
            OriginalPathState(checkNotNull(it.fileKey()){"filesystem does not identify originals"},it.size(),it.isRegularFile)
        }
    }catch(_:NoSuchFileException){null}
    override fun syncFile(path:File){FileInputStream(path).use{it.fd.sync()}}
    override fun linkNoReplace(source:File,target:File){Files.createLink(target.toPath(),source.toPath())}
    override fun syncDirectory(path:File){
        FileChannel.open(path.toPath(),StandardOpenOption.READ).use{it.force(true)}
    }
    override fun unlink(path:File){Files.delete(path.toPath())}
}

internal fun cameraOriginalIo():CameraOriginalIo =
    // ART retains the Dalvik VM name; a Robolectric JVM must exercise real
    // host links and fsync rather than Android's simulated kernel primitives.
    if(System.getProperty("java.vm.name")=="Dalvik")AndroidCameraOriginalIo else JvmCameraOriginalIo

/** Only called once a completed callback/verified recovery owns this source.
 * link(2) is atomically no-replace on the private same-filesystem roll. A
 * completed source remains at its old path until the archive name is durable.
 * Any indeterminate error leaves both bytes and the ordinary journal intact. */
internal class CameraOriginalPromotion(private val io:CameraOriginalIo){
    private fun valid(s:OriginalPathState?)=s?.regular==true&&s.size>0L
    private fun fail(message:String):Nothing=throw IOException(message)
    private fun same(a:OriginalPathState?,b:OriginalPathState?)=valid(a)&&a==b

    fun retain(source:File,target:File):File?{
        val destDir=checkNotNull(target.parentFile)
        val stageDir=checkNotNull(source.parentFile)
        val staged=io.state(source)
        val archived=io.state(target)
        if(archived!=null&&!valid(archived))fail("camera original target is occupied or invalid")
        if(staged==null){
            if(archived==null)return null
            // A process may have died after unlink and before the final
            // directory sync. Re-establish durability before reporting ready.
            io.syncFile(target)
            if(!same(archived,io.state(target)))fail("camera archived original changed")
            io.syncDirectory(destDir)
            if(stageDir.isDirectory)io.syncDirectory(stageDir)
            return target
        }
        if(!valid(staged)){
            if(archived!=null)fail("camera original staging conflicts with archive")
            if(staged.regular&&staged.size==0L)return null
            fail("camera original staging is invalid")
        }
        if(archived!=null&&!same(staged,archived))fail("camera original conflicts with archived source")
        io.syncFile(source)
        if(!same(staged,io.state(source)))fail("camera original changed before retention")
        if(archived==null){
            // Do not handle EEXIST as success without a matching durable inode.
            // All application writers are serialized by the capture-stem gate.
            io.linkNoReplace(source,target)
        }
        if(!same(staged,io.state(target)))fail("camera archive identity is unconfirmed")
        io.syncDirectory(destDir)
        if(!same(staged,io.state(source))||!same(staged,io.state(target)))
            fail("camera original changed before staging cleanup")
        io.unlink(source)
        io.syncDirectory(stageDir)
        if(!same(staged,io.state(target)))fail("camera archived original changed after cleanup")
        return target
    }

    /** An intentionally unneeded companion may be removed, but an occupied
     * archive name with conflicting staged bytes is not that companion. */
    fun requireDiscardSafe(source:File,target:File){
        val archived=io.state(target)?:return
        val staged=io.state(source)?:return
        if(!same(archived,staged))fail("camera staging conflicts with archive; both preserved")
        // A matching stage is a possible interrupted promotion. Complete
        // directory durability before permitting the redundant link to vanish.
        io.syncDirectory(checkNotNull(target.parentFile))
    }
}

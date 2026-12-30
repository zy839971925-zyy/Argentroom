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
        // Android's public OsConstants does not expose O_DIRECTORY.
        // Open the directory itself (never a symlink) and prove its type
        // with the actual descriptor before acknowledging a durable name.
        val fd=Os.open(path.absolutePath,OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW,0)
        try{
            if(!OsConstants.S_ISDIR(Os.fstat(fd).st_mode))throw IOException("camera archive parent is not a directory")
            Os.fsync(fd)
        }finally{Os.close(fd)}
    }
    // File.delete performs the private non-directory name removal without
    // relying on Android's hidden Os.unlink API. The caller already proved
    // this exact staged regular inode; any failed removal remains recoverable.
    override fun unlink(path:File){if(!path.delete())throw IOException("camera staging cleanup failed")}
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

    /** Ordinary CameraX owns an exclusively claimed stem in app-private
     * storage, with both names on the same filesystem and all app operations
     * serialized by its stem gate. Use the earlier working atomic rename,
     * verifying actual inode/length before and after it. This is deliberately
     * not the strict dedicated RAW hard-link + directory-fsync proof. Never
     * replace a different pre-existing private original or delete a source on
     * error. A device without directory fsync can still keep a normal photo.
     */
    fun retainClaimedOrdinary(source:File,target:File,requireDirectorySync:Boolean=false):File? {
        val stageDir=checkNotNull(source.parentFile)
        val destDir=checkNotNull(target.parentFile)
        val staged=io.state(source)
        val archived=io.state(target)
        if(archived!=null&&!valid(archived))fail("camera original target is occupied or invalid")
        if(staged==null){
            if(archived==null)return null
            io.syncFile(target)
            if(!same(archived,io.state(target)))fail("camera archived original changed")
            if(requireDirectorySync){
                io.syncDirectory(destDir)
                if(stageDir.isDirectory)io.syncDirectory(stageDir)
            }
            return target
        }
        if(!valid(staged)){
            if(archived==null&&staged.regular&&staged.size==0L)return null
            fail("camera original staging is invalid or conflicts with archive")
        }
        if(archived!=null&&!same(staged,archived))fail("camera original conflicts with archived source")
        io.syncFile(source)
        if(!same(staged,io.state(source)))fail("camera original changed before retention")
        if(archived!=null){
            // Idempotent recovery of the same previous hard-link promotion.
            if(!same(staged,io.state(target)))fail("camera archive identity changed")
            io.unlink(source)
        }else{
            // Exclusive capture-stem ownership is checked by the only caller;
            // this is the original ordinary-path atomic rename, not a public
            // destination or a general no-replace filesystem primitive.
            if(io.state(target)!=null||!source.renameTo(target))fail("could not retain camera original")
        }
        if(!same(staged,io.state(target))||io.state(source)!=null)fail("camera archive identity unconfirmed")
        if(requireDirectorySync){
            io.syncDirectory(destDir)
            io.syncDirectory(stageDir)
            if(!same(staged,io.state(target)))fail("camera archived original changed after sync")
        }else{
            runCatching{io.syncDirectory(destDir)}
            runCatching{io.syncDirectory(stageDir)}
        }
        return target
    }

    /** Android's untrusted_app domain may legitimately deny hard links even
     * within its own sandbox. Only the capture owner's *exclusive private
     * claim* authorizes this method. It isn't a public no-replace primitive:
     * all competing app writers serialize on that stem; target must be absent.
     * Publish the identical synced regular inode by same-directory rename. */
    fun publishClaimedPrivate(source:File,target:File,sync:((File)->Unit)?=null){
        val dir=checkNotNull(source.parentFile)
        check(dir==target.parentFile&&source!=target)
        val staged=io.state(source)
        if(!valid(staged)||io.state(target)!=null)fail("private capture publication occupied or incomplete")
        if(!same(staged,io.state(source))||io.state(target)!=null||!source.renameTo(target))
            fail("private capture publication failed")
        if(!same(staged,io.state(target))||io.state(source)!=null)fail("private capture publication identity changed")
        (sync?:io::syncDirectory)(dir)
        if(!same(staged,io.state(target)))fail("private capture publication changed after sync")
    }

    fun syncDirectory(path:File)=io.syncDirectory(path)

    /** The caller wrote and fsynced a uniquely created complete shutter
     * record. No image capture begins until its exact immutable name exists
     * and the actual containing directory sync succeeded. */
    fun publishShutterRecord(source:File,target:File,sync:((File)->Unit)?){
        val staged=io.state(source)
        if(!valid(staged)||io.state(target)!=null)fail("camera shutter record is occupied or incomplete")
        io.linkNoReplace(source,target)
        if(!same(staged,io.state(target))||!same(staged,io.state(source)))fail("camera shutter record identity changed")
        io.unlink(source)
        (sync?:io::syncDirectory)(checkNotNull(target.parentFile))
        if(!same(staged,io.state(target)))fail("camera shutter record changed after publication")
    }

    /** A final name alone cannot identify a different same-stem staged
     * source. Ordinary recipe recovery may also see a redundant link from
     * an interrupted promotion: only the exact same inode is unambiguous. */
    fun canBindRetained(source:File,target:File):Boolean{
        val archived=io.state(target)
        if(!valid(archived))return false
        val staged=io.state(source)
        return staged==null||same(archived,staged)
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

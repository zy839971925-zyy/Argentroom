/*
 * Argentroom camera ("拍摄直出") — where captured originals live. GPLv3.
 *
 * The selected untouched original of each shot is kept in app-private storage (filesDir/camera)
 * and served as a content:// source by this app's own, non-exported FileProvider. The editor
 * accepts as a source (SourceAccess only takes content:// URIs) and what a restart can still
 * read: SourceAccess restores a TRANSIENT reference whenever it is still readable, and this
 * provider always is. The film-simulated print goes to the system gallery through the export
 * path (SpCameraDevelop); the original never leaves the app unless the user exports it.
 *
 * Kept separate from SharedSourceCopies / AlbumImports on purpose: both of those prune their
 * directories down to the editor's current source, which would delete a roll of camera
 * originals the moment another photo is opened.
 */
package com.argentroom.app.camera

import com.argentroom.app.export.*
import com.argentroom.app.library.*
import com.argentroom.app.source.*
import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import com.argentroom.app.export.EXPORT_BRAND
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * CameraX writes its own private staging files directly. Every URI exposed by
 * this provider is a source, never a writable destination. FileProvider's
 * default openFile("rwt") and delete are unnecessary for camera originals
 * (including same-UID callers). Restrict both before considering an immutable
 * RAW read path; other app-owned document providers are unaffected.
 */
class SpCameraFileProvider : FileProvider() {
    override fun openFile(uri:Uri,mode:String):android.os.ParcelFileDescriptor {
        if(mode!="r") throw java.io.FileNotFoundException("camera sources are read-only")
        val app=context?.applicationContext ?: throw java.io.FileNotFoundException("camera provider unavailable")
        val name=uri.lastPathSegment ?: throw java.io.FileNotFoundException("no camera source")
        if(SpCameraCaptureFiles.shutterDate(name,EXPORT_BRAND)==null)
            throw java.io.FileNotFoundException("not a camera image")
        val exact=SpCameraStorage.isRetainedReference(app,uri) ||
            runCatching { SpCameraStorage.uriFor(app,File(File(SpCameraStorage.directory(app),"staging"),name))==uri }.getOrDefault(false)
        if(!exact) throw java.io.FileNotFoundException("not a camera image path")
        return super.openFile(uri,mode) ?: throw java.io.FileNotFoundException("camera source unavailable")
    }

    override fun delete(uri:Uri,selection:String?,selectionArgs:Array<out String>?):Int =
        throw SecurityException("camera sources cannot be deleted through a URI")
}

internal object SpCameraStorage {
    /** filesDir sub-directory; must match res/xml/camera_capture_paths.xml. */
    const val DIR = "camera"
    private const val PATH_NAME = "captures"
    // Keep claims for the duration of this process. Startup recovery must
    // not interpret a current camera writer as old after a wall-clock change.
    private val processCaptures=java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    fun isProcessCapture(capture:SpCameraCaptureFiles)=capture.jpeg.absolutePath in processCaptures

    fun authority(context: Context): String = "${context.packageName}.camera"

    fun directory(context: Context): File = File(context.applicationContext.filesDir, DIR)

    /** Capture file prefix: the product name every export carries (ExportOptions.EXPORT_BRAND). */
    private const val PREFIX = EXPORT_BRAND

    /**
     * A fresh, unique pair of targets for one capture (`<stem>.jpg` and `<stem>.dng`); neither
     * exists yet. The DNG is only written when the camera captures RAW+JPEG.
     */
    fun newCapture(context: Context, nowMs: Long = System.currentTimeMillis()): SpCameraCaptureFiles {
        val dir = directory(context)
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date(nowMs))
        var capture = SpCameraCaptureFiles(dir, "${PREFIX}_$stamp")
        capture.prepare()
        var n = 1
        while(!capture.reserveStem()){
            if(n>10_000)throw java.io.IOException("camera capture identity allocation exhausted")
            capture=SpCameraCaptureFiles(dir,"${PREFIX}_${stamp}_${n++}")
        }
        processCaptures.add(capture.jpeg.absolutePath)
        return capture
    }

    /** A restored portable project preserves its historical date, but shares
     * the live camera's exact per-stem reservation and recovery fencing. */
    fun reservePortableStem(context:Context,stem:String,
        promotion:CameraOriginalPromotion):SpCameraCaptureFiles?{
        require(SpCameraCaptureFiles.shutterDate("$stem.dng",PREFIX)!=null)
        val capture=SpCameraCaptureFiles(directory(context),stem,promotion)
        capture.prepare()
        if(!capture.reservePortableStem())return null
        processCaptures.add(capture.jpeg.absolutePath)
        return capture
    }

    /** Only an exact retained URI can recover its own original shutter recipe. */
    fun retainedShutter(context: Context, uri: Uri): SpCameraCaptureFiles.Request? {
        if (!isRetainedOriginal(context, uri)) return null
        val stem = uri.lastPathSegment?.substringBeforeLast('.') ?: return null
        val capture=SpCameraCaptureFiles(directory(context),stem)
        if(!capture.canBindRetainedRecipe(uri.lastPathSegment?.endsWith(".dng",ignoreCase=true)==true))return null
        return capture.readShutter()
    }

    /** A retained URI must refer to this capture's actual unambiguous
     * original, not a future path or an occupied name. No extra file hash. */
    fun canBindCameraRecipe(context:Context,uri:Uri):Boolean {
        if(!isRetainedOriginal(context,uri))return false
        val name=uri.lastPathSegment?:return false
        return SpCameraCaptureFiles(directory(context),name.substringBeforeLast('.'))
            .canBindRetainedRecipe(name.endsWith(".dng",ignoreCase=true))
    }

    fun previousCaptures(context: Context, beforeMillis: Long): List<SpCameraCaptureFiles> =
        SpCameraCaptureFiles.previousCaptures(directory(context), PREFIX, beforeMillis)

    fun uriFor(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context.applicationContext, authority(context), file)

    fun isDng(context: Context, uri: Uri): Boolean =
        isCapture(context, uri) && uri.lastPathSegment?.endsWith(".dng", ignoreCase = true) == true

    fun shutterDate(context: Context, uri: Uri): String? =
        uri.lastPathSegment?.substringAfterLast('/')?.takeIf { isCapture(context, uri) }
            ?.let { SpCameraCaptureFiles.shutterDate(it, PREFIX) }

    /** Only the exact URI of a retained camera negative has a stable recipe key. Staging
     * shares this authority; it is deliberately NOT covered. Pure (also used by UI status). */
    fun isRetainedReference(context: Context, uri: Uri): Boolean {
        if (!isCapture(context, uri)) return false
        val name = uri.lastPathSegment ?: return false
        if (SpCameraCaptureFiles.shutterDate(name, PREFIX) == null) return false
        return uri == Uri.Builder().scheme("content").authority(authority(context))
            .appendPath(PATH_NAME).appendPath(name).build()
    }

    /** Blocking. Do not treat a display name, an empty target or a provider alias as proof
     * that the photo backing a recipe is still in our private roll. */
    fun isRetainedOriginal(context: Context, uri: Uri): Boolean {
        if (!isRetainedReference(context, uri)) return false
        val file = File(directory(context), uri.lastPathSegment ?: return false)
        return runCatching { file.isFile && file.length() > 0L && uriFor(context, file) == uri }
            .getOrDefault(false)
    }

    /** Retention may have failed before or after the rename. The staging
     * URI is a recovery option, not proof that its bytes are still there. */
    suspend fun canOpenOriginal(context: Context, uri: Uri): Boolean {
        val app = context.applicationContext
        if (!isCapture(app, uri)) return false
        return kotlinx.coroutines.withContext(com.argentroom.app.ProcessDispatchers.io) {
            runCatching {
                app.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize > 0L } == true
            }.getOrDefault(false)
        }
    }

    /** True when [uri] is one of this camera's originals. */
    fun isCapture(context: Context, uri: Uri?): Boolean =
        uri?.toString()?.startsWith("content://${authority(context)}/$PATH_NAME/") == true
}

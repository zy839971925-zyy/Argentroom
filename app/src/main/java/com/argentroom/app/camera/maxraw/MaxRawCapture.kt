// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera.maxraw

import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.graphics.ImageFormat
import android.graphics.Rect
import android.hardware.camera2.*
import android.hardware.camera2.CameraCharacteristics as C
import android.hardware.camera2.CameraMetadata as M
import android.hardware.camera2.CaptureRequest as Q
import android.hardware.camera2.CaptureResult as R
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.hardware.camera2.params.StreamConfigurationMap
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.system.Os
import android.system.OsConstants
import com.argentroom.app.camera.NativeDngSamples
import com.argentroom.app.camera.NativeRaw16InputStream
import com.argentroom.app.camera.nativeDirectRaw16Supported
import com.argentroom.app.camera.night.NightBurstJournal
import com.argentroom.app.camera.night.NightBurstOriginal
import com.argentroom.app.camera.night.NightBurstRetained
import com.argentroom.app.camera.night.NightBurstSequence
import com.argentroom.app.camera.night.NightExposureFrame
import java.io.File
import java.io.FileOutputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/** Shared ownership lane. MAX retains its API 31+ admission; normal uses API 28+ sessions. */
@TargetApi(28)
internal object MaxRawCapture {
    data class Catalog(
        val ordinary: List<RawSize>,
        val maximum: List<RawSize>,
        val choices: List<RawSize>,
        val reason: String?,
        val mixed: Map<RawSize, MaxRawAuxiliary> = emptyMap(),
        val grouped: Boolean = false,
        val geometry: MaximumRawGeometry? = null,
    ) {
        fun developExtent(size:RawSize):RawSize? = geometry?.estimatedDevelopExtent(size)
        fun reserveBytes(size: RawSize): Long = size.reserveBytes + (mixed[size]?.reserveBytes ?: 0L)
    }
    data class Request(
        val cameraId: String,
        val size: RawSize,
        val destination: File, // fresh DNG in an existing private directory
        val exifOrientation: Int,
        val reservedBytes: Long,
        val confirmedZoom: Float,
        val expectedFocalMm: Float,
        val expectedActiveId: String? = null, // required for a logical camera
        val mode: NativeRawMode = NativeRawMode.Maximum,
        val exposureIntent: NativeExposureIntent = NativeExposureIntent.Neutral,
        // Independent research route: never set by normal or MAX callers.
        // The runtime must own a fresh private directory, an aggregate storage
        // budget and the CameraX CLOSED fence before requesting this.
        val night:NightBurstJournal?=null,
        // Non-burst production requests own an exclusively claimed capture
        // stem. Independent burst/group publishing has its separate protocol.
        val publishOwned:((File,File)->Unit)?=null,
    )
    data class Outcome(val saved: File?, val reason: String?, val size: RawSize,
        val receipt: NativeRawReceipt? = null,
        val nightOriginals:List<NightBurstOriginal> = emptyList(),
        val nightComplete:Boolean=false)
    fun interface Handle { fun cancel() }

    private val occupied = AtomicBoolean()
    private const val RAW = ImageFormat.RAW_SENSOR
    private const val MAX = M.SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION
    private const val DEFAULT = M.SENSOR_PIXEL_MODE_DEFAULT

    internal fun sizes(map: StreamConfigurationMap?): List<RawSize> = buildList {
        map?.getOutputSizes(RAW)?.forEach { add(RawSize(it.width, it.height)) }
        runCatching { map?.getHighResolutionOutputSizes(RAW) }.getOrNull()
            ?.forEach { add(RawSize(it.width, it.height)) }
    }.distinct()

    internal fun meterSize(map: StreamConfigurationMap?) =
        map?.getOutputSizes(ImageFormat.YUV_420_888)?.filter {
            it.width in 320..1280 && it.height in 240..720
        }?.minByOrNull { abs(it.width * it.height - 640 * 480) }

    /** Public mandatory combos are not a device test, but they are stronger
     * than advertised independent sizes. A regular Bayer remosaic candidate
     * must have a RAW + non-RAW pair in the SAME maximum-mode combination.
     * Do not confuse normal preview stream sizes with maximum-mode sizes. */
    @TargetApi(31)
    private fun mixedOptions(c: C, mode: StreamConfigurationMap?, raws: List<RawSize>): Map<RawSize, MaxRawAuxiliary> {
        val supported = setOf(ImageFormat.YUV_420_888, ImageFormat.JPEG)
        val available = supported.associateWith { format ->
            buildList {
                addAll(runCatching { mode?.getOutputSizes(format)?.toList().orEmpty() }.getOrDefault(emptyList()))
                addAll(runCatching { mode?.getHighResolutionOutputSizes(format)?.toList().orEmpty() }.getOrDefault(emptyList()))
            }.map { RawSize(it.width,it.height) }.filter { it.valid }.toSet()
        }
        val combos = runCatching { c.get(C.SCALER_MANDATORY_MAXIMUM_RESOLUTION_STREAM_COMBINATIONS)?.toList().orEmpty() }
            .getOrDefault(emptyList())
        return raws.mapNotNull { raw ->
            val partners = combos.filter { !it.isReprocessable }.flatMap { combination ->
                val streams = combination.streamsInformation.filter { !it.isInput && it.isUltraHighResolution }
                if (streams.none { it.format == RAW && it.availableSizes.any { z -> z.width == raw.width && z.height == raw.height } })
                    emptyList()
                else streams.filter { it.format in supported }.flatMap { stream ->
                    stream.availableSizes.map { RawSize(it.width,it.height) }
                        .filter { it in available[stream.format].orEmpty() }.map { MaxRawAuxiliary(stream.format,it) }
                }
            }
            chooseMaxRawAuxiliary(partners)?.let { raw to it }
        }.toMap()
    }

    private fun Rect.window()=RawWindow(left,top,width(),height())
    private fun android.util.Size.rawSize()=RawSize(width,height)

    @TargetApi(31)
    internal fun maximumGeometry(c:C):MaximumRawGeometry? = runCatching {
        MaximumRawGeometry(
            requireNotNull(c.get(C.SENSOR_INFO_PIXEL_ARRAY_SIZE)).rawSize(),
            requireNotNull(c.get(C.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE)).window(),
            requireNotNull(c.get(C.SENSOR_INFO_PIXEL_ARRAY_SIZE_MAXIMUM_RESOLUTION)).rawSize(),
            requireNotNull(c.get(C.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE_MAXIMUM_RESOLUTION)).window(),
            requireNotNull(c.get(C.SENSOR_INFO_ACTIVE_ARRAY_SIZE_MAXIMUM_RESOLUTION)).window(),
        ).takeIf { it.valid }
    }.getOrNull()

    @TargetApi(31)
    private fun inspect(c: C): Catalog {
        val normal = c.get(C.SCALER_STREAM_CONFIGURATION_MAP)
        val ordinary = sizes(normal)
        val maxMap = c.get(C.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION)
        val maximum = sizes(maxMap)
        val geometry = maximumGeometry(c)
        val sizeGain = rawChoices(ordinary, maximum)
        val options = sizeGain.filter { geometry?.admits(it)==true }
        val caps = c.get(C.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf()
        val group = c.get(C.SENSOR_INFO_BINNING_FACTOR)
        val remosaic = M.REQUEST_AVAILABLE_CAPABILITIES_REMOSAIC_REPROCESSING in caps
        val grouped = remosaic || (group != null && (group.width != 1 || group.height != 1))
        val mixed = if (grouped && remosaic && R.SENSOR_RAW_BINNING_FACTOR_USED in c.availableCaptureResultKeys)
            mixedOptions(c,maxMap,options) else emptyMap()
        val reason = when {
            c.get(C.LENS_FACING) != M.LENS_FACING_BACK -> "back_only"
            M.REQUEST_AVAILABLE_CAPABILITIES_RAW !in caps -> "no_raw"
            M.REQUEST_AVAILABLE_CAPABILITIES_ULTRA_HIGH_RESOLUTION_SENSOR !in caps -> "no_uhr"
            maximum.isEmpty() -> "no_max_raw"
            sizeGain.isEmpty() -> "no_gain"
            options.isEmpty() -> "max_geometry"
            grouped && mixed.isEmpty() -> "grouped_cfa"
            c.get(C.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT) !in setOf(
                M.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB, M.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GRBG,
                M.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GBRG, M.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_BGGR
            ) -> "unsupported_cfa"
            Q.SENSOR_PIXEL_MODE !in c.availableCaptureRequestKeys ||
                R.SENSOR_PIXEL_MODE !in c.availableCaptureResultKeys -> "no_pixel_mode"
            meterSize(normal) == null -> "no_meter"
            else -> null
        }
        return Catalog(ordinary, maximum, if (reason == null) options.filter { !grouped || it in mixed } else emptyList(),
            reason, mixed, grouped, geometry)
    }

    /** Logical maximum maps describe the route, not automatically the
     * underlying module. Intersect the advertised complete RAW_SENSOR size
     * and geometry with the actually selected main optic's metadata. */
    @TargetApi(31)
    private fun physicalCatalog(base:Catalog, physical:C):Catalog {
        if(base.reason!=null)return base
        val geometry=maximumGeometry(physical)
        val caps=physical.get(C.REQUEST_AVAILABLE_CAPABILITIES)?:intArrayOf()
        val group=physical.get(C.SENSOR_INFO_BINNING_FACTOR)
        val grouped=M.REQUEST_AVAILABLE_CAPABILITIES_REMOSAIC_REPROCESSING in caps ||
            (group!=null && (group.width!=1 || group.height!=1))
        val physicalSizes=sizes(physical.get(C.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION))
        val physicalOrdinary=sizes(physical.get(C.SCALER_STREAM_CONFIGURATION_MAP))
        val eligible=rawChoices(physicalOrdinary,physicalSizes).toSet()
        val choices=base.choices.filter{it in eligible && geometry?.admits(it)==true}
        val validCfa=physical.get(C.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT) in setOf(
            M.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB,M.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GRBG,
            M.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GBRG,M.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_BGGR)
        val reason=when {
            physical.get(C.LENS_FACING)!=M.LENS_FACING_BACK ||
                !validCfa || M.REQUEST_AVAILABLE_CAPABILITIES_MONOCHROME in caps -> "physical_cfa"
            physical.get(C.SENSOR_COLOR_TRANSFORM1)==null ||
                physical.get(C.SENSOR_INFO_WHITE_LEVEL)==null ||
                physical.get(C.SENSOR_BLACK_LEVEL_PATTERN)==null -> "physical_calibration"
            grouped && !base.grouped -> "grouped_cfa"
            choices.isEmpty() -> "physical_max_geometry"
            else -> null
        }
        return base.copy(choices=if(reason==null)choices else emptyList(),
            reason=reason,mixed=base.mixed.filterKeys{it in choices},geometry=geometry)
    }

    /** The user-facing choice is still provisional. Real session creation,
     * same-frame metadata and DNG publication remain mandatory. */
    fun probeForLens(manager:CameraManager,id:String,physicalId:String?):Catalog {
        if(Build.VERSION.SDK_INT<31)return Catalog(emptyList(),emptyList(),emptyList(),"api")
        return runCatching {
            if(id !in manager.cameraIdList)return Catalog(emptyList(),emptyList(),emptyList(),"not_public")
            val c=manager.getCameraCharacteristics(id)
            val base=inspect(c)
            val logical=M.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA in
                (c.get(C.REQUEST_AVAILABLE_CAPABILITIES)?:intArrayOf())
            if(!logical)return base.takeIf{physicalId==null}?:base.copy(choices=emptyList(),reason="active_id")
            if(physicalId==null || physicalId !in c.physicalCameraIds)
                return base.copy(choices=emptyList(),reason="active_id")
            physicalCatalog(base,manager.getCameraCharacteristics(physicalId))
        }.getOrElse{Catalog(emptyList(),emptyList(),emptyList(),"physical_probe_"+it.javaClass.simpleName)}
    }

    // Logical-only listing remains a capability inventory for diagnostics,
    // never the selected physical lens's actual readout offer.
    fun probe(manager: CameraManager, id: String): Catalog {
        fun unavailable(why: String) = Catalog(emptyList(), emptyList(), emptyList(), why)
        if (Build.VERSION.SDK_INT < 31) return unavailable("api")
        return try {
            if (id !in manager.cameraIdList) unavailable("not_public")
            else inspect(manager.getCameraCharacteristics(id))
        } catch (e: Exception) { unavailable("probe_" + e.javaClass.simpleName) }
    }

    /** Actual target capability, deliberately independent of the old app's
     * software film-EV slider. Never clamp an unsupported value. */
    fun exposurePlan(manager: CameraManager, id: String, physicalId: String?,
        mode: NativeRawMode, intent: NativeExposureIntent): NativeExposurePlan? = runCatching {
        if (intent.index == 0) return NativeExposurePlan.Neutral
        if (id !in manager.cameraIdList) return null
        exposurePlan(manager,manager.getCameraCharacteristics(id),physicalId,mode,intent)
    }.getOrNull()

    private fun exposurePlan(manager: CameraManager, c: C, physicalId: String?,
        mode: NativeRawMode, intent: NativeExposureIntent): NativeExposurePlan? {
        if (intent.index == 0) return NativeExposurePlan.Neutral
        if (mode is NativeRawMode.Normal && physicalId != null) return null
        fun range(source: C, requireRequest: Boolean): NativeExposureRange? {
            if (requireRequest && Q.CONTROL_AE_EXPOSURE_COMPENSATION !in source.availableCaptureRequestKeys) return null
            if (R.CONTROL_AE_EXPOSURE_COMPENSATION !in source.availableCaptureResultKeys ||
                R.CONTROL_AE_MODE !in source.availableCaptureResultKeys ||
                R.CONTROL_AE_STATE !in source.availableCaptureResultKeys) return null
            val limits = source.get(C.CONTROL_AE_COMPENSATION_RANGE) ?: return null
            val step = source.get(C.CONTROL_AE_COMPENSATION_STEP) ?: return null
            return NativeExposureRange(limits.lower,limits.upper,step.numerator,step.denominator)
        }
        if (physicalId != null && physicalId !in c.physicalCameraIds) return null
        val physical = physicalId?.let { range(manager.getCameraCharacteristics(it),false) }
        return planNativeExposure(intent,range(c,true),physical,physicalId != null,
            mode is NativeRawMode.Normal && physicalId != null)
    }

    /** Call after CLOSED, in foreground with CAMERA permission and a memory lease.
     * Null means rejected synchronously. Otherwise onFinished is the only rebind fence.
     * onStalled is diagnostic only, never rebind from it. Both callbacks on main. */
    fun start(
        manager: CameraManager, request: Request,
        onStalled: (String) -> Unit,
        onFinished: (Outcome) -> Unit,
    ): Handle? {
        request.night?.let { journal->
            val lens=(request.mode as? NativeRawMode.Normal)?.lens ?: return null
            val p=journal.plan
            if(p.width!=request.size.width||p.height!=request.size.height||p.physicalId!=lens.physicalId||p.logicalId!=request.cameraId||
                abs(p.focalMm-lens.focalMm)>=.05f||p.orientation!=request.exifOrientation||
                request.destination!=journal.frame(0)||request.exposureIntent.index!=0)return null
        }
        val minApi = if (request.mode is NativeRawMode.Normal) 28 else 31
        if (Build.VERSION.SDK_INT < minApi || !occupied.compareAndSet(false, true)) return null
        return try {
            Run(manager, request, onStalled, onFinished).also { it.launch() }
        } catch (e: Exception) { occupied.set(false); null }
    }

    private class Run(
        val manager: CameraManager, val spec: Request,
        val stalled: (String) -> Unit, val finished: (Outcome) -> Unit,
    ) : Handle {
        val normal = spec.mode as? NativeRawMode.Normal
        val main = Handler(Looper.getMainLooper())
        val thread = HandlerThread("ArgentNativeRaw")
        lateinit var lane: Handler
        val executor = Executor { task -> lane.post(task) }
        val gate = RawBarrier()
        val cancelled = AtomicBoolean()
        lateinit var chars: C
        var physicalChars: C? = null
        var camera: CameraDevice? = null
        var session: CameraCaptureSession? = null
        var raw: ImageReader? = null
        var meter: ImageReader? = null
        var auxiliary: ImageReader? = null
        var mixed: MaxRawAuxiliary? = null
        var grouped = false
        var maximumLogicalGeometry:MaximumRawGeometry? = null
        var maximumPhysicalGeometry:MaximumRawGeometry? = null
        var image: Image? = null
        var result: TotalCaptureResult? = null
        var shooting = false
        var saved: File? = null
        var receipt: NativeRawReceipt? = null
        var exposurePlan = NativeExposurePlan.Neutral
        var retainReason: String? = null
        var failure: String? = null
        var deadline = 0
        var tag = Any()
        private val night=spec.night?.let{NightBurstSequence(it.plan)}
        private var nightLockSupported=false
        private var meterStarted=0L
        private var lockStarted=0L
        private var writtenNightFrames=0
        private var nightLockRequested=false
        private val nightLockTag=Any()
        private var stillSequence:Int?=null
        private var nightDone=false
        var afMode = M.CONTROL_AF_MODE_OFF
        var logical = false

        fun launch() {
            thread.start()
            lane = Handler(thread.looper)
            lane.post { guarded { open() } }
        }
        override fun cancel() {
            cancelled.set(true)
            lane.post { stop("cancelled") }
        }
        private inline fun guarded(block: () -> Unit) {
            if (gate.stopping) return
            if (cancelled.get()) return stop("cancelled")
            try { block() }
            catch (e: NormalRawRejected) { stop(e.reason) }
            catch (e: Exception) { stop(e.javaClass.simpleName) }
            catch (_: OutOfMemoryError) { stop("memory") }
        }
        private fun watch(name: String, ms: Long) {
            val token = ++deadline
            lane.postDelayed({
                if (token == deadline && !gate.delivered) {
                    if (!gate.stopping) stop("timeout_$name")
                    if (!gate.delivered) main.post { stalled(name) }
                }
            }, ms)
        }

        @SuppressLint("MissingPermission")
        private fun open() {
            if (!rawFramingAllowed(spec.confirmedZoom, spec.expectedFocalMm, spec.exifOrientation)) return stop("framing")
            if (spec.cameraId !in manager.cameraIdList) return stop("not_public")
            chars = manager.getCameraCharacteristics(spec.cameraId)
            // Revalidate after CameraX has actually closed and before creating
            // any independent session. The earlier preflight is not a HAL proof.
            exposurePlan = MaxRawCapture.exposurePlan(manager,chars,spec.expectedActiveId,spec.mode,spec.exposureIntent)
                ?: return stop("exposure_unavailable")
            if (normal != null) {
                val id = spec.expectedActiveId
                val source = NormalRawCamera.source(manager, chars, id) ?: return stop("physical_metadata")
                if (normal.lens !in NormalRawCamera.inspect(spec.cameraId, id, chars, source) ||
                    normal.lens.size != spec.size || normal.lens.focalMm != spec.expectedFocalMm ||
                    normal.exif != spec.exifOrientation) return stop("normal_lens")
                physicalChars = source
                if (spec.reservedBytes < spec.size.reserveBytes) return stop("budget")
            } else {
                admitMaximum()
                if (gate.stopping) return
            }
            if (!spec.destination.isAbsolute || !spec.destination.name.endsWith(".dng", true)) return stop("path")
            val dir = spec.destination.parentFile
            if (dir == null || !dir.isDirectory || dir.usableSpace < spec.size.diskBytes ||
                spec.destination.exists()) return stop("storage")
            val focusCamera = if (normal != null) requireNotNull(physicalChars) else chars
            if(night!=null){
                nightLockSupported = focusCamera.get(C.CONTROL_AE_LOCK_AVAILABLE) != false &&
                    focusCamera.get(C.CONTROL_AWB_LOCK_AVAILABLE) != false &&
                    Q.CONTROL_AE_LOCK in chars.availableCaptureRequestKeys && Q.CONTROL_AWB_LOCK in chars.availableCaptureRequestKeys
                spec.night?.begin()
            }
            val af = focusCamera.get(C.CONTROL_AF_AVAILABLE_MODES) ?: intArrayOf()
            afMode = when {
                M.CONTROL_AF_MODE_AUTO in af -> M.CONTROL_AF_MODE_AUTO
                M.CONTROL_AF_MODE_CONTINUOUS_PICTURE in af -> M.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                focusCamera.get(C.LENS_INFO_MINIMUM_FOCUS_DISTANCE) == 0f -> M.CONTROL_AF_MODE_OFF
                else -> return stop("af")
            }
            watch("open", 4000)
            gate.beginOpen()
            try { manager.openCamera(spec.cameraId, executor, deviceEvents) }
            catch (e: Exception) { gate.rejected(); stop(e.javaClass.simpleName) }
            catch (_: OutOfMemoryError) { gate.rejected(); stop("open_memory") }
        }

        @TargetApi(31)
        private fun admitMaximum() {
            val logicalCatalog = inspect(chars)
            if (spec.size !in logicalCatalog.choices) return stop(logicalCatalog.reason ?: "size")
            maximumLogicalGeometry=logicalCatalog.geometry?:return stop("max_geometry")
            logical = M.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA in
                (chars.get(C.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf())
            var catalog=logicalCatalog
            if (logical) {
                val active=spec.expectedActiveId?.takeIf{it in chars.physicalCameraIds}?:return stop("active_id")
                val pc=runCatching{manager.getCameraCharacteristics(active)}.getOrNull()?:return stop("physical_metadata")
                catalog=physicalCatalog(logicalCatalog,pc)
                if(spec.size !in catalog.choices)return stop(catalog.reason?:"physical_max_size")
                physicalChars=pc
                maximumPhysicalGeometry=catalog.geometry?:return stop("physical_max_geometry")
            }else if(spec.expectedActiveId!=null)return stop("active_id")
            mixed=catalog.mixed[spec.size]
            grouped=catalog.grouped
            if(spec.reservedBytes<catalog.reserveBytes(spec.size))return stop("budget")
        }

        private val deviceEvents = object : CameraDevice.StateCallback() {
            override fun onOpened(d: CameraDevice) {
                gate.connected()
                camera = d
                if (gate.stopping) d.close() else guarded { configure(d) }
            }
            override fun onDisconnected(d: CameraDevice) = lost(d, "disconnect")
            override fun onError(d: CameraDevice, error: Int) = lost(d, "device_$error")
            override fun onClosed(d: CameraDevice) {
                camera = null
                gate.closed()
                stop("closed")
            }
        }
        private fun lost(d: CameraDevice, why: String) {
            camera = d
            gate.connected()
            stop(why)
        }
        private fun configure(d: CameraDevice) {
            watch("configure", 4000)
            val source = if (normal == null) chars else requireNotNull(physicalChars)
            val y = requireNotNull(meterSize(source.get(C.SCALER_STREAM_CONFIGURATION_MAP)))
            val a = ImageReader.newInstance(y.width, y.height, ImageFormat.YUV_420_888, 2)
            meter = a
            a.setOnImageAvailableListener({ r -> guarded { r.acquireLatestImage()?.close() } }, lane)
            val b = ImageReader.newInstance(spec.size.width, spec.size.height, RAW, 1)
            raw = b
            b.setOnImageAvailableListener({ r -> guarded {
                if(night!=null&&gate.writing)return@guarded stop("night_unexpected_buffer")
                if(image!=null)return@guarded stop("duplicate_raw_buffer")
                image = r.acquireNextImage()
                if(image!=null)pair()
            } }, lane)
            fun output(reader: ImageReader, mode: Int) = OutputConfiguration(reader.surface).apply {
                normal?.lens?.physicalId?.let { setPhysicalCameraId(it) }
                if (Build.VERSION.SDK_INT >= 31 && (normal == null ||
                        Q.SENSOR_PIXEL_MODE in chars.availableCaptureRequestKeys)) addSensorPixelModeUsed(mode)
            }
            val outputs = mutableListOf(output(a, DEFAULT), output(b, if (normal == null) MAX else DEFAULT))
            mixed?.let { companion ->
                val reader = ImageReader.newInstance(companion.size.width,companion.size.height,companion.format,1)
                auxiliary = reader
                // No extra shutter, decoding, image storage, or advertising
                // the auxiliary image as a RAW. Consume immediately to keep HAL free.
                reader.setOnImageAvailableListener({ r -> guarded { r.acquireNextImage()?.close() } },lane)
                outputs += output(reader, MAX)
            }
            val config = SessionConfiguration(SessionConfiguration.SESSION_REGULAR, outputs, executor,
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(s: CameraCaptureSession) {
                        if (gate.stopping) { s.close(); return }
                        session = s
                        guarded { focus(s) }
                    }
                    override fun onConfigureFailed(s: CameraCaptureSession) { stop("configuration") }
                })
            val supported = try { d.isSessionConfigurationSupported(config) }
                catch (_: UnsupportedOperationException) { null } // unknown: attempt the documented YUV+RAW pair
            com.argentroom.app.diagnostics.Diag.i("native RAW combination query=${when(supported){true->"supported";false->"rejected";null->"unknown"}}")
            if (supported == false) return stop("combination")
            d.createCaptureSession(config)
        }

        private fun request(still: Boolean, trigger: Boolean = false): Q {
            val d = requireNotNull(camera)
            val template = if (still) CameraDevice.TEMPLATE_STILL_CAPTURE else CameraDevice.TEMPLATE_PREVIEW
            val physical = normal?.lens?.physicalId
            val source = if (normal == null) chars else requireNotNull(physicalChars)
            val variable = normal != null && (source.get(C.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.size ?: 0) > 1
            val builder = if (physical != null && variable) d.createCaptureRequest(template, setOf(physical))
                else d.createCaptureRequest(template)
            return builder.apply {
                addTarget(requireNotNull(if (still) raw else meter).surface)
                val keys = chars.availableCaptureRequestKeys
                if (Build.VERSION.SDK_INT >= 31 && (normal == null || Q.SENSOR_PIXEL_MODE in keys))
                    set(Q.SENSOR_PIXEL_MODE, if (still && normal == null) MAX else DEFAULT)
                if(normal==null){
                    val off=Q.DISTORTION_CORRECTION_MODE in keys &&
                        M.DISTORTION_CORRECTION_MODE_OFF in (chars.get(C.DISTORTION_CORRECTION_AVAILABLE_MODES)?:intArrayOf())
                    if(off)set(Q.DISTORTION_CORRECTION_MODE,M.DISTORTION_CORRECTION_MODE_OFF)
                    if(Q.CONTROL_VIDEO_STABILIZATION_MODE in keys)
                        set(Q.CONTROL_VIDEO_STABILIZATION_MODE,M.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
                    if(Q.SCALER_ROTATE_AND_CROP in keys)set(Q.SCALER_ROTATE_AND_CROP,M.SCALER_ROTATE_AND_CROP_NONE)
                    // Use the proper DEFAULT or MAXIMUM sensor coordinate domain,
                    // never the ordinary preview's array for a maximum still.
                    if(Q.SCALER_CROP_REGION in keys){
                        val domain=if(still)maximumLogicalGeometry?.cropDomain(off)else
                            chars.get(if(off)C.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE else C.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
                                ?.let{RawSize(it.width(),it.height())}
                        domain?.takeIf{it.valid}?.let{set(Q.SCALER_CROP_REGION,Rect(0,0,it.width,it.height))}
                    }
                }
                if (normal != null) {
                    set(Q.CONTROL_AWB_MODE, M.CONTROL_AWB_MODE_AUTO)
                    if (Q.DISTORTION_CORRECTION_MODE in keys &&
                        M.DISTORTION_CORRECTION_MODE_OFF in
                            (chars.get(C.DISTORTION_CORRECTION_AVAILABLE_MODES) ?: intArrayOf()))
                        set(Q.DISTORTION_CORRECTION_MODE, M.DISTORTION_CORRECTION_MODE_OFF)
                    if (variable) {
                        if (physical == null) set(Q.LENS_FOCAL_LENGTH, spec.expectedFocalMm)
                        else setPhysicalCameraKey(Q.LENS_FOCAL_LENGTH, spec.expectedFocalMm, physical)
                    }
                    if (Q.CONTROL_VIDEO_STABILIZATION_MODE in keys)
                        set(Q.CONTROL_VIDEO_STABILIZATION_MODE, M.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
                    if (Build.VERSION.SDK_INT >= 31 && Q.SCALER_ROTATE_AND_CROP in keys)
                        set(Q.SCALER_ROTATE_AND_CROP, M.SCALER_ROTATE_AND_CROP_NONE)
                }
                set(Q.CONTROL_MODE, M.CONTROL_MODE_AUTO)
                set(Q.CONTROL_AE_MODE, M.CONTROL_AE_MODE_ON)
                exposurePlan.logical?.let { set(Q.CONTROL_AE_EXPOSURE_COMPENSATION,it.index) }
                set(Q.CONTROL_AF_MODE, afMode)
                if(nightLockRequested){
                    set(Q.CONTROL_AE_LOCK,true);set(Q.CONTROL_AWB_LOCK,true)
                    if(!still)setTag(nightLockTag)
                }
                if (trigger) set(Q.CONTROL_AF_TRIGGER, M.CONTROL_AF_TRIGGER_START)
                if (Build.VERSION.SDK_INT >= 30 && Q.CONTROL_ZOOM_RATIO in keys) set(Q.CONTROL_ZOOM_RATIO, 1f)
                if (still) {
                    auxiliary?.let { addTarget(it.surface) }
                    // DngCreator uses the reported lens shading map for accurate
                    // raw sensor calibration whenever the HAL offers it.
                    if (Q.STATISTICS_LENS_SHADING_MAP_MODE in chars.availableCaptureRequestKeys &&
                        M.STATISTICS_LENS_SHADING_MAP_MODE_ON in (chars.get(C.STATISTICS_INFO_AVAILABLE_LENS_SHADING_MAP_MODES) ?: intArrayOf()))
                        set(Q.STATISTICS_LENS_SHADING_MAP_MODE,M.STATISTICS_LENS_SHADING_MAP_MODE_ON)
                    setTag(tag)
                    if (Q.CONTROL_ENABLE_ZSL in chars.availableCaptureRequestKeys) set(Q.CONTROL_ENABLE_ZSL, false)
                }
            }.build()
        }
        private fun focus(s: CameraCaptureSession) {
            meterStarted = android.os.SystemClock.elapsedRealtime()
            watch("3a", 3500)
            s.setRepeatingRequest(request(false), captures, lane)
            if (afMode != M.CONTROL_AF_MODE_OFF) s.capture(request(false, true), captures, lane)
        }
        @TargetApi(31)
        private fun optics(r: TotalCaptureResult): Boolean {
            if (logical && r.get(R.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID) != spec.expectedActiveId) return false
            val physical = spec.expectedActiveId?.let { r.physicalCameraTotalResults[it] }
            val focal = (physical ?: r).get(R.LENS_FOCAL_LENGTH) ?: return false
            return abs(focal - spec.expectedFocalMm) < 0.05f && (r.get(R.CONTROL_ZOOM_RATIO) ?: 1f) == 1f
        }

        @TargetApi(31)
        private fun distortionOff(c:C,r:R):Boolean? {
            val mode=r.get(R.DISTORTION_CORRECTION_MODE)
            if(mode==null && R.DISTORTION_CORRECTION_MODE in c.availableCaptureResultKeys)return null
            return mode==M.DISTORTION_CORRECTION_MODE_OFF
        }

        /** The MAX still must be an actual full RAW16 in the pixel-mode
         * coordinate domain. The RAW stream is never CROPPED_RAW here. */
        @TargetApi(31)
        private fun maximumStillFailure(c:C,r:R,geometry:MaximumRawGeometry,i:Image,total:TotalCaptureResult):String? {
            val off=distortionOff(c,r)?:return "raw_distortion_missing"
            if((r.get(R.SCALER_ROTATE_AND_CROP)?:M.SCALER_ROTATE_AND_CROP_NONE)!=M.SCALER_ROTATE_AND_CROP_NONE ||
                (r.get(R.CONTROL_VIDEO_STABILIZATION_MODE)?:M.CONTROL_VIDEO_STABILIZATION_MODE_OFF)!=M.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
                return "raw_processed_crop"
            if((r.get(R.SENSOR_EXPOSURE_TIME)?:0L)<=0 || (r.get(R.SENSOR_SENSITIVITY)?:0)<=0 ||
                r.get(R.SENSOR_NEUTRAL_COLOR_POINT)?.let{point->point.size==3 && point.all{it.toFloat().isFinite()&&it.toFloat()>0f}}!=true ||
                r.get(R.LENS_STATE)==M.LENS_STATE_MOVING) return "raw_calibration"
            val observedPhysical=if(logical&&Build.VERSION.SDK_INT>=35)
                total.get(R.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_SENSOR_CROP_REGION)?.window()else null
            val physicalOff=physicalChars?.let{pc->
                val pr=spec.expectedActiveId?.let{total.physicalCameraTotalResults[it]}
                if(pr!=null)distortionOff(pc,pr)else distortionOff(chars,total)
            }
            val physicalDomain=maximumPhysicalGeometry?.let{g->physicalOff?.let{g.cropDomain(it)}}
            return maximumFullFrameFailure(geometry,spec.size,RawSize(i.width,i.height),
                i.timestamp,r.get(R.SENSOR_TIMESTAMP),r.get(R.SENSOR_PIXEL_MODE)==MAX,
                r.get(R.LENS_FOCAL_LENGTH),spec.expectedFocalMm,r.get(R.CONTROL_ZOOM_RATIO),
                R.CONTROL_ZOOM_RATIO in c.availableCaptureResultKeys,
                r.get(R.SCALER_CROP_REGION)?.window(),off,
                Build.VERSION.SDK_INT>=34&&r.get(R.SCALER_RAW_CROP_REGION)!=null,
                observedPhysical,physicalDomain)
        }

        /** A hidden physical RAW's calibration is not interchangeable with
         * another camera. Prefer its same-frame result if available; otherwise
         * permit the logical active-camera metadata only when the static raw
         * calibration/geometry agree exactly. A contradictory delivered child
         * result is never ignored in favor of a logical guess. */
        @TargetApi(31)
        private fun rawMetadata(r: TotalCaptureResult, i:Image): Pair<C,R>? {
            val pc=physicalChars ?: return chars to r
            val id=requireNotNull(spec.expectedActiveId)
            val pr=r.physicalCameraTotalResults[id]
            if(pr!=null){
                val g=maximumPhysicalGeometry?:return null
                if(pr.cameraId!=id || pr.frameNumber!=r.frameNumber ||
                    maximumStillFailure(pc,pr,g,i,r)!=null ||
                    !regularMaximumBayer(grouped,mixed!=null,pr.get(R.SENSOR_RAW_BINNING_FACTOR_USED)))return null
                // Android's DngCreator selects MAXIMUM array metadata based on
                // the UHR capability, so child metadata without this capability
                // can only use the exactly matching logical calibration below.
                if(M.REQUEST_AVAILABLE_CAPABILITIES_ULTRA_HIGH_RESOLUTION_SENSOR in
                    (pc.get(C.REQUEST_AVAILABLE_CAPABILITIES)?:intArrayOf()))return pc to pr
            }
            val same = maximumLogicalGeometry==maximumPhysicalGeometry &&
                chars.get(C.SENSOR_ORIENTATION)==pc.get(C.SENSOR_ORIENTATION) &&
                chars.get(C.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT)==pc.get(C.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT) &&
                chars.get(C.SENSOR_INFO_PIXEL_ARRAY_SIZE_MAXIMUM_RESOLUTION)==pc.get(C.SENSOR_INFO_PIXEL_ARRAY_SIZE_MAXIMUM_RESOLUTION) &&
                chars.get(C.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE_MAXIMUM_RESOLUTION)==pc.get(C.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE_MAXIMUM_RESOLUTION) &&
                chars.get(C.SENSOR_INFO_WHITE_LEVEL)==pc.get(C.SENSOR_INFO_WHITE_LEVEL) &&
                chars.get(C.SENSOR_BLACK_LEVEL_PATTERN)==pc.get(C.SENSOR_BLACK_LEVEL_PATTERN) &&
                chars.get(C.SENSOR_REFERENCE_ILLUMINANT1)==pc.get(C.SENSOR_REFERENCE_ILLUMINANT1) &&
                chars.get(C.SENSOR_REFERENCE_ILLUMINANT2)==pc.get(C.SENSOR_REFERENCE_ILLUMINANT2) &&
                chars.get(C.SENSOR_COLOR_TRANSFORM1)==pc.get(C.SENSOR_COLOR_TRANSFORM1) &&
                chars.get(C.SENSOR_COLOR_TRANSFORM2)==pc.get(C.SENSOR_COLOR_TRANSFORM2) &&
                chars.get(C.SENSOR_CALIBRATION_TRANSFORM1)==pc.get(C.SENSOR_CALIBRATION_TRANSFORM1) &&
                chars.get(C.SENSOR_CALIBRATION_TRANSFORM2)==pc.get(C.SENSOR_CALIBRATION_TRANSFORM2) &&
                chars.get(C.SENSOR_FORWARD_MATRIX1)==pc.get(C.SENSOR_FORWARD_MATRIX1) &&
                chars.get(C.SENSOR_FORWARD_MATRIX2)==pc.get(C.SENSOR_FORWARD_MATRIX2) &&
                chars.get(C.SENSOR_COLOR_TRANSFORM1)!=null && chars.get(C.SENSOR_INFO_PIXEL_ARRAY_SIZE_MAXIMUM_RESOLUTION)!=null
            return if(same) chars to r else null
        }
        private fun confirmedAutoExposure(r: R): Boolean =
            r.get(R.CONTROL_AE_MODE) == M.CONTROL_AE_MODE_ON &&
                r.get(R.CONTROL_AE_STATE) in setOf(M.CONTROL_AE_STATE_CONVERGED,M.CONTROL_AE_STATE_LOCKED)

        private fun nightFacts(r:R):NightExposureFrame?=runCatching{
            val gains=r.get(R.COLOR_CORRECTION_GAINS)?:return null
            val transform=r.get(R.COLOR_CORRECTION_TRANSFORM)?:return null
            val coefficients=buildList {
                for(row in 0..2)for(col in 0..2){
                    val v=transform.getElement(col,row);add(v.numerator);add(v.denominator)
                }
            }
            val exposure=r.get(R.SENSOR_EXPOSURE_TIME)?:return null
            val iso=r.get(R.SENSOR_SENSITIVITY)?:return null
            val duration=r.get(R.SENSOR_FRAME_DURATION)?:return null
            val focal=r.get(R.LENS_FOCAL_LENGTH)?:return null
            val focus=r.get(R.LENS_FOCUS_DISTANCE)?:return null
            NightExposureFrame(r.get(R.SENSOR_TIMESTAMP)?:return null,exposure,iso,duration,focus.toBits(),focal.toBits(),
                listOf(gains.red.toBits(),gains.greenEven.toBits(),gains.greenOdd.toBits(),gains.blue.toBits()),coefficients,
                r.get(R.CONTROL_AE_STATE)==M.CONTROL_AE_STATE_LOCKED && r.get(R.CONTROL_AE_LOCK)==true,
                r.get(R.CONTROL_AWB_STATE)==M.CONTROL_AWB_STATE_LOCKED && r.get(R.CONTROL_AWB_LOCK)==true
            ).takeIf{it.valid}
        }.getOrNull()

        private fun submitStill(s:CameraCaptureSession){
            tag=Any();result=null;shooting=true
            watch("pair",12000)
            s.stopRepeating()
            stillSequence=s.capture(request(true),captures,lane)
        }

        private val captures = object : CameraCaptureSession.CaptureCallback() {
            override fun onCaptureCompleted(s: CameraCaptureSession, q: Q, r: TotalCaptureResult) = guarded {
                if(s!==session||s.device.id!=spec.cameraId)return@guarded
                if (q.tag === tag) {
                    if(result!=null||gate.writing)return@guarded stop("duplicate_raw_result")
                    if(Build.VERSION.SDK_INT>=31&&r.cameraId!=spec.cameraId)return@guarded stop("raw_camera")
                    result = r
                    pair()
                } else if (!shooting) {
                    val now = android.os.SystemClock.elapsedRealtime()
                    val meterResult = if (normal == null) r else
                        NormalRawCamera.result(r,spec.expectedActiveId) ?: r
                    // Give AF, AE and AWB time to settle. Some HALs only return
                    // physical data for STILL_CAPTURE, or never report a lock.
                    // The still writer verifies the real frame independently.
                    val awb = meterResult.get(R.CONTROL_AWB_STATE)
                    val af = meterResult.get(R.CONTROL_AF_STATE)
                    val ae = meterResult.get(R.CONTROL_AE_STATE)
                    val settled = (afMode == M.CONTROL_AF_MODE_OFF || af == M.CONTROL_AF_STATE_FOCUSED_LOCKED) &&
                        (ae == M.CONTROL_AE_STATE_CONVERGED || ae == M.CONTROL_AE_STATE_LOCKED) &&
                        (normal == null || awb == M.CONTROL_AWB_STATE_CONVERGED || awb == M.CONTROL_AWB_STATE_LOCKED) &&
                        meterResult.get(R.LENS_STATE) != M.LENS_STATE_MOVING &&
                        (exposurePlan.logical == null || exposurePlan.metered(r.get(R.CONTROL_AE_EXPOSURE_COMPENSATION),
                            confirmedAutoExposure(r)))
                    if (settled || now - meterStarted >= 1150L) {
                        if(night != null && nightLockSupported){
                            if(!nightLockRequested){
                                nightLockRequested=true
                                lockStarted=now
                                watch("night_3a_lock",3500)
                                s.setRepeatingRequest(request(false),this,lane)
                                return@guarded
                            }
                            if(q.tag!==nightLockTag)return@guarded
                            val evidence=nightFacts(meterResult)
                            if(evidence == null && now - lockStarted < 480L)return@guarded
                            if(evidence != null)night.lock(evidence)
                        }
                        com.argentroom.app.diagnostics.Diag.i("sensor trial submit settled=$settled night=${night!=null} locked=${night?.lockEvidence()!=null}")
                        submitStill(s)
                    }
                }
            }
            override fun onCaptureSequenceAborted(s:CameraCaptureSession,sequenceId:Int){
                if(s===session&&sequenceId==stillSequence)stop("still_sequence_aborted")
            }
            override fun onCaptureBufferLost(s: CameraCaptureSession, q: Q, target: android.view.Surface, n: Long) {
                if (q.tag === tag) stop("buffer_lost")
            }
            override fun onCaptureFailed(s: CameraCaptureSession, q: Q, f: CaptureFailure) {
                if (q.tag === tag || !shooting) stop("capture_" + f.reason)
            }
        }

        private fun pair() {
            val i = image ?: return
            val r = result ?: return
            val metadata = if (normal != null) {
                val source = requireNotNull(physicalChars)
                val still = NormalRawCamera.checkStill(normal, source, r, i)
                source to still
            } else {
                val used = runCatching { r.get(R.SENSOR_RAW_BINNING_FACTOR_USED) }.getOrNull()
                if (!regularMaximumBayer(grouped,mixed != null,used)) return stop("grouped_raw_result")
                val plane=i.planes.singleOrNull()?:return stop("raw_buffer")
                if(!maximumRaw16Plane(spec.size,i.format,RAW,i.cropRect.window(),i.planes.size,
                    plane.rowStride,plane.pixelStride,plane.buffer.remaining().toLong()) ||
                    i.width!=spec.size.width || i.height!=spec.size.height || !optics(r))
                    return stop("frame_mismatch")
                val g=maximumLogicalGeometry?:return stop("max_geometry")
                maximumStillFailure(chars,r,g,i,r)?.let{return stop(it)}
                rawMetadata(r,i) ?: return stop("physical_calibration")
            }
            if (cancelled.get()) return stop("cancelled")
            val reported = metadata.second
            val actualExposure = if (exposurePlan.logical == null) null else exposurePlan.verified(r.get(R.CONTROL_AE_EXPOSURE_COMPENSATION),
                confirmedAutoExposure(r),reported !== r,reported.get(R.CONTROL_AE_EXPOSURE_COMPENSATION),
                confirmedAutoExposure(reported))
            // A genuine captured RAW still belongs to its photographer. A
            // missing/mismatched nonzero AE result blocks automatic develop,
            // not the lossless private DNG write. Its admission journal is
            // never a publication queue, including after process death.
            if (exposurePlan.logical != null && actualExposure == null) retainReason = "exposure_unconfirmed_retained"
            // Diagnostic fields cannot invalidate a verified maximum capture.
            runCatching { reported.get(R.LENS_FOCAL_LENGTH) }.getOrNull()?.let { focal ->
                receipt = NativeRawReceipt(RawSize(i.width,i.height), spec.cameraId,
                    if (normal != null) spec.expectedActiveId else if (logical) r.get(R.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID) else null,
                    i.timestamp, focal, if (Build.VERSION.SDK_INT >= 31) reported.get(R.SENSOR_PIXEL_MODE) else null,
                    maximum = normal == null, orientation = spec.exifOrientation, sensorExposure = actualExposure)
            }
            val nightIndex=writtenNightFrames
            val nightEvidence=if(night!=null)nightFacts(reported)else null
            val destination=spec.night?.frame(nightIndex)?:spec.destination
            val writer = Thread({
                var out: Pair<File,String>? = null
                var original:NightBurstOriginal?=null
                var error: String? = null
                try {
                    if(night==null){
                        out=writeDng(i,metadata.first,metadata.second,destination)
                    }else{
                        val journal=checkNotNull(spec.night)
                        journal.withFrameWriter(nightIndex){staging->
                            val written=writeDng(i,metadata.first,metadata.second,destination,staging)
                            out=written
                            if(nightEvidence!=null){
                                original=NightBurstOriginal(nightIndex,written.first,written.second,written.first.length(),nightEvidence)
                                journal.seal(checkNotNull(original))
                            }else{
                                journal.retain(NightBurstRetained(nightIndex,written.first,written.second,written.first.length()))
                            }
                            staging.confirmRetained(spec.size,written.first.length(),written.second)
                        }
                    }
                }
                catch (e: Exception) { error = "write_" + e.javaClass.simpleName }
                catch (_: OutOfMemoryError) { error = "write_memory" }
                catch (_: AssertionError) { error = "dng_metadata" }
                finally {
                    runCatching { i.close() }
                    lane.post {
                        gate.written()
                        if(night==null){
                            saved=out?.first;failure=error;complete()
                        }else{
                            // The actual valid original was already sealed.
                            // Metadata drift/partial failure cannot publish
                            // any automatic multi-frame result.
                            val accepted=error==null&&original!=null&&nightEvidence!=null&&night.accept(nightIndex,nightEvidence,original!!)
                            // A missing lock or drift disqualifies fusion, not the
                            // remaining requested originals. Never repeat a frame.
                            if (!accepted) night.abort()
                            if(error != null || out == null || gate.stopping || cancelled.get()){
                                failure=error?:if(cancelled.get())"cancelled" else "night_frame_mismatch"
                                gate.stop();release();complete()
                            }else if(++writtenNightFrames < night.plan.frameCount){
                                guarded { submitStill(requireNotNull(session)) }
                            }else if(night.complete() != null){
                                // Journal fsync is an IO operation and no next
                                // exposure is issued. Completion isn't inferred
                                // from the number of files in the folder.
                                finishNightJournal()
                            }else{
                                failure="night_originals_retained"
                                gate.stop();release();complete()
                            }
                        }
                    }
                }
            }, "ArgentDng")
            gate.write(finalFrame=night==null)
            image = null;result=null
            try { writer.start() }
            catch (e: Throwable) {
                gate.written()
                image = i
                return stop("writer_start")
            }
            watch("write_or_close", 15000)
            if(night==null)release()
        }

        private fun finishNightJournal(){
            val journal=requireNotNull(spec.night)
            val sources=requireNotNull(night?.complete())
            val lock=requireNotNull(night?.lockEvidence())
            // The durable final marker has its own writer fence. Close the
            // actual device immediately while fsync runs off the callback lane.
            // This keeps the deadline responsive and no new shutter starts.
            gate.write()
            val writer=Thread({
                val ok=runCatching{journal.finish(sources,lock)}.isSuccess
                lane.post{
                    gate.written()
                    if(ok&&!cancelled.get())nightDone=true
                    else{failure=if(cancelled.get())"cancelled" else "night_journal";night?.abort()}
                    complete()
                }
            },"ArgentNightSeal")
            try{writer.start()}catch(e:Throwable){gate.written();failure="night_seal_start"}
            release()
            watch("night_seal_or_close",15000)
        }

        private fun writeDng(i: Image, calibration: C, r: R, destination:File,
            groupStage:MaxRawStaging?=null): Pair<File,String> {
            val staging = groupStage ?: MaxRawStaging(destination, ::syncMaximumRawDirectory,spec.publishOwned)
            staging.begin()
            val tmp = staging.part
            val digest = MessageDigest.getInstance("SHA-256")
            var completeFile = false
            try {
                // Ordinary zoomed RAW comes from the same Android Image transport:
                // its final row may legally omit padding too. Keep all routes on
                // the verified, bounded-memory writer, never shoot a second frame.
                val rawPlane=i.planes.single()
                val direct=nativeDirectRaw16Supported(rawPlane.buffer,i.width,i.height,rawPlane.rowStride,rawPlane.pixelStride)
                val contradictory=normal!=null && Build.VERSION.SDK_INT>=31 &&
                    com.argentroom.app.camera.ignoreSpuriousOrdinaryBinning(calibration,r.get(R.SENSOR_PIXEL_MODE),r.get(R.SENSOR_RAW_BINNING_FACTOR_USED))
                // Preserve the ordinary direct writer's cost. Independently check
                // sample words when accepting an unusual buffer or metadata.
                val rawSamples=if(normal==null || !direct || contradictory)
                    NativeDngSamples.fromPlane(rawPlane.buffer,i.width,i.height,rawPlane.rowStride,rawPlane.pixelStride)
                    else null
                FileOutputStream(tmp).use { stream ->
                    val hashing = DigestOutputStream(stream, digest)
                    com.argentroom.app.camera.calibratedDngCreator(calibration, r).use { creator ->
                        creator.setOrientation(spec.exifOrientation)
                        if(direct){
                            creator.writeImage(hashing,i)
                        }else{
                            // DngCreator JNI direct capacity requires all last-row
                            // padding even when Android Image.Plane lawfully omits
                            // it. Stream the exact existing words without a new
                            // full-frame memory copy or interpreting packed RAW.
                            NativeRaw16InputStream(rawPlane.buffer,i.width,i.height,rawPlane.rowStride,rawPlane.pixelStride).use{
                                creator.writeInputStream(hashing,android.util.Size(i.width,i.height),it,0)
                            }
                        }
                    }
                    hashing.flush()
                    stream.fd.sync()
                }
                check(tmp.length() >= spec.size.pixels * 2)
                run {
                    // Every dedicated RAW, including an ungrouped MAXIMUM,
                    // must independently prove the written DNG geometry/CFA;
                    // the byte count alone is not a photo or valid calibration.
                    val pattern = when(calibration.get(C.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT)) {
                        M.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB -> listOf(0,1,1,2)
                        M.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GRBG -> listOf(1,0,2,1)
                        M.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GBRG -> listOf(1,2,0,1)
                        M.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_BGGR -> listOf(2,1,1,0)
                        else -> error("CFA")
                    }
                    val maximum=if(normal==null)MaximumDngExpectation(
                        maximumGeometry(calibration)?:error("DNG geometry"),spec.exifOrientation,spec.expectedFocalMm)else null
                    check(verifyMaximumBayerDng(tmp,spec.size,pattern,normal,maximum)) { "DNG metadata mismatch" }
                    if(rawSamples!=null)check(NativeDngSamples.verify(tmp,spec.size.width,spec.size.height,rawSamples)) { "DNG sample mismatch" }
                }
                completeFile = true
                val sha=digest.digest().rawDigestHex()
                staging.sealVerified(spec.size, sha)
                val sealed = staging.publish(keepProof=night!=null)
                return sealed to sha
            } finally {
                if (!completeFile) tmp.delete()
            }
        }
        private fun stop(why: String) {
            if (gate.delivered) return
            if (!gate.writing && saved == null && failure == null) failure = why
            night?.abort()
            gate.stop()
            release()
            if (!gate.delivered && !gate.writing) watch("close", 5000)
        }
        private fun release() {
            runCatching { image?.close() }
            image = null
            runCatching { session?.close() }
            session = null
            runCatching { camera?.close() }
            runCatching { meter?.close() }
            meter = null
            runCatching { auxiliary?.close() }
            auxiliary = null
            complete()
        }
        private fun complete() {
            if (!gate.takeCompletion()) return
            ++deadline
            runCatching { raw?.close() }
            raw = null
            val outcome = Outcome(saved, if (nightDone) null else if (saved == null) failure ?: "failed" else retainReason, spec.size,
                receipt.takeIf { saved != null },night?.originals().orEmpty(),nightDone)
            thread.quitSafely()
            main.post {
                occupied.set(false)
                finished(if(nightDone&&cancelled.get())outcome.copy(nightComplete=false,reason="cancelled") else outcome)
            }
        }
    }
}

/** Android's actual private directory descriptor; retain the proof on fsync failure. */
internal fun syncMaximumRawDirectory(directory: File) {
    val fd = Os.open(directory.absolutePath, OsConstants.O_RDONLY, 0)
    try { Os.fsync(fd) } finally { Os.close(fd) }
}

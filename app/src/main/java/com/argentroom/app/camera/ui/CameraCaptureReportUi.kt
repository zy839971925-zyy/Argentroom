// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.argentroom.app.R
import com.argentroom.app.library.PhotoInfoFormat
import com.argentroom.app.silverphase.SpDesign
import com.argentroom.app.silverphase.SpStyle
import com.argentroom.app.silverphase.spPressable
import java.util.Locale

private fun CaptureExtent.text()=PhotoInfoFormat.dimensions(width,height)
private fun Float.decimal()=String.format(Locale.ROOT,"%.2f",this).trimEnd('0').trimEnd('.')

internal fun CapturePlanRoute.label():Int=when(this){
    CapturePlanRoute.FRONT->R.string.capture_evidence_front
    CapturePlanRoute.UNSUPPORTED->R.string.capture_evidence_no_raw
    CapturePlanRoute.JPEG->R.string.capture_evidence_selected_jpeg
    CapturePlanRoute.BIND_REFUSED->R.string.capture_evidence_bind
    CapturePlanRoute.BOUND_JPEG->R.string.capture_evidence_bind
    CapturePlanRoute.UNCONFIRMED->R.string.capture_evidence_unconfirmed
    CapturePlanRoute.NO_LENS_RAW->R.string.capture_evidence_lens_no_raw
    CapturePlanRoute.CROP->R.string.capture_evidence_linear_crop
    CapturePlanRoute.OPTICAL->R.string.capture_evidence_optical
    CapturePlanRoute.ZOOM_JPEG->R.string.capture_evidence_zoom_jpeg
    CapturePlanRoute.UNITY->R.string.capture_evidence_unity
    CapturePlanRoute.MAX_NATIVE->R.string.capture_evidence_max_route
    CapturePlanRoute.NATIVE_RAW,CapturePlanRoute.NATIVE_OPTIC_RAW->R.string.capture_evidence_native_route
    CapturePlanRoute.NATIVE_JPEG->R.string.camera_native_optics_jpeg_receipt
    CapturePlanRoute.FRESH_CAMERA_X->R.string.capture_evidence_fresh_raw_route
    CapturePlanRoute.NIGHT_BURST_RAW->R.string.capture_evidence_night_burst_route
    CapturePlanRoute.NIGHT_RAW_FRAME->R.string.capture_evidence_night_frame_route
}
internal fun CaptureFallback.label():Int?=when(this){
    CaptureFallback.NONE->null
    CaptureFallback.RAW_PAIR_UNAVAILABLE->R.string.capture_evidence_pair
    CaptureFallback.RAW_GEOMETRY->R.string.capture_evidence_geometry
    CaptureFallback.RAW_MEMORY->R.string.capture_evidence_memory
    CaptureFallback.RAW_DECODE->R.string.capture_evidence_decoder
}

@Composable
private fun shutterRequestRows(choice:CameraShutterEvidence?):List<Pair<String,String>>{
    val rows=mutableListOf<Pair<String,String>>()
    fun add(label:String,value:String?){if(!value.isNullOrBlank())rows+=label to value}
    choice?.let{
        add(stringResource(R.string.camera_optic_ticket),it.trace)
        add(stringResource(R.string.capture_evidence_shutter_mode),when{
            it.quickJpeg->stringResource(R.string.capture_evidence_quick)
            it.requestedRaw->"RAW"
            else->"JPEG"
        })
        add(stringResource(R.string.capture_evidence_planned_route),stringResource(it.plan.label()))
        add(stringResource(R.string.capture_evidence_selected_lens),
            it.selectedEquivalentMm?.let{mm->stringResource(R.string.capture_evidence_mm_eq,mm)}
                ?:if(it.requestedOptic!=null)stringResource(R.string.capture_optic_manual) else stringResource(R.string.capture_evidence_auto))
        it.requestedOptic?.let{route->
            add(stringResource(R.string.capture_optic_route),listOfNotNull(route.logical,route.child).joinToString(" → "))
            val unknown=stringResource(R.string.capture_evidence_unknown)
            add(stringResource(R.string.capture_optic_preview_ids),
                listOf(route.seenDevice?:unknown,route.seenChild?:unknown,route.physicalFrame?:unknown).joinToString(" / "))
        }
        add(stringResource(R.string.capture_evidence_preview_lens),it.previewEquivalentMm?.let{mm->
            stringResource(R.string.capture_evidence_mm_eq,mm)
        }?:it.previewFocalMm?.let{mm->"${mm.decimal()} mm"})
        add(stringResource(R.string.capture_evidence_requested_zoom),it.requestedZoom?.let{zoom->"${zoom.decimal()}×"})
        add(stringResource(R.string.capture_evidence_confirmed_zoom),it.confirmedZoom?.let{zoom->"${zoom.decimal()}×"})
        add(stringResource(R.string.capture_evidence_requested_max),it.requestedMaximum?.text())
        it.requestedSensorExposure?.let { exposure ->
            add(stringResource(R.string.capture_evidence_requested_ev),"${formatEv(exposure.ev.toFloat())} EV")
        }
    }
    return rows
}

internal fun CaptureRawRejection.retainedLabel():Int=when(this){
    CaptureRawRejection.GEOMETRY->R.string.capture_rejected_geometry
    CaptureRawRejection.MEMORY->R.string.capture_rejected_memory
    CaptureRawRejection.DECODE->R.string.capture_rejected_decoder
}

/** This file's immutable request only. Never fabricate actual geometry,
 * source decode, hardware exposure, or successful publication. */
@Composable
internal fun CameraRequestedCaptureContent(request:CameraRequestedCapture){
    val colors=MaterialTheme.colorScheme
    val input=if(request.archivedFileKind==CaptureActualInput.DNG)"DNG" else "JPEG"
    val rows=shutterRequestRows(request.choice)+listOf(
        stringResource(R.string.capture_requested_file_kind) to input,
        stringResource(R.string.capture_evidence_cap) to
            (request.pixelLimit.pixels?.let{"≤ ${it/1_000_000} MP"}
                ?:stringResource(R.string.capture_evidence_no_cap))
    )
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Text(stringResource(R.string.capture_requested_title),color=colors.onSurface,
            style=MaterialTheme.typography.titleMedium,modifier=Modifier.semantics{heading()})
        Text(stringResource(R.string.capture_requested_disclosure),color=colors.onSurfaceVariant,
            style=MaterialTheme.typography.bodyMedium)
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(colors.surfaceContainerHigh).padding(horizontal=12.dp,vertical=4.dp)){
            rows.forEach{(label,value)->
                Column(Modifier.fillMaxWidth().padding(vertical=7.dp).semantics(mergeDescendants=true){}){
                    Text(label,color=colors.onSurfaceVariant,style=MaterialTheme.typography.labelMedium)
                    Text(value,color=colors.onSurface,style=MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

/**
 * Only recorded image geometry and an optional anonymous per-shutter
 * correlation code. No device identifiers, filenames, paths, locations,
 * EXIF timestamps or photo data leave the report. Copy is user-initiated.
 */
@Composable
private fun CaptureSummary(report: CameraCaptureReport, cameraSurface: Boolean) {
    val accent = if (cameraSurface) SpStyle.accent else MaterialTheme.colorScheme.primary
    val ink = if (cameraSurface) SpStyle.primary else MaterialTheme.colorScheme.onSurface
    val muted = if (cameraSurface) SpStyle.secondaryText else MaterialTheme.colorScheme.onSurfaceVariant
    val surface = if (cameraSurface) SpStyle.well else MaterialTheme.colorScheme.surfaceContainerHigh
    val input = if (report.input == CaptureActualInput.DNG) "DNG / RAW" else "JPEG"
    val aria = stringResource(R.string.capture_summary_input, input)
    val crop = stringResource(R.string.capture_summary_crop, report.decode.linearCrop.text())
    val photo = stringResource(R.string.capture_summary_photo, report.render.photo.text())
    val encoded = report.encoded?.let { stringResource(R.string.capture_summary_file, it.text()) }
    val warning = if (report.input == CaptureActualInput.JPEG && report.choice?.requestedRaw == true)
        stringResource(R.string.capture_summary_jpeg_result) else null
    val trace=report.choice?.trace?.let{stringResource(R.string.camera_optic_ticket)+": "+it}
    val message = listOfNotNull("Argentroom", aria, crop, photo, encoded, warning,trace).joinToString("\n")
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var copied by androidx.compose.runtime.remember(message) { androidx.compose.runtime.mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)
        .clip(RoundedCornerShape(18.dp)).background(surface)
        .padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(aria, color = ink, style = MaterialTheme.typography.titleMedium)
        warning?.let { Text(it, color = accent, style = MaterialTheme.typography.bodyMedium) }
        Text(crop, color = muted, style = MaterialTheme.typography.bodyMedium)
        Text(photo, color = ink, style = MaterialTheme.typography.bodyMedium)
        encoded?.let { Text(it, color = muted, style = MaterialTheme.typography.bodySmall) }
        androidx.compose.material3.TextButton(onClick = {
            val clipboard = ctx.getSystemService(android.content.ClipboardManager::class.java)
            copied = runCatching {
                requireNotNull(clipboard).setPrimaryClip(android.content.ClipData.newPlainText("Argentroom", message))
            }.isSuccess
        }, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(if (copied) R.string.capture_summary_copied else R.string.capture_summary_copy),
                color = accent)
        }
    }
}

@Composable
internal fun CameraCaptureReportContent(report:CameraCaptureReport,cameraSurface:Boolean=false){
    val primary=if(cameraSurface)SpStyle.primary else MaterialTheme.colorScheme.onSurface
    val secondary=if(cameraSurface)SpStyle.secondaryText else MaterialTheme.colorScheme.onSurfaceVariant
    val accent=if(cameraSurface)SpStyle.accent else MaterialTheme.colorScheme.primary
    val well=if(cameraSurface)SpStyle.well else MaterialTheme.colorScheme.surfaceContainerHigh
    val input=if(report.input==CaptureActualInput.DNG)"DNG" else "JPEG"
    val choice=report.choice
    val rows=mutableListOf<Pair<String,String>>()
    fun add(label:String,value:String?){if(!value.isNullOrBlank())rows+=label to value}
    add(stringResource(R.string.capture_evidence_actual_input),input)
    rows+=shutterRequestRows(choice)
    // Truthful provenance, distinct from the recorded DNG's own ISO/time.
    // Neither a RAW preference nor its container proves per-shutter metadata.
    val rawWriter=if(report.input==CaptureActualInput.DNG)when(choice?.plan){
        CapturePlanRoute.FRESH_CAMERA_X -> if(report.nativeCapture!=null)R.string.capture_evidence_raw_writer_fresh
            else R.string.capture_evidence_raw_writer_unspecified
        CapturePlanRoute.UNITY,CapturePlanRoute.CROP,CapturePlanRoute.OPTICAL -> R.string.capture_evidence_raw_writer_compat
        else -> null
    }else null
    rawWriter?.let{add(stringResource(R.string.capture_evidence_raw_writer),stringResource(it))}
    report.nativeCapture?.let{native->
        add(stringResource(R.string.capture_evidence_native_camera),
            if(native.physicalId!=null)"${native.cameraId} / ${native.physicalId}" else native.cameraId)
        add(stringResource(R.string.capture_evidence_native_mode),
            when(native.pixelMode){0->stringResource(R.string.capture_evidence_native_default)
                1->stringResource(R.string.capture_evidence_native_max)
                else->stringResource(R.string.capture_evidence_unknown)})
        add(stringResource(R.string.capture_evidence_native_focal),"${native.focalMm.decimal()} mm")
        native.sensorExposure?.let { add(stringResource(R.string.capture_evidence_native_ev),"${formatEv(it.ev.toFloat())} EV") }
    }
    report.nativeJpegCapture?.let{native->
        add(stringResource(R.string.capture_evidence_native_camera),
            listOfNotNull(native.cameraId,native.physicalId).joinToString(" / "))
        add(stringResource(R.string.capture_evidence_native_mode),stringResource(R.string.camera_native_optics_jpeg_receipt))
        native.focalMm?.let{add(stringResource(R.string.capture_evidence_native_focal),"${it.decimal()} mm")}
        add(stringResource(R.string.camera_native_optics_still_frame),native.frame.toString())
    }
    report.fallback.label()?.let{
        add(stringResource(R.string.capture_evidence_fallback),stringResource(it))
    }
    report.sourceHeader.focalMm?.let{
        add(stringResource(R.string.capture_evidence_exif_focal),"${it.decimal()} mm")
    }
    add(stringResource(R.string.capture_evidence_exif_equivalent),report.sourceHeader.equivalentMm?.let{
        stringResource(R.string.capture_evidence_mm_eq,it)
    })
    if(report.input==CaptureActualInput.DNG) add(stringResource(R.string.capture_evidence_raw_factor),"${report.rawCropRatio.decimal()}×")
    report.rawPrecision?.let{p->
        add(stringResource(R.string.capture_evidence_precision),"${p.route.name} · ${p.layout.name} · ${p.packing.name}")
        val unknown=stringResource(R.string.capture_evidence_unknown)
        val declared=p.declaredBits?.toString()?:unknown
        val effective=p.effectiveBits?.toString()?:unknown
        val processed=p.processedBits?.toString()?:unknown
        add(stringResource(R.string.capture_evidence_bits),"$declared / $effective / $processed")
        add(stringResource(R.string.capture_evidence_sampling),stringResource(R.string.capture_evidence_grid,p.nativeGridStep,
            if(p.halfSize)stringResource(R.string.capture_evidence_half)else stringResource(R.string.capture_evidence_full_requested)))
    }
    val sizes=listOfNotNull(
        report.sourceHeader.jpegFile?.let{stringResource(R.string.capture_evidence_jpeg_file) to it.text()},
        report.nativeCapture?.raw?.let{stringResource(R.string.capture_evidence_native_size) to it.text()},
        stringResource(R.string.capture_evidence_decoded) to report.decode.decoded.text(),
        stringResource(R.string.capture_evidence_crop) to report.decode.linearCrop.text(),
        stringResource(R.string.capture_evidence_rendered) to report.render.rendered.text(),
        stringResource(R.string.capture_evidence_cap) to (report.pixelLimit.pixels?.let{"≤ ${it/1_000_000} MP"}?:stringResource(R.string.capture_evidence_no_cap)),
        stringResource(R.string.capture_evidence_photo) to report.render.photo.text(),
        stringResource(R.string.capture_evidence_canvas) to report.render.canvas.text(),
        stringResource(R.string.capture_evidence_encoded) to (report.encoded?.text()?:stringResource(R.string.capture_evidence_unknown)),
    )
    val develop=report.developExposure
    val developRows=develop?.let{d->
        buildList {
            add(stringResource(R.string.capture_evidence_meter_mode) to stringResource(d.mode.labelRes))
            if (d.frozen == null) d.sceneMeterEv?.let { ev ->
                add(stringResource(R.string.capture_evidence_meter_ev) to "${formatEv(ev.toFloat())} EV")
            }
            d.frozen?.let{anchor->
                add(stringResource(R.string.capture_evidence_meter_ev) to "${formatEv(anchor.ev)} EV")
                if(anchor.x!=null&&anchor.y!=null) add(stringResource(R.string.capture_evidence_meter_point) to
                    String.format(Locale.ROOT,"%.1f%% / %.1f%%",anchor.x*100,anchor.y*100))
            }
            add(stringResource(R.string.capture_evidence_film_ev) to "${formatEv(d.filmCompensationEv)} EV")
        }
    }.orEmpty()
    val calibration=report.sourceHeader.rawCalibration.takeIf{report.input==CaptureActualInput.DNG}
    fun Double.recorded()=String.format(Locale.ROOT,"%.6g",this)
    val calibrationRows=listOfNotNull(
        calibration?.neutral?.let{stringResource(R.string.capture_evidence_dng_neutral) to
            "${it.first.recorded()} / ${it.second.recorded()} / ${it.third.recorded()}"},
        calibration?.whiteXY?.let{stringResource(R.string.capture_evidence_dng_white_xy) to
            "${it.x.recorded()} / ${it.y.recorded()}"},
        calibration?.iso?.let{stringResource(R.string.capture_evidence_dng_iso) to it.toString()},
        calibration?.exposureSeconds?.let{stringResource(R.string.capture_evidence_dng_shutter) to "${it.recorded()} s"},
        calibration?.baselineExposureEv?.let{stringResource(R.string.capture_evidence_dng_baseline) to "${it.recorded()} EV"},
    )
    @Composable fun group(title:String,items:List<Pair<String,String>>){
        Text(title,color=accent,style=MaterialTheme.typography.labelLarge,
            modifier=Modifier.padding(top=10.dp,bottom=4.dp).semantics{heading()})
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(well).padding(horizontal=12.dp,vertical=4.dp)){
            items.forEach{(label,value)->
                Column(Modifier.fillMaxWidth().padding(vertical=7.dp).semantics(mergeDescendants=true){}){
                    Text(label,color=secondary,style=MaterialTheme.typography.labelMedium)
                    Text(value,color=primary,style=MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(3.dp)){
        Text(stringResource(R.string.capture_evidence_title),color=primary,style=MaterialTheme.typography.titleMedium,
            modifier=Modifier.semantics{heading()})
        CaptureSummary(report, cameraSurface)
        group(stringResource(R.string.capture_evidence_route_group),rows)
        group(stringResource(R.string.capture_evidence_geometry_group),sizes)
        if(developRows.isNotEmpty()){
            group(stringResource(R.string.capture_evidence_meter_group),developRows)
            Text(stringResource(R.string.capture_evidence_meter_disclosure),color=secondary,style=MaterialTheme.typography.bodySmall,
                modifier=Modifier.padding(vertical=8.dp))
        }
        if(calibrationRows.isNotEmpty()){
            group(stringResource(R.string.capture_evidence_dng_calibration),calibrationRows)
            Text(stringResource(R.string.capture_evidence_dng_disclosure),color=secondary,style=MaterialTheme.typography.bodySmall,
                modifier=Modifier.padding(vertical=8.dp))
        }
        Text(stringResource(R.string.capture_evidence_disclosure),color=secondary,style=MaterialTheme.typography.bodySmall,
            modifier=Modifier.padding(vertical=8.dp))
    }
}

@Composable
internal fun CameraCaptureReportDialog(report:CameraCaptureReport,onClose:()->Unit)=
    Dialog(onDismissRequest=onClose,properties=DialogProperties(usePlatformDefaultWidth=false)){
        Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp).widthIn(max=500.dp)
            .fillMaxWidth().heightIn(max=650.dp).clip(RoundedCornerShape(24.dp)).background(SpStyle.canvas)
            .padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
            Column(Modifier.weight(1f,fill=false).fillMaxWidth().verticalScroll(rememberScrollState())){
                CameraCaptureReportContent(report,cameraSurface=true)
            }
            Box(Modifier.fillMaxWidth().heightIn(min=SpDesign.hitSize).clip(RoundedCornerShape(14.dp))
                .background(SpStyle.well).spPressable(onClick=onClose),contentAlignment=Alignment.Center){
                Text(stringResource(R.string.spcam_back),color=SpStyle.primary,style=SpDesign.label)
            }
        }
    }

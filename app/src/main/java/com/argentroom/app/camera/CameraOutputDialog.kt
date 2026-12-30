/* Argentroom — compact camera output controls, no live-render side effects. GPL-3.0-or-later. */
package com.argentroom.app.camera

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.size
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import com.argentroom.app.silverphase.spSwapTransition
import com.argentroom.libraw.WhiteBalance
import com.argentroom.app.silverphase.rawWhiteBalanceLabel
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import com.argentroom.app.ui.StudioDropdownItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.argentroom.app.R
import com.argentroom.app.camera.maxraw.RawSize
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.SpMotion
import com.argentroom.app.silverphase.SpReveal
import com.argentroom.app.silverphase.spControlId
import com.argentroom.app.ui.MaterialSymbols
import com.argentroom.app.ui.EnhancedSlider
import com.argentroom.app.ui.StudioButton
import com.argentroom.app.ui.StudioQuietButton
import com.argentroom.app.ui.StudioDropdown
import com.argentroom.app.ui.StudioMenuAnchor
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val cameraFormats = listOf(
    "135" to R.string.sp_edge_135, "135_half" to R.string.sp_edge_half,
    "120_645" to R.string.sp_edge_645, "120_6x6" to R.string.sp_edge_6x6,
    "120_6x7" to R.string.sp_edge_6x7, "120_6x8" to R.string.sp_edge_6x8,
    "120_6x9" to R.string.sp_edge_6x9, "135_xpan" to R.string.sp_edge_xpan,
    "120_6x12" to R.string.sp_edge_6x12, "120_6x17" to R.string.sp_edge_6x17,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CameraOutputDialog(current: CameraOutputPreset?, pixelLimit: CameraPixelLimit, availablePixels: Long,
    separatelyAdvertisedRawPixels: Long? = null,
    boundResolution: android.util.Size? = null,
    maxRawChoices: List<RawSize> = emptyList(),
    maxRawActiveExtents: Map<RawSize,RawSize> = emptyMap(),
    maxRawUnavailableReason: String? = null,
    confirmedReadoutShortcutZoom: Float? = null,
    maxRawMixedChoices: Set<RawSize> = emptySet(),
    maxOffRoute: Boolean = false,
    selectedMaxRaw: RawSize? = null,
    rawCropFactor: Float = 1f,
    squareCapture: Boolean = false,
    onMaxRawChange: ((RawSize?) -> Unit)? = null,
    nativeRawMode:Boolean=false,
    nativeReadout:com.argentroom.app.camera.maxraw.NormalRawLens?=null,
    nativeReadoutForced:Boolean=false,
    nativeReadoutEnabled:Boolean=true,
    onNativeRawModeChange:((Boolean)->Unit)?=null,
    freshRawMode:Boolean=false,
    onFreshRawModeChange:((Boolean)->Unit)?=null,
    nightRawMode:Boolean=false,
    suggestNight:Boolean=false,
    onNightRawModeChange:((Boolean)->Unit)?=null,
    savedSetups: List<CameraSavedSetup> = emptyList(),
    onSavedSetupsChange: ((List<CameraSavedSetup>) -> Unit)? = null,
    finder: FinderPreferences? = null,
    onFinder: (FinderPreferences) -> Unit = {},
    onDismiss: () -> Unit, onApply: (CameraOutputPreset?, CameraPixelLimit) -> Unit) {
    var page by remember { mutableStateOf(if (finder == null) null else CameraSection.SHOOT) }
    var readoutFirst by remember { mutableStateOf(false) }
    var controls by remember { mutableStateOf(finder) }
    var edgeTouched by remember { mutableStateOf(false) }
    // The standalone Camera2 workbench has no ordinary finder settings.
    // Its output-only sheet retains a single scrollable set of controls.
    fun show(group: CameraSection) = page == null || page == group
    var draft by remember(current) { mutableStateOf(current ?: CameraOutputPreset()) }
    var limit by remember(pixelLimit) { mutableStateOf(pixelLimit) }
    var maxReadoutDraft by remember(selectedMaxRaw) { mutableStateOf(selectedMaxRaw) }
    var sensorExplicit by remember { mutableStateOf(false) }
    var nativeDraft by remember(nativeRawMode){mutableStateOf(nativeRawMode)}
    var freshDraft by remember(freshRawMode){mutableStateOf(freshRawMode)}
    var nightDraft by remember(nightRawMode){mutableStateOf(nightRawMode)}
    var experimentsExpanded by remember(nativeRawMode,freshRawMode,nightRawMode,selectedMaxRaw) {
        mutableStateOf(nativeRawMode||freshRawMode||nightRawMode||selectedMaxRaw!=null||nativeReadoutForced)
    }
    val selectedReadout = if(nightDraft)null else maxReadoutDraft?.takeIf { it in maxRawChoices }
    val chooseNative = selectedReadout == null && nativeReadoutEnabled &&
        (nativeReadoutForced || nativeDraft || nightDraft)
    val nativeOffer = if(chooseNative)cameraReadoutOffer(true,true,true,nativeReadout,false,
        emptyList(),1f,null,squareCapture)else null
    val effectiveAvailable = selectedReadout?.let { selected ->
        maxRawActiveExtents[selected]?.let { cameraCropPixels(it.width,it.height,rawCropFactor,squareCapture) } ?: 0L
    }
        ?: nativeOffer?.estimatedPrintPixels ?: availablePixels
    val selectablePixels = nativeOffer?.limitChoicePixels ?: effectiveAvailable
    val experimentChoices=onNativeRawModeChange!=null||onNightRawModeChange!=null||
        (onMaxRawChange!=null&&(maxRawChoices.isNotEmpty()||separatelyAdvertisedRawPixels!=null))
    val experimentalDraft=nativeDraft||freshDraft||nightDraft||selectedReadout!=null
    fun selectReadout(choice: RawSize?) {
        maxReadoutDraft = choice
        sensorExplicit = true
        if (choice != null) { nightDraft = false; nativeDraft = false; freshDraft = false }
    }
    fun clearMaxReadout(){maxReadoutDraft=null;sensorExplicit=true}
    fun ordinaryDraft(){nativeDraft=false;freshDraft=false;nightDraft=false;clearMaxReadout()}
    val reduce = LocalSpReduceMotion.current
    var naming by rememberSaveable { mutableStateOf(false) }
    var setupName by rememberSaveable { mutableStateOf("") }
    var chosenSetup by rememberSaveable { mutableStateOf<String?>(null) }
    // Recipe-bank edits are part of this settings transaction too. Closing
    // or cancelling the dialog must never persist an accidental deletion.
    var draftSetups by remember(savedSetups) { mutableStateOf(savedSetups) }

    fun edgeChange(value: CameraOutputPreset) {
        draft = if (value.canStamp) value else value.copy(stamp = CameraStamp.NONE)
    }
    fun applyChoices(preset: CameraOutputPreset?) {
        val next = controls?.let { if (experimentalDraft) it.forExperiment() else it }
        if (next != null && next != finder) onFinder(next)
        if (draftSetups != savedSetups) onSavedSetupsChange?.invoke(draftSetups)
        onApply(preset, limit)
        if (nativeDraft != nativeRawMode) onNativeRawModeChange?.invoke(nativeDraft)
        if (freshDraft != freshRawMode) onFreshRawModeChange?.invoke(freshDraft)
        if (sensorExplicit) onMaxRawChange?.invoke(selectedReadout)
        if (nightDraft != nightRawMode) onNightRawModeChange?.invoke(nightDraft)
    }
    val availableHeight = LocalConfiguration.current.screenHeightDp.dp
    val outputScroll=androidx.compose.runtime.key(page) { rememberScrollState() }
    val scrollScope=rememberCoroutineScope()
    // Non-lazy dialog: every section is actually measured, even below the
    // viewport. Coordinates are refreshed after font/IME/wrapping changes.
    val sectionOffsets=remember{mutableMapOf<Int,Int>()}
    fun sectionAnchor(id:Int)=Modifier.onGloballyPositioned{
        sectionOffsets[id]=it.positionInParent().y.roundToInt().coerceAtLeast(0)
    }
    fun jumpToSection(id:Int){
        sectionOffsets[id]?.let{ offset->
            scrollScope.launch{
                if(reduce)outputScroll.scrollTo(offset)
                else outputScroll.animateScrollTo(offset,SpMotion.easeOut(260))
            }
        }
    }
    val prominentNight=(suggestNight || page != null) && onNightRawModeChange!=null
    val sectionIds=buildList{
        if(prominentNight)add(R.string.camera_night_raw_title)
        if(onFreshRawModeChange!=null)add(R.string.camera_fresh_raw_title)
        add(R.string.sp_edge_show)
        add(R.string.camera_output_pixels)
        add(R.string.camera_output_stamp_title)
        add(R.string.camera_output_raw_balance)
        add(R.string.camera_output_glow_title)
        if(onSavedSetupsChange!=null)add(R.string.camera_output_setups_title)
        if(experimentChoices)add(R.string.camera_compat_experiments_title)
    }
    var sectionMenu by remember{mutableStateOf(false)}
    val experimentSummary=when{
        nightDraft->stringResource(R.string.camera_night_raw_title)
        selectedReadout!=null->"${selectedReadout.width} × ${selectedReadout.height} · ${selectedReadout.pixels/1_000_000} MP"
        nativeDraft||nativeReadoutForced->stringResource(R.string.camera_native_raw_title)
        freshDraft->stringResource(R.string.camera_fresh_raw_title)
        else->stringResource(R.string.camera_max_raw_normal)
    }
    AlertDialog(
        onDismissRequest=onDismiss,
        title={
            val section = page
            if (section != null) {
                Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    if (availableHeight >= 520.dp && LocalDensity.current.fontScale <= 1.35f) {
                        Text(stringResource(R.string.finder_settings),style=MaterialTheme.typography.titleLarge)
                    }
                    CameraSectionPicker(section) { readoutFirst = false; page = it }
                }
            } else Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Text(stringResource(R.string.camera_output_title),Modifier.weight(1f))
                StudioMenuAnchor{
                    val label=stringResource(R.string.camera_output_sections)
                    if(LocalDensity.current.fontScale>1.25f){
                        IconButton(onClick={sectionMenu=true},modifier=Modifier.spControlId("ar_camera_output_sections")){
                            Icon(MaterialSymbols.MoreVert,contentDescription=label)
                        }
                    }else TextButton(onClick={sectionMenu=true},modifier=Modifier.spControlId("ar_camera_output_sections")){
                        Text(label,style=MaterialTheme.typography.labelLarge)
                        Icon(MaterialSymbols.ExpandMore,contentDescription=null,modifier=Modifier.size(18.dp))
                    }
                    StudioDropdown(sectionMenu,onDismissRequest={sectionMenu=false}){
                        for(id in sectionIds)StudioDropdownItem(
                            text={Text(stringResource(id))},
                            onClick={sectionMenu=false;jumpToSection(id)},
                            modifier=Modifier.spControlId("ar_camera_output_section_$id"),
                        )
                    }
                }
            }
        },
        text={
            Column(Modifier.fillMaxWidth().heightIn(max=(availableHeight*.70f).coerceIn(140.dp,540.dp))
                .imePadding().verticalScroll(outputScroll),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val working = controls
                if (working != null && page == CameraSection.SHOOT) {
                    ShootingChoices(working) {
                        controls = it
                        if (!it.raw || it.quick || it.flash?.let { mode -> mode != androidx.camera.core.ImageCapture.FLASH_MODE_OFF } == true)
                            ordinaryDraft()
                    }
                }
                if (working != null && page == CameraSection.VIEW) FinderChoices(working) { controls = it }
                if (page == CameraSection.SENSOR && readoutFirst && onMaxRawChange != null && maxRawChoices.isNotEmpty())
                    MaximumReadoutPicker(maxRawChoices, maxRawMixedChoices.isNotEmpty(), selectedReadout, ::selectReadout)
                if (page == CameraSection.SENSOR) {
                    Text(stringResource(if (working?.front == true) R.string.camera_front_jpeg_only
                        else if (experimentChoices || onFreshRawModeChange != null) R.string.finder_trial_note
                        else R.string.finder_trial_empty), style=MaterialTheme.typography.bodyMedium)
                }
                if (show(CameraSection.EDGE)) CameraOutputReceipt(draft, limit, effectiveAvailable,
                    awaitingNativeCrop = nativeOffer?.nativeRawSource != null)
                if(show(CameraSection.SENSOR) && prominentNight){
                    Surface(shape=RoundedCornerShape(17.dp),color=MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier=sectionAnchor(R.string.camera_night_raw_title).fillMaxWidth()){
                        Column(Modifier.padding(horizontal=12.dp,vertical=8.dp)){
                            CaptureOutputSwitch(stringResource(R.string.camera_night_raw_title),nightDraft){
                                nightDraft=it
                                if(it){nativeDraft=false;freshDraft=false;clearMaxReadout()}
                            }
                            Text(stringResource(R.string.camera_night_raw_note),style=MaterialTheme.typography.bodySmall,
                                color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                // The existing exact-per-shot RAW writer is opt-in, but
                // belongs where photographers select capture output. It no
                // longer requires hunting through the sensor experiments.
                if(show(CameraSection.SENSOR) && onFreshRawModeChange!=null){
                    Surface(shape=RoundedCornerShape(17.dp),color=MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier=sectionAnchor(R.string.camera_fresh_raw_title).fillMaxWidth()){
                        Column(Modifier.padding(horizontal=12.dp,vertical=8.dp),
                            verticalArrangement=Arrangement.spacedBy(4.dp)){
                            CaptureOutputSwitch(stringResource(R.string.camera_fresh_raw_title),freshDraft,
                                modifier=Modifier.spControlId("ar_camera_fresh_raw_control")){
                                freshDraft=it
                                if(it){nativeDraft=false;nightDraft=false;clearMaxReadout()}
                            }
                            Text(stringResource(R.string.camera_fresh_raw_note),style=MaterialTheme.typography.bodySmall,
                                color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if(page==null && experimentChoices&&(experimentalDraft||nativeReadoutForced)){
                    StudioQuietButton(onClick={jumpToSection(if(freshDraft)R.string.camera_fresh_raw_title else if(nightDraft&&prominentNight)R.string.camera_night_raw_title else R.string.camera_compat_experiments_title)},
                        modifier=Modifier.fillMaxWidth().spControlId("ar_camera_active_experiment")){
                        Text(stringResource(R.string.camera_compat_experiments_selection,experimentSummary),
                            style=MaterialTheme.typography.labelLarge,color=MaterialTheme.colorScheme.primary)
                    }
                }
                if (show(CameraSection.EDGE)) {
                    CaptureOutputSwitch(stringResource(R.string.sp_edge_show), draft.filmEdge,
                        modifier=sectionAnchor(R.string.sp_edge_show)) {
                        edgeTouched = true
                        edgeChange(draft.copy(filmEdge = it))
                    }
                    AnimatedVisibility(draft.filmEdge, enter = SpMotion.revealPanel(reduce), exit = SpMotion.hidePanel(reduce)) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(stringResource(R.string.sp_edge_format), style = MaterialTheme.typography.titleSmall)
                            Text(stringResource(if (draft.preserveComposition) R.string.camera_output_fit_note
                                else R.string.camera_output_format_note), style = MaterialTheme.typography.bodySmall)
                            CaptureOutputSwitch(stringResource(R.string.camera_output_fit),
                                draft.preserveComposition) { draft = draft.copy(preserveComposition = it) }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                cameraFormats.forEach { (id, label) ->
                                    FilterChip(selected = id == draft.format, onClick = { edgeChange(draft.copy(format = id)) },
                                        label = { Text(stringResource(label)) })
                                }
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                for ((id, label) in listOf("strip" to R.string.sp_edge_strip, "filed" to R.string.sp_edge_filed))
                                    FilterChip(selected = draft.mode == id, onClick = { draft = draft.copy(mode = id) },
                                        label = { Text(stringResource(label)) })
                            }
                            EnhancedSlider(stringResource(R.string.sp_edge_fog), draft.fog, 0f..4f,
                                { draft = draft.copy(fog = it) }, step = 0f, decimals = 2, default = 1f)
                            EnhancedSlider(stringResource(R.string.sp_edge_leaks), draft.leaks, 0f..4f,
                                { draft = draft.copy(leaks = it) }, step = 0f, decimals = 2, default = 0f)
                        }
                    }
                }
                if (show(CameraSection.SHOOT)) {
                    Text(stringResource(R.string.camera_output_pixels), modifier=sectionAnchor(R.string.camera_output_pixels), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.camera_output_pixels_note), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    nativeOffer?.nativeRawSource?.let{
                        Text(stringResource(R.string.camera_raw_candidate_dimensions,it.width,it.height),
                            style=MaterialTheme.typography.labelLarge)
                    }
                    if(maxOffRoute)Text(stringResource(R.string.camera_max_off_route),
                        style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    boundResolution?.takeUnless{chooseNative}?.let {
                        Text(stringResource(R.string.studio_bound_size, it.width, it.height),
                            style = MaterialTheme.typography.labelLarge)
                    }
                    separatelyAdvertisedRawPixels?.let {
                        Text(stringResource(R.string.camera_independent_sensor_mode, it / 1_000_000),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (working != null && !working.front && working.raw && !working.quick &&
                        working.flash == androidx.camera.core.ImageCapture.FLASH_MODE_OFF &&
                        working.square == squareCapture && !experimentalDraft && !maxOffRoute && onMaxRawChange != null &&
                        offerHigherRawReadout(confirmedReadoutShortcutZoom, availablePixels, limit,
                            maxRawChoices, maxRawActiveExtents, squareCapture)) {
                        val locale = LocalConfiguration.current.locales[0]
                        val estimate = remember(locale, availablePixels) {
                            java.text.NumberFormat.getNumberInstance(locale).apply {
                                maximumFractionDigits = if (availablePixels < 1_000_000L) 3 else 1
                            }.format(availablePixels / 1_000_000.0)
                        }
                        StudioQuietButton(onClick = { readoutFirst = true; page = CameraSection.SENSOR },
                            modifier=Modifier.spControlId("ar_camera_cropped_raw_choice")) {
                            Text(stringResource(R.string.camera_inspect_higher_readout, estimate))
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (choice in (CameraPixelLimit.available(selectablePixels) + limit).distinct().sortedBy { it.ordinal }) {
                            FilterChip(selected = choice == limit, onClick = { limit = choice },
                                label = { Text(when (choice) {
                                    CameraPixelLimit.MP12 -> "12 MP"
                                    CameraPixelLimit.MP24 -> "24 MP"
                                    CameraPixelLimit.MP48 -> "48 MP"
                                    CameraPixelLimit.MAX -> stringResource(R.string.camera_output_highest)
                                }) })
                        }
                    }

                }
                if (show(CameraSection.EDGE)) {
                    Text(stringResource(R.string.camera_output_stamp_title), modifier=sectionAnchor(R.string.camera_output_stamp_title), style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(CameraStamp.NONE to R.string.frame_caption_none,
                            CameraStamp.DATE to R.string.frame_caption_date,
                            CameraStamp.DATA to R.string.frame_caption_shot,
                            CameraStamp.BOTH to R.string.camera_output_both).forEach { (mode, label) ->
                            FilterChip(selected = draft.stamp == mode, enabled = draft.filmEdge && (draft.canStamp || mode == CameraStamp.NONE),
                                onClick = { draft = draft.copy(stamp = mode) }, label = { Text(stringResource(label)) })
                        }
                    }
                    Text(stringResource(when {
                        !draft.canStamp -> R.string.camera_output_pano_note
                        draft.filmEdge -> R.string.camera_output_rebate_note
                        else -> R.string.camera_output_footer_note
                    }), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (draft.filmEdge && (draft.stamp == CameraStamp.DATE || draft.stamp == CameraStamp.BOTH))
                        CaptureOutputSwitch(stringResource(R.string.sp_edge_date_dots), draft.dotDate) {
                            draft = draft.copy(dotDate = it)
                        }
                }
                if (show(CameraSection.DEVELOP)) {
                    Text(stringResource(R.string.camera_output_raw_balance), modifier=sectionAnchor(R.string.camera_output_raw_balance), style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        WhiteBalance.entries.forEach { wb ->
                            FilterChip(selected = draft.rawWhiteBalance == wb,
                                onClick = { draft = draft.copy(rawWhiteBalance = wb) },
                                label = { Text(stringResource(rawWhiteBalanceLabel(wb))) })
                        }
                    }
                    Text(stringResource(R.string.camera_output_raw_balance_note), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (draft.rawWhiteBalance == WhiteBalance.CALIBRATED_AS_SHOT) {
                        Text(stringResource(R.string.sp_wb_calibrated_note), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (draft.rawWhiteBalance == WhiteBalance.CUSTOM) {
                        EnhancedSlider(stringResource(R.string.sp_temperature_k), draft.rawTemperature, 2000f..12000f,
                            { draft = draft.copy(rawTemperature = it) }, step = 50f, decimals = 0, default = 5500f)
                        EnhancedSlider(stringResource(R.string.sp_tint), draft.rawTint, .5f..1.5f,
                            { draft = draft.copy(rawTint = it) }, step = .01f, decimals = 2, default = 1f)
                    }
                    CaptureOutputSwitch(stringResource(R.string.camera_output_jpeg_hdr), draft.reconstructJpegHdr) {
                        draft = draft.copy(reconstructJpegHdr = it)
                    }
                    Text(stringResource(R.string.camera_output_jpeg_hdr_note), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(stringResource(R.string.camera_output_glow_title), modifier=sectionAnchor(R.string.camera_output_glow_title), style = MaterialTheme.typography.titleSmall)
                    CaptureOutputSwitch(stringResource(R.string.camera_output_override_halo), draft.halation != null) {
                        draft = draft.copy(halation = if (it) 1f else null)
                    }
                    draft.halation?.let { amount ->
                        EnhancedSlider(stringResource(R.string.editor_hal_amount), amount, 0f..4f,
                            { draft = draft.copy(halation = it) }, step = 0f, decimals = 2, default = 1f)
                    }
                    CaptureOutputSwitch(stringResource(R.string.camera_output_headroom), draft.headroomEv != null) {
                        draft = draft.copy(headroomEv = if (it) 4f else null)
                    }
                    draft.headroomEv?.let { ev ->
                        EnhancedSlider(stringResource(R.string.camera_output_headroom), ev, 0f..8f,
                            { draft = draft.copy(headroomEv = it) }, step = 0f, decimals = 2, default = 4f)
                    }
                }
                if (show(CameraSection.SAVED) && onSavedSetupsChange != null) {
                    Text(stringResource(R.string.camera_output_setups_title), modifier=sectionAnchor(R.string.camera_output_setups_title), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.camera_output_setups_note), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (draftSetups.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (setup in draftSetups) {
                            FilterChip(
                                selected = setup.name == chosenSetup && setup.matches(draft, limit),
                                onClick = {
                                    chosenSetup = setup.name; draft = setup.preset; limit = setup.pixelLimit
                                    naming = false
                                },
                                label = { Text(setup.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StudioQuietButton(onClick = {
                            setupName = chosenSetup.orEmpty(); naming = !naming
                        }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.camera_output_save_setup)) }
                        val existing = chosenSetup?.let { CameraOutputBank.named(draftSetups, it) }
                        if (existing != null) StudioQuietButton(onClick = {
                            draftSetups = CameraOutputBank.remove(draftSetups, existing.name)
                            chosenSetup = null; naming = false
                        }) { Text(stringResource(R.string.camera_output_delete_setup)) }
                    }
                    AnimatedVisibility(naming, enter = SpMotion.revealPanel(reduce), exit = SpMotion.hidePanel(reduce)) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            val existing = CameraOutputBank.named(draftSetups, setupName)
                            OutlinedTextField(
                                value = setupName,
                                onValueChange = { if (it.length <= CameraOutputBank.MAX_NAME_CHARS) setupName = it },
                                label = { Text(stringResource(R.string.camera_output_setup_name)) },
                                singleLine = true, modifier = Modifier.fillMaxWidth(),
                            )
                            StudioButton(onClick = {
                                CameraOutputBank.save(draftSetups, setupName, draft, limit, replace = existing != null)
                                    ?.let { next ->
                                        draftSetups = next
                                        chosenSetup = CameraOutputBank.normalizeName(setupName)
                                        naming = false
                                    }
                            }, enabled = CameraOutputBank.canSave(draftSetups, setupName, draft)) {
                                Text(stringResource(if (existing == null) R.string.camera_output_save_named
                                    else R.string.camera_output_replace_named))
                            }
                        }
                    }
                }
                // Sensor experimentation is deliberate and independent of
                // routine output, composition and the ordinary shutter.
                if(show(CameraSection.SENSOR) && experimentChoices){
                    val disclosed=stringResource(if(experimentsExpanded)R.string.camera_compat_experiments_open else R.string.camera_compat_experiments_closed)
                    val rtl=LocalLayoutDirection.current==LayoutDirection.Rtl
                    if(page == null) Surface(onClick={experimentsExpanded=!experimentsExpanded},
                        shape=RoundedCornerShape(17.dp),color=MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier=sectionAnchor(R.string.camera_compat_experiments_title).fillMaxWidth().spControlId("ar_camera_experiments")
                            .semantics{stateDescription=disclosed}) {
                        Row(Modifier.padding(horizontal=14.dp,vertical=12.dp),
                            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){
                                Text(stringResource(R.string.camera_compat_experiments_title),
                                    style=MaterialTheme.typography.titleSmall,fontWeight=FontWeight.SemiBold)
                                Text(stringResource(R.string.camera_compat_experiments_selection,experimentSummary),style=MaterialTheme.typography.labelMedium,
                                    color=if(experimentalDraft)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Icon(MaterialSymbols.ChevronRight,contentDescription=null,
                                modifier=Modifier.size(24.dp).graphicsLayer{rotationZ=if(experimentsExpanded)90f else if(rtl)180f else 0f})
                        }
                    }
                    SpReveal(Unit.takeIf{experimentsExpanded || page!=null},spacing=7.dp){
                        if(page==null) Text(stringResource(R.string.camera_compat_experiments_body),style=MaterialTheme.typography.bodySmall,
                            color=MaterialTheme.colorScheme.onSurfaceVariant)
                        if (onMaxRawChange != null && maxRawChoices.isEmpty() && separatelyAdvertisedRawPixels != null) {
                            Text(stringResource(if (maxRawUnavailableReason == "grouped_cfa")
                                R.string.camera_max_raw_grouped else R.string.camera_max_raw_unavailable),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (!readoutFirst && onMaxRawChange != null && maxRawChoices.isNotEmpty())
                            MaximumReadoutPicker(maxRawChoices, maxRawMixedChoices.isNotEmpty(), selectedReadout, ::selectReadout)
                        if(onNativeRawModeChange!=null){
                            CaptureOutputSwitch(stringResource(R.string.camera_native_raw_title),nativeDraft){nativeDraft=it;if(it){freshDraft=false;nightDraft=false;clearMaxReadout()}}
                            Text(stringResource(R.string.camera_native_raw_note),style=MaterialTheme.typography.bodySmall,
                                color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if(onNightRawModeChange!=null && !prominentNight){
                            CaptureOutputSwitch(stringResource(R.string.camera_night_raw_title),nightDraft){
                                nightDraft=it
                                if(it){nativeDraft=false;freshDraft=false;maxReadoutDraft=null;sensorExplicit=true}
                            }
                            Text(stringResource(R.string.camera_night_raw_note),style=MaterialTheme.typography.bodySmall,
                                color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if(experimentalDraft)StudioQuietButton(onClick=::ordinaryDraft,
                            modifier=Modifier.fillMaxWidth().spControlId("ar_camera_experiments_reset")){
                            Text(stringResource(R.string.camera_compat_experiments_reset))
                        }
                    }
                }
                if (show(CameraSection.SAVED)) StudioQuietButton(onClick = { applyChoices(null) }) {
                    Text(stringResource(R.string.camera_output_inherit))
                }
            }
        },
        confirmButton = { StudioButton(onClick = {
            val selected = if (page != null && current == null && draft == CameraOutputPreset() &&
                !edgeTouched && chosenSetup == null) null else draft
            applyChoices(selected)
        }, enabled = draft.valid()) {
            Text(stringResource(R.string.camera_output_apply))
        } },
        dismissButton = { StudioQuietButton(onClick = onDismiss) { Text(stringResource(R.string.editor_cancel)) } },
    )
}

/** Offer an inspection, never a sensor-mode switch. Use post-crop active samples and
 * the selected print cap; marginal calibration/rounding changes are not an upgrade. */
internal fun offerHigherRawReadout(zoom: Float?, ordinary: Long, limit: CameraPixelLimit,
    choices: List<RawSize>, active: Map<RawSize, RawSize>, square: Boolean): Boolean {
    if (zoom == null || !zoom.isFinite() || zoom <= 1f || zoom > 100f || ordinary <= 0L) return false
    val best = choices.maxOfOrNull { size ->
        active[size]?.takeIf { it.valid && it.width <= size.width && it.height <= size.height }
            ?.let { cameraCropPixels(it.width, it.height, zoom, square) } ?: 0L
    } ?: return false
    val usable = minOf(limit.pixels ?: best, best)
    return usable.toDouble() >= ordinary * 1.25  // At least 25% more real printable samples.
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MaximumReadoutPicker(choices: List<RawSize>, mixed: Boolean,
    selectedReadout: RawSize?, select: (RawSize?) -> Unit) {
    Text(stringResource(R.string.camera_max_raw_title), style = MaterialTheme.typography.titleSmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(selected = selectedReadout == null, onClick = { select(null) },
            label = { Text(stringResource(R.string.camera_max_raw_normal)) })
        for (choice in choices) FilterChip(
            selected = selectedReadout == choice, onClick = { select(choice) },
            label = { Text("${choice.width} × ${choice.height} · ${choice.pixels / 1_000_000} MP") },
        )
    }
    Text(stringResource(R.string.camera_compat_max_note), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(stringResource(R.string.camera_max_fullframe_note), style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (mixed) Text(stringResource(R.string.camera_max_raw_remosaic_note),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/**
 * A settings-only receipt, not a fake rendered preview. The schematic shows the
 * selected edge treatment; the independent estimate is a route upper bound.
 */
@Composable
private fun CameraOutputReceipt(draft: CameraOutputPreset, limit: CameraPixelLimit, reportedPixels: Long,
    awaitingNativeCrop:Boolean=false) {
    val colors = MaterialTheme.colorScheme
    val reduce = LocalSpReduceMotion.current
    val edge by animateFloatAsState(if (draft.filmEdge) 1f else 0f,
        animationSpec = if (reduce) SpMotion.snap() else SpMotion.smooth028(.001f), label = "captureReceiptEdge")
    val cap = estimatedCapturePixelCeiling(reportedPixels, limit)
    val locale = LocalConfiguration.current.locales[0]
    val formatted = cap?.let {
        java.text.NumberFormat.getNumberInstance(locale).apply {
            maximumFractionDigits = 1
        }.format(it.toDouble() / 1_000_000)
    }
    // The actual selected gate proportion, not a synthetic photography preview.
    // Landscape schematic of the same measured gate lengths in model/overscan.cpp,
    // not the actual orientation/crop of the photograph still to be taken.
    val gateAspect = if (!draft.filmEdge) 1.5f else when (draft.format) {
        "135" -> 36.25f / 24.3f
        "135_half" -> 24f / 18f
        "120_645" -> 56f / 41.5f
        "120_6x6" -> 1f
        "120_6x7" -> 69.5f / 56f
        "120_6x8" -> 76f / 56f
        "120_6x9" -> 84f / 56f
        "135_xpan" -> 65f / 24f
        "120_6x12" -> 112f / 56f
        "120_6x17" -> 168f / 56f
        else -> 1.5f
    }
    val perforated = draft.format in setOf("135", "135_half", "135_xpan")
    val aspect by animateFloatAsState(gateAspect,
        animationSpec = if (reduce) SpMotion.snap() else SpMotion.smooth028(.001f), label = "captureGate")
    val frameName = cameraFormats.firstOrNull { it.first == draft.format }?.second
    Surface(shape = RoundedCornerShape(18.dp), color = colors.surfaceContainerHighest,
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = .55f))) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Canvas(Modifier.size(width = 64.dp, height = 56.dp)) {
                    // This is an abstract contact-frame symbol. The inner frame is
                    // simply inset when there is a physical film edge; no scene pixels.
                    val inset = 3.dp.toPx() + 4.dp.toPx() * edge.coerceIn(0f, 1f)
                    val radius = CornerRadius(5.dp.toPx())
                    drawRoundRect(colors.surface, size = size, cornerRadius = radius)
                    drawRoundRect(colors.outlineVariant, size = size, cornerRadius = radius,
                        style = Stroke(1.dp.toPx()))
                    val roomW = (size.width - inset*2).coerceAtLeast(0f)
                    val roomH = (size.height - inset*2).coerceAtLeast(0f)
                    val w = minOf(roomW, roomH * aspect)
                    val h = w / aspect
                    val at = Offset((size.width-w)/2, (size.height-h)/2)
                    drawRoundRect(colors.primaryContainer, topLeft = at, size = Size(w,h),
                        cornerRadius = CornerRadius(2.dp.toPx()))
                    drawRoundRect(colors.primary.copy(alpha=.65f), topLeft = at, size = Size(w,h),
                        cornerRadius = CornerRadius(2.dp.toPx()), style = Stroke(1.dp.toPx()))
                    if (edge > 0f && perforated) {
                        val r = 1.25.dp.toPx()
                        for (i in 1..5) {
                            val x = size.width * i / 6f
                            drawCircle(colors.primary.copy(alpha = edge.coerceIn(0f, 1f)), r, Offset(x, inset/2))
                            drawCircle(colors.primary.copy(alpha = edge.coerceIn(0f, 1f)), r, Offset(x, size.height-inset/2))
                        }
                    } else if (edge > 0f) {
                        val rail = colors.primary.copy(alpha = .45f * edge.coerceIn(0f, 1f))
                        drawLine(rail, Offset(inset, inset/2), Offset(size.width-inset, inset/2), strokeWidth = 1.dp.toPx())
                        drawLine(rail, Offset(inset, size.height-inset/2), Offset(size.width-inset, size.height-inset/2), strokeWidth = 1.dp.toPx())
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(stringResource(R.string.camera_output_next_shot), fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.titleSmall)
                    AnimatedContent(formatted, transitionSpec = spSwapTransition(reduce), label = "capturePixelCeiling") { value ->
                        Text(if (value != null) stringResource(R.string.camera_output_reported_ceiling, value)
                            else stringResource(if(awaitingNativeCrop)R.string.camera_raw_candidate_crop_pending
                                else R.string.camera_output_ceiling_unknown),
                            style = MaterialTheme.typography.bodyMedium, color = colors.primary)
                    }
                    if (draft.filmEdge && frameName != null) {
                        Text(stringResource(frameName), style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant)
                    }
                }
            }
            Text(stringResource(R.string.camera_output_description), style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant)
            Text(stringResource(R.string.camera_output_receipt_note), style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant)
        }
    }
}

@Composable
internal fun CaptureOutputSwitch(title: String, checked: Boolean, modifier:Modifier=Modifier, onChange: (Boolean) -> Unit) {
    Row(modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, role = Role.Switch, onValueChange = onChange)
        .padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = null)
    }
}

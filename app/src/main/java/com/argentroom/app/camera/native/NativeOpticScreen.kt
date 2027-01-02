// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app.camera

import android.hardware.camera2.CameraManager
import android.media.MediaActionSound
import android.net.Uri
import android.util.Size
import android.view.OrientationEventListener
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.argentroom.app.ProcessDispatchers
import com.argentroom.app.R
import com.argentroom.app.library.BrowseFrame
import com.argentroom.app.look.LcPreset
import com.argentroom.app.settings.AppSettings
import com.argentroom.app.silverphase.LocalSpReduceMotion
import com.argentroom.app.silverphase.SpChromeButton
import com.argentroom.app.silverphase.SpDesign
import com.argentroom.app.silverphase.SpGlyph
import com.argentroom.app.silverphase.SpStyle
import com.argentroom.app.silverphase.rememberSpHaptics
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Session-only continuation. Never changes the usual CameraX preference. */
private data class NativeFinderSurface(val buffer:Size,val surface:Surface)
private enum class NativeNavigation { NONE,EDITOR,REGULAR }
internal data class NativeOpticBookmark(val sensor:String?,val format:NativeOpticFormat,
    val filmEv:Float=0f,val filmicLc:Boolean=false)

@RequiresApi(28)
@Composable
internal fun NativeOpticContent(
    prefs:SpCameraPrefs,entry:NativeOpticBookmark,previousOriginal:Uri?,
    onReturn:()->Unit,onOpenInEditor:(Uri,List<BrowseFrame>?,CameraFinderBookmark)->Unit,
    onResumeConsumed:()->Unit,
    onSystemCamera:(NativeOpticBookmark)->Unit={},
){
    val ctx=LocalContext.current
    val app=ctx.applicationContext
    val lifecycle=LocalLifecycleOwner.current.lifecycle
    val view=LocalView.current
    val touch=rememberSpHaptics()
    val reduce=LocalSpReduceMotion.current
    val scope=rememberCoroutineScope()
    var resumed by remember{mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))}
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME){resumed=true}
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE){resumed=false}
    LaunchedEffect(Unit){onResumeConsumed()}
    val catalog by produceState<List<NativeOpticModule>?>(null,app){
        value=withContext(ProcessDispatchers.io){
            runCatching{checkNotNull(app.getSystemService(CameraManager::class.java)).let(::nativeOpticCatalog)}
                .getOrDefault(emptyList())
        }
    }
    var chosen by remember{mutableStateOf(entry.sensor)}
    var format by remember{mutableStateOf(entry.format)}
    val module=catalog?.singleOrNull{it.sensor==chosen}
    var selectOpen by remember{mutableStateOf(entry.sensor==null)}
    LaunchedEffect(catalog){if(catalog!=null&&module==null&&catalog?.isNotEmpty()==true)selectOpen=true}
    var diagnosticOpen by remember{mutableStateOf(false)}
    val attempts=remember(module,format){module?.let{nativeOpticAttempts(it,format)}.orEmpty()}
    var attemptIndex by remember(module,format){mutableIntStateOf(0)}
    var retry by remember{mutableIntStateOf(0)}
    var reconnected by remember(module,format){mutableStateOf(false)}
    val tuple=attempts.getOrNull(attemptIndex)
    val ownerHeld by NativeOpticOwnership.nativeHeld.collectAsStateWithLifecycle()
    val drained by NativeOpticOwnership.cameraXDrained.collectAsStateWithLifecycle()
    var controller by remember{mutableStateOf<NativeOpticController?>(null)}
    var sourceSurface by remember{mutableStateOf<NativeFinderSurface?>(null)}
    var navigation by remember{mutableStateOf(NativeNavigation.NONE)}
    val currentController=controller
    val currentStatus=if(currentController!=null)currentController.state.collectAsStateWithLifecycle().value
        else NativeOpticStatus()
    // Camera2 may still be returning preview buffers while its owner closes.
    // Keep that actual SurfaceView mounted until the *real* device fence,
    // even if the photographer already selected the next lens or format.
    val displayTuple=nativeDisplayedTuple(currentController?.tuple,currentStatus.released,tuple)
    val status=currentStatus.takeIf{currentController?.tuple==tuple}
    val busy=status?.phase in listOf(NativeOpticPhase.CAPTURING,NativeOpticPhase.WRITING)
    val ready=status?.phase==NativeOpticPhase.READY&&!closeScreenBlocked(status)
    // Wait for the previous owner before calling CameraManager.openCamera.
    // Rapid lens selections cancel only the pending coroutine, not the actual
    // old owner. The next effect observes and waits for the same close fence.
    LaunchedEffect(tuple,sourceSurface,resumed,retry,navigation){
        val prior=controller
        if(prior!=null){
            prior.close()
            prior.state.first{it.released}
            if(controller===prior)controller=null
        }
        if(!resumed||tuple==null||navigation!=NativeNavigation.NONE||
            sourceSurface?.buffer!=tuple.preview)return@LaunchedEffect
        while(controller==null){
            NativeOpticOwnership.cameraXDrained.first{it}
            MaxRawRuntime.busy.first{!it}
            SpCameraIntake.state.first{!it.busy}
            NativeOpticOwnership.nativeHeld.first{!it}
            if(!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)||navigation!=NativeNavigation.NONE)return@LaunchedEffect
            val surface=sourceSurface?.takeIf{it.buffer==tuple.preview&&it.surface.isValid}?.surface?:return@LaunchedEffect
            controller=NativeOpticController.start(app,tuple,surface)
            if(controller==null)delay(50)
        }
    }
    DisposableEffect(Unit){onDispose{controller?.close()}}
    LaunchedEffect(currentController,status?.released,status?.retryTuple){
        if(currentController!=null&&controller===currentController&&status?.released==true&&status.retryTuple&&
            status.phase==NativeOpticPhase.FAILED&&attemptIndex+1<attempts.size&&resumed){
            attemptIndex++
        }else if(currentController!=null&&controller===currentController&&status?.released==true&&
            status.phase==NativeOpticPhase.FAILED&&status.failure==NativeOpticFailure.SESSION&&
            !reconnected&&resumed){
            // One reconnect of precisely this tuple is not another exposure.
            reconnected=true;retry++
        }
    }

    val displayRotation=view.display?.rotation?:Surface.ROTATION_0
    var deviceRotation by remember{mutableIntStateOf(displayRotation)}
    DisposableEffect(ctx,resumed){
        if(!resumed)return@DisposableEffect onDispose{}
        val listener=object:OrientationEventListener(ctx){
            override fun onOrientationChanged(orientation:Int){
                if(orientation!=ORIENTATION_UNKNOWN)deviceRotation=rotationForOrientation(orientation,deviceRotation)
            }
        }
        if(listener.canDetectOrientation())listener.enable()
        onDispose{listener.disable()}
    }

    val book by produceState(CameraRollBook(),app){value=withContext(ProcessDispatchers.io){CameraRollBook.load(app)}}
    val films=book.films
    var filmId by remember(films){mutableStateOf(initialFilm(prefs,AppSettings.from(app).defaultFilmProfile,films))}
    var filmicLc by remember{mutableStateOf(entry.filmicLc)}
    LaunchedEffect(films){if(films.isNotEmpty()&&filmicLc&&films.none{it.id==LcPreset.BASE})filmicLc=false}
    val film=films.firstOrNull{it.id==(if(filmicLc)LcPreset.BASE else filmId)}
    var filmOpen by remember{mutableStateOf(false)}
    var presetOpen by remember{mutableStateOf(false)}
    var preset by remember{mutableStateOf(prefs.outputPreset)}
    var pixelLimit by remember{mutableStateOf(prefs.pixelLimit)}
    var exposure by remember{mutableFloatStateOf(entry.filmEv.coerceIn(SpCameraDevelop.EV_MIN,SpCameraDevelop.EV_MAX))}
    var recordFilmMeter by remember { mutableStateOf(prefs.recordFilmMeter) }
    var metering by remember{mutableStateOf(prefs.metering.takeUnless{it==SpCameraMetering.SPOT_POINT}?:SpCameraMetering.CENTER_WEIGHTED)}
    var creativeOpen by remember{mutableStateOf(false)}
    val chooseSave=rememberCameraSaveChoice()
    val shots by SpCameraDevelop.shots.collectAsStateWithLifecycle()
    val attempt by CameraReviewAttempts.current.collectAsStateWithLifecycle()
    val target=resolveCameraEditorTarget(attempt,shots,previousOriginal)
    val developing=shots.count{it.phase.inProgress}
    var waitEditor by remember{mutableStateOf(false)}
    var editorJob by remember{mutableStateOf<Job?>(null)}
    fun cancelEditor(){
        editorJob?.cancel();editorJob=null;waitEditor=false
        if(navigation==NativeNavigation.EDITOR)navigation=NativeNavigation.NONE
    }
    suspend fun drainForNavigation(){
        val owner=controller?:return
        owner.close()
        // The timeout governs UI navigation only, NEVER camera ownership.
        // If the driver is slow the regular finder still waits for real release.
        withTimeoutOrNull(1800){owner.state.first{it.released}}
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE){cancelEditor()}
    fun openEditor(){
        if(busy||!resumed||navigation!=NativeNavigation.NONE)return
        if(editorJob!=null){cancelEditor();return}
        val desired=target?:return
        val review=attempt?.token
        filmOpen=false
        editorJob=scope.launch{
            var navigated=false
            try{
                waitEditor=true
                val actual=awaitCameraEditorTarget(desired,review,CameraReviewAttempts.current,SpCameraDevelop.shots,previousOriginal)
                    ?:return@launch
                val allowed=withContext(ProcessDispatchers.io){
                    SpCameraStorage.isRetainedOriginal(app,actual.original)&&SpCameraStorage.canOpenOriginal(app,actual.original)
                }
                if(!allowed||!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)||
                    CameraReviewAttempts.current.value?.token!=review)return@launch
                navigation=NativeNavigation.EDITOR
                drainForNavigation()
                if(navigation!=NativeNavigation.EDITOR||
                    !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)||
                    CameraReviewAttempts.current.value?.token!=review)return@launch
                // The new finder restores this exact explicitly selected
                // module/format after returning from its own editor.
                onOpenInEditor(actual.original,null,CameraFinderBookmark(null,1f,null,exposure,false,filmicLc,
                    NativeOpticBookmark(chosen,format,exposure,filmicLc)))
                navigated=true
            }finally{
                waitEditor=false;editorJob=null
                if(!navigated&&navigation==NativeNavigation.EDITOR)navigation=NativeNavigation.NONE
            }
        }
    }
    fun returnNormal(){
        if(navigation==NativeNavigation.REGULAR){onReturn();return}
        cancelEditor()
        navigation=NativeNavigation.REGULAR
        scope.launch{drainForNavigation();onReturn()}
    }
    BackHandler{
        when{
            diagnosticOpen->diagnosticOpen=false
            selectOpen->selectOpen=false
            presetOpen->presetOpen=false
            creativeOpen->creativeOpen=false
            filmOpen->filmOpen=false
            waitEditor->cancelEditor()
            else->returnNormal()
        }
    }
    val sound=remember{runCatching{MediaActionSound().apply{load(MediaActionSound.SHUTTER_CLICK)}}.getOrNull()}
    DisposableEffect(sound){onDispose{runCatching{sound?.release()}}}
    LaunchedEffect(status?.trace,status?.started){
        if(status?.started==true)runCatching{sound?.play(MediaActionSound.SHUTTER_CLICK)}
    }
    val editable=resumed&&!busy&&!presetOpen&&!waitEditor&&navigation==NativeNavigation.NONE&&
        lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
    val canShoot=ready&&editable&&film!=null&&!selectOpen&&!diagnosticOpen&&!creativeOpen&&developing<CAMERA_QUEUE_LIMIT
    fun shoot(){
        if(!canShoot)return
        val active=controller?:return
        val stock=film?:return
        val destination=chooseSave()
        if(destination==CameraSaveChoice.REVIEW)return
        val recipe=cameraSelection(stock.id,metering,exposure,false,filmicLc).copy(
            shotSettings=AppSettings.from(app).cameraShotSettings().withOutputPreset(preset).copy(pixelLimit=pixelLimit,recordFilmMeter=recordFilmMeter),
        )
        if(active.take(recipe,destination,deviceRotation)){filmOpen=false;touch.select()}
    }
    CameraBench(
        modifier=Modifier.fillMaxSize().background(SpStyle.canvas).windowInsetsPadding(WindowInsets.safeDrawing),
        index=status?.lastQueued?:target?.shot?.id?:0L,reduce=reduce,
        back={SpRoundGlass{SpChromeButton(stringResource(R.string.camera_native_optics_back),SpGlyph.BACK,onClick=::returnNormal)}},
        tools={
            SpCamButton(stringResource(R.string.camera_output_title),SpCamGlyph.OUTPUT,enabled=editable,
                rotation=0f,selected=preset!=null){filmOpen=false;presetOpen=true}
            SpCamButton(stringResource(R.string.camera_native_optics_creative),SpCamGlyph.SUN,enabled=editable,
                rotation=0f,selected=exposure!=0f){creativeOpen=true}
        },
        status={
            NativeOpticSelector(module,format,editable,
                status=if(navigation!=NativeNavigation.NONE||!drained||ownerHeld&&currentController==null)stringResource(R.string.camera_native_optics_wait_owner)
                    else nativeStatusText(tuple,status,chosen!=null,catalog!=null)+(if(reconnected) " · "+stringResource(R.string.camera_native_optics_reconnected) else ""),
                chooseLens={selectOpen=true},
                chooseFormat={if(format!=it){format=it;touch.select()}},
            )
        },
        finder={
            if(displayTuple!=null){
                // SurfaceView's Camera2 transport accounts for the display
                // rotation. Fit the rotated buffer aspect; do not stretch or
                // crop it like a generic fullscreen surface.
                val orientation=currentStatus.sourceOrientation.takeIf{currentController?.tuple==displayTuple}
                    ?:requireNotNull(displayTuple.route.orientation)
                val rotation=(orientation-quarterDegrees(displayRotation)+360)%360
                val size=displayTuple.preview
                val aspect=if(rotation==90||rotation==270)size.height.toFloat()/size.width else size.width.toFloat()/size.height
                Box(Modifier.fillMaxSize().background(Color.Black),contentAlignment=Alignment.Center){
                    BoxWithConstraints(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){
                        val w=minOf(maxWidth,maxHeight*aspect)
                        val h=w/aspect
                        // RAW/JPEG and several physical lenses may share the
                        // exact same preview buffer. The actual device closes
                        // before reuse; do not recreate and then wait forever
                        // for a new same-size SurfaceHolder notification.
                        fun ready(holder:SurfaceHolder){
                            val frame=holder.surfaceFrame
                            if(holder.surface.isValid&&frame.width()==size.width&&frame.height()==size.height){
                                val binding=NativeFinderSurface(size,holder.surface)
                                if(sourceSurface!=binding)sourceSurface=binding
                            }
                        }
                        key(size){
                            AndroidView(factory={context->
                                SurfaceView(context).apply{
                                    holder.setFixedSize(size.width,size.height)
                                    holder.addCallback(object:SurfaceHolder.Callback{
                                        override fun surfaceCreated(holder:SurfaceHolder){ready(holder)}
                                        override fun surfaceChanged(holder:SurfaceHolder,fmt:Int,width:Int,height:Int){ready(holder)}
                                        override fun surfaceDestroyed(holder:SurfaceHolder){
                                            if(sourceSurface?.buffer==size&&sourceSurface?.surface===holder.surface)sourceSurface=null
                                        }
                                    })
                                    post{ready(holder)}
                                }
                            },update={finder->ready(finder.holder)},modifier=Modifier.size(w,h))
                        }
                    }
                }
            }
            if(status?.phase==NativeOpticPhase.FAILED || tuple==null){
                Box(Modifier.fillMaxSize().background(SpStyle.canvas),contentAlignment=Alignment.Center){
                    Column(horizontalAlignment=Alignment.CenterHorizontally,
                        modifier=Modifier.verticalScroll(rememberScrollState()).padding(16.dp)){
                        Text(if(status?.phase==NativeOpticPhase.FAILED)nativeFailureText(status.failure)
                            else nativeStatusText(tuple,status,chosen!=null,catalog!=null),
                            style=SpDesign.parameter,color=SpStyle.primary)
                        TextButton(enabled=editable,onClick={onSystemCamera(NativeOpticBookmark(chosen,format,exposure,filmicLc))}){
                            Text(stringResource(R.string.camera_system_title))
                        }
                        if(status?.phase==NativeOpticPhase.FAILED){
                            TextButton(enabled=editable&&status.released,onClick={retry++}){
                                Text(stringResource(R.string.camera_native_optics_retry))
                            }
                            TextButton(enabled=editable,onClick={selectOpen=true}){
                                Text(stringResource(R.string.camera_native_optics_choose))
                            }
                            if(format==NativeOpticFormat.RAW && module?.jpegAdvertised==true)
                                TextButton(enabled=editable&&status.released,onClick={format=NativeOpticFormat.JPEG}){
                                    Text(stringResource(R.string.camera_switch_jpeg))
                                }
                            if(status.trace!=null)TextButton(onClick={diagnosticOpen=true}){
                                Text(stringResource(R.string.camera_native_optics_failure_details))
                            }
                        }
                        else TextButton(enabled=catalog?.isNotEmpty()==true,onClick={selectOpen=true}){
                            Text(stringResource(R.string.camera_native_optics_choose))
                        }
                    }
                }
            }
        },
        optics={
            Column(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=6.dp)){
                // This is an unfiltered Camera2 SurfaceView. The regular
                // CameraX TextureView effect/consent never transfers here.
                // Small, essential capture-state and readout-limit text
                // needs WCAG AA contrast on the fixed dark CameraBench.
                val readableNote=SpStyle.primary.copy(alpha=.70f)
                if(status?.phase==NativeOpticPhase.READY && status.failure==NativeOpticFailure.GEOMETRY){
                    TextButton(onClick={diagnosticOpen=true},modifier=Modifier.semantics { liveRegion=LiveRegionMode.Polite }){
                        Text(stringResource(R.string.camera_raw_not_saved_details))
                    }
                }
                Text(stringResource(R.string.camera_native_optics_original_finder),style=SpDesign.help,color=readableNote)
                Text(stringResource(R.string.camera_native_optics_limit),style=SpDesign.help,color=readableNote)
                if(tuple!=null&&!tuple.previewMatchesStill)Text(stringResource(R.string.camera_native_optics_preview_aspect),
                    style=SpDesign.help,color=SpStyle.accent)
            }
        },
        strip={
            if(filmOpen)FilmStrip(films,filmId,filmicLc,editable,book.favorites,prefs.recentLoads,
                onLook={filmicLc=true;filmId=LcPreset.BASE;prefs.loaded(LcPreset.CARD);touch.select()},
                onPick={stock->filmicLc=false;filmId=stock.id;prefs.loaded(stock.id);touch.select()})
        },
        latest={
            LatestShot(target?.shot,target!=null&&target.shot==null,developing,
                cameraProgress(shots.firstOrNull{it.phase.inProgress}),0f,reduce,Modifier,
                awaitingEditor=waitEditor,onClick=::openEditor)
        },
        shutter={Shutter(canShoot,busy,0,reduce,::shoot)},
        film={FilmButton(film,filmOpen,editable&&films.isNotEmpty(),0f,filmicLc){filmOpen=!filmOpen}},
    )
    if(diagnosticOpen)AlertDialog(onDismissRequest={diagnosticOpen=false},
        title={Text(stringResource(R.string.camera_native_optics_failure_details))},
        text={Column(Modifier.verticalScroll(rememberScrollState())){
            Text(listOfNotNull(nativeFailureText(status?.failure),status?.failureDetail,
                status?.trace?.let{"#$it"},status?.failure?.name).joinToString("\n"))
            if(status?.failure==NativeOpticFailure.GEOMETRY){
                nextNativeRawReadout(attempts,attemptIndex)?.let { index->
                    TextButton(onClick={diagnosticOpen=false;attemptIndex=index}){
                        Text(stringResource(R.string.camera_raw_try_other_readout))
                    }
                }
                if(module?.jpegAdvertised==true)TextButton(onClick={diagnosticOpen=false;format=NativeOpticFormat.JPEG}){
                    Text(stringResource(R.string.camera_switch_jpeg))
                }
                TextButton(onClick={diagnosticOpen=false;onSystemCamera(NativeOpticBookmark(chosen,format,exposure,filmicLc))}){
                    Text(stringResource(R.string.camera_system_title))
                }
            }
        }},
        confirmButton={TextButton(onClick={diagnosticOpen=false}){Text(stringResource(android.R.string.ok))}})
    if(selectOpen)NativeOpticPicker(catalog.orEmpty(),chosen,format,onDismiss={selectOpen=false},loading=catalog==null){
        chosen=it.sensor;selectOpen=false;touch.select()
    }
    if(creativeOpen)AlertDialog(onDismissRequest={creativeOpen=false},
        title={Text(stringResource(R.string.camera_native_optics_creative))},
        text={Column(Modifier.verticalScroll(rememberScrollState())){
            CaptureOutputSwitch(stringResource(R.string.camera_record_film_meter),recordFilmMeter) {
                recordFilmMeter=it; prefs.recordFilmMeter=it
            }
            if(recordFilmMeter) FilmMeterReadout(shots.lastOrNull()?.captureReport?.developExposure)
            Text(formatEv(exposure))
            androidx.compose.material3.Slider(value=exposure,onValueChange={exposure=it},
                valueRange=SpCameraDevelop.EV_MIN..SpCameraDevelop.EV_MAX)
            SpCameraMetering.entries.filter{it!=SpCameraMetering.SPOT_POINT}.forEach{mode->
                TextButton(onClick={metering=mode; prefs.metering=mode}){
                    Text((if(metering==mode)"✓  " else "")+stringResource(mode.labelRes))
                }
            }
        }},
        confirmButton={TextButton(onClick={creativeOpen=false}){Text(stringResource(android.R.string.ok))}})
    if(presetOpen)CameraOutputDialog(preset,pixelLimit,tuple?.image?.let{it.width.toLong()*it.height}?:0L,
        boundResolution=tuple?.image,
        nativeReadoutEnabled=false,
        onDismiss={presetOpen=false},
        onApply={value,pixels->preset=value;pixelLimit=pixels;prefs.outputPreset=value;prefs.pixelLimit=pixels;presetOpen=false})
}
private fun closeScreenBlocked(status:NativeOpticStatus?)=status?.released==true

@Composable
private fun nativeStatusText(tuple:NativeOpticTuple?,status:NativeOpticStatus?,chosen:Boolean,known:Boolean):String{
    if(tuple==null)return stringResource(if(!known)R.string.camera_native_optics_inventory
        else if(chosen)R.string.camera_native_optics_no_tuple else R.string.camera_native_optics_choose)
    val dims="${tuple.image.width} × ${tuple.image.height}"
    if(status?.phase==NativeOpticPhase.FAILED)
        return stringResource(R.string.camera_native_optics_failure_short)
    if(status?.failure==NativeOpticFailure.QUEUE)return nativeFailureText(status.failure)
    val phase=when(status?.phase){
        NativeOpticPhase.READY -> if(status.previewConfirmed){
            if(tuple.route.child==null)R.string.camera_native_optics_direct_confirmed else R.string.camera_native_optics_confirmed
        }else R.string.camera_native_optics_unconfirmed
        NativeOpticPhase.CAPTURING -> R.string.camera_native_optics_capturing
        NativeOpticPhase.WRITING -> R.string.camera_native_optics_writing
        NativeOpticPhase.CLOSING -> R.string.camera_native_optics_wait_owner
        else -> R.string.camera_native_optics_connecting
    }
    return listOfNotNull(stringResource(phase),"${tuple.format} · $dims",
        status?.actualFocalMm?.let{stringResource(R.string.camera_native_optics_actual_focal,
            String.format(java.util.Locale.US,"%.2f",it))})
        .joinToString(" · ")
}
@Composable
private fun nativeFailureText(reason:NativeOpticFailure?):String=stringResource(when(reason){
    NativeOpticFailure.OPEN,NativeOpticFailure.SESSION->R.string.camera_native_optics_error_connection
    NativeOpticFailure.TUPLE->R.string.camera_native_optics_error_tuple
    NativeOpticFailure.FRAME->R.string.camera_native_optics_error_frame
    NativeOpticFailure.TIMEOUT->R.string.camera_native_optics_error_timeout
    NativeOpticFailure.GEOMETRY->R.string.camera_raw_geometry_failure
    NativeOpticFailure.WRITE->R.string.camera_native_optics_error_write
    NativeOpticFailure.QUEUE->R.string.camera_native_optics_error_queue
    null->R.string.camera_native_optics_error_connection
})

@Composable
internal fun NativeOpticSelector(module:NativeOpticModule?,format:NativeOpticFormat,enabled:Boolean,status:String,
    chooseLens:()->Unit,chooseFormat:(NativeOpticFormat)->Unit){
    Column(Modifier.fillMaxWidth().padding(horizontal=8.dp)){
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            TextButton(onClick=chooseLens,enabled=enabled,modifier=Modifier.weight(1f)){
                Text(module?.let{opticName(it)}?:stringResource(R.string.camera_native_optics_choose),color=SpStyle.primary)
            }
            NativeOpticFormat.entries.forEach{value->
                TextButton(enabled=enabled,onClick={chooseFormat(value)}){
                    Text(value.name,color=if(format==value)SpStyle.accent else SpStyle.muted)
                }
            }
        }
        Text(status,color=SpStyle.primary,style=SpDesign.help,
            modifier=Modifier.semantics{liveRegion=LiveRegionMode.Polite}.padding(horizontal=6.dp,vertical=3.dp))
    }
}
@Composable private fun opticName(module:NativeOpticModule)=module.equivalentMm?.let{
    stringResource(R.string.camera_lens_mm,it,module.sensor)
}?:stringResource(R.string.camera_lens_id,module.sensor)

@Composable
internal fun NativeOpticPicker(modules:List<NativeOpticModule>,selected:String?,format:NativeOpticFormat,
    onDismiss:()->Unit,loading:Boolean=false,onPick:(NativeOpticModule)->Unit){
    AlertDialog(onDismissRequest=onDismiss,
        title={Text(stringResource(R.string.camera_native_optics_choose))},
        text={Column(Modifier.verticalScroll(rememberScrollState())){
            Text(stringResource(R.string.camera_native_optics_note),style=SpDesign.help)
            if(modules.isEmpty())Text(stringResource(if(loading)R.string.camera_native_optics_inventory
                else R.string.camera_native_optics_inventory_empty),style=SpDesign.help)
            modules.forEach{module->
                TextButton(onClick={onPick(module)},modifier=Modifier.fillMaxWidth()){
                    Column(Modifier.fillMaxWidth()){
                        Text((if(module.sensor==selected)"✓  " else "")+opticName(module))
                        Text(stringResource(if(module.rawAdvertised)R.string.camera_lens_raw_advertised else R.string.camera_lens_no_raw),style=SpDesign.help)
                        if(nativeOpticAttempts(module,format).isEmpty())Text(stringResource(R.string.camera_native_optics_no_tuple),style=SpDesign.help)
                    }
                }
            }
        }},confirmButton={TextButton(onClick=onDismiss){Text(stringResource(android.R.string.cancel))}})
}

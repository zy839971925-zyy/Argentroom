// Argentroom — physical-lens AVFoundation camera; RAW is never a JPEG alias.
// GPL-3.0-or-later.
import AVFoundation
import SwiftUI
import UIKit

struct CameraLens:Identifiable,Equatable{
    let id:String
    let title:String
}

final class CameraController:NSObject,ObservableObject,AVCapturePhotoCaptureDelegate {
    let session=AVCaptureSession()
    private var output=AVCapturePhotoOutput()
    private let queue=DispatchQueue(label:"argentroom.apple.camera",qos:.userInitiated)
    @Published private(set) var ready=false
    @Published private(set) var canCapture=false
    @Published private(set) var configurationRevision:UInt64=0
    @Published private(set) var status="正在准备相机"
    @Published private(set) var canRetry=false
    @Published private(set) var lenses:[CameraLens]=[]
    @Published private(set) var activeLens=""
    @Published private(set) var previewDevice:AVCaptureDevice?
    @Published private(set) var source:CameraSource = .jpeg
    @Published private(set) var rawAvailable=false
    @Published private(set) var proRAWAvailable=false
    @Published private(set) var photoSizes:[CameraPhotoSize]=[]
    @Published private(set) var requestedMaximum:CameraPhotoSize?
    @Published private(set) var exposure:CameraExposureRange?
    // Main-thread only; cleared when the sheet disappears.
    var onPhoto:((CameraArchiveEntry)->Void)?
    private var devices:[AVCaptureDevice]=[]
    private var input:AVCaptureDeviceInput?
    private var configuration:UInt64=0 // serial queue, published with visible controls
    private var wanted=false
    private var preferredSource:CameraSource = .bayerRAW
    private var activeCaptureSource:CameraSource = .jpeg
    // Some configurations only advertise Bayer while ProRAW is disabled.
    // Remember the true preceding capability per lens for reconfiguration.
    private var bayerSupportedByLens:[String:Bool]=[:]
    private var pendingID:Int64?
    private var pendingSource:CameraSource?
    private var pendingFile:CameraArchiveEntry?
    private var pendingError:String?
    private var preferredMaximum:CameraPhotoSize?
    private var pendingMaximum:CameraPhotoSize?
    private var pendingExposureTarget:Float?
    private var pendingRotation:Double?
    private var pendingDevelop:CameraDevelopIntent?
    private var exposureToken:UUID?
    // Serial queue only. Notification delivery can race a dismissal or a
    // new permission callback, so every event re-reads the actual session.
    private var observerTokens:[NSObjectProtocol]=[]
    private var activationGeneration=0
    private var interruptionMessage:String?
    private var runtimeFailure:String?
    private var automaticResetUsed=false
    private var resetRecoveryPending=false
    private var gate:CameraSessionGate{
        CameraSessionGate(wanted:wanted,running:session.isRunning,interrupted:session.isInterrupted,
            capturePending:pendingID != nil,exposurePending:exposureToken != nil,runtimeFailure:runtimeFailure != nil)
    }
    override init(){
        super.init()
        let center=NotificationCenter.default
        observerTokens.append(center.addObserver(forName:AVCaptureSession.wasInterruptedNotification,object:session,queue:nil){[weak self] note in
            let code=(note.userInfo?[AVCaptureSessionInterruptionReasonKey] as? NSNumber)?.intValue
            self?.queue.async{[weak self] in
                guard let self,self.wanted else{return}
                if self.session.isInterrupted{
                    let reason=code.flatMap{AVCaptureSession.InterruptionReason(rawValue:$0)}
                    switch reason{
                    case .some(.videoDeviceNotAvailableWithMultipleForegroundApps):
                        self.interruptionMessage="多窗口时系统暂不允许使用相机；恢复后可继续拍摄"
                    case .some(.videoDeviceNotAvailableInBackground):
                        self.interruptionMessage="相机在后台已暂停"
                    case .some(.videoDeviceInUseByAnotherClient):
                        self.interruptionMessage="相机正被其他应用占用"
                    case .some(.videoDeviceNotAvailableDueToSystemPressure):
                        self.interruptionMessage="系统压力过高，相机已暂停"
                    default:self.interruptionMessage="系统已暂时中断相机"
                    }
                }
                self.publishReady()
            }
        })
        observerTokens.append(center.addObserver(forName:AVCaptureSession.interruptionEndedNotification,object:session,queue:nil){[weak self] _ in
            self?.queue.async{[weak self] in
                guard let self,self.wanted else{return}
                if !self.session.isInterrupted{self.interruptionMessage=nil}
                self.startIfAllowed()
                self.publishReady()
            }
        })
        for name in [AVCaptureSession.didStartRunningNotification,AVCaptureSession.didStopRunningNotification]{
            observerTokens.append(center.addObserver(forName:name,object:session,queue:nil){[weak self] _ in
                self?.queue.async{[weak self] in
                    guard let self,self.wanted else{return}
                    if self.resetRecoveryPending{self.startIfAllowed()}
                    self.publishReady()
                }
            })
        }
        observerTokens.append(center.addObserver(forName:AVCaptureSession.runtimeErrorNotification,object:session,queue:nil){[weak self] note in
            let error=note.userInfo?[AVCaptureSessionErrorKey] as? AVError
            let reset=error?.code == .mediaServicesWereReset
            let message=error?.localizedDescription ?? "相机会话发生系统错误"
            self?.queue.async{[weak self] in
                guard let self,self.wanted else{return}
                self.configuration &+= 1
                // Only the documented media-services reset gets one automatic
                // restart. A genuine failure remains disabled until explicit
                // retry. Never clear an in-flight shutter or drop its bytes.
                if reset && !self.automaticResetUsed{
                    self.automaticResetUsed=true;self.runtimeFailure=nil;self.resetRecoveryPending=true
                    self.startIfAllowed()
                }else{self.resetRecoveryPending=false;self.runtimeFailure=message}
                self.publishReady()
            }
        })
    }
    deinit{for token in observerTokens{NotificationCenter.default.removeObserver(token)}}
    private func startIfAllowed(){
        guard input != nil,gate.mayStart,AVCaptureDevice.authorizationStatus(for:.video) == .authorized else{return}
        resetRecoveryPending=false
        // Only the OS-advertised capability, not an assumed iPad entitlement.
        // The user has deliberately opened this camera sheet. Backgrounding
        // still stops the session and no hidden capture occurs.
        if session.isMultitaskingCameraAccessSupported{session.isMultitaskingCameraAccessEnabled=true}
        session.startRunning()
    }
    func retry(){
        queue.async{[weak self] in
            guard let self,self.input != nil,self.gate.mayRetry else{return}
            self.configuration &+= 1
            if self.session.isRunning{self.session.stopRunning()}
            self.runtimeFailure=nil;self.automaticResetUsed=false;self.resetRecoveryPending=false
            self.startIfAllowed();self.publishReady()
        }
    }
    private func currentSizes()->[CameraPhotoSize]{
        let advertised=input?.device.activeFormat.supportedMaxPhotoDimensions.map{CameraPhotoSize(width:$0.width,height:$0.height)} ?? []
        let max=output.maxPhotoDimensions
        return CameraPhotoSize.allowed(advertised,output:CameraPhotoSize(width:max.width,height:max.height))
    }
    private func currentExposure(_ device:AVCaptureDevice)->CameraExposureRange?{
        guard device.isExposureModeSupported(.continuousAutoExposure) || device.isExposureModeSupported(.autoExpose) else{return nil}
        return CameraExposureRange(minimum:device.minExposureTargetBias,maximum:device.maxExposureTargetBias,current:device.exposureTargetBias)
    }

    private static func label(_ device:AVCaptureDevice)->String{
        if device.position == .front{
            if device.deviceType == .builtInUltraWideCamera{return "前置超广角"}
            if device.deviceType == .builtInTrueDepthCamera{return "前置原深感"}
            return "前置"
        }
        switch device.deviceType{
        case .builtInUltraWideCamera:return "超广角"
        case .builtInTelephotoCamera:return "长焦"
        default:return "主摄"
        }
    }
    private var bayerFormat:OSType?{
        output.availableRawPhotoPixelFormatTypes.first(where:{AVCapturePhotoOutput.isBayerRAWPixelFormat($0)})
    }
    private var proRAWFormat:OSType?{
        guard output.isAppleProRAWEnabled else{return nil}
        return output.availableRawPhotoPixelFormatTypes.first(where:{AVCapturePhotoOutput.isAppleProRAWPixelFormat($0)})
    }
    private func publishReady(_ message:String?=nil){
        let camera=input?.device
        let availability=gate
        let running=availability.operable
        let supported=running && bayerFormat != nil
        if running,let camera,!output.isAppleProRAWEnabled{
            bayerSupportedByLens[camera.uniqueID]=supported
        }
        let selectableBayer=running && (supported || (camera.flatMap{bayerSupportedByLens[$0.uniqueID]} ?? false))
        let proSupported=running && output.isAppleProRAWSupported
        let chosen:CameraSource
        if !running{chosen=activeCaptureSource}
        else{
            switch preferredSource {
            case .appleProRAW:chosen=proRAWFormat != nil ? .appleProRAW:(supported ? .bayerRAW:.jpeg)
            case .bayerRAW:chosen=supported ? .bayerRAW:.jpeg
            case .jpeg:chosen = .jpeg
            }
        }
        let explicitlyConfirmed = preferredSource==chosen
        let revision=configuration
        let description:String
        switch chosen{
        case .bayerRAW:description="原生 Bayer RAW · DNG"
        case .appleProRAW:description="Apple ProRAW · 计算摄影线性 DNG"
        case .jpeg:description=supported ? "系统 JPEG":"系统 JPEG · 此镜头无 Bayer RAW"
        }
        if running{
            if activeCaptureSource != chosen{preferredMaximum=nil}
            activeCaptureSource=chosen
        }
        let available=devices.map{CameraLens(id:$0.uniqueID,title:Self.label($0))}
        let sizes=running ? currentSizes():[]
        if let preferredMaximum,!sizes.contains(preferredMaximum),running{self.preferredMaximum=nil}
        let requested=preferredMaximum
        let exposure=running ? camera.flatMap{currentExposure($0)}:nil
        let displayStatus:String
        if !wanted{displayStatus="相机已暂停"}
        else if availability.interrupted{displayStatus=interruptionMessage ?? "系统已暂时中断相机"}
        else if let runtimeFailure{displayStatus=runtimeFailure}
        else if let message{displayStatus=message}
        else if let pendingSource,pendingID != nil{displayStatus="正在拍摄 \(pendingSource.title)"}
        else if exposureToken != nil{displayStatus="正在调整拍摄测光补偿"}
        else{displayStatus=running ? (explicitlyConfirmed ? description:"所选 RAW 不可用 · 请手动确认照片格式"):"相机未能启动"}
        DispatchQueue.main.async{[weak self] in
            guard let self else{return}
            self.ready=running;self.canCapture=running && explicitlyConfirmed;self.configurationRevision=revision;self.rawAvailable=selectableBayer;self.proRAWAvailable=proSupported;self.source=chosen
            self.lenses=available;self.activeLens=camera?.uniqueID ?? ""
            self.previewDevice=camera;self.photoSizes=sizes;self.requestedMaximum=requested;self.exposure=exposure
            self.canRetry=availability.mayRetry && camera != nil;self.status=displayStatus
        }
    }
    func start(){
        queue.async{[weak self] in
            guard let self else{return}
            self.wanted=true;self.activationGeneration += 1;self.configuration &+= 1
            let generation=self.activationGeneration
            self.runtimeFailure=nil;self.automaticResetUsed=false;self.resetRecoveryPending=false
            AVCaptureDevice.requestAccess(for:.video){[weak self] allowed in
                guard let self else{return}
                self.queue.async{
                    guard self.wanted,self.activationGeneration==generation else{return}
                    guard allowed else{self.publishReady("未授权相机");return}
                    if self.pendingID != nil{return}
                    if self.input != nil{
                        self.startIfAllowed()
                        self.publishReady();return
                    }
                    let found=AVCaptureDevice.DiscoverySession(deviceTypes:[.builtInWideAngleCamera,.builtInUltraWideCamera,.builtInTelephotoCamera,.builtInTrueDepthCamera],mediaType:.video,position:.unspecified).devices
                    self.devices=found.filter{!$0.isVirtualDevice}.sorted{
                        func rank(_ d:AVCaptureDevice)->Int{
                            if d.position == .front{return 3}
                            if d.deviceType == .builtInUltraWideCamera{return 0}
                            if d.deviceType == .builtInTelephotoCamera{return 2}
                            return 1
                        }
                        return rank($0)<rank($1)
                    }
                    guard let first=self.devices.first(where:{$0.position == .back && $0.deviceType == .builtInWideAngleCamera}) ?? self.devices.first
                    else{self.publishReady("当前设备没有可用的物理相机");return}
                    self.configure(first)
                }
            }
        }
    }
    /// Rebuild input and photo output together. Photo capabilities are
    /// properties of this physical graph, not of the previous lens's output.
    /// Like the upstream's stopped-session configuration, never switch a
    /// running shutter's graph. Keep the existing previous graph on failure.
    private func configure(_ device:AVCaptureDevice){
        guard wanted,pendingID==nil,exposureToken==nil else{return}
        configuration &+= 1
        let replacement:AVCaptureDeviceInput
        do{replacement=try AVCaptureDeviceInput(device:device)}
        catch{publishReady(error.localizedDescription);return}
        if session.isRunning{session.stopRunning()}
        let previous=input,oldOutput=output
        let hadOutput=session.outputs.contains(where:{$0 === oldOutput})
        let previousPro=oldOutput.isAppleProRAWEnabled
        let next=AVCapturePhotoOutput()
        session.beginConfiguration()
        if previousPro{oldOutput.isAppleProRAWEnabled=false}
        if hadOutput{session.removeOutput(oldOutput)}
        if let previous{session.removeInput(previous)}
        var installed=false
        if session.canAddInput(replacement){
            session.addInput(replacement)
            if session.canSetSessionPreset(.photo){session.sessionPreset = .photo}
            if session.canAddOutput(next){
                session.addOutput(next);input=replacement;output=next;installed=true
                next.maxPhotoQualityPrioritization = .quality
            }else{session.removeInput(replacement)}
        }
        if !installed{
            // Roll back both real graph objects, not just the UI selection.
            input=nil;output=oldOutput
            if let previous,session.canAddInput(previous){
                session.addInput(previous)
                if !hadOutput || session.canAddOutput(oldOutput){
                    if hadOutput{session.addOutput(oldOutput)}
                    input=previous
                }else{session.removeInput(previous)}
            }
            session.commitConfiguration()
            if input != nil,previousPro,oldOutput.isAppleProRAWSupported{oldOutput.isAppleProRAWEnabled=true}
            startIfAllowed()
            publishReady("无法切换到该物理镜头，已保留可用相机")
            return
        }
        preferredMaximum=nil
        session.commitConfiguration()
        // Re-read the active format after this new graph commits. A
        // requested maximum does not imply actual sensor resolution.
        if let maxSize=device.activeFormat.supportedMaxPhotoDimensions.max(by:{
            Int64($0.width)*Int64($0.height)<Int64($1.width)*Int64($1.height)
        }){output.maxPhotoDimensions=maxSize}
        bayerSupportedByLens[device.uniqueID]=bayerFormat != nil
        if preferredSource == .appleProRAW && output.isAppleProRAWSupported {output.isAppleProRAWEnabled=true}
        startIfAllowed()
        if preferredSource == .appleProRAW && proRAWFormat==nil{
            publishReady("此镜头没有可用 ProRAW，须手动确认其他格式")
        }else{publishReady()}
    }
    func selectLens(_ id:String){
        queue.async{[weak self] in
            guard let self,self.gate.operable,id != self.input?.device.uniqueID,
                  let device=self.devices.first(where:{$0.uniqueID==id}) else{return}
            DispatchQueue.main.async{self.ready=false;self.status="正在切换物理镜头"}
            self.configure(device)
        }
    }
    func selectSource(_ source:CameraSource){
        queue.async{[weak self] in
            guard let self,self.gate.operable,self.input != nil else{return}
            if source == .appleProRAW && !self.output.isAppleProRAWSupported{
                self.publishReady("当前设备/镜头未提供 Apple ProRAW");return
            }
            // Apple documents setting this before startRunning; never switch
            // format during an in-flight shutter or pretend unsupported RAW.
            self.configuration &+= 1
            let wantsPro=source == .appleProRAW
            if self.output.isAppleProRAWEnabled != wantsPro{
                DispatchQueue.main.async{self.ready=false;self.status="正在配置原始照片管线"}
                if self.session.isRunning{self.session.stopRunning()}
                self.session.beginConfiguration()
                self.output.isAppleProRAWEnabled=wantsPro
                self.session.commitConfiguration()
                self.startIfAllowed()
            }
            if self.preferredSource != source{self.preferredMaximum=nil}
            self.preferredSource=source
            if wantsPro && self.proRAWFormat==nil{
                self.publishReady("设备未公布 ProRAW 像素格式；请确认当前可用格式")
            }else if source == .bayerRAW && self.bayerFormat==nil{
                self.publishReady("当前镜头未公布 Bayer RAW；请确认 JPEG")
            }else{self.publishReady()}
        }
    }
    func selectMaximum(_ size:CameraPhotoSize?,lens:String,source:CameraSource){
        queue.async{[weak self] in
            guard let self,self.gate.operable,
                  self.input?.device.uniqueID==lens,self.activeCaptureSource==source else{return}
            guard size.map({self.currentSizes().contains($0)}) ?? true else{
                self.publishReady("此镜头当前不再公布该照片规格，请重新选择");return
            }
            if self.preferredMaximum != size{self.configuration &+= 1}
            self.preferredMaximum=size;self.publishReady()
        }
    }
    /// Only an actual AE target API; this changes neither film exposure nor
    /// the RAW decoder. Ignore stale lens controls and serialize with capture.
    func setExposure(_ value:Float,lens:String){
        queue.async{[weak self] in
            guard let self,self.gate.operable,
                  let device=self.input?.device,device.uniqueID==lens,
                  let range=self.currentExposure(device),let target=range.clamped(value) else{return}
            do{
                try device.lockForConfiguration();defer{device.unlockForConfiguration()}
                // Revive ordinary AE after a one-shot tap meter. Keep its
                // metering point; never pretend to be a manual ISO/shutter.
                if device.isExposureModeSupported(.continuousAutoExposure){device.exposureMode = .continuousAutoExposure}
                else if device.isExposureModeSupported(.autoExpose){device.exposureMode = .autoExpose}
                else{return}
                self.configuration &+= 1
                let token=UUID();self.exposureToken=token
                DispatchQueue.main.async{self.ready=false;self.status="正在调整拍摄测光补偿"}
                device.setExposureTargetBias(target){[weak self] _ in
                    self?.queue.async{[weak self] in
                        guard let self,self.exposureToken==token,self.input?.device.uniqueID==lens else{return}
                        self.exposureToken=nil
                        if self.wanted{self.startIfAllowed();self.publishReady()}
                    }
                }
                // A stopped camera may not complete its exposure callback.
                // Release only this request's gate and show the reported
                // current target, explicitly without a settled-frame claim.
                self.queue.asyncAfter(deadline:.now()+2){[weak self] in
                    guard let self,self.exposureToken==token else{return}
                    self.exposureToken=nil
                    if self.wanted{self.startIfAllowed();self.publishReady("测光调整尚未获帧回执 · 已显示系统目标值")}
                }
            }catch{self.publishReady("无法设置拍摄测光补偿")}
        }
    }
    func focus(at point:CGPoint,lens:String){
        guard point.x.isFinite,point.y.isFinite,(0...1).contains(point.x),(0...1).contains(point.y)else{return}
        queue.async{[weak self] in
            guard let self,self.gate.operable,let device=self.input?.device,device.uniqueID==lens else{return}
            do{
                try device.lockForConfiguration();defer{device.unlockForConfiguration()}
                if device.isFocusPointOfInterestSupported,device.isFocusModeSupported(.autoFocus){
                    device.focusPointOfInterest=point;device.focusMode = .autoFocus
                }
                if device.isExposurePointOfInterestSupported,device.isExposureModeSupported(.autoExpose){
                    device.exposurePointOfInterest=point;device.exposureMode = .autoExpose
                }
                self.configuration &+= 1;self.publishReady()
            }catch{self.publishReady("无法设置对焦 / 测光点")}
        }
    }
    func stop(){
        queue.async{[weak self] in
            guard let self else{return}
            self.wanted=false;self.activationGeneration += 1;self.configuration &+= 1;self.exposureToken=nil;self.resetRecoveryPending=false
            if self.session.isRunning || self.session.isInterrupted{self.session.stopRunning()}
            self.publishReady()
        }
    }
    /// Called on the UI lane with the actual latest preview coordinator
    /// angle. Snapshot all published visible choices before entering queue.
    func capture(angle:Double,lens:String,develop:CameraDevelopIntent){
        guard canCapture,lens==activeLens else{return}
        let intent=CameraShutterIntent(generation:configurationRevision,lensID:lens,source:source.rawValue,
            maximum:requestedMaximum,exposure:exposure?.current,angle:angle,develop:develop)
        queue.async{[weak self] in
            guard let self else{return}
            guard self.gate.operable else{self.publishReady();return}
            guard self.preferredSource==self.activeCaptureSource,
                intent.matches(generation:self.configuration,lensID:self.input?.device.uniqueID,source:self.activeCaptureSource.rawValue,
                    maximum:self.preferredMaximum,exposure:self.input.flatMap{self.currentExposure($0.device)}?.current)else{
                self.publishReady("拍摄前镜头、格式或测光状态已改变，请确认后重拍");return
            }
            let settings:AVCapturePhotoSettings
            let source:CameraSource
            if self.activeCaptureSource.isRaw{
                let requested=self.activeCaptureSource
                let raw:OSType?=requested == .appleProRAW ? self.proRAWFormat:self.bayerFormat
                guard let raw else{
                    // No invisible downgrade inside a shutter.
                    self.publishReady("所选 RAW 格式已失效，请确认当前格式后重拍");return
                }
                settings=AVCapturePhotoSettings(rawPixelFormatType:raw);source=requested
            }else{
                guard self.output.availablePhotoCodecTypes.contains(.jpeg) else{
                    self.publishReady("当前镜头没有 JPEG 编码能力");return
                }
                settings=AVCapturePhotoSettings(format:[AVVideoCodecKey:AVVideoCodecType.jpeg]);source = .jpeg
                settings.photoQualityPrioritization = .quality
            }
            // Preserve the previous default (RAW system default, JPEG largest
            // legal request). Explicit dimensions must still be advertised
            // by the active format and fit the actual output maximum at shutter.
            let sizes=self.currentSizes()
            if let explicit=self.preferredMaximum,!sizes.contains(explicit){
                self.preferredMaximum=nil;self.publishReady("所选照片规格已失效，请确认后重拍");return
            }
            let maximum=self.preferredMaximum ?? (source == .jpeg ? sizes.last:nil)
            if let maximum{
                settings.maxPhotoDimensions=CMVideoDimensions(width:maximum.width,height:maximum.height)
                // Apple ProRAW supports quality prioritization for a high
                // resolution request. Do not change implicit/default Bayer
                // or ProRAW behavior; only this explicit ProRAW selection.
                if source == .appleProRAW,self.preferredMaximum != nil,
                   self.output.maxPhotoQualityPrioritization == .quality{settings.photoQualityPrioritization = .quality}
            }
            // The system may interrupt while building settings. Recheck the
            // same live gate immediately before committing a shutter; the
            // delegate still preserves any actual bytes from a later race.
            guard self.gate.operable else{self.publishReady();return}
            guard let connection=self.output.connection(with:.video),connection.isActive,
                let angle=intent.rotationCandidates.first(where:{connection.isVideoRotationAngleSupported(CGFloat($0))})else{
                self.publishReady("此相机不支持本次拍摄方向，请重新构图");return
            }
            connection.videoRotationAngle=CGFloat(angle)
            self.pendingMaximum=maximum
            self.pendingExposureTarget=intent.exposure
            self.pendingRotation=CameraShutterIntent.normalAngle(Double(connection.videoRotationAngle))
            self.pendingDevelop=intent.develop
            self.pendingID=settings.uniqueID;self.pendingSource=source
            self.pendingFile=nil;self.pendingError=nil
            DispatchQueue.main.async{self.ready=false;self.canCapture=false;self.status="正在拍摄 \(source.title)"}
            self.output.capturePhoto(with:settings,delegate:self)
        }
    }
    func photoOutput(_ output:AVCapturePhotoOutput,didFinishProcessingPhoto photo:AVCapturePhoto,error:Error?){
        let id=photo.resolvedSettings.uniqueID
        let actualRaw=photo.isRawPhoto
        let dimensions=actualRaw ? photo.resolvedSettings.rawPhotoDimensions:photo.resolvedSettings.photoDimensions
        let resolved=CameraPhotoSize.validValue(CameraPhotoSize(width:dimensions.width,height:dimensions.height))
        let data=error==nil ? photo.fileDataRepresentation():nil
        // The delivered file has its own lifetime independent of the
        // SwiftUI camera sheet. Retain the controller through this queued
        // write; a late callback must not discard actual bytes because the
        // user navigated back or the camera is no longer wanted.
        queue.async{[self] in
            guard self.pendingID==id,let source=self.pendingSource,self.pendingFile==nil else{return}
            guard let data else{
                self.pendingError=error?.localizedDescription ?? "相机没有返回可保全的原片";return
            }
            do{
                let evidence=CameraCaptureEvidence(requestedMaximum:self.pendingMaximum,resolved:resolved,exposureTarget:self.pendingExposureTarget,rotationDegrees:self.pendingRotation)
                self.pendingFile=try CameraOriginalStore.archive(data,requested:source,providerRaw:actualRaw,capture:evidence,develop:self.pendingDevelop)
            }catch{self.pendingError=error.localizedDescription+" 已写入的原始文件仍可从原片档案恢复。"}
        }
    }
    func photoOutput(_ output:AVCapturePhotoOutput,didFinishCaptureFor resolvedSettings:AVCaptureResolvedPhotoSettings,error:Error?){
        let id=resolvedSettings.uniqueID
        queue.async{[self] in
            guard self.pendingID==id else{return}
            let file=self.pendingFile
            let failure=self.pendingError ?? error?.localizedDescription
            self.pendingID=nil;self.pendingSource=nil;self.pendingFile=nil;self.pendingError=nil;self.pendingMaximum=nil;self.pendingExposureTarget=nil;self.pendingRotation=nil;self.pendingDevelop=nil
            guard self.wanted else{return} // originals still retained if dismissed mid-shutter
            self.startIfAllowed()
            if let file{
                guard file.canOpen else{
                    self.publishReady("设备返回未识别的容器；原始字节已保存在原片档案，不会伪装成 RAW。")
                    return
                }
                guard file.autoOpenMatchesShutter else{
                    self.publishReady((file.receipt?.note ?? "实际返回格式和请求不符")+" 已保留私有原片，请显式从原片档案打开。")
                    return
                }
                self.publishReady(file.receipt?.note ?? "原片已保全 · 正在打开暗房")
                DispatchQueue.main.async{[weak self] in self?.onPhoto?(file)}
            }else{
                self.publishReady(failure ?? "未得到原片")
            }
        }
    }
}

private final class CameraPreviewUIView:UIView{
    override class var layerClass:AnyClass{AVCaptureVideoPreviewLayer.self}
    var preview:AVCaptureVideoPreviewLayer{layer as! AVCaptureVideoPreviewLayer}
    var focus:((CGPoint,String)->Void)?
    var captureOrientation:((String,Double)->Void)?
    private var deviceID:String?
    private var rotation:AVCaptureDevice.RotationCoordinator?
    private var observation:NSKeyValueObservation?
    private var captureObservation:NSKeyValueObservation?
    private var lastCaptureAngle:Double?
    private let reticle=CAShapeLayer()
    private var reticleGeneration=0
    func setup(){
        preview.videoGravity = .resizeAspectFill
        layer.addSublayer(reticle);reticle.fillColor=UIColor.clear.cgColor
        reticle.strokeColor=UIColor.systemYellow.cgColor;reticle.lineWidth=1.5;reticle.opacity=0
        addGestureRecognizer(UITapGestureRecognizer(target:self,action:#selector(tap(_:))))
    }
    func useDevice(_ device:AVCaptureDevice?){
        guard deviceID != device?.uniqueID else{return}
        observation=nil;captureObservation=nil;lastCaptureAngle=nil;rotation=nil;deviceID=device?.uniqueID
        guard let device else{return}
        let coordinator=AVCaptureDevice.RotationCoordinator(device:device,previewLayer:preview)
        rotation=coordinator
        observation=coordinator.observe(\.videoRotationAngleForHorizonLevelPreview,options:[.initial,.new]){[weak self] _,_ in
            DispatchQueue.main.async{self?.applyRotation()}
        }
        captureObservation=coordinator.observe(\.videoRotationAngleForHorizonLevelCapture,options:[.initial,.new]){[weak self] _,_ in
            DispatchQueue.main.async{self?.publishCaptureAngle()}
        }
    }
    private func publishCaptureAngle(){
        guard let rotation,let id=deviceID,
            let angle=CameraShutterIntent.normalAngle(Double(rotation.videoRotationAngleForHorizonLevelCapture)),
            angle != lastCaptureAngle else{return}
        lastCaptureAngle=angle;captureOrientation?(id,angle)
    }
    override func layoutSubviews(){super.layoutSubviews();applyRotation();publishCaptureAngle()}
    private func applyRotation(){
        guard let angle=rotation?.videoRotationAngleForHorizonLevelPreview,
              let c=preview.connection,c.isVideoRotationAngleSupported(angle) else{return}
        c.videoRotationAngle=angle
    }
    @objc private func tap(_ recognizer:UITapGestureRecognizer){
        let point=recognizer.location(in:self)
        guard let id=deviceID else{return}
        focus?(preview.captureDevicePointConverted(fromLayerPoint:point),id)
        reticle.removeAllAnimations()
        reticleGeneration+=1
        let generation=reticleGeneration
        CATransaction.begin();CATransaction.setDisableActions(true)
        reticle.frame=bounds
        reticle.path=UIBezierPath(roundedRect:CGRect(x:point.x-28,y:point.y-28,width:56,height:56),cornerRadius:6).cgPath
        reticle.opacity=0
        CATransaction.commit()
        if UIAccessibility.isReduceMotionEnabled{
            CATransaction.begin();CATransaction.setDisableActions(true);reticle.opacity=1;CATransaction.commit()
            DispatchQueue.main.asyncAfter(deadline:.now()+0.8){[weak self] in
                guard let self,self.reticleGeneration==generation else{return}
                CATransaction.begin();CATransaction.setDisableActions(true);self.reticle.opacity=0;CATransaction.commit()
            }
        }else{
            let fade=CABasicAnimation(keyPath:"opacity");fade.fromValue=1;fade.toValue=0;fade.duration=0.85
            reticle.add(fade,forKey:"focus-fade")
        }
    }
}
private struct NativeFinder:UIViewRepresentable{
    let session:AVCaptureSession
    let device:AVCaptureDevice?
    let focus:(CGPoint,String)->Void
    let captureOrientation:(String,Double)->Void
    func makeUIView(context:Context)->CameraPreviewUIView{
        let view=CameraPreviewUIView();view.setup()
        view.preview.session=session;view.focus=focus;view.captureOrientation=captureOrientation;view.useDevice(device);return view
    }
    func updateUIView(_ view:CameraPreviewUIView,context:Context){view.focus=focus;view.captureOrientation=captureOrientation;view.useDevice(device)}
}

struct NativeCamera:View{
    @StateObject private var controller=CameraController()
    @Environment(\.dismiss) private var dismiss
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.dynamicTypeSize) private var dynamicType
    @AppStorage("argentroom-camera-grid") private var grid=false
    @State private var settings=false
    @State private var shutterLens:String?
    @State private var shutterAngle:Double?
    @State private var develop=CameraDevelopIntent.standard
    @State private var presetWarning=false
    @State private var showDevelop=false
    @AppStorage("argentroom-camera-develop-v1") private var savedDevelop=Data()
    let films:[FilmStock]
    let onCapture:(CameraArchiveEntry)->Void
    private var resolutionControl:some View{
        Menu{
            Button{
                controller.selectMaximum(nil,lens:controller.activeLens,source:controller.source)
            }label:{
                if controller.requestedMaximum==nil{Label("自动原生规格",systemImage:"checkmark")}
                else{Text("自动原生规格")}
            }
            ForEach(controller.photoSizes){size in
                Button{
                    controller.selectMaximum(size,lens:controller.activeLens,source:controller.source)
                }label:{
                    if controller.requestedMaximum==size{Label("上限 \(size.label) · \(size.exact)",systemImage:"checkmark")}
                    else{Text("上限 \(size.label) · \(size.exact)")}
                }
            }
            Text("设备实际回调尺寸可能更小；显影上限独立设置。")
        }label:{
            Label(controller.requestedMaximum.map{"上限 \($0.label)"} ?? "原片规格",systemImage:"viewfinder")
                .font(.caption.weight(.medium)).padding(.horizontal,12).frame(minHeight:44)
                .background(.ultraThinMaterial,in:Capsule())
        }.disabled(!controller.ready || controller.photoSizes.isEmpty).accessibilityLabel("选择原片分辨率")
            .accessibilityValue(controller.requestedMaximum?.exact ?? "自动")
    }
    @ViewBuilder private var exposureControl:some View{
        if let ev=controller.exposure{
            HStack(spacing:0){
                Button{if let target=ev.step(-1){controller.setExposure(target,lens:controller.activeLens)}}label:{
                    Image(systemName:"minus").frame(width:44,height:44)
                }.disabled(!controller.ready || !ev.canDecrease).accessibilityLabel("减少拍摄测光补偿")
                Button{controller.setExposure(0,lens:controller.activeLens)}label:{
                    VStack(spacing:1){
                        Text(CameraExposureRange.label(ev.current)).font(.caption.monospacedDigit().weight(.semibold))
                        Text("拍摄测光").font(.caption2).foregroundStyle(.secondary)
                    }.frame(minWidth:78,minHeight:44)
                }.disabled(!controller.ready).accessibilityLabel("重置拍摄测光补偿").accessibilityValue(CameraExposureRange.label(ev.current))
                Button{if let target=ev.step(1){controller.setExposure(target,lens:controller.activeLens)}}label:{
                    Image(systemName:"plus").frame(width:44,height:44)
                }.disabled(!controller.ready || !ev.canIncrease).accessibilityLabel("增加拍摄测光补偿")
            }.buttonStyle(.plain).background(.ultraThinMaterial,in:Capsule())
        }
    }
    private var closeControl:some View{
        Button{dismiss()}label:{Image(systemName:"xmark").frame(width:44,height:44)}
            .background(.ultraThinMaterial,in:Circle()).accessibilityLabel("关闭相机")
    }
    private var cameraStatus:some View{
        VStack(alignment:.trailing,spacing:3){
            Text(controller.status).font(.caption.monospaced())
            if controller.canRetry{
                Button("重试相机"){controller.retry()}.font(.caption.weight(.semibold))
                    .frame(minHeight:44).accessibilityLabel("重新启动相机会话")
            }
            if let size=controller.requestedMaximum ?? (controller.source == .jpeg ? controller.photoSizes.last:nil){
                Text("请求上限 \(size.exact)").font(.caption2.monospacedDigit()).foregroundStyle(.secondary)
            }else if controller.source.isRaw{
                Text("原生规格 · 实际像素由设备提供").font(.caption2).foregroundStyle(.secondary)
            }
        }.padding(10).background(.ultraThinMaterial,in:RoundedRectangle(cornerRadius:14))
    }
    @ViewBuilder private var lensControl:some View{
        if !controller.lenses.isEmpty{
            ScrollView(.horizontal,showsIndicators:false){
                HStack(spacing:8){
                    ForEach(controller.lenses){lens in
                        Button{controller.selectLens(lens.id)}label:{
                            Text(lens.title).font(.subheadline.weight(.medium)).padding(.horizontal,12).frame(minHeight:44)
                                .background(controller.activeLens==lens.id ? Color.white.opacity(0.19):.clear,in:Capsule())
                        }.buttonStyle(.plain).accessibilityAddTraits(controller.activeLens==lens.id ? .isSelected:[])
                    }
                }.padding(4).background(.ultraThinMaterial,in:Capsule())
            }.fixedSize(horizontal:false,vertical:true).disabled(!controller.ready)
        }
    }
    private var captureSettings:some View{
        // One set of actual controls per finder. Do not instantiate the
        // full nested settings tree twice just to choose an axis.
        VStack(spacing:8){
            resolutionControl
            exposureControl
            developControl
            cameraFooter
        }
    }
    private var developControl:some View{
        Button{showDevelop=true}label:{
            HStack(spacing:9){
                Image(systemName:"camera.filters").font(.subheadline)
                VStack(alignment:.leading,spacing:3){
                    Text(films.first{$0.id==develop.film}?.name ?? develop.film)
                        .font(.subheadline.weight(.semibold)).lineLimit(2)
                    Text("底片 \(develop.exposureLabel)"+(develop.frame.flatMap{FilmFrameFormat(rawValue:$0.format)}.map{" · \($0.title)"} ?? " · 无片边"))
                        .font(.caption.monospacedDigit()).foregroundStyle(.secondary)
                    if presetWarning{Text("旧预设无法恢复 · 点此重新选择").font(.caption2).foregroundStyle(.orange)}
                }.frame(maxWidth:.infinity,alignment:.leading)
                Image(systemName:"chevron.right").font(.caption.weight(.semibold))
            }.padding(.horizontal,12).padding(.vertical,6).frame(minHeight:44)
             .background(.ultraThinMaterial,in:RoundedRectangle(cornerRadius:14))
        }.buttonStyle(.plain).disabled(!controller.ready).accessibilityLabel("拍摄显影预设")
         .accessibilityValue((films.first{$0.id==develop.film}?.name ?? develop.film)+"，底片 "+develop.exposureLabel)
         .accessibilityIdentifier("camera-develop-preset")
    }
    private var formatControl:some View{
        ScrollView(.horizontal,showsIndicators:false){
            HStack(spacing:4){
                ForEach(CameraSource.allCases){source in
                    Button{controller.selectSource(source)}label:{
                        Text(source.title).font(.caption.monospaced().weight(.medium)).padding(.horizontal,10)
                            .frame(minHeight:44)
                            .background(controller.source==source ? .white.opacity(0.18):.clear,in:Capsule())
                    }.buttonStyle(.plain).disabled(!controller.ready || (source == .bayerRAW && !controller.rawAvailable) || (source == .appleProRAW && !controller.proRAWAvailable))
                        .accessibilityAddTraits(controller.source==source ? .isSelected:[])
                }
            }.padding(3).background(.ultraThinMaterial,in:Capsule())
        }.fixedSize(horizontal:false,vertical:true)
    }
    private var shutter:some View{
        Button{
            if let lens=shutterLens,let angle=shutterAngle,lens==controller.activeLens{
                controller.capture(angle:angle,lens:lens,develop:develop)
            }
        }label:{
            ZStack{
                Circle().stroke(.white,lineWidth:2).frame(width:76,height:76)
                Circle().fill(.white).frame(width:64,height:64)
            }
        }.disabled(!controller.canCapture || shutterLens != controller.activeLens || shutterAngle == nil).accessibilityLabel("拍摄照片")
    }
    private var cameraFooter:some View{
        Text("拍摄后，原片会存入“文件”中的 Argentroom Originals。底片曝光只影响显影。")
            .font(.caption2).multilineTextAlignment(.center).padding(8)
            .background(.ultraThinMaterial,in:RoundedRectangle(cornerRadius:12))
    }
    private var finderTools:some View{
        HStack(spacing:8){
            closeControl
            Spacer(minLength:0)
            Button{grid.toggle()}label:{
                Image(systemName:"grid").frame(width:44,height:44)
                    .foregroundStyle(grid ? Color.yellow:Color.white)
            }.background(.ultraThinMaterial,in:Circle())
                .accessibilityLabel("取景九宫格").accessibilityAddTraits(grid ? .isSelected:[])
                .accessibilityIdentifier("camera-guide")
            Button{settings.toggle()}label:{
                Image(systemName:settings ? "chevron.down":"slider.horizontal.3").frame(width:44,height:44)
            }.background(.ultraThinMaterial,in:Circle())
                .accessibilityLabel(settings ? "收起拍摄设置":"展开拍摄设置")
                .accessibilityIdentifier("camera-settings")
        }.buttonStyle(.plain)
    }
    private var cameraControls:some View{
        VStack(spacing:7){
            // Unconfirmed RAW fallback must be visible and actionable even
            // with the optional camera controls collapsed.
            formatControl
            if settings{captureSettings}
            lensControl
        }.frame(maxWidth:.infinity)
    }
    private var shutterBar:some View{
        VStack(spacing:4){
            shutter
            Text(controller.canCapture ? controller.source.title : controller.status)
                .font(.caption.weight(.semibold)).multilineTextAlignment(.center)
                .lineLimit(2).accessibilityHidden(true)
        }
    }
    var body:some View{
        GeometryReader{geo in
            let layout=StudioCameraLayout.resolve(width:Double(geo.size.width),height:Double(geo.size.height),
                accessibility:dynamicType.isAccessibilitySize)
            ZStack(alignment:.leading){
                Color.black.ignoresSafeArea()
                // One preview view and one session survive a window reflow.
                NativeFinder(session:controller.session,device:controller.previewDevice,focus:{point,lens in controller.focus(at:point,lens:lens)},
                    captureOrientation:{lens,angle in
                        DispatchQueue.main.async{
                            guard controller.activeLens==lens else{return}
                            shutterLens=lens;shutterAngle=angle
                        }
                    })
                    .frame(width:layout.side ? max(1,geo.size.width-CGFloat(layout.panelWidth)) : geo.size.width,
                           height:geo.size.height)
                    .clipped()
                    .overlay{if grid{CameraFinderGuide()}}
                    .accessibilityElement(children:.ignore)
                    .accessibilityLabel("相机取景器")
                    .accessibilityHint("双击请求中央对焦和测光")
                    .accessibilityAction{
                        if controller.ready{controller.focus(at:CGPoint(x:0.5,y:0.5),lens:controller.activeLens)}
                    }
                    .frame(maxWidth:.infinity,alignment:.leading)
                if layout.side{
                    HStack(spacing:0){
                        Spacer(minLength:0)
                        VStack(spacing:6){
                            finderTools
                            ScrollView{
                                VStack(spacing:9){cameraStatus;cameraControls}
                            }.accessibilityIdentifier("native-camera-settings-scroll")
                            shutter
                        }.padding(9).frame(width:CGFloat(layout.panelWidth)).frame(maxHeight:.infinity)
                         .background(.black.opacity(0.88))
                    }
                }else{
                    VStack(spacing:8){
                        finderTools
                        Spacer(minLength:0)
                        ScrollView{
                            VStack(spacing:8){
                                if settings || !controller.canCapture{cameraStatus}
                                cameraControls
                            }
                        }.scrollBounceBehavior(.basedOnSize)
                            .frame(maxHeight:min(geo.size.height*0.54,
                                settings || !controller.canCapture || dynamicType.isAccessibilitySize ? 370:118))
                            .accessibilityIdentifier("native-camera-settings-scroll")
                        shutterBar
                    }.padding(.horizontal,14).padding(.vertical,6)
                }
            }.foregroundStyle(.white)
        }
        .sheet(isPresented:$showDevelop){
            CameraDevelopSheet(films:films,initial:develop,unresolvedPreference:presetWarning){value in
                if let bytes=value.preferenceBytes(){
                    develop=value;savedDevelop=bytes;presetWarning=false
                }
                showDevelop=false
            }.presentationDetents([.large]).presentationDragIndicator(.visible)
        }
        .onAppear{
            if !savedDevelop.isEmpty{
                if let saved=CameraDevelopIntent.restoredPreference(savedDevelop,availableFilms:Set(films.map(\.id))){
                    develop=saved;presetWarning=false
                }else{develop = .standard;presetWarning=true}
            }
            controller.onPhoto={entry in onCapture(entry);dismiss()}
            controller.start()
        }
        .onChange(of:scenePhase){_,phase in
            if phase == .background{controller.stop()}
            else if phase == .active{controller.start()}
        }
        .onDisappear{controller.onPhoto=nil;controller.stop()}
    }
}

/// A framing aid only. It is never baked into the archived bytes.
private struct CameraFinderGuide:View {
    var body:some View{
        Canvas{context,size in
            var lines=Path()
            for step in 1...2{
                let x=size.width*CGFloat(step)/3,y=size.height*CGFloat(step)/3
                lines.move(to:CGPoint(x:x,y:0));lines.addLine(to:CGPoint(x:x,y:size.height))
                lines.move(to:CGPoint(x:0,y:y));lines.addLine(to:CGPoint(x:size.width,y:y))
            }
            context.stroke(lines,with:.color(.white.opacity(0.55)),lineWidth:0.75)
        }.allowsHitTesting(false).accessibilityHidden(true)
    }
}

/// A native modal with an explicit apply/cancel boundary. The draft can be
/// edited or searched while the current photograph and sensor AE stay intact.
struct CameraDevelopSheet:View{
    @Environment(\.dismiss) private var dismiss
    let films:[FilmStock]
    @State private var draft:CameraDevelopIntent
    let unresolvedPreference:Bool
    let apply:(CameraDevelopIntent)->Void
    init(films:[FilmStock],initial:CameraDevelopIntent,unresolvedPreference:Bool=false,apply:@escaping(CameraDevelopIntent)->Void){
        self.films=films;self._draft=State(initialValue:initial);self.unresolvedPreference=unresolvedPreference;self.apply=apply
    }
    private var selectedName:String{films.first{$0.id==draft.film}?.name ?? draft.film}
    var body:some View{
        NavigationStack{
            Form{
                Section{
                    if unresolvedPreference{Label("原预设不可用 · 请重新选择",systemImage:"exclamationmark.triangle").foregroundStyle(.orange)}
                    NavigationLink{
                        CameraDevelopFilmList(films:films,selected:$draft.film)
                    }label:{
                        VStack(alignment:.leading,spacing:4){
                            Text("胶片").font(.caption).foregroundStyle(.secondary)
                            Text(selectedName).font(.headline)
                        }
                    }.accessibilityLabel("胶片").accessibilityValue(selectedName).accessibilityIdentifier("camera-preset-film")
                    HStack{
                        Text("底片曝光");Spacer()
                        Button{draft.filmEV=0}label:{Text(draft.exposureLabel).monospacedDigit()}
                            .buttonStyle(.borderless).accessibilityLabel("重置底片曝光")
                            .accessibilityValue(draft.exposureLabel)
                    }
                    Slider(value:$draft.filmEV,in:-4...4,step:0.1)
                        .accessibilityLabel("显影底片曝光").accessibilityIdentifier("camera-preset-film-ev")
                }header:{Text("显影预设")}footer:{
                    Text("底片曝光是在胶片显影中应用的创意调整，不是相机的拍摄测光。取景器仍显示设备的真实预览。")
                }
                Section{
                    Picker("胶片规格",selection:Binding<String?>(
                        get:{draft.frame?.format},
                        set:{id in
                            if let id{var frame=draft.frame ?? CameraFramePreset(format:id);frame.format=id;draft.frame=frame}
                            else{draft.frame=nil}
                        })){
                        Text("无片边").tag(nil as String?)
                        ForEach(FilmFrameFormat.allCases,id:\.self){format in Text(format.title).tag(Optional(format.rawValue))}
                    }.pickerStyle(.menu).accessibilityValue(draft.frame.flatMap{FilmFrameFormat(rawValue:$0.format)}?.title ?? "无片边").accessibilityIdentifier("camera-preset-frame")
                    if draft.frame != nil{
                        VStack(alignment:.leading){
                            HStack{Text("边缘雾化");Spacer(); Text(String(format:"%.1f",draft.frame?.fog ?? 0)).monospacedDigit()}
                            Slider(value:Binding(get:{draft.frame?.fog ?? 0},set:{v in if var frame=draft.frame{frame.fog=v;draft.frame=frame}}),in:0...4,step:0.1)
                                .accessibilityLabel("片边边缘雾化")
                        }
                        VStack(alignment:.leading){
                            HStack{Text("漏光");Spacer();Text(String(format:"%.1f",draft.frame?.leaks ?? 0)).monospacedDigit()}
                            Slider(value:Binding(get:{draft.frame?.leaks ?? 0},set:{v in if var frame=draft.frame{frame.leaks=v;draft.frame=frame}}),in:0...4,step:0.1)
                                .accessibilityLabel("片边漏光")
                        }
                    }
                }header:{Text("片边")}footer:{Text("片边按原片实际方向拟合；原始 RAW/JPEG 不会裁去或写入效果。")}
                Section{
                    Button("恢复默认显影预设"){draft = .standard}
                }footer:{Text("应用后仅影响之后拍摄的照片；每次快门保留当时的预设，之后可重新编辑。")}
            }.navigationTitle("拍摄显影预设").navigationBarTitleDisplayMode(.inline)
             .toolbar{
                 ToolbarItem(placement:.cancellationAction){Button("取消"){dismiss()}}
                 ToolbarItem(placement:.confirmationAction){Button("应用"){apply(draft)}
                     .disabled(!draft.canRestore(availableFilms:Set(films.map(\.id))))
                     .accessibilityIdentifier("camera-preset-apply")}
             }
        }
    }
}
private struct CameraDevelopFilmList:View{
    @Environment(\.dismiss) private var dismiss
    let films:[FilmStock]
    @Binding var selected:String
    @State private var query=""
    @FocusState private var queryFocused:Bool
    private var filtered:[FilmStock]{
        let q=query.trimmingCharacters(in:.whitespacesAndNewlines)
        return films.filter{q.isEmpty || $0.name.localizedCaseInsensitiveContains(q) || $0.id.localizedCaseInsensitiveContains(q)}
    }
    var body:some View{
        VStack(spacing:0){
            // Keep the field in the actual content. UIKit can hide a
            // navigation-bar .searchable field inside an iPad form sheet,
            // even while the first catalog rows are already visible.
            HStack(spacing:8){
                Image(systemName:"magnifyingglass").foregroundStyle(.secondary).accessibilityHidden(true)
                TextField("搜索胶片名称",text:$query)
                    .textFieldStyle(.plain).focused($queryFocused)
                    .submitLabel(.search).onSubmit{queryFocused=false}
                    .accessibilityIdentifier("camera-preset-search")
                if !query.isEmpty{
                    Button{query=""}label:{Image(systemName:"xmark.circle.fill").frame(minWidth:44,minHeight:44)}
                        .buttonStyle(.plain).accessibilityLabel("清空胶片搜索")
                }
            }.padding(.horizontal,14).frame(minHeight:44)
                .background(.thinMaterial,in:RoundedRectangle(cornerRadius:12))
                .padding(.horizontal,16).padding(.vertical,8)
            List(filtered){stock in
            Button{queryFocused=false;selected=stock.id;dismiss()}label:{
                HStack{
                    VStack(alignment:.leading,spacing:3){
                        Text(stock.name).font(.body)
                        Text((stock.iso.map{"ISO \($0) · "} ?? "")+(stock.positive ? "反转片":"负片")+(stock.experimental ? " · 实验":""))
                            .font(.caption).foregroundStyle(.secondary)
                    }
                    Spacer()
                    if selected==stock.id{Image(systemName:"checkmark").foregroundStyle(Color.accentColor)}
                }.frame(minHeight:44).contentShape(Rectangle())
            }.buttonStyle(.plain).accessibilityAddTraits(selected==stock.id ? .isSelected:[])
             .accessibilityIdentifier("camera-preset-stock."+stock.id)
            }.scrollDismissesKeyboard(.interactively)
        }.navigationTitle("选择胶片").navigationBarTitleDisplayMode(.inline)
    }
}

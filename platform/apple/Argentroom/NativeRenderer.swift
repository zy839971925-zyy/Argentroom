// Argentroom — native Apple rendering adapter. GPL-3.0-or-later.
import CoreGraphics
import Foundation
import ImageIO
import UniformTypeIdentifiers
import Darwin
import os

enum StudioError: LocalizedError {
    case missingAssets, invalidImage, native(String), cancelled, photosDenied
    var errorDescription: String? {
        switch self {
        case .missingAssets: return "未找到内置光谱数据。"
        case .invalidImage: return "无法解码这张照片，或尺寸超出当前支持范围。"
        case .native(let message): return "显影失败：\(message)"
        case .cancelled: return "已取消显影。"
        case .photosDenied: return "尚未允许将新照片添加到相册。"
        }
    }
}

/// Immutable after construction. The 16-byte allocation contains a packed
/// 12-byte RGB prefix after conversion. No second full-frame float copy.
final class JPEGLinear: @unchecked Sendable {
    private let storage: UnsafeMutableRawPointer
    let count: Int
    private let ownership=NSLock()
    private var consumed=false
    private var prepared:NativeCreativeWB?
    private var preparedRotation:Int=0
    deinit { free(storage) }
    var available:Bool{
        ownership.lock();defer{ownership.unlock()}
        return !consumed
    }
    // Serialize an explicit disposable write against every borrow. The
    // original reference bytes live separately and are never modified.
    func withRenderBuffer<T>(creative:NativeCreativeWB,disposable:Bool,rotation:Int=0,
        _ body:(UnsafeMutableBufferPointer<Float>,Bool,Int)->T)throws->T{
        ownership.lock();defer{ownership.unlock()}
        guard !consumed else{throw StudioError.invalidImage}
        if let prepared,prepared != creative{
            throw StudioError.native("试片线性输入已使用不同创意白平衡。")
        }
        if preparedRotation != 0 && preparedRotation != rotation{
            throw StudioError.native("试片代理已使用不同原片方向。")
        }
        if disposable && ((rotation != 0 && preparedRotation==0) || (prepared==nil && !creative.neutral)){consumed=true}
        return withExtendedLifetime(self){
            body(UnsafeMutableBufferPointer(start:storage.assumingMemoryBound(to:Float.self),count:count),prepared != nil,preparedRotation)
        }
    }
    // Only on a freshly decoded dedicated contact-sheet source. It will
    // not be put into the ordinary editor's unadjusted proxy cache.
    func prepareCreative(_ wb:NativeCreativeWB,flag:CancellationFlag)throws{
        ownership.lock();defer{ownership.unlock()}
        guard !consumed else{throw StudioError.invalidImage}
        if let prepared{
            guard prepared==wb else{throw StudioError.native("试片白平衡已设定，不能重复施加。")}
            return
        }
        if wb.neutral{return}
        let rc=ar_prepare_linear_romm_creative(storage.assumingMemoryBound(to:Float.self),count,
            Float(wb.temperature),Float(wb.tint),flag.pointer)
        if rc != 0{consumed=true}
        if rc==7{throw CancellationError()}
        guard rc==0 else{throw StudioError.native(String(cString:ar_last_error()))}
        prepared=wb
    }

    func prepareRotation(width:Int,height:Int,rotation:Int,flag:CancellationFlag)throws{
        ownership.lock();defer{ownership.unlock()}
        guard !consumed else{throw StudioError.invalidImage}
        if preparedRotation != 0{
            guard preparedRotation==rotation else{throw StudioError.invalidImage}
            return
        }
        if rotation==0{return}
        let rc=ar_prepare_linear_romm_rotation(storage.assumingMemoryBound(to:Float.self),count,
            Int32(width),Int32(height),Int32(clamping:rotation),flag.pointer)
        if rc != 0{consumed=true}
        if rc==7{throw CancellationError()}
        guard rc==0 else{throw StudioError.native(String(cString:ar_last_error()))}
        preparedRotation=rotation
    }

    fileprivate init(_ cg: CGImage) throws {
        let w = cg.width, h = cg.height
        guard let space = CGColorSpace(name: CGColorSpace.extendedLinearSRGB),
              let buffer = calloc(w*h, 16) else { throw StudioError.invalidImage }
        // Ownership is not published until all throwing work has succeeded.
        // A failed initialization must free the allocation exactly once.
        var committed = false
        defer { if !committed { free(buffer) } }
        let floats = buffer.bindMemory(to: Float.self, capacity: w*h*4)
        // Never retag the thumbnail. Quartz converts its source profile.
        try autoreleasepool {
            let layout = CGBitmapInfo(rawValue: CGImageAlphaInfo.premultipliedLast.rawValue)
                .union(.floatComponents).union(.byteOrder32Little)
            guard let ctx = CGContext(data: buffer, width: w, height: h,
                                      bitsPerComponent: 32, bytesPerRow: w*16,
                                      space: space, bitmapInfo: layout.rawValue) else {
                throw StudioError.native("系统不支持浮点 JPEG 色彩转换。")
            }
            ctx.setRenderingIntent(.relativeColorimetric)
            ctx.setBlendMode(.copy)
            ctx.draw(cg, in: CGRect(x: 0, y: 0, width: CGFloat(w), height: CGFloat(h)))
            ctx.flush()
        }
        try Task.checkCancellation()
        guard ar_pack_linear_romm(floats, w*h*4) == 0 else { throw StudioError.invalidImage }
        // The Quartz context has ended. Only the packed 12-byte RGB prefix
        // remains live; relinquish its unused fourth-component tail. realloc
        // failure keeps the original valid owner (no second allocation).
        storage = realloc(buffer,w*h*12) ?? buffer
        count = w*h*3
        committed = true
    }
}

/// Unique private owner; the URL remains valid through the asynchronous
/// PhotoKit transaction, cancellation or error. Never removes user files.
final class EncodedJPEG:@unchecked Sendable{
    let url:URL
    private let directory:URL
    let width:Int
    let height:Int
    let bytes:Int
    fileprivate init(url:URL,directory:URL,width:Int,height:Int,bytes:Int){
        self.url=url;self.directory=directory;self.width=width;self.height=height;self.bytes=bytes
    }
    func markPhotoLibraryStarted()throws{
        try PrintScratchPool.markPhotoLibraryStarted(directory:directory)
    }
    deinit{try? FileManager.default.removeItem(at:directory)}
}

enum JPEGInput: Sendable {
    case srgb
    case linear(JPEGLinear)
}

/// pixels is always the SDR sRGB reference. Only imported JPEGs have a separate input route.
struct Raster: Sendable {
    let pixels: Data
    let width: Int
    let height: Int
    private(set) var jpegInput: JPEGInput? = nil
    private(set) var isReferenceOnly=false
    var isManagedLinearInput:Bool{jpegInput != nil}
    var renderInputAvailable:Bool{
        guard !isReferenceOnly else{return false}
        if case let .linear(frame)?=jpegInput{return frame.available}
        return true
    }
    var usesBorrowedLinearBuffer:Bool{
        if case .linear(_)?=jpegInput{return true};return false
    }
    /// Retain the exact display pixels, not the wide-gamut ingress buffer.
    /// Explicitly mark this as reference-only, so even a future caller cannot
    /// accidentally submit an already clipped comparison raster for development.
    func referenceOnly()->Raster{
        var result=Raster(pixels:pixels,width:width,height:height)
        result.isReferenceOnly=true;return result
    }
    var image: CGImage? {
        guard width>0,height>0,width<=24_000_000/height,
              pixels.count==width*height*4,
              let provider = CGDataProvider(data: pixels as CFData),
              let cs = CGColorSpace(name: CGColorSpace.sRGB) else { return nil }
        return CGImage(width: width, height: height, bitsPerComponent: 8, bitsPerPixel: 32,
                       bytesPerRow: width * 4, space: cs,
                       bitmapInfo: CGBitmapInfo(rawValue: CGImageAlphaInfo.last.rawValue)
                           .union(.byteOrder32Big),
                       provider: provider, decode: nil, shouldInterpolate: true,
                       intent: .relativeColorimetric)
    }

    static func decode(_ data: Data, pixelCeiling: Int, edgeCeiling: Int,
                       crop:NativeCrop?=nil,preview:Bool=false,includeReference:Bool=true,
                       rotation:Int=0) throws -> Raster {
        guard [0,90,180,270].contains(rotation) else{throw StudioError.invalidImage}
        let manualSwap=rotation==90 || rotation==270
        guard let source = CGImageSourceCreateWithData(data as CFData, nil),
              let props = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
              let w = props[kCGImagePropertyPixelWidth] as? Int,
              let h = props[kCGImagePropertyPixelHeight] as? Int,
              w > 0, h > 0, pixelCeiling > 0, edgeCeiling > 0 else { throw StudioError.invalidImage }
        var ratio = min(1, sqrt(Double(pixelCeiling) / (Double(w) * Double(h))),
                        Double(edgeCeiling) / Double(max(w,h)))
        if let crop{
            let orientation=(props[kCGImagePropertyOrientation] as? Int) ?? 1
            let swapped=(5...8).contains(orientation) != manualSwap
            let cw=swapped ? h:w,ch=swapped ? w:h
            guard let box=crop.rect(width:cw,height:ch) else{throw StudioError.invalidImage}
            let sourceCap=preview ? 12_000_000.0:24_000_000.0
            ratio=min(1,sqrt(Double(pixelCeiling)/(Double(box.width)*Double(box.height))),
                Double(edgeCeiling)/Double(max(box.width,box.height)),
                sqrt(sourceCap/(Double(w)*Double(h))),Double(preview ? 4096:16000)/Double(max(w,h)))
            // Keep one pixel of headroom for the thumbnail's integer sizing.
            if ratio<1{ratio=max(1/Double(max(w,h)),ratio-1/Double(max(w,h)))}
        }
        var maxEdge = max(1, Int((Double(max(w,h)) * ratio).rounded(.down)))
        func thumbnail(_ edge:Int)->CGImage?{
            let settings: [CFString: Any] = [
                kCGImageSourceCreateThumbnailFromImageAlways: true,
                kCGImageSourceCreateThumbnailWithTransform: true,
                kCGImageSourceThumbnailMaxPixelSize: edge,
                kCGImageSourceShouldCacheImmediately: true
            ]
            return CGImageSourceCreateThumbnailAtIndex(source,0,settings as CFDictionary)
        }
        guard var cg=thumbnail(maxEdge)else{throw StudioError.invalidImage}
        if let crop{
            func fits(_ image:CGImage)->Bool{
                guard let rect=crop.rect(width:manualSwap ? image.height:image.width,height:manualSwap ? image.width:image.height)else{return false}
                return rect.width*rect.height<=CGFloat(pixelCeiling)&&max(rect.width,rect.height)<=CGFloat(edgeCeiling)
            }
            // The decoder chooses its own integer size and orientation.
            // Check the actual retained pixels and correct the tiny rounding
            // mismatch, not the input colourspace or physical film recipe.
            for _ in 0..<3 where !fits(cg){
                guard let actual=crop.rect(width:manualSwap ? cg.height:cg.width,height:manualSwap ? cg.width:cg.height),maxEdge>1 else{throw StudioError.invalidImage}
                let adjust=min(1,sqrt(Double(pixelCeiling)/(Double(actual.width)*Double(actual.height))),
                                Double(edgeCeiling)/Double(max(actual.width,actual.height)))
                maxEdge=max(1,min(maxEdge-1,Int(Double(maxEdge)*adjust)-1))
                guard let next=thumbnail(maxEdge)else{throw StudioError.invalidImage}
                cg=next
            }
            guard fits(cg)else{throw StudioError.invalidImage}
        }
        guard let type = CGImageSourceGetType(source), type as String == UTType.jpeg.identifier else {
            return try fromCGImage(cg)
        }
        try Task.checkCancellation()
        guard cg.width > 0, cg.height > 0, cg.width <= 24_000_000 / cg.height,
              let profile = cg.colorSpace else { throw StudioError.invalidImage }
        // Estimate remaining ingress allocations only. ImageIO has already decoded cg.
        let n = cg.width * cg.height
        let isSRGB = profile.name.map { CFEqual($0, CGColorSpace.sRGB) } ?? false
        let needed = UInt64(n * (isSRGB ? 16 : 20))
        #if !targetEnvironment(simulator)
        guard needed <= UInt64(os_proc_available_memory()) / 2 else {
            throw StudioError.native("JPEG 转换内存不足，请选择更小的出片尺寸。")
        }
        #endif
        // Only known sRGB can safely use the byte route. The generic
        // reference bytes ARE the render input in that case. A wide JPEG
        // uses immutable managed linear RGB exclusively; an export/proof
        // may explicitly omit the unused SDR reference, never substituting it.
        if isSRGB {
            var reference=try fromCGImage(cg);reference.jpegInput = .srgb;return reference
        }
        var ingress:Raster
        if includeReference{ingress=try fromCGImage(cg)}
        else{ingress=Raster(pixels:Data(),width:cg.width,height:cg.height)}
        ingress.jpegInput = .linear(try JPEGLinear(cg))
        return ingress
    }

    func turnedReference(_ rotation:Int)throws->Raster{
        if rotation==0{return self}
        var geometry=Recipe();geometry.manualRotation=rotation
        var out=ARImage();defer{ar_image_free(&out)}
        let flag=CancellationFlag()
        try Task.checkCancellation()
        let rc=geometry.withNativeOptions{opts in
            pixels.withUnsafeBytes{bytes in
                ar_reference_rgba(bytes.bindMemory(to:UInt8.self).baseAddress,bytes.count,
                    Int32(width),Int32(height),&opts,flag.pointer,&out)
            }
        }
        guard rc==0 else{throw StudioError.native(String(cString:ar_last_error()))}
        try Task.checkCancellation()
        return try Raster.takeNative(&out)
    }

    static func fromCGImage(_ cg: CGImage) throws -> Raster {
        let w = cg.width, h = cg.height
        guard w > 0, h > 0, Int64(w)*Int64(h) <= 24_000_000,
              let cs = CGColorSpace(name: CGColorSpace.sRGB) else { throw StudioError.invalidImage }
        var bytes = Data(count: w*h*4)
        let ok = bytes.withUnsafeMutableBytes { raw -> Bool in
            let layout = CGBitmapInfo(rawValue: CGImageAlphaInfo.premultipliedLast.rawValue)
                .union(.byteOrder32Big)
            guard let context = CGContext(data: raw.baseAddress, width: w, height: h,
                                          bitsPerComponent: 8, bytesPerRow: w*4, space: cs,
                                          bitmapInfo: layout.rawValue) else { return false }
            context.setFillColor(CGColor(gray: 0, alpha: 1))
            context.fill(CGRect(x: 0, y: 0, width: CGFloat(w),height: CGFloat(h)))
            context.draw(cg, in: CGRect(x: 0, y: 0, width: CGFloat(w),height: CGFloat(h)))
            return true
        }
        guard ok else { throw StudioError.invalidImage }
        return Raster(pixels: bytes, width: w, height: h)
    }

    func jpeg() throws -> Data {
        guard let image else { throw StudioError.invalidImage }
        let out = NSMutableData()
        guard let destination = CGImageDestinationCreateWithData(out, UTType.jpeg.identifier as CFString, 1, nil)
        else { throw StudioError.invalidImage }
        CGImageDestinationAddImage(destination,image,[
            kCGImageDestinationLossyCompressionQuality: 0.96
        ] as CFDictionary)
        guard CGImageDestinationFinalize(destination) else { throw StudioError.invalidImage }
        return out as Data
    }

    /// Use the same system encoder and quality as jpeg(), but write the
    /// compressed image straight to a private file. The entire encoded JPEG
    /// never needs to become a second resident Data allocation.
    func encodePrivateJPEG(pool:PrintScratchPool = .shared) throws -> EncodedJPEG {
        try Task.checkCancellation()
        guard let image else {throw StudioError.invalidImage}
        let (directory,url)=pool.allocate()
        try pool.create(directory)
        var published=false
        defer{if !published{try? FileManager.default.removeItem(at:directory)}}
        guard let destination=CGImageDestinationCreateWithURL(url as CFURL,UTType.jpeg.identifier as CFString,1,nil)
        else{throw StudioError.invalidImage}
        CGImageDestinationAddImage(destination,image,[kCGImageDestinationLossyCompressionQuality:0.96] as CFDictionary)
        guard CGImageDestinationFinalize(destination) else{throw StudioError.invalidImage}
        try Task.checkCancellation()
        let bytes=try url.resourceValues(forKeys:[.fileSizeKey]).fileSize ?? 0
        guard bytes>0,let check=CGImageSourceCreateWithURL(url as CFURL,[kCGImageSourceShouldCache:false] as CFDictionary),
              CGImageSourceGetCount(check)==1,
              let properties=CGImageSourceCopyPropertiesAtIndex(check,0,nil) as? [CFString:Any],
              properties[kCGImagePropertyPixelWidth] as? Int==width,
              properties[kCGImagePropertyPixelHeight] as? Int==height else{throw StudioError.invalidImage}
        try Task.checkCancellation()
        published=true
        return EncodedJPEG(url:url,directory:directory,width:width,height:height,bytes:bytes)
    }

    /// A generated, labelled colour/wedge fixture, not a photograph or substitute for a sensor.
    static func sampleChart() -> Raster {
        let w = 864, h = 576
        let swatches: [(UInt8,UInt8,UInt8)] = [(221,45,38),(25,122,75),(32,89,180),(239,181,68),
            (163,77,154),(24,170,183),(246,246,245),(107,102,98),(16,20,22)]
        var bytes = Data(count:w*h*4)
        bytes.withUnsafeMutableBytes { (raw: UnsafeMutableRawBufferPointer) in
            guard let p = raw.bindMemory(to: UInt8.self).baseAddress else { return }
            for y in 0..<h { for x in 0..<w {
                let i=(y*w+x)*4
                if y < h*2/3 {
                    let c=swatches[min(8,(y/(h/3))*3+x/(w/3))]
                    p[i]=c.0;p[i+1]=c.1;p[i+2]=c.2
                } else {
                    let v=UInt8(x*255/(w-1))
                    p[i]=v;p[i+1]=v;p[i+2]=v
                }
                p[i+3]=255
            }}
        }
        return Raster(pixels:bytes,width:w,height:h)
    }
}

enum FilmFrameFormat:String,CaseIterable,Codable,Sendable {
    case full35="135", half35="135_half", medium645="120_645", square="120_6x6"
    case medium67="120_6x7", medium68="120_6x8", medium69="120_6x9"
    case xpan="135_xpan", panoramic612="120_6x12", panoramic617="120_6x17"
    var title:String{
        switch self{
        case .full35:return "135 · 全幅"
        case .half35:return "135 · 半格"
        case .medium645:return "120 · 645"
        case .square:return "120 · 6×6"
        case .medium67:return "120 · 6×7"
        case .medium68:return "120 · 6×8"
        case .medium69:return "120 · 6×9"
        case .xpan:return "135 · XPan"
        case .panoramic612:return "120 · 6×12"
        case .panoramic617:return "120 · 6×17"
        }
    }
}
struct FilmFrame:Equatable,Codable,Sendable {
    var format:FilmFrameFormat
    var fog=0.0
    var leaks=0.0
}
/// Input calibration is separate from all film and JPEG adjustments.
enum RawWhiteBalance:Int,CaseIterable,Codable,Hashable,Sendable {
    case asShot=0,daylight,tungsten,custom,calibratedDng
    var title:String{
        switch self{
        case .asShot:return "随拍摄"
        case .daylight:return "日光"
        case .tungsten:return "钨丝灯"
        case .custom:return "自定义"
        case .calibratedDng:return "室内 DNG 标定 · 实验"
        }
    }
}
struct RawImportSettings:Equatable,Codable,Sendable {
    var mode:RawWhiteBalance = .asShot
    var temperature:Double = 6504
    var tint:Double = 1
    static let standard=RawImportSettings()
    var valid:Bool {
        temperature.isFinite && (1000...12000).contains(temperature) &&
            tint.isFinite && (0.2...1.8).contains(tint)
    }
    // Inactive slider values never force another RAW decode or change pixels.
    var decodeKey:RawImportSettings{
        mode == .custom ? self : RawImportSettings(mode:mode)
    }
}

struct CropShape:Equatable,Sendable {
    let x:Double
    let y:Double
}
struct NativeCrop:Equatable,Codable,Sendable {
    var centerX=0.5
    var centerY=0.5
    var sizeX=0.7
    var sizeY=0.5
    var shape:CropShape{CropShape(x:sizeX,y:sizeY)}
    func turnedClockwise()->NativeCrop{
        NativeCrop(centerX:1-centerY,centerY:centerX,sizeX:sizeY,sizeY:sizeX)
    }
    var valid:Bool {
        [centerX,centerY,sizeX,sizeY].allSatisfy(\.isFinite) &&
        (0...1).contains(centerX) && (0...1).contains(centerY) &&
        (0.00001...1).contains(sizeX) && (0.00001...1).contains(sizeY)
    }
    func rect(width:Int,height:Int)->CGRect?{
        guard valid,(1...20000).contains(width),(1...20000).contains(height)else{return nil}
        var x:Int32=0,y:Int32=0,w:Int32=0,h:Int32=0
        guard ar_crop_rect(Int32(width),Int32(height),Float(centerX),Float(centerY),Float(sizeX),Float(sizeY),
            &x,&y,&w,&h)==0 else{return nil}
        return CGRect(x:Int(x),y:Int(y),width:Int(w),height:Int(h))
    }
}

enum NativeOutputRoute:Int32,Codable,CaseIterable,Sendable {
    case paperPrint=1,directScan=2,digitalIntermediate=3
    var title:String {
        switch self {
        case .paperPrint:return "光学印放"
        case .directScan:return "直接扫描"
        case .digitalIntermediate:return "数字中间片 · DI"
        }
    }
    static func auto(_ film:String)->Self{
        film.withCString{NativeOutputRoute(rawValue:ar_camera_project_default_route($0)) ?? .paperPrint}
    }
}

struct NativeCreativeWB:Equatable,Codable,Sendable{
    var temperature=0.0
    var tint=0.0
    var valid:Bool{
        temperature.isFinite && (-100.0...100.0).contains(temperature) &&
        tint.isFinite && (-100.0...100.0).contains(tint)
    }
    var neutral:Bool{abs(Float(temperature))<0.001 && abs(Float(tint))<0.001}
}

struct NativeDisplayGrade:Equatable,Codable,Sendable{
    var saturation=0.0
    var vibrance=0.0
    var gamut=0.0
    var valid:Bool {
        saturation.isFinite && (-100.0...100.0).contains(saturation) &&
        vibrance.isFinite && (-100.0...100.0).contains(vibrance) &&
        gamut.isFinite && (0.0...100.0).contains(gamut)
    }
    var neutral:Bool{saturation==0 && vibrance==0 && gamut==0}
}

/// Android's raw point model, not the sampled output LUT. The independent
/// active flag deliberately preserves dormant contrast and RGB master data.
struct NativeCurvePoint:Equatable,Codable,Sendable{
    var x:Double
    var y:Double
}
enum NativeCurveChannel:Int32,CaseIterable,Identifiable,Hashable,Sendable{
    case master=0,red=1,green=2,blue=3
    var id:Int32{rawValue}
    var title:String{switch self{case .master:return "主曲线";case .red:return "红";case .green:return "绿";case .blue:return "蓝"}}
}
struct NativeToneCurve:Equatable,Codable,Sendable{
    var active=false
    var contrast=0.0
    var master:[NativeCurvePoint]=[]
    var red:[NativeCurvePoint]=[]
    var green:[NativeCurvePoint]=[]
    var blue:[NativeCurvePoint]=[]
    static let identity=[NativeCurvePoint(x:0,y:0),NativeCurvePoint(x:1,y:1)]
    func points(_ channel:NativeCurveChannel)->[NativeCurvePoint]{
        switch channel{case .master:return master;case .red:return red;case .green:return green;case .blue:return blue}
    }
    mutating func set(_ points:[NativeCurvePoint],for channel:NativeCurveChannel){
        switch channel{case .master:master=points;case .red:red=points;case .green:green=points;case .blue:blue=points}
    }
    func native()->ARToneCurve?{
        guard contrast.isFinite,(-100...100).contains(contrast) else{return nil}
        var result=ARToneCurve()
        result.active=active ? 1:0;result.contrast=Float(contrast)
        for channel in NativeCurveChannel.allCases{
            let p=points(channel)
            guard p.count<=16,p.allSatisfy({$0.x.isFinite && $0.y.isFinite &&
                (0...1).contains($0.x) && (0...1).contains($0.y)}) else{return nil}
            let xs=p.map{Float($0.x)},ys=p.map{Float($0.y)}
            let rc=xs.withUnsafeBufferPointer{x in ys.withUnsafeBufferPointer{y in
                ar_tone_curve_set_channel(&result,channel.rawValue,x.baseAddress,y.baseAddress,Int32(p.count))
            }}
            guard rc==0 else{return nil}
        }
        return ar_tone_curve_validate(&result)==0 ? result:nil
    }
    init(){}
    init?(native value:ARToneCurve){
        var value=value
        guard ar_tone_curve_validate(&value)==0 else{return nil}
        active=value.active != 0;contrast=Double(value.contrast)
        for channel in NativeCurveChannel.allCases{
            let count=ar_tone_curve_count(&value,channel.rawValue)
            guard count>=0,count<=16 else{return nil}
            var p:[NativeCurvePoint]=[]
            for index in 0..<count{
                var x:Float=0,y:Float=0
                guard ar_tone_curve_point(&value,channel.rawValue,index,&x,&y)==0 else{return nil}
                p.append(NativeCurvePoint(x:Double(x),y:Double(y)))
            }
            set(p,for:channel)
        }
    }
    var valid:Bool{native() != nil}
    var hasSettings:Bool{contrast != 0 || NativeCurveChannel.allCases.contains{!points($0).isEmpty}}
    func samples(_ channel:NativeCurveChannel,composed:Bool=false,count:Int=128)->[Float]{
        guard var c=native(),(2...512).contains(count) else{return []}
        var output=[Float](repeating:0,count:count)
        let rc=output.withUnsafeMutableBufferPointer{ar_tone_curve_sample(&c,channel.rawValue,composed ? 1:0,$0.baseAddress,Int32(count))}
        return rc==0 ? output:[]
    }
}

enum NativeDevelopmentFamily:Int32,CaseIterable,Hashable,Sendable{
    case film=0,printFilm=1
    var choices:[Int]{(0..<5).map{Int(ar_development_time_at(rawValue,Int32($0)))}}
    var standard:Int{Int(ar_development_standard(rawValue))}
    func stored(_ seconds:Int)->Int?{
        guard let value=Int32(exactly:seconds) else{return nil}
        let r=ar_development_stored(rawValue,value);return r<0 ? nil:Int(r)
    }
    func label(_ seconds:Int)->String{
        let actual=stored(seconds).map{$0==0 ? standard:$0} ?? standard
        return String(format:"%d:%02d",actual/60,actual%60)
    }
}
struct NativeDevelopment:Equatable,Codable,Sendable{
    var filmSeconds=0
    var printSeconds=0
    var valid:Bool{NativeDevelopmentFamily.film.stored(filmSeconds) != nil && NativeDevelopmentFamily.printFilm.stored(printSeconds) != nil}
    func seconds(_ family:NativeDevelopmentFamily)->Int{family == .film ? filmSeconds:printSeconds}
    mutating func set(_ family:NativeDevelopmentFamily,_ seconds:Int){
        guard let value=family.stored(seconds) else{return}
        if family == .film{filmSeconds=value}else{printSeconds=value}
    }
    var remembered:Bool{filmSeconds != 0 || printSeconds != 0}
}
// Versions describe the physical calculation, not a display-style label.
struct NativePrintOptics: Equatable, Codable, Sendable {
    var lensMicrometers:Double=0
    var lensModel:Int=0
    var midgrayModel:Int=0
    var filmGamma:Double=1
    var paperGamma:Double=1
    static let fresh=NativePrintOptics(lensModel:1,midgrayModel:1)
    var valid:Bool{
        [0,1].contains(lensModel) && [0,1].contains(midgrayModel) &&
        lensMicrometers.isFinite && abs(lensMicrometers)<=Double(Float.greatestFiniteMagnitude) &&
        (lensModel==0 || (0...20).contains(lensMicrometers)) &&
        filmGamma.isFinite && (0.05...3).contains(filmGamma) &&
        paperGamma.isFinite && (0.05...3).contains(paperGamma)
    }
    mutating func activateLens(){
        lensMicrometers=min(20,max(0,lensMicrometers));lensModel=1
    }
}
struct Recipe: Equatable, Codable, Sendable {
    var film = "fujifilm_velvia_100"
    var filmEV = 0.0
    var paperID = ""
    var paperEV = 0.0
    var highlights = 0.0
    var shadows = 0.0
    var whites = 0.0
    var blacks = 0.0
    var halo = 1.0
    var headroom = 4.0
    var fast = true
    var grain = false
    var autoExposure = true
    // An absent value is the pre-EDR native recipe (off). Explicit imported
    // Android values or user choices remain versioned with the recipe.
    var printHighlightExpansion:Bool? = nil
    var highlightExpansionEnabled:Bool { printHighlightExpansion ?? false }
    var outputRoute:NativeOutputRoute? = nil
    var digitalBlueCompensation:Bool? = nil
    var resolvedRoute:NativeOutputRoute { outputRoute ?? NativeOutputRoute.auto(film) }
    // Absent in a saved older native document means the control was not
    // represented. It renders neutral, but is not evidence for reverse
    // writing over an originally non-neutral foreign grade.
    var displayGrade:NativeDisplayGrade? = nil
    var resolvedDisplayGrade:NativeDisplayGrade{displayGrade ?? NativeDisplayGrade()}
    var development:NativeDevelopment?=nil
    var resolvedDevelopment:NativeDevelopment{development ?? NativeDevelopment()}
    // Synthesized Optional decoding of old documents is nil (historical).
    // Only a genuinely new recipe opts into the corrected physical models.
    var printOptics:NativePrintOptics? = .fresh
    var resolvedPrintOptics:NativePrintOptics{printOptics ?? NativePrintOptics()}
    func developmentAvailable(_ family:NativeDevelopmentFamily)->Bool{
        film.withCString{f in paperID.withCString{p in
            ar_camera_project_development_available(f,p,resolvedRoute.rawValue,family.rawValue)==1
        }}
    }
    var toneCurve:NativeToneCurve?=nil
    var resolvedToneCurve:NativeToneCurve{toneCurve ?? NativeToneCurve()}
    var creativeWhiteBalance:NativeCreativeWB?=nil
    var resolvedCreativeWB:NativeCreativeWB{creativeWhiteBalance ?? NativeCreativeWB()}
    // Optional field keeps existing Studio Looks / Projects v1 decodable.
    var frame:FilmFrame? = nil
    // Source-specific crop; looks without this field remain unchanged.
    var crop:NativeCrop? = nil
    // Source-specific; a historic native document has no represented turn.
    var manualRotation:Int?=nil
    var resolvedRotation:Int{manualRotation ?? 0}
    var swapsAxes:Bool{resolvedRotation==90 || resolvedRotation==270}
    var decodeCropShape:CropShape?{
        guard let crop else{return nil}
        return swapsAxes ? CropShape(x:crop.sizeY,y:crop.sizeX):crop.shape
    }
    // Optional for backwards compatibility with saved v1 looks/projects.
    var rawImport:RawImportSettings? = nil
    var rawSettings:RawImportSettings { rawImport ?? .standard }

    func withNativeOptions<T>(_ body: (inout AROptions)throws->T)rethrows->T{
        var opts=AROptions();ar_default_options(&opts)
        opts.film_ev=Float(filmEV);opts.print_ev=Float(paperEV)
        opts.halation_amount=Float(halo);opts.headroom_ev=Float(headroom)
        opts.fast=fast ? 1:0;opts.grain=grain ? 1:0;opts.auto_exposure=autoExposure ? 1:0
        opts.print_extended_range=highlightExpansionEnabled ? 1:0
        let optics=resolvedPrintOptics
        opts.enlarger_lens_blur_um=Float(optics.lensMicrometers)
        opts.lens_blur_model=Int32(clamping:optics.lensModel)
        opts.print_midgray_model=Int32(clamping:optics.midgrayModel)
        opts.film_gamma=Float(optics.filmGamma);opts.print_gamma=Float(optics.paperGamma)
        if !optics.valid{opts.print_midgray_model = -1} // fail closed
        opts.output_route=outputRoute?.rawValue ?? 0
        opts.digital_blue_compensation=(digitalBlueCompensation ?? false) ? 1:0
        opts.grade_saturation=Float(resolvedDisplayGrade.saturation)
        opts.grade_vibrance=Float(resolvedDisplayGrade.vibrance)
        opts.grade_gamut=Float(resolvedDisplayGrade.gamut)
        if let development{
            opts.film_development_seconds=Int32(NativeDevelopmentFamily.film.stored(development.filmSeconds) ?? -1)
            opts.print_development_seconds=Int32(NativeDevelopmentFamily.printFilm.stored(development.printSeconds) ?? -1)
        }
        if let curve=toneCurve{
            if let checked=curve.native(){opts.tone_curve=checked}
            else{opts.tone_curve.active = -1} // fail closed, not an identity substitution
        }
        opts.creative_temperature=Float(resolvedCreativeWB.temperature)
        opts.creative_tint=Float(resolvedCreativeWB.tint)
        opts.manual_rotation=Int32(clamping:resolvedRotation)
        // Runtime power budget is not a recipe parameter. Keep optional
        // large-image display grading serial when the system requests it.
        let process=ProcessInfo.processInfo
        if process.isLowPowerModeEnabled || process.thermalState == .serious || process.thermalState == .critical{
            opts.grade_worker_limit=1
        }
        opts.camera_highlights=Float(highlights);opts.camera_shadows=Float(shadows)
        opts.camera_whites=Float(whites);opts.camera_blacks=Float(blacks)
        opts.frame_fog=Float(frame?.fog ?? 0);opts.frame_leaks=Float(frame?.leaks ?? 0)
        if let crop {
            opts.crop_active=1;opts.crop_center_x=Float(crop.centerX);opts.crop_center_y=Float(crop.centerY)
            opts.crop_size_x=Float(crop.sizeX);opts.crop_size_y=Float(crop.sizeY)
        }
        return try film.withCString { film in
            opts.film_id=film
            return try paperID.withCString{paper in
                opts.print_id=paper
                return try (frame?.format.rawValue ?? "").withCString{edge in
                    opts.frame_format=edge
                    return try body(&opts)
                }
            }
        }
    }
}

final class CancellationFlag: @unchecked Sendable {
    let pointer = ar_cancel_create()
    func stop() { ar_cancel_request(pointer) }
    deinit { ar_cancel_destroy(pointer) }
}

final class NativeRaw: @unchecked Sendable {
    let pointer:OpaquePointer
    let info:ARRawInfo
    let pixelCount:UInt64
    init(_ pointer:OpaquePointer,info:ARRawInfo){self.pointer=pointer;self.info=info;pixelCount=ar_linear_raw_pixel_count(pointer)}
    deinit{ar_linear_raw_destroy(pointer)}
}
extension Raster{
    // ARImage's successful buffer is malloc-owned. Transfer ownership to
    // Foundation instead of retaining a second full RGBA copy. All callers
    // continue to defer ar_image_free, which now sees an empty descriptor.
    static func takeNative(_ image:inout ARImage) throws -> Raster{
        let w=Int(image.width),h=Int(image.height)
        guard let pointer=image.rgba,w>0,h>0,w<=24_000_000/h,
              image.byte_count==w*h*4 else{throw StudioError.invalidImage}
        let storage=Data(bytesNoCopy:UnsafeMutableRawPointer(pointer),
                         count:image.byte_count,deallocator:.free)
        image=ARImage()
        return Raster(pixels:storage,width:w,height:h)
    }
    static func isRawData(_ data:Data)->Bool{
        guard let source=CGImageSourceCreateWithData(data as CFData,nil),
              let type=CGImageSourceGetType(source) else{return false}
        return UTType(type as String)?.conforms(to:.rawImage) ?? false
    }
}
actor NativeRenderer {
    private let context: OpaquePointer
    init(directory: URL) throws {
        guard let ptr = directory.path.withCString({ ar_create($0) }) else {
            throw StudioError.native(String(cString: ar_last_error()))
        }
        context=ptr
    }
    deinit { ar_destroy(context) }

    nonisolated func render(_ input: Raster, recipe: Recipe,disposable:Bool=false) async throws -> Raster {
        let flag = CancellationFlag()
        return try await withTaskCancellationHandler(operation: {
            try Task.checkCancellation()
            return try await self.renderNow(input, recipe: recipe, disposable:disposable, flag: flag)
        }, onCancel: { flag.stop() })
    }

    private func renderNow(_ input: Raster, recipe: Recipe,disposable:Bool,flag: CancellationFlag) throws -> Raster {
        guard input.renderInputAvailable else{throw StudioError.native("仅供比较的原图代理不能用于显影，请重新读取原始文件。")}
        var image = ARImage()
        defer{ar_image_free(&image)}
        let result: Int32 = try recipe.withNativeOptions{opts in
            if case let .linear(frame)? = input.jpegInput {
                return try frame.withRenderBuffer(creative:recipe.resolvedCreativeWB,disposable:disposable,rotation:recipe.resolvedRotation){rgb,prepared,preparedTurn in
                    if prepared{opts.creative_temperature=0;opts.creative_tint=0}
                    var w=input.width,h=input.height
                    if preparedTurn != 0{
                        opts.manual_rotation=0
                        if preparedTurn==90 || preparedTurn==270{swap(&w,&h)}
                    }
                    if disposable && ((recipe.resolvedRotation != 0 && preparedTurn==0) || (!prepared && !recipe.resolvedCreativeWB.neutral)){
                        return ar_render_linear_romm_disposable(context,rgb.baseAddress,rgb.count,
                            Int32(w),Int32(h),&opts,flag.pointer,&image)
                    }
                    return ar_render_linear_romm(context,rgb.baseAddress,rgb.count,
                        Int32(w),Int32(h),&opts,flag.pointer,&image)
                }
            }
            // Legacy SDR (including the educational chart) remains the
            // exact old route; the visible panel explains why WB is dormant.
            if !input.isManagedLinearInput{opts.creative_temperature=0;opts.creative_tint=0}
            return input.pixels.withUnsafeBytes { (raw: UnsafeRawBufferPointer) -> Int32 in
                if case .srgb? = input.jpegInput {
                    return ar_render_jpeg_srgb(context, raw.bindMemory(to: UInt8.self).baseAddress,
                                               input.pixels.count, Int32(input.width), Int32(input.height),
                                               &opts, flag.pointer, &image)
                }
                return ar_render(context,raw.bindMemory(to: UInt8.self).baseAddress,input.pixels.count,
                          Int32(input.width),Int32(input.height),&opts,flag.pointer,&image)
            }
        }
        if result == 7 { throw CancellationError() }
        guard result == 0 else { throw StudioError.native(String(cString:ar_last_error())) }
        return try Raster.takeNative(&image)
    }

    nonisolated func prepareCreative(_ input:Raster,recipe:Recipe) async throws {
        let flag=CancellationFlag()
        try await withTaskCancellationHandler(operation:{
            try Task.checkCancellation()
            try await self.prepareCreativeRasterNow(input,recipe:recipe,flag:flag)
        },onCancel:{flag.stop()})
    }
    private func prepareCreativeRasterNow(_ input:Raster,recipe:Recipe,flag:CancellationFlag)throws{
        if case let .linear(frame)?=input.jpegInput{try frame.prepareCreative(recipe.resolvedCreativeWB,flag:flag)}
    }
    nonisolated func prepareCreative(_ raw:NativeRaw,recipe:Recipe) async throws{
        let flag=CancellationFlag()
        try await withTaskCancellationHandler(operation:{
            try Task.checkCancellation()
            try await self.prepareCreativeRawNow(raw,recipe:recipe,flag:flag)
        },onCancel:{flag.stop()})
    }
    private func prepareCreativeRawNow(_ raw:NativeRaw,recipe:Recipe,flag:CancellationFlag)throws{
        let rc=recipe.withNativeOptions{opts in ar_prepare_linear_raw_creative(raw.pointer,&opts,flag.pointer)}
        if rc==7{throw CancellationError()}
        guard rc==0 else{throw StudioError.native(String(cString:ar_last_error()))}
    }

    nonisolated func prepareRotation(_ input:Raster,recipe:Recipe)async throws{
        let flag=CancellationFlag()
        try await withTaskCancellationHandler(operation:{
            try Task.checkCancellation();try await self.prepareRasterRotationNow(input,recipe:recipe,flag:flag)
        },onCancel:{flag.stop()})
    }
    private func prepareRasterRotationNow(_ input:Raster,recipe:Recipe,flag:CancellationFlag)throws{
        if case let .linear(frame)?=input.jpegInput{
            try frame.prepareRotation(width:input.width,height:input.height,rotation:recipe.resolvedRotation,flag:flag)
        }
    }
    nonisolated func prepareRotation(_ raw:NativeRaw,recipe:Recipe)async throws{
        let flag=CancellationFlag()
        try await withTaskCancellationHandler(operation:{
            try Task.checkCancellation();try await self.prepareRawRotationNow(raw,recipe:recipe,flag:flag)
        },onCancel:{flag.stop()})
    }
    private func prepareRawRotationNow(_ raw:NativeRaw,recipe:Recipe,flag:CancellationFlag)throws{
        let rc=ar_prepare_linear_raw_rotation(raw.pointer,Int32(clamping:recipe.resolvedRotation),flag.pointer)
        if rc==7{throw CancellationError()}
        guard rc==0 else{throw StudioError.native(String(cString:ar_last_error()))}
    }

    nonisolated func decodeRaw(_ file:RawDocument,preview:Bool,pixelCeiling:Int,
                               settings:RawImportSettings = .standard,crop:NativeCrop?=nil,rotation:Int=0) async throws -> NativeRaw {
        let flag=CancellationFlag()
        return try await withTaskCancellationHandler(operation:{
            try Task.checkCancellation()
            return try await self.decodeRawNow(file,preview:preview,pixelCeiling:pixelCeiling,settings:settings,crop:crop,rotation:rotation,flag:flag)
        },onCancel:{flag.stop()})
    }
    private func decodeRawNow(_ file:RawDocument,preview:Bool,pixelCeiling:Int,settings:RawImportSettings,crop:NativeCrop?,rotation:Int,
                              flag:CancellationFlag) throws -> NativeRaw {
        guard [0,90,180,270].contains(rotation)else{throw StudioError.invalidImage}
        guard settings.valid else{throw StudioError.native("RAW 白平衡参数超出安全范围。")}
        guard ar_raw_available()==1 else{throw StudioError.native("此构建未包含 RAW 解码器。")}
        let source=open(file.url.path,O_RDONLY)
        guard source>=0 else{throw StudioError.invalidImage};defer{close(source)}
        var temp=Array(FileManager.default.temporaryDirectory.appendingPathComponent("arraw-XXXXXX").path.utf8CString)
        let scratch=temp.withUnsafeMutableBufferPointer{mkstemp($0.baseAddress!)}
        guard scratch>=0 else{throw StudioError.native("无法分配本地 RAW 工作文件。")}
        defer{close(scratch)}
        let unlinked=temp.withUnsafeBufferPointer{unlink($0.baseAddress!)}
        guard unlinked==0 else{throw StudioError.native("无法建立私有 RAW 工作文件。")}
        #if targetEnvironment(simulator)
        // Host simulator does not always report an iOS jetsam limit. Separate
        // engineering allowance for simulator tests only, never a device claim.
        let available=max(UInt64(os_proc_available_memory()),min(ProcessInfo.processInfo.physicalMemory/4,3*1024*1024*1024))
        #else
        let available=UInt64(os_proc_available_memory())
        #endif
        // Decode accounting is distinct from the film-render memory. Reserve
        // half the current process headroom; never raise it using total RAM.
        let budget=min(available/2,1400*1024*1024)
        guard budget>=352*1024*1024 else{
            throw StudioError.native("当前内存余量不足以安全解码 RAW，请先关闭其他工作。")
        }
        var opts=ARRawOptions();ar_default_raw_options(&opts)
        opts.preview=preview ? 1:0;opts.pixel_ceiling=Int32(pixelCeiling)
        opts.edge_ceiling=preview ? 1700:9000;opts.admitted_bytes=budget
        let balance=settings.decodeKey
        opts.white_balance=Int32(balance.mode.rawValue);opts.temperature_k=balance.temperature;opts.tint=balance.tint
        if let crop {
            guard crop.valid else{throw StudioError.invalidImage}
            let swap=rotation==90 || rotation==270
            opts.crop_active=1;opts.crop_size_x=Float(swap ? crop.sizeY:crop.sizeX);opts.crop_size_y=Float(swap ? crop.sizeX:crop.sizeY)
        }
        var info=ARRawInfo();var raw:OpaquePointer?
        let rc=ar_decode_raw_fd(source,scratch,&opts,flag.pointer,&info,&raw)
        if rc==7{throw CancellationError()}
        guard rc==0,let raw else{
            throw StudioError.native("LibRaw [\(info.decode_status)/\(info.libraw_code)] "+String(cString:ar_last_error()))
        }
        return NativeRaw(raw,info:info)
    }

    nonisolated func reference(_ raw:NativeRaw,crop:NativeCrop?=nil,rotation:Int=0) async throws -> Raster {
        let flag=CancellationFlag()
        return try await withTaskCancellationHandler(operation:{
            try Task.checkCancellation();return try await self.referenceNow(raw,crop:crop,rotation:rotation,flag:flag)
        },onCancel:{flag.stop()})
    }
    private func referenceNow(_ raw:NativeRaw,crop:NativeCrop?,rotation:Int,flag:CancellationFlag)throws->Raster{
        var result=ARImage();defer{ar_image_free(&result)}
        var geometry=Recipe();geometry.crop=crop;geometry.manualRotation=rotation
        let rc=geometry.withNativeOptions{opts in
            ar_linear_raw_reference_crop(raw.pointer,&opts,flag.pointer,&result)
        }
        if rc==7{throw CancellationError()}
        guard rc==0 else{throw StudioError.native(String(cString:ar_last_error()))}
        return try Raster.takeNative(&result)
    }
    nonisolated func renderRaw(_ raw:NativeRaw,recipe:Recipe,disposable:Bool=false)async throws->Raster{
        let flag=CancellationFlag()
        return try await withTaskCancellationHandler(operation:{
            try Task.checkCancellation();return try await self.renderRawNow(raw,recipe:recipe,disposable:disposable,flag:flag)
        },onCancel:{flag.stop()})
    }
    private func renderRawNow(_ raw:NativeRaw,recipe:Recipe,disposable:Bool,flag:CancellationFlag)throws->Raster{
        var result=ARImage();defer{ar_image_free(&result)}
        let rc=recipe.withNativeOptions{opts in
            if disposable && (!recipe.resolvedCreativeWB.neutral || recipe.resolvedRotation != 0){
                return ar_render_linear_raw_consuming(context,raw.pointer,&opts,flag.pointer,&result)
            }
            return ar_render_linear_raw(context,raw.pointer,&opts,flag.pointer,&result)
        }
        if rc==7{throw CancellationError()}
        guard rc==0 else{throw StudioError.native(String(cString:ar_last_error()))}
        return try Raster.takeNative(&result)
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
import Foundation
import CryptoKit

/// A verified imported Android container. Owns only a temporary original;
/// the personal project store will publish its independent durable copy.
/// Full foreign recipe bytes are retained verbatim, even when this native
/// version cannot interpret some geometry, masks, or advanced print controls.
final class CameraProjectTransfer:@unchecked Sendable {
    static let magic=Data([65,82,71,80,82,79,74,1])
    static let headerLimit=4*1024*1024+32*1024
    let source:URL
    let name:String
    let hash:String
    let bytes:Int
    let manifest:Data
    let recipe:Recipe
    let isRaw:Bool
    let compatibility:String
    private let directory:URL
    deinit{try? FileManager.default.removeItem(at:directory)}
    private static func hex(_ value:SHA256.Digest)->String{
        value.map{String(format:"%02x",$0)}.joined()
    }
    private static func string<T>(_ value:T)->String{
        withUnsafeBytes(of:value){String(decoding:$0.prefix(while:{$0 != 0}),as:UTF8.self)}
    }
    /// The common parser validates bounded, exact-length identity and recipe
    /// fields. Neither the parser nor a provider file name is trusted for IO.
    static func projection(_ manifest:Data)throws->ARCameraProjectInfo{
        var info=ARCameraProjectInfo()
        let result=manifest.withUnsafeBytes{buf in
            ar_camera_project_manifest(buf.bindMemory(to:UInt8.self).baseAddress,buf.count,&info)
        }
        guard result==0 else{throw StudioProjectFailure.invalid}
        return info
    }
    static func sourceIdentity(_ manifest:Data)throws->(String,Int,Bool){
        let info=try projection(manifest)
        return(string(info.source_sha256),Int(info.source_bytes),info.is_raw != 0)
    }
    static func mappedRecipe(_ info:ARCameraProjectInfo)throws->Recipe{
        var r=Recipe()
        if info.recipe_state==2 {
            r.film=Self.string(info.film_id);r.paperID=Self.string(info.print_id)
            r.filmEV=info.film_ev;r.paperEV=info.paper_ev
            r.highlights=info.highlights;r.shadows=info.shadows;r.whites=info.whites;r.blacks=info.blacks
            r.halo=info.halation;r.headroom=info.headroom
            r.grain=info.grain != 0;r.autoExposure=info.auto_exposure != 0
            r.printHighlightExpansion=info.print_extended_range != 0
            r.printOptics=info.optics_known != 0 ? NativePrintOptics(
                lensMicrometers:info.enlarger_lens_blur_um,lensModel:Int(info.lens_blur_model),
                midgrayModel:Int(info.print_midgray_model),filmGamma:info.film_gamma,paperGamma:info.print_gamma):nil
            r.outputRoute=r.film.withCString{
                NativeOutputRoute(rawValue:ar_camera_project_effective_route($0,info.scan_film,info.digital_intermediate))
            }
            r.digitalBlueCompensation=info.di_blue != 0
            r.displayGrade=NativeDisplayGrade(saturation:info.grade_saturation,vibrance:info.grade_vibrance,gamut:info.grade_gamut)
            if info.development_known != 0{
                r.development=NativeDevelopment(filmSeconds:Int(info.film_development_seconds),printSeconds:Int(info.print_development_seconds))
            }
            if info.tone_curve_known != 0{
                guard let curve=NativeToneCurve(native:info.tone_curve) else{throw StudioProjectFailure.invalid}
                r.toneCurve=curve
            }
            r.creativeWhiteBalance=NativeCreativeWB(temperature:info.creative_temperature,tint:info.creative_tint)
            r.manualRotation=Int(info.rotation)
            if info.is_raw != 0,let mode=RawWhiteBalance(rawValue:Int(info.raw_white_balance)){
                r.rawImport=RawImportSettings(mode:mode,temperature:info.raw_temperature,tint:info.raw_tint)
            }
            if info.crop_active != 0 {
                r.crop=NativeCrop(centerX:info.crop_center_x,centerY:info.crop_center_y,sizeX:info.crop_size_x,sizeY:info.crop_size_y)
            }
            if let format=FilmFrameFormat(rawValue:Self.string(info.frame_format)){
                r.frame=FilmFrame(format:format,fog:info.frame_fog,leaks:info.frame_leaks)
            }
        }
        // Reject a native projection beyond local control limits instead of
        // silently clamping values or changing the preserved foreign recipe.
        try StudioLookStore.validate(r)
        return r
    }
    /// Only explicitly changed, supported controls are reverse-mapped.
    /// Local-only controls are not silently substituted into the foreign
    /// recipe; its original bytes and unknown fields stay intact.
    static func derivedManifest(_ original:Data,current:Recipe,uprightWidth:Int,uprightHeight:Int)throws->Data{
        let info=try projection(original)
        guard info.recipe_state==2 else{throw StudioError.native("原 Android 工程没有可回写的已编辑配方。")}
        guard info.has_unmapped_optics==0 else{
            throw StudioError.native("原工程含未知光学模型；可复制原件，但不能回写派生配方。")
        }
        let base=try mappedRecipe(info)
        try StudioLookStore.validate(current)
        let changedMaterials = current.film != base.film || current.paperID != base.paperID
        let changedFrame = current.frame != base.frame
        var e=ARProjectEdits()
        e.output_route=current.outputRoute?.rawValue ?? 0
        e.material_edr_known=current.printHighlightExpansion == nil ? 0:1
        e.print_extended_range=current.highlightExpansionEnabled ? 1:0
        if let o=current.printOptics{
            let old=base.resolvedPrintOptics
            e.optics_known=1;e.enlarger_lens_blur_um=o.lensMicrometers;e.lens_blur_model=Int32(o.lensModel)
            e.print_midgray_model=Int32(o.midgrayModel);e.film_gamma=o.filmGamma;e.print_gamma=o.paperGamma
            if o.lensMicrometers != old.lensMicrometers || o.lensModel != old.lensModel{e.mask |= UInt32(AR_PROJECT_EDIT_ENLARGER_LENS)}
            if o.midgrayModel != old.midgrayModel{e.mask |= UInt32(AR_PROJECT_EDIT_MIDGRAY)}
            if o.filmGamma != old.filmGamma{e.mask |= UInt32(AR_PROJECT_EDIT_FILM_GAMMA)}
            if o.paperGamma != old.paperGamma{e.mask |= UInt32(AR_PROJECT_EDIT_PRINT_GAMMA)}
        }
        if let selected=current.outputRoute, selected != base.resolvedRoute{
            e.mask |= UInt32(AR_PROJECT_EDIT_ROUTE)
        }
        if current.resolvedRoute == .digitalIntermediate, let blue=current.digitalBlueCompensation,
           blue != (base.digitalBlueCompensation ?? false){
            e.mask |= UInt32(AR_PROJECT_EDIT_DI_BLUE);e.di_blue=blue ? 1:0
        }
        if let wb=current.creativeWhiteBalance{
            e.creative_wb_known=1;e.creative_temperature=wb.temperature;e.creative_tint=wb.tint
            let prior=base.resolvedCreativeWB
            if prior.temperature != wb.temperature{e.mask |= UInt32(AR_PROJECT_EDIT_CREATIVE_TEMP)}
            if prior.tint != wb.tint{e.mask |= UInt32(AR_PROJECT_EDIT_CREATIVE_TINT)}
        }
        if let grade=current.displayGrade{
            e.grade_known=1
            e.grade_saturation=grade.saturation;e.grade_vibrance=grade.vibrance;e.grade_gamut=grade.gamut
            let prior=base.resolvedDisplayGrade
            if prior.saturation != grade.saturation{e.mask |= UInt32(AR_PROJECT_EDIT_SATURATION)}
            if prior.vibrance != grade.vibrance{e.mask |= UInt32(AR_PROJECT_EDIT_VIBRANCE)}
            if prior.gamut != grade.gamut{e.mask |= UInt32(AR_PROJECT_EDIT_GAMUT)}
        }
        if let dev=current.development{
            guard let fi=NativeDevelopmentFamily.film.stored(dev.filmSeconds),
                  let pi=NativeDevelopmentFamily.printFilm.stored(dev.printSeconds) else{throw StudioProjectFailure.invalid}
            e.development_known=1;e.film_development_seconds=Int32(fi);e.print_development_seconds=Int32(pi)
            if fi != Int(info.film_development_seconds){e.mask |= UInt32(AR_PROJECT_EDIT_FILM_DEVELOPMENT)}
            if pi != Int(info.print_development_seconds){e.mask |= UInt32(AR_PROJECT_EDIT_PRINT_DEVELOPMENT)}
        }
        if let curve=current.toneCurve{
            guard var checked=curve.native() else{throw StudioProjectFailure.invalid}
            e.tone_curve_known=1;e.tone_curve=checked
            var previous=base.resolvedToneCurve.native() ?? ARToneCurve()
            if ar_tone_curve_equal(&checked,&previous)==0{e.mask |= UInt32(AR_PROJECT_EDIT_TONE_CURVE)}
        }
        if changedMaterials{
            e.mask |= UInt32(AR_PROJECT_EDIT_MATERIALS)
            e.material_edr_known=current.printHighlightExpansion == nil ? 0:1
            e.print_extended_range=current.highlightExpansionEnabled ? 1:0
        }
        if let requested=current.printHighlightExpansion,requested != base.highlightExpansionEnabled{
            e.mask |= UInt32(AR_PROJECT_EDIT_PRINT_EDR)
            e.print_extended_range=requested ? 1:0
        }
        if changedFrame{
            e.mask |= UInt32(AR_PROJECT_EDIT_FRAME)
            e.frame_fog=current.frame?.fog ?? 0;e.frame_leaks=current.frame?.leaks ?? 0
        }
        func changed<T:BinaryInteger>(_ a:Double,_ b:Double,_ mask:T)->Bool{
            if a==b{return false};e.mask |= UInt32(mask);return true
        }
        if changed(base.filmEV,current.filmEV,AR_PROJECT_EDIT_FILM_EV){e.film_ev=current.filmEV}
        if changed(base.paperEV,current.paperEV,AR_PROJECT_EDIT_PAPER_EV){e.paper_ev=current.paperEV}
        if changed(base.highlights,current.highlights,AR_PROJECT_EDIT_HIGHLIGHTS){e.highlights=current.highlights}
        if changed(base.shadows,current.shadows,AR_PROJECT_EDIT_SHADOWS){e.shadows=current.shadows}
        if changed(base.whites,current.whites,AR_PROJECT_EDIT_WHITES){e.whites=current.whites}
        if changed(base.blacks,current.blacks,AR_PROJECT_EDIT_BLACKS){e.blacks=current.blacks}
        if changed(base.halo,current.halo,AR_PROJECT_EDIT_HALATION){e.halation=current.halo}
        if changed(base.headroom,current.headroom,AR_PROJECT_EDIT_HEADROOM){e.headroom=current.headroom}
        if base.grain != current.grain{e.mask |= UInt32(AR_PROJECT_EDIT_GRAIN);e.grain=current.grain ? 1:0}
        if base.autoExposure != current.autoExposure{e.mask |= UInt32(AR_PROJECT_EDIT_AUTO_EXPOSURE);e.auto_exposure=current.autoExposure ? 1:0}
        if base.rawSettings.decodeKey != current.rawSettings.decodeKey{
            guard info.is_raw != 0,current.rawSettings.mode == .custom else{
                throw StudioError.native("当前反向传输仅支持自定义 RAW 白平衡变化。")
            }
            e.mask |= UInt32(AR_PROJECT_EDIT_RAW_WB);e.raw_temperature=current.rawSettings.temperature;e.raw_tint=current.rawSettings.tint
        }
        // Previous native projects deliberately lacked this control.
        // Reimport before deriving a rotated original with missing state.
        if current.manualRotation==nil && info.rotation != 0{
            throw StudioError.native("旧本机工程未记录原工程方向，请先重新导入原 Android 工程。")
        }
        let rotationChanged=current.manualRotation != nil && base.resolvedRotation != current.resolvedRotation
        if rotationChanged{
            guard info.has_unmapped_geometry==0,info.has_unmapped_masks==0,info.has_unmapped_stamp==0 else{
                throw StudioError.native("原工程含未映射的几何或蒙版，不能回写方向。")
            }
            e.mask |= UInt32(AR_PROJECT_EDIT_ROTATION);e.manual_rotation=Int32(current.resolvedRotation)
        }
        if base.crop != current.crop || (rotationChanged && (base.crop != nil || current.crop != nil)){
            guard info.has_unmapped_geometry==0,info.has_unmapped_masks==0,info.has_unmapped_stamp==0 else{
                throw StudioError.native("原工程包含尚未适配的几何或蒙版，不能回写新的裁切。")
            }
            e.mask |= UInt32(AR_PROJECT_EDIT_CROP)
            if let crop=current.crop{
                guard crop.rect(width:uprightWidth,height:uprightHeight) != nil else{
                    throw StudioError.native("当前真实参考尺寸无法证明该裁切含有效像素。")
                }
                e.crop_active=1;e.crop_center_x=crop.centerX;e.crop_center_y=crop.centerY;e.crop_size_x=crop.sizeX;e.crop_size_y=crop.sizeY
            }else{e.crop_active=0}
        }
        guard e.mask != 0 else{throw StudioError.native("当前没有可回写的显影参数变化，可直接复制原 Android 工程。")}
        var output=AREditedManifest()
        defer{ar_camera_project_edited_manifest_free(&output)}
        // Keep all C string lifetimes strictly inside the synchronous
        // shared manifest edit; neither engine nor it retain these pointers.
        let rc=current.film.withCString{film in
            current.paperID.withCString{paper in
                (current.frame?.format.rawValue ?? "").withCString{frame in
                    e.film_id=film;e.print_id=paper;e.frame_format=frame
                    return original.withUnsafeBytes{bytes in
                        ar_camera_project_edit_manifest(bytes.bindMemory(to:UInt8.self).baseAddress,bytes.count,&e,&output)
                    }
                }
            }
        }
        guard rc==0,let bytes=output.bytes,output.length>0 else{
            if changedMaterials || changedFrame {
                throw StudioError.native("原 Android 工程含尚未等价适配的胶片、相纸或片边路径，例如旧本机配方未确认相纸高光扩展、未映射的旧工艺、特殊冲洗、银盐级别、旧固定裁切或日期信息。可复制原始工程，或独立保留本机版本。原工程没有修改。")
            }
            throw StudioError.native("回写的控制超出该 Android 原配方兼容范围，原工程未修改。")
        }
        return Data(bytes:bytes,count:output.length)
    }
    private init(source:URL,directory:URL,manifest:Data,info:ARCameraProjectInfo)throws{
        self.source=source;self.directory=directory;self.manifest=manifest
        name=Self.string(info.source_name);hash=Self.string(info.source_sha256)
        bytes=Int(info.source_bytes);isRaw=info.is_raw != 0
        recipe=try Self.mappedRecipe(info)
        var omitted=[String]()
        if info.has_unmapped_geometry != 0{omitted.append("裁切/方向")}
        if info.has_unmapped_masks != 0{omitted.append("局部蒙版")}
        if info.has_unmapped_stamp != 0{omitted.append("片边文字")}
        if info.has_unmapped_display_look != 0{omitted.append("高级显示调色")}
        if info.has_unmapped_curve != 0{omitted.append("活动自定义曲线/反差")}
        if info.has_unmapped_development != 0{omitted.append("未支持的冲洗时间")}
        if info.has_unmapped_optics != 0{omitted.append("未知光学模型（仅预览；派生工程不可回写）")}
        if info.has_unmapped_stock_balance != 0{omitted.append("胶片专属白平衡补偿")}
        let base=info.recipe_state==2
            ? "Android 工程：原片和完整配方已保留；载入当前支持的显影参数，其他高级控制可能不同。"
            : "Android 工程：完整原片，无已编辑配方；当前使用本机默认显影。"
        compatibility=omitted.isEmpty ? base:base+"待适配："+omitted.joined(separator:"、")+"。"
    }
    static func read(_ access:ProviderFileRead)throws->CameraProjectTransfer{
        try access.coordinated{url in try read(url)}
    }
    static func exact(_ file:FileHandle,_ count:Int)throws->Data{
        var data=Data();data.reserveCapacity(count)
        while data.count<count {
            try Task.checkCancellation()
            guard let part=try file.read(upToCount:count-data.count),!part.isEmpty else{
                throw StudioProjectFailure.changed
            }
            data.append(part)
        }
        return data
    }
    static func read(_ file:URL)throws->CameraProjectTransfer{
        let source=try FileHandle(forReadingFrom:file);defer{try? source.close()}
        let prefix=try exact(source,12)
        guard prefix.prefix(8)==magic else{throw StudioProjectFailure.invalid}
        let count=prefix.suffix(4).reduce(0){($0<<8)|Int($1)}
        guard count>0,count<=headerLimit else{throw StudioProjectFailure.invalid}
        let manifest=try exact(source,count)
        let info=try projection(manifest)
        let bytes=Int(info.source_bytes)
        let root=FileManager.default.temporaryDirectory.appendingPathComponent("Argentroom-Portable",isDirectory:true)
        let directory=root.appendingPathComponent(UUID().uuidString,isDirectory:true)
        try FileManager.default.createDirectory(at:directory,withIntermediateDirectories:true)
        var keep=false
        defer{if !keep{try? FileManager.default.removeItem(at:directory)}}
        let free=try directory.resourceValues(forKeys:[.volumeAvailableCapacityForImportantUsageKey,.volumeAvailableCapacityKey])
        if let available=free.volumeAvailableCapacityForImportantUsage ?? free.volumeAvailableCapacity.map({Int64($0)}),
           available<Int64(bytes)*3+64*1024*1024{throw StudioProjectFailure.capacity}
        let target=directory.appendingPathComponent(info.is_raw != 0 ? "source.dng":"source.jpg")
        guard FileManager.default.createFile(atPath:target.path,contents:nil) else{throw StudioProjectFailure.unavailable}
        let output=try FileHandle(forWritingTo:target)
        var closed=false
        defer{if !closed{try? output.close()}}
        var body=SHA256(),original=SHA256()
        body.update(data:prefix);body.update(data:manifest)
        var remaining=bytes,first=true
        while remaining>0 {
            let chunk=try exact(source,min(65_536,remaining))
            if first {
                first=false
                let signature=Array(chunk.prefix(4))
                let valid=info.is_raw != 0 ? signature==[73,73,42,0] || signature==[77,77,0,42]
                    : signature.prefix(3).elementsEqual([255,216,255])
                guard valid else{throw StudioProjectFailure.invalid}
            }
            try output.write(contentsOf:chunk)
            body.update(data:chunk);original.update(data:chunk);remaining-=chunk.count
        }
        guard hex(original.finalize())==string(info.source_sha256),
              try exact(source,32)==Data(body.finalize()),
              (try source.read(upToCount:1))?.isEmpty != false else{throw StudioProjectFailure.changed}
        try output.synchronize();try output.close();closed=true
        // Re-read the flushed staged bytes. No visible record, native decoder
        // or photo association can run before both hashes and EOF pass.
        let check=try FileHandle(forReadingFrom:target);defer{try? check.close()}
        var disk=SHA256(),total=0
        while let chunk=try check.read(upToCount:65_536),!chunk.isEmpty{
            try Task.checkCancellation();total+=chunk.count;disk.update(data:chunk)
        }
        guard total==bytes,hex(disk.finalize())==string(info.source_sha256)else{throw StudioProjectFailure.changed}
        let result=try CameraProjectTransfer(source:target,directory:directory,manifest:manifest,info:info)
        keep=true;return result
    }
    func workingSource()throws->StudioProjectSource{
        if isRaw {
            let doc=try RawDocument.importStoredFile(source,originalName:name)
            guard doc.sha256==hash else{throw StudioProjectFailure.changed}
            return .raw(doc)
        }
        let data=try Data(contentsOf:source)
        guard data.count==bytes,Self.hex(SHA256.hash(data:data))==hash else{throw StudioProjectFailure.changed}
        return .photo(data,name:name)
    }
}

/// A prepared transport copy, separate from the private project store. The
/// sharing controller keeps this owner alive until the system finishes.
final class OriginalCameraPackage:Identifiable,@unchecked Sendable {
    let id=UUID()
    let url:URL
    private let directory:URL
    private init(url:URL,directory:URL){self.url=url;self.directory=directory}
    deinit{try? FileManager.default.removeItem(at:directory)}
    static func make(manifest:Data,source:URL,derived:Bool=false)throws->OriginalCameraPackage{
        let info=try CameraProjectTransfer.projection(manifest)
        let (sourceHash,count,_)=try CameraProjectTransfer.sourceIdentity(manifest)
        guard manifest.count<=CameraProjectTransfer.headerLimit,count>0 else{throw StudioProjectFailure.invalid}
        let base=FileManager.default.temporaryDirectory.appendingPathComponent("Argentroom-Share",isDirectory:true)
        let directory=base.appendingPathComponent(UUID().uuidString,isDirectory:true)
        try FileManager.default.createDirectory(at:directory,withIntermediateDirectories:true)
        var keep=false
        defer{if !keep{try? FileManager.default.removeItem(at:directory)}}
        let space=try directory.resourceValues(forKeys:[.volumeAvailableCapacityForImportantUsageKey,.volumeAvailableCapacityKey])
        if let available=space.volumeAvailableCapacityForImportantUsage ?? space.volumeAvailableCapacity.map({Int64($0)}),
            available<Int64(count)+Int64(manifest.count)+64*1024*1024{throw StudioProjectFailure.capacity}
        let sourceName=withUnsafeBytes(of:info.source_name){String(decoding:$0.prefix(while:{$0 != 0}),as:UTF8.self)}
        let label=(sourceName as NSString).deletingPathExtension+(derived ? "-derived":"")+".argentroom"
        let destination=directory.appendingPathComponent(label)
        guard FileManager.default.createFile(atPath:destination.path,contents:nil) else{throw StudioProjectFailure.unavailable}
        let input=try FileHandle(forReadingFrom:source);defer{try? input.close()}
        let output=try FileHandle(forWritingTo:destination)
        var closed=false;defer{if !closed{try? output.close()}}
        var prefix=CameraProjectTransfer.magic
        var length=UInt32(manifest.count).bigEndian
        withUnsafeBytes(of:&length){prefix.append(contentsOf:$0)}
        var body=SHA256(),raw=SHA256()
        body.update(data:prefix);body.update(data:manifest)
        try output.write(contentsOf:prefix);try output.write(contentsOf:manifest)
        var total=0
        while let data=try input.read(upToCount:65_536),!data.isEmpty{
            try Task.checkCancellation()
            total+=data.count
            guard total<=count else{throw StudioProjectFailure.changed}
            raw.update(data:data);body.update(data:data);try output.write(contentsOf:data)
        }
        guard total==count,raw.finalize().map({String(format:"%02x",$0)}).joined()==sourceHash
        else{throw StudioProjectFailure.changed}
        // Footer contains the digest of the exact original prefix, manifest
        // bytes and source. Re-read the written package and verify both body
        // digest and EOF before handing it to the native share sheet.
        let footer=Data(body.finalize())
        try output.write(contentsOf:footer);try output.synchronize();try output.close();closed=true
        let verify=try FileHandle(forReadingFrom:destination);defer{try? verify.close()}
        var actual=SHA256(),left=12+manifest.count+count
        while left>0 {
            try Task.checkCancellation()
            guard let chunk=try verify.read(upToCount:min(65_536,left)),!chunk.isEmpty
            else{throw StudioProjectFailure.changed}
            actual.update(data:chunk);left-=chunk.count
        }
        guard Data(actual.finalize())==footer,try CameraProjectTransfer.exact(verify,32)==footer,
              (try verify.read(upToCount:1))?.isEmpty != false else{throw StudioProjectFailure.changed}
        keep=true;return OriginalCameraPackage(url:destination,directory:directory)
    }
}

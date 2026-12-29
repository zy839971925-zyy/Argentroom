// Select only a genuine original RAW resource. Never use an alternate JPEG.
import Foundation
import Photos
import UniformTypeIdentifiers

enum PhotoLibraryRaw {
    struct Resource:Equatable {
        enum Kind:Equatable {case photo,alternatePhoto,other}
        let kind:Kind
        let uti:String
        let filename:String
    }
    static func select(_ resources:[Resource])->Int?{
        let candidates=resources.indices.filter{index in
            let r=resources[index]
            guard r.kind != .other else{return false}
            if let type=UTType(r.uti){
                if type.conforms(to:.rawImage){return true}
                // A misleading camera filename cannot promote a declared
                // display image above the alternate sensor original.
                if type.conforms(to:.jpeg) || type.conforms(to:.png) || type.conforms(to:.heic){return false}
            }
            return RawDocument.extensions.contains(URL(fileURLWithPath:r.filename).pathExtension.lowercased())
        }
        return candidates.first(where:{resources[$0].kind == .photo}) ?? candidates.first
    }
    // The picker advertises transferable representations, not the full
    // PHAssetResource set. A selected RAW+JPEG asset may advertise JPEG first
    // (or only JPEG). Use an already-authorized resource lookup, never request
    // additional library access just because an ordinary photo was selected.
    enum ImportRoute:Equatable{
        case originalRaw(requestAccess:Bool),pickerCurrent,requireFiles
    }
    static func route(advertisedRaw:Bool,hasIdentifier:Bool,authorizedRaw:Bool?)->ImportRoute{
        if advertisedRaw{
            return hasIdentifier ? .originalRaw(requestAccess:true):.requireFiles
        }
        return hasIdentifier && authorizedRaw==true ? .originalRaw(requestAccess:false):.pickerCurrent
    }
    private static func descriptions(_ resources:[PHAssetResource])->[Resource]{
        resources.map{resource in
            Resource(kind:resource.type == .photo ? .photo:(resource.type == .alternatePhoto ? .alternatePhoto:.other),
                     uti:resource.uniformTypeIdentifier,filename:resource.originalFilename)
        }
    }
    /// nil means inaccessible/unknown, not an assertion that the selected
    /// asset lacks RAW. No permission request and no other asset enumeration.
    static func authorizedOriginalExists(_ identifier:String)->Bool?{
        let auth=PHPhotoLibrary.authorizationStatus(for:.readWrite)
        guard auth == .authorized || auth == .limited,
              let asset=PHAsset.fetchAssets(withLocalIdentifiers:[identifier],options:nil).firstObject else{return nil}
        return select(descriptions(PHAssetResource.assetResources(for:asset))) != nil
    }
    static func copySelectedAsset(_ identifier:String,requestAccess:Bool=true) async throws -> RawDocument{
        try Task.checkCancellation()
        var auth=PHPhotoLibrary.authorizationStatus(for:.readWrite)
        if requestAccess && auth == .notDetermined{
            auth=await PHPhotoLibrary.requestAuthorization(for:.readWrite)
        }
        guard auth == .authorized || auth == .limited else{
            throw StudioError.native("未获相册原始资源权限。请从“文件”导入 RAW；不会用 JPEG 替代。")
        }
        try Task.checkCancellation()
        guard let asset=PHAsset.fetchAssets(withLocalIdentifiers:[identifier],options:nil).firstObject else{
            throw StudioError.native("所选照片的原始资源不可访问。请从“文件”导入 RAW。")
        }
        let resources=PHAssetResource.assetResources(for:asset)
        guard let index=select(descriptions(resources)) else{
            throw StudioError.native("所选相片没有可识别的原始 RAW 资源。请从“文件”导入，而不是显影内嵌 JPEG。")
        }
        let resource=resources[index]
        let directory=FileManager.default.temporaryDirectory.appendingPathComponent("Argentroom-PhotoKit-"+UUID().uuidString,isDirectory:true)
        try FileManager.default.createDirectory(at:directory,withIntermediateDirectories:true)
        defer{try? FileManager.default.removeItem(at:directory)}
        let filename=URL(fileURLWithPath:resource.originalFilename).lastPathComponent
        guard !filename.isEmpty,filename != ".",filename != ".." else{throw StudioError.invalidImage}
        let file=directory.appendingPathComponent(filename)
        let options=PHAssetResourceRequestOptions()
        // Never silently upload/download. A remote-only iCloud original must
        // first be downloaded by the user/system, or chosen as a Files asset.
        options.isNetworkAccessAllowed=false
        try await withCheckedThrowingContinuation{(continuation:CheckedContinuation<Void,Error>) in
            PHAssetResourceManager.default().writeData(for:resource,toFile:file,options:options){error in
                if let failure=error as? PHPhotosError,failure.code == .networkAccessRequired{
                    continuation.resume(throwing:StudioError.native("RAW 原片尚未下载到设备。请先在相册中下载原片，或从“文件”导入。"))
                }else if let error{continuation.resume(throwing:error)}
                else{continuation.resume(returning:())}
            }
        }
        try Task.checkCancellation()
        // The private document is verified byte-for-byte by the common import
        // path, even when the provider's file extension is non-standard.
        let worker=Task.detached(priority:.userInitiated){try RawDocument.importFile(file)}
        return try await withTaskCancellationHandler(operation:{try await worker.value},onCancel:{worker.cancel()})
    }
}

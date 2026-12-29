// Argentroom — preserve the camera's exact original independently of editing.
// GPL-3.0-or-later.
import Foundation
import CryptoKit

enum CameraSource: String, CaseIterable, Identifiable, Codable, Sendable {
    case bayerRAW, appleProRAW, jpeg
    var id:String {rawValue}
    var title:String {
        switch self{case .bayerRAW:return "RAW";case .appleProRAW:return "ProRAW";case .jpeg:return "JPEG"}
    }
    var isRaw:Bool{self != .jpeg}
    var fileExtension:String{isRaw ? "dng":"jpg"}
    // This is only a container guard; AVCapturePhoto.isRawPhoto separately
    // establishes the acquisition route, and LibRaw performs actual decoding.
    func matchesContainer(_ data:Data)->Bool{
        let header=Array(data.prefix(4))
        guard header.count==4 else{return false}
        switch self{
        case .bayerRAW,.appleProRAW:return header == [0x49,0x49,0x2a,0] || header == [0x4d,0x4d,0,0x2a]
        case .jpeg:return header[0]==0xff && header[1]==0xd8 && header[2]==0xff
        }
    }
}

enum CameraOriginalStore {
    /// Writes into this app's Files-visible Documents only. No upload, photo
    /// library permission or implicit export. If processing fails, the user
    /// can still recover the camera original through Files.
    static func preserve(_ data:Data,source:CameraSource,directory:URL?=nil)throws->URL{
        guard !data.isEmpty,data.count<=512*1024*1024,source.matchesContainer(data)
        else{throw StudioError.native("相机没有返回所选格式的有效原片。")}
        let root:URL
        if let directory{root=directory}
        else{
            root=try FileManager.default.url(for:.documentDirectory,in:.userDomainMask,appropriateFor:nil,create:true)
                .appendingPathComponent("Argentroom Originals",isDirectory:true)
        }
        try FileManager.default.createDirectory(at:root,withIntermediateDirectories:true)
        let url=root.appendingPathComponent("Argentroom-\(UUID().uuidString).\(source.fileExtension)")
        var published=false
        defer{if !published{try? FileManager.default.removeItem(at:url)}}
        let expected=SHA256.hash(data:data)
        try data.write(to:url,options:.atomic)
        let handle=try FileHandle(forReadingFrom:url);defer{try? handle.close()}
        var verified=SHA256(),count=0
        while let chunk=try handle.read(upToCount:1_048_576),!chunk.isEmpty{
            count+=chunk.count;verified.update(data:chunk)
        }
        guard count==data.count,verified.finalize()==expected else{
            throw StudioError.native("原片写入校验失败，请重新拍摄。")
        }
        published=true;return url
    }
}

/// Camera metadata describes a request and actual callback independently.
/// A TIFF signature is a RAW candidate; only LibRaw establishes decodeability.
enum CameraArchiveContainer:String,Codable,Sendable {
    case jpeg,rawContainer,unknown
    var title:String {
        switch self{case .jpeg:return "JPEG";case .rawContainer:return "RAW 容器";case .unknown:return "未识别容器"}
    }
    static func identify(_ data:Data)->Self{
        if CameraSource.jpeg.matchesContainer(data){return .jpeg}
        if CameraSource.bayerRAW.matchesContainer(data){return .rawContainer}
        return .unknown
    }
    func fileExtension(providerRaw:Bool)->String{
        switch self{case .jpeg:return "jpg";case .rawContainer:return providerRaw ? "dng":"tif";case .unknown:return "bin"}
    }
}
struct CameraArchiveReceipt:Codable,Equatable,Sendable {
    let version:Int
    let id:UUID
    let fileName:String
    let bytes:Int
    let sha256:String
    let requested:CameraSource
    let container:CameraArchiveContainer
    let providerRaw:Bool
    let created:Date
    let capture:CameraCaptureEvidence? // optional for existing version-1 receipts
    let develop:CameraDevelopIntent? // frozen creative intent, never hardware AE
    var note:String? {
        if container == .unknown{return "设备返回了未识别格式，已保留原始字节。"}
        if requested.isRaw && container == .jpeg{return "请求了 \(requested.title)，设备实际返回 JPEG；不会将 JPEG 冒充 RAW。"}
        if requested == .jpeg && container == .rawContainer{return "设备实际返回 TIFF/RAW 候选容器，将由 LibRaw 验证。"}
        if container == .rawContainer && !providerRaw{return "设备未报告 RAW 标志；原始容器需由 LibRaw 验证。"}
        return nil
    }
}
enum CameraArchiveState:String,Sendable {
    case sealed,pending,unsealed,unavailable
}
struct CameraArchiveEntry:Identifiable,Sendable {
    let id:UUID
    let url:URL
    let bytes:Int
    let modified:Date
    let container:CameraArchiveContainer
    let receipt:CameraArchiveReceipt?
    let state:CameraArchiveState
    // The shutter receipt date is the display/sort date. The Files item
    // can have a different modification date, even on first publication.
    var fileModified:Date?=nil
    var canOpen:Bool{state != .unavailable && container != .unknown}
    /// An unexpected JPEG (or unidentified RAW flag) is still a private
    /// original. It must not automatically become the requested RAW workflow.
    var autoOpenMatchesShutter:Bool{
        guard canOpen,let receipt,state == .sealed else{return false}
        return receipt.requested.isRaw ? (receipt.providerRaw && container == .rawContainer) :
            (!receipt.providerRaw && container == .jpeg)
    }
    var detail:String {
        switch state {
        case .sealed:return "已与首次原片 SHA-256 绑定 · 打开时再次核验"
        case .pending:return "中断拍摄 · 已记录原片身份与预设，等待核验恢复"
        case .unsealed:return "旧原片或中断恢复 · 无首次封存凭证"
        case .unavailable:return "原片或凭证不匹配 · 不会覆盖或删除"
        }
    }
}
enum CameraArchivedInput:Sendable {
    case raw(RawDocument)
    case jpeg(Data)
}

extension CameraOriginalStore {
    private static let sourceLimit=512*1024*1024
    private static let receiptLimit=8192
    private static func originalsDirectory()throws->URL{
        try FileManager.default.url(for:.documentDirectory,in:.userDomainMask,appropriateFor:nil,create:true)
            .appendingPathComponent("Argentroom Originals",isDirectory:true)
    }
    private static func receiptsDirectory()throws->URL{
        try FileManager.default.url(for:.applicationSupportDirectory,in:.userDomainMask,appropriateFor:nil,create:true)
            .appendingPathComponent("Argentroom Camera Receipts",isDirectory:true)
    }
    private static func shaString<D:Digest>(_ digest:D)->String{digest.map{String(format:"%02x",$0)}.joined()}
    private static func hashFile(_ url:URL)throws->(Int,String){
        let values=try url.resourceValues(forKeys:[.isRegularFileKey,.isSymbolicLinkKey,.fileSizeKey])
        guard values.isRegularFile==true,values.isSymbolicLink != true,
              let length=values.fileSize,length>0,length<=sourceLimit else{throw StudioError.invalidImage}
        let handle=try FileHandle(forReadingFrom:url);defer{try? handle.close()}
        var digest=SHA256(),count=0
        while let chunk=try handle.read(upToCount:1_048_576),!chunk.isEmpty{
            count+=chunk.count;guard count<=sourceLimit else{throw StudioError.invalidImage}
            digest.update(data:chunk)
        }
        guard count==length else{throw StudioError.native("原片长度在核验时发生变化。")}
        return (count,shaString(digest.finalize()))
    }
    /// Unlike the old strict-format convenience method, preserve the actual
    /// bytes even if the camera provider does not return the requested kind.
    /// A failed receipt commit does not delete an already written camera file.
    static func archive(_ data:Data,requested:CameraSource,providerRaw:Bool,
                        directory:URL?=nil,receiptDirectory:URL?=nil,capture:CameraCaptureEvidence?=nil,
                        develop:CameraDevelopIntent?=nil,beforeReceiptPublication:(()throws->Void)?=nil)throws->CameraArchiveEntry{
        guard !data.isEmpty,data.count<=sourceLimit else{throw StudioError.native("相机没有返回可保全的原片字节。")}
        let root=try directory ?? originalsDirectory(), receipts=try receiptDirectory ?? receiptsDirectory()
        try FileManager.default.createDirectory(at:root,withIntermediateDirectories:true)
        let container=CameraArchiveContainer.identify(data),id=UUID(),date=Date()
        let fileName="Argentroom-\(id.uuidString).\(container.fileExtension(providerRaw:providerRaw))"
        let url=root.appendingPathComponent(fileName)
        let evidence=CameraArchiveReceipt(version:1,id:id,fileName:fileName,bytes:data.count,sha256:shaString(SHA256.hash(data:data)),
            requested:requested,container:container,providerRaw:providerRaw,created:date,
            capture:capture?.valid == true ? capture:nil,
            // Keep an explicit unresolved marker for invalid optional user
            // metadata; never lose the delivered original or silently fake
            // an old receipt. The normal shutter only admits valid intents.
            develop:develop.map{$0.valid ? $0:CameraDevelopIntent(version:0,film:"")})
        let fm=FileManager.default
        // The camera callback has delivered the *actual* complete bytes.
        // Record that exact SHA, length and immutable creative intent before
        // writing the source. This is a pending witness, not a sealed photo.
        // If private metadata storage fails, still preserve the original.
        let receiptURL=receipts.appendingPathComponent(id.uuidString+".json")
        let pendingURL=receipts.appendingPathComponent(id.uuidString+".pending.json")
        guard !fm.fileExists(atPath:receiptURL.path),!fm.fileExists(atPath:pendingURL.path),!fm.fileExists(atPath:url.path) else{
            throw StudioError.native("原片标识或中断记录冲突。")
        }
        var staged=false
        do{
            try fm.createDirectory(at:receipts,withIntermediateDirectories:true)
            try writeReceiptRecord(evidence,to:pendingURL)
            staged=true
        }catch{ /* source preservation takes priority over private metadata */ }
        guard !fm.fileExists(atPath:url.path) else{throw StudioError.native("原片标识冲突。")}
        try data.write(to:url,options:.atomic)
        let written=try hashFile(url)
        guard written.0==evidence.bytes,written.1==evidence.sha256 else{
            throw StudioError.native("相机原片写入核验未通过；文件已保留，不会误认成已封存原片。")
        }
        let handle=try FileHandle(forUpdating:url);defer{try? handle.close()}
        try handle.synchronize()
        // Tests may inject the real process-abort boundary here. The
        // production call has no callback and publishes only this source.
        try beforeReceiptPublication?()
        if staged{try publishPending(evidence,root:receipts)}
        else{
            try fm.createDirectory(at:receipts,withIntermediateDirectories:true)
            try writeReceiptRecord(evidence,to:receiptURL)
        }
        return CameraArchiveEntry(id:id,url:url,bytes:data.count,modified:date,container:container,receipt:evidence,state:.sealed)
    }
    private static func writeReceiptRecord(_ record:CameraArchiveReceipt,to url:URL)throws{
        guard !FileManager.default.fileExists(atPath:url.path) else{throw StudioError.native("原片凭证冲突。")}
        let encoder=JSONEncoder();encoder.outputFormatting=[.sortedKeys]
        let payload=try encoder.encode(record)
        guard payload.count<=receiptLimit else{throw StudioError.invalidImage}
        try payload.write(to:url,options:.atomic)
        let handle=try FileHandle(forUpdating:url);defer{try? handle.close()}
        try handle.synchronize()
        guard try readReceipt(url,id:record.id,fileName:record.fileName)==record else{
            throw StudioError.native("相机原片凭证未能提交；请从原片档案恢复。")
        }
    }
    private static func publishPending(_ record:CameraArchiveReceipt,root:URL)throws{
        let fm=FileManager.default,final=root.appendingPathComponent(record.id.uuidString+".json"),
            pending=root.appendingPathComponent(record.id.uuidString+".pending.json")
        if fm.fileExists(atPath:final.path){
            guard try readReceipt(final,id:record.id,fileName:record.fileName)==record else{
                throw StudioError.native("相机原片已有不同封存凭证。")
            }
            return
        }
        guard try readReceipt(pending,id:record.id,fileName:record.fileName)==record else{
            throw StudioError.native("相机原片中断记录已变化。")
        }
        // Same private directory, atomic no-overwrite promotion. The file
        // data and receipt data were separately synchronized. A later
        // launch never trusts the name alone, even after promotion.
        try fm.moveItem(at:pending,to:final)
        guard try readReceipt(final,id:record.id,fileName:record.fileName)==record else{
            throw StudioError.native("相机原片封存凭证不匹配。")
        }
    }
    /// A verified snapshot may still be opened if the file system could
    /// not promote its receipt, but only while the same durable pending
    /// witness remains. Never ignore a conflicting final receipt.
    private static func finishVerifiedRecovery(_ record:CameraArchiveReceipt,root:URL)throws{
        do{try publishPending(record,root:root)}
        catch{
            let final=root.appendingPathComponent(record.id.uuidString+".json")
            let pending=root.appendingPathComponent(record.id.uuidString+".pending.json")
            let actual=FileManager.default.fileExists(atPath:final.path) ? final:pending
            guard try readReceipt(actual,id:record.id,fileName:record.fileName)==record else{throw error}
        }
    }
    private static func readReceipt(_ url:URL,id:UUID,fileName:String)throws->CameraArchiveReceipt{
        let values=try url.resourceValues(forKeys:[.isRegularFileKey,.isSymbolicLinkKey,.fileSizeKey])
        guard values.isRegularFile==true,values.isSymbolicLink != true,
              let size=values.fileSize,size>0,size<=receiptLimit else{throw StudioError.invalidImage}
        let bytes=try Data(contentsOf:url);guard bytes.count==size else{throw StudioError.invalidImage}
        let result=try JSONDecoder().decode(CameraArchiveReceipt.self,from:bytes)
        guard result.version==1,result.id==id,result.fileName==fileName,result.bytes>0,result.bytes<=sourceLimit,
              result.sha256.range(of:"^[a-f0-9]{64}$",options:.regularExpression) != nil,
              result.capture?.valid ?? true,
              (fileName as NSString).pathExtension==result.container.fileExtension(providerRaw:result.providerRaw)
              else{throw StudioError.native("相机原片凭证不匹配。")}
        return result
    }
    /// Listing is metadata-only; opening rechecks the complete file SHA.
    static func list(directory:URL?=nil,receiptDirectory:URL?=nil)throws->[CameraArchiveEntry]{
        let root=try directory ?? originalsDirectory(),receipts=try receiptDirectory ?? receiptsDirectory()
        let fm=FileManager.default
        guard fm.fileExists(atPath:root.path) else{return []}
        var receiptIsDir:ObjCBool=false
        let receiptRootExists=fm.fileExists(atPath:receipts.path,isDirectory:&receiptIsDir)
        let files=try fm.contentsOfDirectory(at:root,includingPropertiesForKeys:[.isRegularFileKey,.isSymbolicLinkKey,.fileSizeKey,.contentModificationDateKey],options:.skipsHiddenFiles)
        return files.compactMap { url in
            let base=url.deletingPathExtension().lastPathComponent
            guard base.hasPrefix("Argentroom-"),let id=UUID(uuidString:String(base.dropFirst(11))),
                  let v=try? url.resourceValues(forKeys:[.isRegularFileKey,.isSymbolicLinkKey,.fileSizeKey,.contentModificationDateKey]),
                  v.isRegularFile==true,v.isSymbolicLink != true,let size=v.fileSize,size>0,size<=sourceLimit else{return nil}
            let ext=url.pathExtension.lowercased()
            let legacy:CameraArchiveContainer=ext=="jpg" ? .jpeg:((ext=="dng"||ext=="tif") ? .rawContainer:.unknown)
            let receiptURL=receipts.appendingPathComponent(id.uuidString+".json")
            let pendingURL=receipts.appendingPathComponent(id.uuidString+".pending.json")
            let present=fm.fileExists(atPath:receiptURL.path),pendingPresent=fm.fileExists(atPath:pendingURL.path)
            // A damaged final receipt never falls back to older pending
            // metadata. Pending is a distinct not-yet-verified state.
            let candidate=present ? receiptURL:pendingURL
            let receipt=(present||pendingPresent) ? try? readReceipt(candidate,id:id,fileName:url.lastPathComponent):nil
            let state:CameraArchiveState
    // The shutter receipt date is the display/sort date. The Files item
    // can have a different modification date, even on first publication.
    var fileModified:Date?=nil
            if (receiptRootExists && !receiptIsDir.boolValue) || ((present||pendingPresent) && receipt==nil) ||
                (receipt != nil && receipt?.bytes != size){state = .unavailable}
            else if present{state = .sealed}
            else if pendingPresent{state = .pending}
            else{state = .unsealed}
            return CameraArchiveEntry(id:id,url:url,bytes:size,modified:receipt?.created ?? v.contentModificationDate ?? .distantPast,
                container:receipt?.container ?? legacy,receipt:receipt,state:state,fileModified:v.contentModificationDate)
        }.sorted{$0.modified>$1.modified}
    }
    /// Snapshot under the provider coordinator and verify the actual bytes
    /// handed to the renderer. Reading a pathname twice alone is not proof.
    static func open(_ entry:CameraArchiveEntry,receiptDirectory:URL?=nil)throws->CameraArchivedInput{
        guard entry.canOpen else{throw StudioError.native("该相机原片无法以原身份打开，文件仍保留。")}
        let root=try receiptDirectory ?? receiptsDirectory()
        let final=root.appendingPathComponent(entry.id.uuidString+".json")
        let pending=root.appendingPathComponent(entry.id.uuidString+".pending.json")
        let fm=FileManager.default
        var expected:String?,recovery:CameraArchiveReceipt?
        if entry.state == .sealed || entry.state == .pending{
            let current=entry.state == .sealed || fm.fileExists(atPath:final.path) ? final:pending
            let record=try readReceipt(current,id:entry.id,fileName:entry.url.lastPathComponent)
            guard record==entry.receipt else{throw StudioError.native("相机原片凭证已变化。")}
            expected=record.sha256
            if entry.state == .pending{recovery=record}
        }else{
            // A formerly unsealed list row must not bypass a new hashed
            // receipt or failed pending witness which appeared since listing.
            var isDirectory:ObjCBool=false
            let rootPresent=fm.fileExists(atPath:root.path,isDirectory:&isDirectory)
            guard (!rootPresent||isDirectory.boolValue),!fm.fileExists(atPath:final.path),!fm.fileExists(atPath:pending.path)else{
                throw StudioError.native("原片出现新凭证，请重新打开。")
            }
        }
        let values=try entry.url.resourceValues(forKeys:[.isRegularFileKey,.isSymbolicLinkKey,.fileSizeKey])
        guard values.isRegularFile==true,values.isSymbolicLink != true,values.fileSize==entry.bytes else{
            throw StudioError.native("相机原片尺寸已变化，文件仍保留。")
        }
        if entry.container == .rawContainer{
            let doc=try RawDocument.importFile(entry.url)
            if let expected,doc.sha256 != expected{throw StudioError.native("相机原片与首次封存 SHA-256 不匹配。")}
            try Task.checkCancellation()
            if let recovery{try finishVerifiedRecovery(recovery,root:root)}
            return .raw(doc)
        }
        let access=ProviderFileRead(entry.url);defer{access.close()}
        let data=try access.coordinated { url in
            let size=try url.resourceValues(forKeys:[.fileSizeKey]).fileSize
            guard size==entry.bytes,entry.bytes<=sourceLimit else{throw StudioError.invalidImage}
            try Task.checkCancellation()
            let input=try FileHandle(forReadingFrom:url);defer{try? input.close()}
            var data=Data();data.reserveCapacity(min(entry.bytes,16*1024*1024))
            while let chunk=try input.read(upToCount:1_048_576),!chunk.isEmpty{
                try Task.checkCancellation()
                guard data.count+chunk.count<=entry.bytes else{throw StudioError.invalidImage}
                data.append(chunk)
            }
            guard data.count==size,CameraArchiveContainer.identify(data) == .jpeg else{throw StudioError.invalidImage}
            return data
        }
        if let expected,shaString(SHA256.hash(data:data)) != expected{throw StudioError.native("相机原片与首次封存 SHA-256 不匹配。")}
        try Task.checkCancellation()
        if let recovery{try finishVerifiedRecovery(recovery,root:root)}
        return .jpeg(data)
    }
}

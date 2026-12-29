// SPDX-License-Identifier: GPL-3.0-or-later
import Foundation
import CryptoKit

struct ForeignRecipeReceipt:Codable,Equatable,Sendable {
    let sha256:String
    let byteCount:Int
    let compatibility:String
}
struct StudioProject:Identifiable,Codable,Equatable,Sendable {
    let id:UUID
    let name:String
    let originalName:String
    let sourceHash:String
    let sourceBytes:Int
    let isRaw:Bool
    let recipe:Recipe
    let pixelCeiling:Int
    let created:Date
    let modified:Date
    var foreignRecipe:ForeignRecipeReceipt? = nil
}

enum StudioProjectSource:Sendable {
    case raw(RawDocument)
    case photo(Data,name:String)
}

enum StudioProjectFailure:LocalizedError {
    case unavailable,invalid,capacity,missing,changed,wrongSource,conflict,unverifiedOwners
    var errorDescription:String? {
        switch self {
        case .unavailable:return "暗房工程储存不可用。"
        case .invalid:return "工程记录无效或版本不受支持。"
        case .capacity:return "工程空间不足，请先清理不需要的工程。"
        case .missing:return "未找到该工程或其原始文件。"
        case .changed:return "工程原始文件的校验不一致，未进行覆盖。"
        case .wrongSource:return "当前原片不属于该工程，请另存为新工程。"
        case .conflict:return "工程已在其他窗口更新。请重新打开，或将当前调整另存为新版本。"
        case .unverifiedOwners:return "部分工程暂时无法核验，无法确认原片归属。未删除工程或原片。"
        }
    }
}

/// Explicitly saved personal projects only. Identical original bytes are
/// shared within the private store; each recipe manifest is independent.
/// Never modify a provider's or the camera roll's user-owned source.
final class StudioProjectStore:@unchecked Sendable {
    private struct Manifest:Codable {
        let schema:String
        let version:Int
        let project:StudioProject
    }
    static let maximumProjects=96
    static let maximumSourceBytes=512*1024*1024
    private static let lock=NSLock()
    private let root:URL?
    init(root:URL?=FileManager.default.urls(for:.applicationSupportDirectory,in:.userDomainMask).first?
        .appendingPathComponent("Argentroom/Projects",isDirectory:true)){self.root=root}
    private func folders()throws->(URL,URL){
        guard let root else{throw StudioProjectFailure.unavailable}
        return(root.appendingPathComponent("records",isDirectory:true),root.appendingPathComponent("originals",isDirectory:true))
    }
    private static func cleanTitle(_ value:String)throws->String {
        let trimmed=value.trimmingCharacters(in:.whitespacesAndNewlines)
        guard !trimmed.isEmpty,trimmed.count<=60,trimmed.unicodeScalars.allSatisfy({!CharacterSet.controlCharacters.contains($0)})
        else{throw StudioProjectFailure.invalid}
        return trimmed
    }
    private static func cleanOriginal(_ name:String)throws->String{
        let value=(name as NSString).lastPathComponent
        guard !value.isEmpty,value != ".",value != "..",value.utf8.count<=255,
              value.unicodeScalars.allSatisfy({!CharacterSet.controlCharacters.contains($0)})
        else{throw StudioProjectFailure.invalid}
        return value
    }
    private static func validHash(_ value:String)->Bool{
        value.utf8.count==64 && value.utf8.allSatisfy{(48...57).contains($0)||(97...102).contains($0)}
    }
    private static func validate(_ project:StudioProject)throws {
        guard try cleanTitle(project.name)==project.name,
              try cleanOriginal(project.originalName)==project.originalName,
              validHash(project.sourceHash),project.sourceBytes>0,project.sourceBytes<=maximumSourceBytes,
              [3_000_000,6_000_000,12_000_000,24_000_000].contains(project.pixelCeiling),
              project.created.timeIntervalSinceReferenceDate.isFinite,
              project.modified.timeIntervalSinceReferenceDate.isFinite,
              project.modified>=project.created else{throw StudioProjectFailure.invalid}
        if let receipt=project.foreignRecipe{
            guard validHash(receipt.sha256),receipt.byteCount>0,
                receipt.byteCount<=CameraProjectTransfer.headerLimit,receipt.compatibility.utf8.count<=2048
            else{throw StudioProjectFailure.invalid}
        }
        try StudioLookStore.validate(project.recipe)
    }
    private func manifestURL(_ id:UUID,in records:URL)->URL{
        records.appendingPathComponent(id.uuidString+".json")
    }
    private func foreignURL(_ id:UUID,in records:URL)->URL{
        records.appendingPathComponent(id.uuidString+".camera-manifest")
    }
    private func sourceURL(_ hash:String,in originals:URL)->URL{
        originals.appendingPathComponent(hash+".bytes")
    }
    private func readManifest(_ file:URL)throws->StudioProject{
        let size=try file.resourceValues(forKeys:[.fileSizeKey,.isRegularFileKey,.isSymbolicLinkKey])
        guard size.isRegularFile==true,size.isSymbolicLink != true,
              let count=size.fileSize,count>0,count<=32_768 else{throw StudioProjectFailure.invalid}
        let doc:Manifest
        do{doc=try JSONDecoder().decode(Manifest.self,from:Data(contentsOf:file))}
        catch{throw StudioProjectFailure.invalid}
        guard doc.schema=="org.argentroom.apple.studio-project",doc.version==1,
              file.deletingPathExtension().lastPathComponent==doc.project.id.uuidString
        else{throw StudioProjectFailure.invalid}
        try Self.validate(doc.project)
        return doc.project
    }
    struct Catalog:Sendable {
        let projects:[StudioProject]
        let unreadable:Int
        var warning:String?{
            unreadable==0 ? nil:"\(unreadable) 份工程暂时无法读取，已保留原文件。其他工程仍可使用。"
        }
    }
    /// One damaged or newer manifest must not hide unrelated projects.
    /// Unknown owners still count against capacity and protect shared bytes.
    private func readCatalog(_ records:URL)throws->Catalog{
        guard FileManager.default.fileExists(atPath:records.path) else{return Catalog(projects:[],unreadable:0)}
        let files=try FileManager.default.contentsOfDirectory(at:records,includingPropertiesForKeys:[.isRegularFileKey],options:[.skipsHiddenFiles])
            .filter{$0.pathExtension=="json"}
        guard files.count<=Self.maximumProjects else{throw StudioProjectFailure.capacity}
        var projects=[StudioProject]()
        for file in files{
            try Task.checkCancellation()
            do{projects.append(try readManifest(file))}
            catch is CancellationError{throw CancellationError()}
            catch{continue}
        }
        projects.sort{
            if $0.modified != $1.modified{return $0.modified>$1.modified}
            return $0.id.uuidString<$1.id.uuidString
        }
        return Catalog(projects:projects,unreadable:files.count-projects.count)
    }
    func catalog()throws->Catalog{
        Self.lock.lock();defer{Self.lock.unlock()}
        return try readCatalog(folders().0)
    }
    func list()throws->[StudioProject]{try catalog().projects}
    /// Stream hash and optional copy, never relying on filename or write
    /// completion as content identity. Limits and cancellation apply to both.
    private static func digest(_ file:URL,copyTo output:FileHandle?=nil)throws->(String,Int){
        let values=try file.resourceValues(forKeys:[.isRegularFileKey,.isSymbolicLinkKey,.fileSizeKey])
        guard values.isRegularFile==true,values.isSymbolicLink != true,
              let size=values.fileSize,size>0,size<=maximumSourceBytes else{throw StudioProjectFailure.invalid}
        let input=try FileHandle(forReadingFrom:file);defer{try? input.close()}
        var hash=SHA256(),bytes=0
        while let data=try input.read(upToCount:1_048_576),!data.isEmpty{
            try Task.checkCancellation()
            bytes+=data.count
            guard bytes<=maximumSourceBytes else{throw StudioProjectFailure.capacity}
            hash.update(data:data)
            if let output{try output.write(contentsOf:data)}
        }
        guard bytes==size else{throw StudioProjectFailure.changed}
        return(hash.finalize().map{String(format:"%02x",$0)}.joined(),bytes)
    }
    private static func verify(_ source:URL,project:StudioProject)throws{
        let (sha,count)=try digest(source)
        guard sha==project.sourceHash,count==project.sourceBytes else{throw StudioProjectFailure.changed}
    }
    private func write(_ project:StudioProject,in records:URL)throws{
        try Self.validate(project)
        let enc=JSONEncoder();enc.outputFormatting=[.prettyPrinted,.sortedKeys]
        let data=try enc.encode(Manifest(schema:"org.argentroom.apple.studio-project",version:1,project:project))
        guard data.count<=32_768 else{throw StudioProjectFailure.invalid}
        try Task.checkCancellation()
        try data.write(to:manifestURL(project.id,in:records),options:[.atomic,.completeFileProtectionUntilFirstUserAuthentication])
    }
    func save(name:String,source:StudioProjectSource,recipe:Recipe,pixelCeiling:Int,updating id:UUID?=nil,expected:StudioProject?=nil,foreignManifest:Data?=nil,compatibility:String="")throws->StudioProject{
        Self.lock.lock();defer{Self.lock.unlock()}
        let (records,originals)=try folders()
        try Task.checkCancellation()
        let catalog=try readCatalog(records)
        let list=catalog.projects
        let title=try Self.cleanTitle(name)
        try StudioLookStore.validate(recipe)
        guard [3_000_000,6_000_000,12_000_000,24_000_000].contains(pixelCeiling) else{throw StudioProjectFailure.invalid}
        let prior=id.flatMap{id in list.first{$0.id==id}}
        if id != nil && prior==nil{throw StudioProjectFailure.missing}
        // Compare the whole revision under the same lock as publication.
        // Independent iPad windows may have opened the same original.
        if let expected,prior != expected{throw StudioProjectFailure.conflict}
        if prior==nil && list.count+catalog.unreadable>=Self.maximumProjects{throw StudioProjectFailure.capacity}
        let originalName:String,knownHash:String,bytes:Int,raw:Bool
        switch source{
        case .raw(let doc):
            originalName=try Self.cleanOriginal(doc.name);raw=true;knownHash=doc.sha256
            let values=try doc.url.resourceValues(forKeys:[.fileSizeKey])
            bytes=values.fileSize ?? 0
        case .photo(let data,let name):
            guard data.count>0,data.count<=Self.maximumSourceBytes else{throw StudioProjectFailure.capacity}
            originalName=try Self.cleanOriginal(name);raw=false;bytes=data.count
            knownHash=SHA256.hash(data:data).map{String(format:"%02x",$0)}.joined()
        }
        guard Self.validHash(knownHash),bytes>0,bytes<=Self.maximumSourceBytes else{throw StudioProjectFailure.invalid}
        if let prior,prior.sourceHash != knownHash || prior.sourceBytes != bytes || prior.isRaw != raw{throw StudioProjectFailure.wrongSource}
        try FileManager.default.createDirectory(at:records,withIntermediateDirectories:true)
        try FileManager.default.createDirectory(at:originals,withIntermediateDirectories:true)
        let target=sourceURL(knownHash,in:originals)
        let now=Date()
        var project=StudioProject(id:prior?.id ?? UUID(),name:title,originalName:prior?.originalName ?? originalName,
            sourceHash:knownHash,sourceBytes:bytes,isRaw:raw,recipe:recipe,pixelCeiling:pixelCeiling,
            created:prior?.created ?? now,modified:max(prior?.created ?? now,now))
        // Original Android recipe and native working recipe have separate
        // immutable identity; further Apple saves cannot rewrite the former.
        project.foreignRecipe=prior?.foreignRecipe
        if let prior,prior.foreignRecipe != nil{_=try verifiedForeign(prior,in:records)}
        var ownsForeign=false,committed=false
        let foreign=foreignURL(project.id,in:records)
        defer{if ownsForeign && !committed{try? FileManager.default.removeItem(at:foreign)}}
        if let manifest=foreignManifest{
            guard prior==nil,!manifest.isEmpty,manifest.count<=CameraProjectTransfer.headerLimit else{throw StudioProjectFailure.invalid}
            let (sha,count,isRaw)=try CameraProjectTransfer.sourceIdentity(manifest)
            guard sha==knownHash,count==bytes,isRaw==raw else{throw StudioProjectFailure.wrongSource}
            let receipt=ForeignRecipeReceipt(sha256:SHA256.hash(data:manifest).map{String(format:"%02x",$0)}.joined(),
                byteCount:manifest.count,compatibility:compatibility)
            try manifest.write(to:foreign,options:[.atomic,.completeFileProtectionUntilFirstUserAuthentication])
            ownsForeign=true;project.foreignRecipe=receipt
        }
        if FileManager.default.fileExists(atPath:target.path){
            try Self.verify(target,project:project)
            try write(project,in:records);committed=true;return project
        }
        let free=try originals.resourceValues(forKeys:[.volumeAvailableCapacityForImportantUsageKey,.volumeAvailableCapacityKey])
        if let available=free.volumeAvailableCapacityForImportantUsage ?? free.volumeAvailableCapacity.map({Int64($0)}),
           available<Int64(bytes)+64*1024*1024{throw StudioProjectFailure.capacity}
        let temp=originals.appendingPathComponent("."+UUID().uuidString+".part")
        var published=false,ownsTarget=false
        defer{
            try? FileManager.default.removeItem(at:temp)
            if ownsTarget && !published{try? FileManager.default.removeItem(at:target)}
        }
        switch source{
        case .raw(let doc):
            guard FileManager.default.createFile(atPath:temp.path,contents:nil) else{throw StudioProjectFailure.unavailable}
            let out=try FileHandle(forWritingTo:temp);defer{try? out.close()}
            let (sha,count)=try Self.digest(doc.url,copyTo:out)
            guard sha==knownHash,count==bytes else{throw StudioProjectFailure.changed}
            try out.synchronize()
        case .photo(let data,_):
            try data.write(to:temp,options:[.atomic,.completeFileProtectionUntilFirstUserAuthentication])
        }
        try Self.verify(temp,project:project)
        try Task.checkCancellation()
        try FileManager.default.moveItem(at:temp,to:target)
        ownsTarget=true
        try write(project,in:records)
        published=true;committed=true
        return project
    }
    private func verifiedForeign(_ project:StudioProject,in records:URL)throws->Data{
        guard let receipt=project.foreignRecipe else{throw StudioProjectFailure.missing}
        let file=foreignURL(project.id,in:records)
        let values=try file.resourceValues(forKeys:[.fileSizeKey,.isRegularFileKey,.isSymbolicLinkKey])
        guard values.isRegularFile==true,values.isSymbolicLink != true,values.fileSize==receipt.byteCount else{throw StudioProjectFailure.changed}
        let data=try Data(contentsOf:file)
        guard data.count==receipt.byteCount,
            SHA256.hash(data:data).map({String(format:"%02x",$0)}).joined()==receipt.sha256 else{throw StudioProjectFailure.changed}
        let (hash,count,raw)=try CameraProjectTransfer.sourceIdentity(data)
        guard hash==project.sourceHash,count==project.sourceBytes,raw==project.isRaw else{throw StudioProjectFailure.changed}
        return data
    }
    func originalForeignManifestForNewVersion(_ id:UUID)throws->(Data,String)?{
        Self.lock.lock();defer{Self.lock.unlock()}
        let (records,originals)=try folders()
        let project=try readManifest(manifestURL(id,in:records))
        guard let receipt=project.foreignRecipe else{return nil}
        let manifest=try verifiedForeign(project,in:records)
        try Self.verify(sourceURL(project.sourceHash,in:originals),project:project)
        return(manifest,receipt.compatibility)
    }
    // The untouched Android manifest is paired with its verified source,
    // never with a modified native recipe or a different photograph.
    func prepareOriginalAndroidPackage(_ id:UUID)throws->OriginalCameraPackage{
        Self.lock.lock();defer{Self.lock.unlock()}
        let (records,originals)=try folders()
        let project=try readManifest(manifestURL(id,in:records))
        let manifest=try verifiedForeign(project,in:records)
        let source=sourceURL(project.sourceHash,in:originals)
        try Self.verify(source,project:project)
        return try OriginalCameraPackage.make(manifest:manifest,source:source)
    }
    func prepareDerivedAndroidPackage(_ id:UUID,recipe:Recipe,uprightWidth:Int,uprightHeight:Int)throws->OriginalCameraPackage{
        Self.lock.lock();defer{Self.lock.unlock()}
        let (records,originals)=try folders()
        let project=try readManifest(manifestURL(id,in:records))
        let original=try verifiedForeign(project,in:records)
        let edited=try CameraProjectTransfer.derivedManifest(original,current:recipe,
            uprightWidth:uprightWidth,uprightHeight:uprightHeight)
        let source=sourceURL(project.sourceHash,in:originals)
        try Self.verify(source,project:project)
        return try OriginalCameraPackage.make(manifest:edited,source:source,derived:true)
    }
    /// An independently owned working source. RAW is copied into a temporary
    /// immutable snapshot while the store lock protects it from deletion.
    /// Ordinary data is independent of the on-disk project file.
    func reopen(_ id:UUID)throws->(StudioProject,StudioProjectSource){
        Self.lock.lock();defer{Self.lock.unlock()}
        let (records,originals)=try folders()
        guard FileManager.default.fileExists(atPath:manifestURL(id,in:records).path) else{throw StudioProjectFailure.missing}
        let project=try readManifest(manifestURL(id,in:records))
        let source=sourceURL(project.sourceHash,in:originals)
        if project.foreignRecipe != nil { _=try verifiedForeign(project,in:records) }
        if project.isRaw{
            guard try source.resourceValues(forKeys:[.fileSizeKey]).fileSize==project.sourceBytes else{throw StudioProjectFailure.changed}
            let working=try RawDocument.importStoredFile(source,originalName:project.originalName)
            guard working.sha256==project.sourceHash else{throw StudioProjectFailure.changed}
            return(project,.raw(working))
        }
        let values=try source.resourceValues(forKeys:[.fileSizeKey,.isRegularFileKey,.isSymbolicLinkKey])
        guard values.isRegularFile==true,values.isSymbolicLink != true,values.fileSize==project.sourceBytes else{throw StudioProjectFailure.changed}
        let data=try Data(contentsOf:source)
        guard data.count==project.sourceBytes,
              SHA256.hash(data:data).map({String(format:"%02x",$0)}).joined()==project.sourceHash
        else{throw StudioProjectFailure.changed}
        return(project,.photo(data,name:project.originalName))
    }
    /// Explicit deletion of a project. Re-read every manifest under the
    /// lock; never remove a shared original while another project owns it.
    func remove(_ id:UUID,expected:StudioProject?=nil)throws{
        Self.lock.lock();defer{Self.lock.unlock()}
        let (records,originals)=try folders()
        let catalog=try readCatalog(records)
        let list=catalog.projects
        guard let project=list.first(where:{$0.id==id}) else{throw StudioProjectFailure.missing}
        if let expected,project != expected{throw StudioProjectFailure.conflict}
        let shared=list.contains{$0.id != id && $0.sourceHash==project.sourceHash}
        guard shared || catalog.unreadable==0 else{throw StudioProjectFailure.unverifiedOwners}
        try Task.checkCancellation()
        try FileManager.default.removeItem(at:manifestURL(id,in:records))
        if project.foreignRecipe != nil {try? FileManager.default.removeItem(at:foreignURL(id,in:records))}
        if !shared{
            let source=sourceURL(project.sourceHash,in:originals)
            // A bad/unavailable source is never followed or recursively erased.
            do{
                try Self.verify(source,project:project)
                try FileManager.default.removeItem(at:source)
            }catch{/* Retain unverifiable bytes for private recovery. */}
        }
    }
}

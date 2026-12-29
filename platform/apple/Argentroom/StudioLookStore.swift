// Argentroom — local personal film looks, no source image or identity stored.
// GPL-3.0-or-later.
import Foundation

struct StudioLook: Codable,Identifiable,Equatable {
    let id:UUID
    let name:String
    let recipe:Recipe
    let created:Date
}

enum StudioLookError:LocalizedError{
    case unavailable,invalidName,duplicate,invalidRecipe,invalidDocument,capacity,unsupported
    var errorDescription:String?{
        switch self{
        case .unavailable:return "设备上的配方库暂时不可用。"
        case .invalidName:return "名称须为 1–48 个可见字符。"
        case .duplicate:return "已存在同名配方，请换一个名称。"
        case .invalidRecipe:return "该配方包含无效或当前不可用的显影参数。"
        case .invalidDocument:return "原配方库内容无法校验，已保留原文件，没有覆盖。"
        case .capacity:return "个人配方库最多保存 64 项，请先整理现有配方。"
        case .unsupported:return "此配方库由较新版本创建，当前版本不会覆盖它。"
        }
    }
}

struct StudioLookStore {
    static let maximumLooks=64
    static let maximumBytes=128*1024
    private static let mutationLock=NSLock()
    let file:URL?
    init(directory:URL?=FileManager.default.urls(for:.applicationSupportDirectory,in:.userDomainMask).first?.appendingPathComponent("Argentroom",isDirectory:true)){
        self.file=directory?.appendingPathComponent("StudioLooks-v1.json")
    }
    private struct Document:Codable {
        let schema:String
        let version:Int
        let looks:[StudioLook]
    }
    static func cleanedName(_ input:String)throws->String{
        let name=input.trimmingCharacters(in:.whitespacesAndNewlines)
        guard !name.isEmpty,name.count<=48,
              !name.unicodeScalars.contains(where:{CharacterSet.controlCharacters.contains($0)})
        else{throw StudioLookError.invalidName}
        return name
    }
    static func nameKey(_ name:String)->String{
        name.folding(options:.caseInsensitive,locale:Locale(identifier:"en_US_POSIX"))
    }
    static func validate(_ recipe:Recipe)throws{
        func id(_ value:String)->Bool{
            !value.isEmpty && value.utf8.count<=100 &&
            value.utf8.allSatisfy{(65...90).contains($0)||(97...122).contains($0)||(48...57).contains($0)||$0==45||$0==95}
        }
        func inRange(_ value:Double,_ range:ClosedRange<Double>)->Bool{value.isFinite && range.contains(value)}
        guard id(recipe.film),(recipe.paperID.isEmpty || id(recipe.paperID)),
              inRange(recipe.filmEV,-4...4),inRange(recipe.paperEV,-3...3),
              inRange(recipe.highlights,-100...100),inRange(recipe.shadows,-100...100),
              inRange(recipe.whites,-100...100),inRange(recipe.blacks,-100...100),
              inRange(recipe.halo,0...4),inRange(recipe.headroom,0...8),recipe.rawSettings.valid,
              recipe.frame.map({inRange($0.fog,0...4) && inRange($0.leaks,0...4)}) ?? true,
              recipe.crop?.valid ?? true,
              [0,90,180,270].contains(recipe.resolvedRotation),
              recipe.displayGrade?.valid ?? true,
              recipe.toneCurve?.valid ?? true,
              recipe.development?.valid ?? true,
              recipe.printOptics?.valid ?? true,
              recipe.creativeWhiteBalance?.valid ?? true,
              recipe.outputRoute != .digitalIntermediate || NativeOutputRoute.auto(recipe.film) != .directScan
        else{throw StudioLookError.invalidRecipe}
    }
    private func validate(_ looks:[StudioLook])throws{
        guard looks.count<=Self.maximumLooks else{throw StudioLookError.capacity}
        var IDs=Set<UUID>(),names=Set<String>()
        for item in looks{
            guard try Self.cleanedName(item.name)==item.name,
                  item.created.timeIntervalSinceReferenceDate.isFinite,
                  IDs.insert(item.id).inserted,names.insert(Self.nameKey(item.name)).inserted
            else{throw StudioLookError.invalidDocument}
            try Self.validate(item.recipe)
        }
    }
    func load()throws->[StudioLook]{
        guard let file else{throw StudioLookError.unavailable}
        guard FileManager.default.fileExists(atPath:file.path) else{return []}
        let size=try file.resourceValues(forKeys:[.fileSizeKey]).fileSize ?? Int.max
        guard size>0,size<=Self.maximumBytes else{throw StudioLookError.invalidDocument}
        let document:Document
        do{document=try JSONDecoder().decode(Document.self,from:Data(contentsOf:file))}
        catch{throw StudioLookError.invalidDocument}
        guard document.schema=="org.argentroom.apple.studio-looks" else{throw StudioLookError.invalidDocument}
        guard document.version==1 else{throw StudioLookError.unsupported}
        try validate(document.looks)
        return document.looks
    }
    // Each iPad window owns its own StudioModel. Re-read under an in-process
    // lock before changing this small shared file, so two windows cannot
    // overwrite each other's saved looks from stale arrays.
    func mutate(_ change:([StudioLook])throws->[StudioLook])throws->[StudioLook]{
        Self.mutationLock.lock();defer{Self.mutationLock.unlock()}
        let current=try load()
        let next=try change(current)
        if next != current{try write(next)}
        return next
    }
    private func write(_ looks:[StudioLook])throws{
        guard let file else{throw StudioLookError.unavailable}
        try validate(looks)
        let encoder=JSONEncoder();encoder.outputFormatting=[.prettyPrinted,.sortedKeys]
        let data=try encoder.encode(Document(schema:"org.argentroom.apple.studio-looks",version:1,looks:looks))
        guard data.count<=Self.maximumBytes else{throw StudioLookError.capacity}
        try FileManager.default.createDirectory(at:file.deletingLastPathComponent(),withIntermediateDirectories:true)
        try data.write(to:file,options:[.atomic,.completeFileProtectionUntilFirstUserAuthentication])
    }
}

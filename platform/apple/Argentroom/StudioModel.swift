// Argentroom — editable native Apple studio. GPL-3.0-or-later.
import Foundation
import Combine
import Photos
import UIKit

struct FilmStock: Identifiable, Hashable {
    let id: String
    let name: String
    let group: String
    let iso: Int?
    let order: Int
    let experimental: Bool
    let monochrome: Bool
    var positive:Bool{group=="color_reversal"}
}
struct CatalogDocument: Decodable {
    struct Entry: Decodable {
        let name: String
        let kind: String
        let group: String
        let iso: Int?
        let order: Int?
        let experimental: Bool?
        let monochrome: Bool?
    }
    let stocks: [String: Entry]
}
private func cancellableWork<T: Sendable>(_ work:@escaping @Sendable () throws -> T) async throws -> T {
    let task=Task.detached(priority:.userInitiated){try work()}
    return try await withTaskCancellationHandler(operation:{try await task.value},onCancel:{task.cancel()})
}
@MainActor
final class StudioModel: ObservableObject {
    @Published var recipe = Recipe() { didSet {
        if recipe != oldValue {
            if !historyRestoring && gestureStart == nil {pushHistory(oldValue)}
            if !suppressRecipePreview{schedulePreview()}
        }
    }}
    @Published private(set) var films:[FilmStock] = []
    @Published private(set) var papers:[FilmStock] = []
    @Published private(set) var looks:[StudioLook]=[]
    @Published private(set) var lookError:String?
    @Published private(set) var lookStoreWritable=true
    private let lookStore:StudioLookStore
    private let stockFieldNotes:StockFieldNotes?
    private let projectStore:StudioProjectStore
    private let cameraDirectory:URL?
    private let cameraReceiptDirectory:URL?
    @Published private(set) var projects:[StudioProject]=[]
    @Published private(set) var cameraOriginals:[CameraArchiveEntry]=[]
    @Published private(set) var cameraArchiveError:String?
    @Published private(set) var activeProject:StudioProject?
    @Published private(set) var projectBusy=false
    @Published private(set) var projectError:String?
    private var sourceName="照片"
    private var suppressRecipePreview=false
    var supportsCreativeWhiteBalance:Bool{isRaw || encodedManagedInput}
    // Diagnostic for pressure/reopen tests; not the source of capability.
    var retainsWidePreviewLinear:Bool{proxy?.usesBorrowedLinearBuffer == true}
    var canSaveProject:Bool{!exporting && !importingRaw && !projectBusy && proxy != nil && (sourceData != nil || rawDocument != nil)}
    @Published private(set) var canUndo=false
    @Published private(set) var canRedo=false
    private var undoStack:[Recipe]=[]
    private var redoStack:[Recipe]=[]
    private var gestureStart:Recipe?
    private var historyRestoring=false
    @Published private(set) var original: UIImage?
    @Published private(set) var developed: UIImage?
    @Published private(set) var displayHistogram:DisplayHistogram?
    @Published private(set) var histogramIncludesFrame=false
    @Published private(set) var dimensions=""
    @Published private(set) var status="准备暗房"
    @Published private(set) var busy=false
    @Published private(set) var exporting=false
    @Published private(set) var exportCommitting=false
    @Published private(set) var importingRaw=false
    @Published var error: String?
    private var sourceData: Data?
    private var rawDocument: RawDocument?
    private var rawProxy: NativeRaw?
    private var rawProxyBalance:RawImportSettings?
    private var rawProxyShape:CropShape?
    // The small, upright reference can outlive the linear input on memory
    // pressure. Its calibration is independent of the render cache.
    private var rawReferenceBalance=RawImportSettings.standard
    private var jpegProxyShape:CropShape?
    private var jpegProxyDiscarded=false
    // Source capability survives eviction of its independently decoded proxy.
    private var encodedManagedInput=false
    @Published private(set) var uncroppedReference:UIImage?
    @Published private(set) var referenceRotation:Int=0
    @Published private(set) var sourceReceipt=""
    @Published private(set) var isRaw=false
    @Published private(set) var photoIdentity=UUID()
    private var sample: Raster?
    private var proxy: Raster?
    private var renderer: NativeRenderer?
    private var revision=UUID()
    private var loadTask: Task<Void,Never>?
    private var previewTask: Task<Void,Never>?
    private var exportTask: Task<Void,Never>?
    private var renderedPreviewIdentity:UUID?
    private var renderedPreviewRecipe:Recipe?
    var hasCurrentDevelopedPreview:Bool{developed != nil && renderedPreviewIdentity==photoIdentity && renderedPreviewRecipe==recipe}
    var canExport:Bool{proxy != nil && !exporting && !importingRaw && !projectBusy && hasCurrentDevelopedPreview}
    var hasPhoto:Bool{proxy != nil}
    var currentSourceTitle:String {activeProject?.name ?? sourceName}
    var hasUnsavedWork:Bool {canSaveProject && (activeProject == nil || activeProject?.recipe != recipe)}

    init(bundle:Bundle = .main,lookStore:StudioLookStore=StudioLookStore(),projectStore:StudioProjectStore=StudioProjectStore(),
         cameraDirectory:URL?=nil,cameraReceiptDirectory:URL?=nil) {
        self.lookStore=lookStore
        self.stockFieldNotes=StockFieldNotes.load(bundle:bundle)
        self.projectStore=projectStore
        self.cameraDirectory=cameraDirectory;self.cameraReceiptDirectory=cameraReceiptDirectory
        do{looks=try lookStore.load()}
        catch{lookError=error.localizedDescription;lookStoreWritable=false}
        do {
            guard let assets=bundle.resourceURL?.appendingPathComponent("spektra",isDirectory:true),
                  FileManager.default.fileExists(atPath:assets.path) else { throw StudioError.missingAssets }
            let doc=try JSONDecoder().decode(CatalogDocument.self,from:Data(contentsOf:assets.appendingPathComponent("catalog.json")))
            func material(_ kind:(String)->Bool)->[FilmStock] {
                doc.stocks.compactMap { id, entry in
                    guard kind(entry.kind) else{return nil}
                    return FilmStock(id:id,name:entry.name,group:entry.group,iso:entry.iso,order:entry.order ?? 0,
                                     experimental:entry.experimental ?? false,monochrome:entry.monochrome ?? false)
                }.sorted{($0.group,$0.order,$0.name)<($1.group,$1.order,$1.name)}
            }
            films=material{$0=="film"}
            papers=material{$0=="print_paper" || $0=="print_film"}
            renderer=try NativeRenderer(directory:assets)
            status="选择照片开始"
            if PrintScratchPool.shared.takeRecoveryNotice()>0{
                self.error="上次出片的相册写入结果未获确认。请先查看系统相册；Argentroom 不会自动重复保存，原片和工程仍独立保留。"
            }
        } catch { self.error=error.localizedDescription;status="引擎不可用" }
    }

    func fieldNote(for id:String)->StockFieldNotes.Note?{stockFieldNotes?.note(id)}
    var currentFilm:FilmStock?{films.first{$0.id==recipe.film}}
    var compatiblePapers:[FilmStock]{
        guard let film=currentFilm,recipe.resolvedRoute == .paperPrint else{return []}
        return papers.filter{!film.monochrome || $0.monochrome}
    }
    var canExpandPrintHighlights:Bool{
        guard recipe.resolvedRoute == .paperPrint else{return false}
        return recipe.film.withCString{film in
            recipe.paperID.withCString{paper in ar_camera_project_print_edr_available_for_route(film,paper,recipe.resolvedRoute.rawValue)==1}
        }
    }
    private func selectingFilm(_ stock:FilmStock,from base:Recipe)->Recipe{
        // Same stock: retain the user's deliberate paper choice. A different
        // stock loads that negative's actual catalog target, as Android does;
        // the bridge resolves the empty ID from its real optical profile.
        guard base.film != stock.id else{return base}
        var next=base;next.film=stock.id;next.paperID=""
        if stock.positive{next.outputRoute = .directScan}
        else if films.first(where:{$0.id==base.film})?.positive == true{next.outputRoute = .paperPrint}
        return next
    }
    func selectFilm(_ stock:FilmStock){
        endAdjustment();recipe=selectingFilm(stock,from:recipe)
    }
    var canBuildContactSheet:Bool{
        !exporting && !importingRaw && !projectBusy && proxy != nil && (rawDocument != nil || sourceData != nil || sample != nil)
    }
    var contactSourceLabel:String{rawDocument != nil ? "RAW · 原片":(sourceData != nil ? "SDR · 照片":"测试图 · 非实拍")}
    var contactSheetDefaults:[String]{
        var picked:[String]=[]
        for id in [recipe.film,"fujifilm_velvia_100","kodak_portra_400","fujifilm_provia_100f","kodak_vision3_500t","kodak_tri_x_400"]{
            if !picked.contains(id),films.contains(where:{$0.id==id}),picked.count<6{picked.append(id)}
        }
        return picked
    }
    private func currentContactRequest(_ request:StudioContactRequest)->Bool{
        canBuildContactSheet && request.source==photoIdentity && request.recipe==recipe
    }
    @discardableResult func applyContactStock(_ id:String,request:StudioContactRequest)->Bool{
        guard currentContactRequest(request),request.stocks.contains(id),let stock=films.first(where:{$0.id==id}) else{return false}
        selectFilm(stock);return true
    }
    /// Develop each proof from one small, immutable source snapshot. Do not
    /// call the normal preview scheduler or mutate the active film/recipe.
    func buildContactProofs(_ request:StudioContactRequest,deliver:(StudioContactProof)->Void)async{
        guard currentContactRequest(request),let renderer,request.stocks.count<=6,!request.stocks.isEmpty,
              Set(request.stocks).count==request.stocks.count else{return}
        let stocks=request.stocks.compactMap{id in films.first{$0.id==id}}
        guard stocks.count==request.stocks.count else{return}
        let data=sourceData,raw=rawDocument,demo=sample,base=request.recipe
        let smallRaw:NativeRaw?,smallRaster:Raster?
        do{
            if let raw{
                smallRaw=try await renderer.decodeRaw(raw,preview:true,pixelCeiling:300_000,settings:base.rawSettings,crop:base.crop,rotation:base.resolvedRotation)
                smallRaster=nil
            }else if let data{
                smallRaster=try await cancellableWork{try Raster.decode(data,pixelCeiling:300_000,edgeCeiling:760,crop:base.crop,preview:true,includeReference:false,rotation:base.resolvedRotation)}
                smallRaw=nil
            }else if let demo{smallRaster=demo;smallRaw=nil}
            else{return}
            if !base.resolvedCreativeWB.neutral{
                if let smallRaw{try await renderer.prepareCreative(smallRaw,recipe:base)}
                else if let smallRaster{try await renderer.prepareCreative(smallRaster,recipe:base)}
            }
            if base.resolvedRotation != 0{
                // Fresh dedicated proof input. Rotate once, keep the exact
                // matching orientation read-only across every stock trial.
                if let smallRaw{try await renderer.prepareRotation(smallRaw,recipe:base)}
                else if let smallRaster{try await renderer.prepareRotation(smallRaster,recipe:base)}
            }
        }catch is CancellationError{return}
        catch{
            guard currentContactRequest(request),!Task.isCancelled else{return}
            for stock in stocks{deliver(StudioContactProof(stock:stock,image:nil,width:0,height:0,paper:"",failure:error.localizedDescription))}
            return
        }
        for stock in stocks{
            guard currentContactRequest(request),!Task.isCancelled else{return}
            var variant=selectingFilm(stock,from:base)
            // Deliberately compare film/print colour without an oversized
            // physical edge. This exclusion is explicit in the proof UI;
            // applying a film preserves the user's original frame recipe.
            variant.frame=nil
            let paper=variant.resolvedRoute == .paperPrint ?
                (papers.first(where:{$0.id==variant.paperID})?.name ?? "默认匹配相纸") :
                variant.resolvedRoute.title
            do{
                let output:Raster
                if let smallRaw{output=try await renderer.renderRaw(smallRaw,recipe:variant)}
                else if let smallRaster{output=try await renderer.render(smallRaster,recipe:variant)}
                else{return}
                try Task.checkCancellation();guard currentContactRequest(request) else{return}
                guard output.width>0,output.height>0,Int64(output.width)*Int64(output.height)<=650_000,
                      let cg=output.image else{throw StudioError.invalidImage}
                deliver(StudioContactProof(stock:stock,image:UIImage(cgImage:cg),width:output.width,height:output.height,paper:paper,failure:nil))
            }catch is CancellationError{return}
            catch{
                guard currentContactRequest(request),!Task.isCancelled else{return}
                deliver(StudioContactProof(stock:stock,image:nil,width:0,height:0,paper:paper,failure:error.localizedDescription))
            }
        }
    }
    private func validateLookRecipe(_ candidate:Recipe)throws{
        try StudioLookStore.validate(candidate)
        guard let film=films.first(where:{$0.id==candidate.film}) else{throw StudioLookError.invalidRecipe}
        if !candidate.paperID.isEmpty {
            guard !film.positive,
                  let paper=papers.first(where:{$0.id==candidate.paperID}),
                  !film.monochrome || paper.monochrome else{throw StudioLookError.invalidRecipe}
        }
    }
    @discardableResult func saveLook(_ input:String)->Bool{
        guard !exporting,lookStoreWritable else{return false}
        do{
            let name=try StudioLookStore.cleanedName(input)
            try validateLookRecipe(recipe)
            var colorRecipe=recipe;colorRecipe.crop=nil;colorRecipe.manualRotation=nil
            let item=StudioLook(id:UUID(),name:name,recipe:colorRecipe,created:Date())
            looks=try lookStore.mutate{current in
                guard !current.contains(where:{StudioLookStore.nameKey($0.name)==StudioLookStore.nameKey(name)})
                else{throw StudioLookError.duplicate}
                return [item]+current
            }
            lookError=nil;return true
        }catch{lookError=error.localizedDescription;return false}
    }
    @discardableResult func applyLook(_ id:UUID)->Bool{
        guard !exporting,let item=looks.first(where:{$0.id==id}) else{return false}
        do{
            try validateLookRecipe(item.recipe)
            endAdjustment();var colorRecipe=item.recipe;colorRecipe.crop=recipe.crop;colorRecipe.manualRotation=recipe.manualRotation
            recipe=colorRecipe;lookError=nil;return true
        }catch{lookError=error.localizedDescription;return false}
    }
    func rotateClockwise(){
        guard !exporting,!importingRaw,hasPhoto else{return}
        var next=recipe
        next.manualRotation=(next.resolvedRotation+90)%360
        next.crop=next.crop?.turnedClockwise()
        recipe=next
    }
    func removeLook(_ id:UUID){
        guard !exporting,lookStoreWritable,looks.contains(where:{$0.id==id}) else{return}
        do{
            looks=try lookStore.mutate{current in current.filter{$0.id != id}}
            lookError=nil
        }catch{lookError=error.localizedDescription}
    }
    func refreshLooks(){
        do{looks=try lookStore.load();lookError=nil;lookStoreWritable=true}
        catch{lookError=error.localizedDescription;lookStoreWritable=false}
    }
    func refreshProjects() async {
        guard !projectBusy else{return}
        projectBusy=true;defer{projectBusy=false}
        await reloadProjectCatalog()
    }
    private func reloadProjectCatalog() async {
        let store=projectStore
        do{
            let catalog=try await cancellableWork{try store.catalog()}
            projects=catalog.projects;projectError=catalog.warning
        }catch is CancellationError{}catch{projectError=error.localizedDescription}
    }
    func refreshCameraOriginals() async {
        let directory=cameraDirectory,receipts=cameraReceiptDirectory
        do{cameraOriginals=try await cancellableWork{try CameraOriginalStore.list(directory:directory,receiptDirectory:receipts)};cameraArchiveError=nil}
        catch is CancellationError{}catch{cameraArchiveError=error.localizedDescription}
    }
    /// Open the exact camera archive snapshot. Keep the current photo and
    /// recipe until the expected source hash and a real decoded proxy are
    /// available; a changed/missing original cannot replace current work.
    @discardableResult func openCameraOriginal(_ entry:CameraArchiveEntry)async->Bool{
        guard !exporting,!projectBusy,!importingRaw,entry.canOpen,let renderer else{return false}
        loadTask?.cancel();let prior=previewTask;prior?.cancel();releasePreviewCaches()
        let token=UUID();revision=token
        importingRaw=true;projectBusy=true;busy=true;status="核对相机档案 · 原始字节"
        defer{projectBusy=false;if revision==token{importingRaw=false}}
        let receipts=cameraReceiptDirectory
        do{
            await prior?.value;try Task.checkCancellation();guard revision==token else{return false}
            let source=try await cancellableWork{try CameraOriginalStore.open(entry,receiptDirectory:receipts)}
            let raw:RawDocument?,linear:NativeRaw?,raster:Raster,data:Data?
            switch source{
            case .raw(let doc):
                status="LibRaw · 验证实际相机原片"
                let decoded=try await renderer.decodeRaw(doc,preview:true,pixelCeiling:2_000_000)
                raster=try await renderer.reference(decoded);raw=doc;linear=decoded;data=nil
            case .jpeg(let original):
                raster=try await cancellableWork{try Raster.decode(original,pixelCeiling:2_000_000,edgeCeiling:1400)}
                raw=nil;linear=nil;data=original
            }
            try Task.checkCancellation();guard revision==token else{return false}
            photoIdentity=token;activeProject=nil;sourceName=entry.url.lastPathComponent
            sourceData=data;rawDocument=raw;rawProxy=linear;rawProxyBalance=linear==nil ? nil:.standard
            rawProxyShape=nil;jpegProxyShape=nil;jpegProxyDiscarded=false;sample=nil;proxy=raster;isRaw=raw != nil;encodedManagedInput=data != nil && raster.isManagedLinearInput
            let (initial,developSummary)=cameraInitialRecipe(entry.receipt?.develop)
            resetNewPhotoRecipe(initial)
            renderedPreviewIdentity=nil;renderedPreviewRecipe=nil
            original=raster.image.map{UIImage(cgImage:$0)};uncroppedReference=original;referenceRotation=0;developed=nil;displayHistogram=nil
            if let doc=raw,let linear{
                dimensions="RAW 代理 \(raster.width) × \(raster.height) · 线性 ProPhoto"
                sourceReceipt=rawReceipt(name:"相机原片",sha:doc.sha256,info:linear.info)
            }else{
                dimensions="预览 \(raster.width) × \(raster.height) · 系统色彩"
                sourceReceipt=entry.receipt.map{"相机原片 · SHA-256 \($0.sha256.prefix(12))"} ?? "相机原片"
            }
            if let capture=entry.receipt?.capture,!capture.description.isEmpty {sourceReceipt += "\n"+capture.description}
            if let note=entry.receipt?.note {sourceReceipt += "\n"+note}
            if let developSummary{sourceReceipt += "\n"+developSummary}
            if entry.state == .unsealed{sourceReceipt += "\n旧原片 · 无首次封存凭证，已读取独立原始副本"}
            if entry.state == .pending{sourceReceipt += "\n中断恢复 · 已重新核验真实原片 SHA-256 与拍摄记录"}
            cameraArchiveError=nil;importingRaw=false;schedulePreview();return true
        }catch is CancellationError{
            if revision==token{busy=false;status="已取消打开相机原片，原工作不变"}
            return false
        }catch{
            if revision==token{busy=false;status="相机原片未被替换";cameraArchiveError=error.localizedDescription;self.error=error.localizedDescription}
            return false
        }
    }
    @discardableResult func saveProject(name:String,pixelCeiling:Int,update:Bool) async->Bool{
        guard canSaveProject else{return false}
        let source:StudioProjectSource
        if let rawDocument{source = .raw(rawDocument)}
        else if let sourceData{source = .photo(sourceData,name:sourceName)}
        else{return false}
        endAdjustment()
        let targetRecipe=recipe,store=projectStore,identity=photoIdentity
        let expected=update ? activeProject:nil
        if update && expected==nil{projectError=StudioProjectFailure.missing.localizedDescription;return false}
        let foreignParent = !update && activeProject?.foreignRecipe != nil ? activeProject?.id:nil
        projectBusy=true;defer{projectBusy=false}
        do {
            try validateLookRecipe(targetRecipe)
            let result=try await cancellableWork{
                if let foreignParent,let (manifest,compatibility)=try store.originalForeignManifestForNewVersion(foreignParent){
                    return try store.save(name:name,source:source,recipe:targetRecipe,pixelCeiling:pixelCeiling,
                        foreignManifest:manifest,compatibility:compatibility)
                }
                return try store.save(name:name,source:source,recipe:targetRecipe,pixelCeiling:pixelCeiling,updating:expected?.id,expected:expected)
            }
            if photoIdentity==identity{
                activeProject=result
                if recipe==targetRecipe,renderedPreviewIdentity==identity,renderedPreviewRecipe==targetRecipe,let developed{StudioPreviewCache.save(developed,for:result)}
            }
            // The manifest is durable. A cancelled shelf refresh must not
            // report a failed save and encourage a duplicate retry.
            projects.removeAll{$0.id==result.id};projects.insert(result,at:0)
            projectError=nil
            await reloadProjectCatalog()
            return true
        }catch is CancellationError{return false}
        catch{projectError=error.localizedDescription;return false}
    }
    @discardableResult func openProject(_ id:UUID) async->Bool {
        guard !projectBusy,!exporting,let renderer else{return false}
        let store=projectStore
        loadTask?.cancel();let prior=previewTask;prior?.cancel()
        // Keep the old display and encoded source; idle linear storage can
        // be rebuilt if reopening fails.
        releasePreviewCaches()
        let token=UUID();revision=token
        importingRaw=false
        projectBusy=true;busy=true;status="验证暗房工程原片"
        defer{projectBusy=false}
        do{
            await prior?.value;try Task.checkCancellation();guard revision==token else{return false}
            let (project,source)=try await cancellableWork{try store.reopen(id)}
            try validateLookRecipe(project.recipe)
            // Keep the old photo until a real new proxy is fully decoded.
            let raw:RawDocument?,linear:NativeRaw?,raster:Raster,data:Data?
            switch source{
            case .raw(let doc):
                status="LibRaw · 重新打开工程"
                // Decode to the saved sensor calibration immediately. A
                // full-frame project can reuse this exact linear input.
                let decoded=try await renderer.decodeRaw(doc,preview:true,pixelCeiling:2_000_000,
                    settings:project.recipe.rawSettings.decodeKey)
                raster=try await renderer.reference(decoded);raw=doc;linear=decoded;data=nil
            case .photo(let original,_):
                raster=try await cancellableWork{try Raster.decode(original,pixelCeiling:2_000_000,edgeCeiling:1400)}
                raw=nil;linear=nil;data=original
            }
            try Task.checkCancellation();guard revision==token else{return false}
            photoIdentity=token
            sourceData=data;sourceName=project.originalName;rawDocument=raw;rawProxy=linear
            rawReferenceBalance=project.recipe.rawSettings.decodeKey
            rawProxyBalance=linear == nil ? nil:rawReferenceBalance
            rawProxyShape=nil;jpegProxyShape=nil;jpegProxyDiscarded=false
            sample=nil;proxy=raster;isRaw=project.isRaw;encodedManagedInput=data != nil && raster.isManagedLinearInput
            original=raster.image.map{UIImage(cgImage:$0)};uncroppedReference=original;referenceRotation=0;developed=nil;displayHistogram=nil
            if let linear{
                dimensions="RAW 代理 \(raster.width) × \(raster.height) · 线性 ProPhoto"
                sourceReceipt=rawReceipt(name:project.originalName,sha:project.sourceHash,info:linear.info)
            }else{
                dimensions="预览 \(raster.width) × \(raster.height) · 系统色彩"
                sourceReceipt="\(project.originalName) · SHA-256 \(project.sourceHash.prefix(12))"
            }
            if let foreign=project.foreignRecipe{sourceReceipt += "\n"+foreign.compatibility}
            suppressRecipePreview=true;historyRestoring=true
            recipe=project.recipe
            suppressRecipePreview=false;historyRestoring=false
            clearHistory()
            activeProject=project;projectError=nil
            schedulePreview()
            return true
        }catch is CancellationError{
            if revision==token{busy=false;status="已取消打开工程"}
            return false
        }catch{
            if revision==token{busy=false;status="原工程保持不变";projectError=error.localizedDescription}
            return false
        }
    }
    func originalAndroidPackage(_ id:UUID)async->OriginalCameraPackage?{
        guard !projectBusy,!exporting else{return nil}
        projectBusy=true;defer{projectBusy=false}
        let store=projectStore
        do{
            let copy=try await cancellableWork{try store.prepareOriginalAndroidPackage(id)}
            projectError=nil;return copy
        }catch is CancellationError{return nil}
        catch{projectError=error.localizedDescription;return nil}
    }
    /// The native share action must expose exactly the same readiness as
    /// the existing writer, not silently do nothing on a visible enabled
    /// button while a current reference or rotation is not yet available.
    var canPrepareDerivedAndroidProject:Bool{
        !projectBusy && !exporting && !busy && referenceRotation==recipe.resolvedRotation &&
            activeProject?.foreignRecipe != nil && uncroppedReference?.cgImage != nil
    }
    func derivedAndroidPackage(_ id:UUID)async->OriginalCameraPackage?{
        guard canPrepareDerivedAndroidProject,activeProject?.id==id,
              let image=uncroppedReference?.cgImage else{return nil}
        projectBusy=true;defer{projectBusy=false}
        let store=projectStore,target=recipe,w=image.width,h=image.height
        do{
            let copy=try await cancellableWork{
                try store.prepareDerivedAndroidPackage(id,recipe:target,uprightWidth:w,uprightHeight:h)
            }
            projectError=nil;return copy
        }catch is CancellationError{return nil}
        catch{projectError=error.localizedDescription;return nil}
    }
    func removeProject(_ id:UUID,confirmed:StudioProject?=nil) async {
        guard !projectBusy,!exporting else{return}
        projectBusy=true;defer{projectBusy=false}
        let store=projectStore
        do {
            guard let expected=confirmed ?? projects.first(where:{$0.id==id}) else{throw StudioProjectFailure.missing}
            try await cancellableWork{try store.remove(id,expected:expected)}
            if activeProject?.id==id{activeProject=nil}
            StudioPreviewCache.remove(id)
            projects.removeAll{$0.id==id};projectError=nil
            await reloadProjectCatalog()
        }catch is CancellationError{}catch{projectError=error.localizedDescription}
    }
    private func refreshHistory(){canUndo = !undoStack.isEmpty;canRedo = !redoStack.isEmpty}
    private func pushHistory(_ prior:Recipe){
        if undoStack.last != prior {undoStack.append(prior)}
        if undoStack.count>36{undoStack.removeFirst(undoStack.count-36)}
        redoStack.removeAll();refreshHistory()
    }
    private func clearHistory(){undoStack.removeAll();redoStack.removeAll();gestureStart=nil;refreshHistory()}
    func beginAdjustment(){if gestureStart==nil{gestureStart=recipe}}
    func endAdjustment(){
        if let start=gestureStart{gestureStart=nil;if start != recipe{pushHistory(start)}}
    }
    func undo(){
        endAdjustment();guard let prior=undoStack.popLast() else{return}
        redoStack.append(recipe);historyRestoring=true;recipe=prior;historyRestoring=false;refreshHistory()
    }
    func redo(){
        endAdjustment();guard let next=redoStack.popLast() else{return}
        undoStack.append(recipe);historyRestoring=true;recipe=next;historyRestoring=false;refreshHistory()
    }
    private func clearSourceCalibration(){
        // Calibration belongs to the sensor/scene, not the next unrelated
        // photograph. A saved project restores its own setting separately.
        suppressRecipePreview=true;historyRestoring=true
        rawReferenceBalance = .standard
        recipe.rawImport=nil;recipe.crop=nil;recipe.manualRotation=nil;referenceRotation=0;jpegProxyShape=nil;jpegProxyDiscarded=false;uncroppedReference=nil
        suppressRecipePreview=false;historyRestoring=false
    }
    func changeRawImport(_ edit:(inout RawImportSettings)->Void){
        guard isRaw,!exporting else{return}
        var value=recipe.rawSettings;edit(&value)
        guard value.valid else{return}
        recipe.rawImport=value == .standard ? nil:value
    }
    func updateCreativeWB(_ edit:(inout NativeCreativeWB)->Void){
        guard !exporting,supportsCreativeWhiteBalance else{return}
        var next=recipe.resolvedCreativeWB;edit(&next)
        if next.valid{recipe.creativeWhiteBalance=next}
    }
    func updateDisplayGrade(_ edit:(inout NativeDisplayGrade)->Void){
        guard !exporting else{return}
        var next=recipe.resolvedDisplayGrade;edit(&next)
        if next.valid{recipe.displayGrade=next}
    }
    func updateDevelopment(_ family:NativeDevelopmentFamily,seconds:Int){
        guard !exporting,recipe.developmentAvailable(family),family.stored(seconds) != nil else{return}
        var next=recipe.resolvedDevelopment;next.set(family,seconds);recipe.development=next
    }
    func updateToneCurve(_ edit:(inout NativeToneCurve)->Void){
        guard !exporting else{return}
        var next=recipe.resolvedToneCurve;edit(&next)
        if let state=next.native(),let canonical=NativeToneCurve(native:state){recipe.toneCurve=canonical}
    }
    func updateOptics(_ edit:(inout NativePrintOptics)->Void){
        guard !exporting else{return}
        var optical=recipe.resolvedPrintOptics;edit(&optical)
        if optical.valid{recipe.printOptics=optical}
    }
    func resetAdjustments(){
        endAdjustment()
        var next=Recipe();next.film=recipe.film;next.paperID=recipe.paperID;next.fast=recipe.fast
        next.outputRoute=recipe.outputRoute
        if recipe.displayGrade != nil{next.displayGrade=NativeDisplayGrade()}
        if recipe.toneCurve != nil{next.toneCurve=NativeToneCurve()}
        if recipe.development != nil{next.development=NativeDevelopment()}
        next.printOptics=recipe.printOptics // no implicit model upgrade
        if var o=next.printOptics{
            o.filmGamma=1
            if recipe.resolvedRoute == .paperPrint{
                o.paperGamma=1
                if o.lensModel==1{o.lensMicrometers=0}
            }
            next.printOptics=o
        }
        if recipe.creativeWhiteBalance != nil{next.creativeWhiteBalance=NativeCreativeWB()}
        next.printHighlightExpansion=canExpandPrintHighlights && recipe.printHighlightExpansion != nil ? false:recipe.printHighlightExpansion
        next.digitalBlueCompensation=recipe.resolvedRoute == .digitalIntermediate && recipe.digitalBlueCompensation != nil ? false:recipe.digitalBlueCompensation
        recipe=next
    }
    // A source replacement has one owner. Keep the original and its
    // working recipe until a new, independently decoded proxy can be
    // installed. Cancellation invalidates the generation but the import
    // task retains the busy lock until its I/O/decoder has actually ended.
    private func beginPhotoReplacement(_ message:String)->UUID{
        loadTask?.cancel();previewTask?.cancel();releasePreviewCaches()
        let token=UUID();revision=token;projectBusy=true;importingRaw=true
        status=message;busy=true
        return token
    }
    private func endPhotoReplacement(_ token:UUID){
        projectBusy=false
        if revision==token{importingRaw=false}
    }
    /// Start only from a clean new-source recipe; never copy the previous
    /// photo's crop, WB, history or grade. Restore the frozen creative
    /// preset after the archived bytes have passed the source SHA check.
    private func cameraInitialRecipe(_ intent:CameraDevelopIntent?)->(Recipe,String?){
        guard let intent else{return (Recipe(),nil)}
        let warning="拍摄显影预设无法恢复 · 原片已保全 · 当前为默认显影，可重新选择胶片。"
        guard intent.valid,let stock=films.first(where:{$0.id==intent.film}) else{return (Recipe(),warning)}
        var initial=selectingFilm(stock,from:Recipe())
        initial.filmEV=intent.filmEV
        var summary="拍摄显影预设 · \(stock.name) · 底片 \(intent.exposureLabel)"
        if let edge=intent.frame{
            guard let format=FilmFrameFormat(rawValue:edge.format)else{return (Recipe(),warning)}
            initial.frame=FilmFrame(format:format,fog:edge.fog,leaks:edge.leaks);summary+=" · "+format.title
        }
        return(initial,summary)
    }
    private func resetNewPhotoRecipe(_ initial:Recipe=Recipe()){
        // Only invoked after a different photo has really decoded. Existing
        // projects restore their saved recipe separately. A discard choice
        // must not leak exposure, paper, crop or RAW WB into an unrelated source.
        suppressRecipePreview=true;historyRestoring=true
        recipe=initial
        suppressRecipePreview=false;historyRestoring=false
        clearSourceCalibration();clearHistory()
    }
    private func installSDR(_ data:Data,raster:Raster,name:String,token:UUID){
        photoIdentity=token;activeProject=nil;sourceName=name
        sourceData=data;rawDocument=nil;rawProxy=nil;rawProxyBalance=nil;rawProxyShape=nil
        isRaw=false;encodedManagedInput=raster.isManagedLinearInput;sourceReceipt="";sample=nil;proxy=raster;developed=nil;displayHistogram=nil
        renderedPreviewIdentity=nil;renderedPreviewRecipe=nil
        resetNewPhotoRecipe()
        original=raster.image.map{UIImage(cgImage:$0)};uncroppedReference=original;referenceRotation=0
        dimensions="预览 \(raster.width) × \(raster.height) · SDR"
        importingRaw=false;schedulePreview()
    }
    func open(_ data:Data,name:String="相册照片") {
        guard !exporting,!projectBusy else{return}
        guard !Raster.isRawData(data) else{
            error="此资源包含 RAW。请使用文件导入保留原始文件，不能经系统 SDR 解码代替。";return
        }
        let token=beginPhotoReplacement("正在读取 · 系统色彩解码")
        let prior=previewTask
        loadTask=Task {
            defer{endPhotoReplacement(token)}
            do{
                await prior?.value;try Task.checkCancellation();guard revision==token else{return}
                let raster=try await cancellableWork{try Raster.decode(data,pixelCeiling:2_000_000,edgeCeiling:1400)}
                try Task.checkCancellation();guard revision==token else{return}
                installSDR(data,raster:raster,name:name,token:token)
            }catch is CancellationError{}catch{
                guard revision==token else{return}
                busy=false;status="读取失败，原工作未被替换";self.error=error.localizedDescription
            }
        }
    }
    func openFile(_ url:URL) {
        guard !exporting,!projectBusy else{return}
        if url.pathExtension.lowercased()=="argentroom"{openCameraProject(url);return}
        // Begin the provider's scope synchronously; do not keep it open
        // during the later render. The original working source stays alive.
        let access=ProviderFileRead(url)
        let token=beginPhotoReplacement("验证原始文件")
        let prior=previewTask
        loadTask=Task{
            defer{access.close();endPhotoReplacement(token)}
            do {
                await prior?.value;try Task.checkCancellation();guard revision==token else{return}
                if RawDocument.isRaw(url) {
                    guard let renderer else{throw StudioError.missingAssets}
                    let document=try await cancellableWork{
                        defer{access.close()}
                        return try RawDocument.importFile(access)
                    }
                    try await publishRaw(document,renderer:renderer,token:token)
                }else{
                    let pair=try await cancellableWork{() throws -> (Data,Raster) in
                        let data=try access.coordinated{source in
                            let values=try source.resourceValues(forKeys:[.fileSizeKey])
                            guard (values.fileSize ?? Int.max)<=512*1024*1024 else{throw StudioError.invalidImage}
                            try Task.checkCancellation()
                            return try Data(contentsOf:source)
                        }
                        access.close()
                        guard !Raster.isRawData(data) else{throw StudioError.invalidImage}
                        return (data,try Raster.decode(data,pixelCeiling:2_000_000,edgeCeiling:1400))
                    }
                    try Task.checkCancellation();guard token==revision else{return}
                    installSDR(pair.0,raster:pair.1,name:url.lastPathComponent,token:token)
                }
            }catch is CancellationError{}catch{
                guard token==revision else{return}
                busy=false;status="读取失败，原工作未被替换";self.error=error.localizedDescription
            }
        }
    }

    private func openCameraProject(_ url:URL){
        let access=ProviderFileRead(url)
        loadTask?.cancel();let prior=previewTask;prior?.cancel();releasePreviewCaches()
        let token=UUID();revision=token
        importingRaw=false;projectBusy=true;busy=true;status="核对 Android 工程 · 原片与完整配方"
        let store=projectStore
        loadTask=Task{
            // Cancel invalidates revision even while this task still owns the lock.
            var ownsImportLock=true
            defer{access.close();if ownsImportLock{projectBusy=false}}
            do{
                await prior?.value;try Task.checkCancellation();guard revision==token else{return}
                let imported=try await cancellableWork{
                    defer{access.close()}
                    let transfer=try CameraProjectTransfer.read(access)
                    let working=try transfer.workingSource()
                    return (transfer,working)
                }
                try Task.checkCancellation();guard revision==token else{return}
                try validateLookRecipe(imported.0.recipe)
                let project=try await cancellableWork{
                    try store.save(name:imported.0.name,source:imported.1,recipe:imported.0.recipe,
                        pixelCeiling:12_000_000,foreignManifest:imported.0.manifest,compatibility:imported.0.compatibility)
                }
                // Durable record exists before opening. Reopening uses the
                // same tested source-identity and preview pipeline as native projects.
                guard revision==token else{
                    // The user's cancel may have happened after the imported
                    // project was durably saved. Do not replace their current
                    // photo; name the preserved project and refresh its shelf.
                    ownsImportLock=false;projectBusy=false;loadTask=nil
                    await refreshProjects()
                    projectError="导入已停止；保存完成的工程保留在暗房库。"
                    return
                }
                ownsImportLock=false;projectBusy=false;loadTask=nil
                if await openProject(project.id){
                    await refreshProjects()
                }else{
                    projectError=projectError ?? "原始工程已保留，可从暗房工程再次打开。"
                }
            }catch is CancellationError{
                if revision==token{busy=false;status="已取消导入工程"}
            }catch{
                if revision==token{busy=false;status="原片未替换";self.error=error.localizedDescription}
            }
        }
    }

    private func rawReceipt(name:String,sha:String,info:ARRawInfo)->String{
        if info.linearization_distinct_values>0 {
            return "\(name) · \(info.stored_bits)-bit 压扩码 / \(info.linearization_distinct_values) 种重建值 / \(info.processed_bits)-bit 处理 · SHA-256 \(sha.prefix(12))"
        }
        return "\(name) · \(info.effective_bits)-bit 输入 / \(info.processed_bits)-bit 处理 · SHA-256 \(sha.prefix(12))"
    }
    private func publishRaw(_ document:RawDocument,renderer:NativeRenderer,token:UUID) async throws {
        try Task.checkCancellation();guard token==revision else{return}
        status="LibRaw · 原始传感器解码"
        let linear=try await renderer.decodeRaw(document,preview:true,pixelCeiling:2_000_000)
        let ref=try await renderer.reference(linear)
        try Task.checkCancellation();guard token==revision else{return}
        photoIdentity=token;sourceData=nil;sample=nil
        rawDocument=document;rawProxy=linear;rawProxyBalance = .standard;rawProxyShape=nil;proxy=ref;isRaw=true;encodedManagedInput=false;sourceName=document.name;activeProject=nil
        developed=nil;displayHistogram=nil;renderedPreviewIdentity=nil;renderedPreviewRecipe=nil
        resetNewPhotoRecipe()
        original=ref.image.map{UIImage(cgImage:$0)};uncroppedReference=original;referenceRotation=0
        dimensions="RAW 代理 \(ref.width) × \(ref.height) · 线性 ProPhoto"
        sourceReceipt=rawReceipt(name:document.name,sha:document.sha256,info:linear.info)
        importingRaw=false;schedulePreview()
    }

    func openPhotoRaw(_ identifier:String,requestAccess:Bool=true) {
        guard !exporting,!projectBusy,let renderer else{return}
        let token=beginPhotoReplacement("读取所选相册原始 RAW 资源")
        let prior=previewTask
        loadTask=Task{
            defer{endPhotoReplacement(token)}
            do{
                await prior?.value;try Task.checkCancellation();guard revision==token else{return}
                let document=try await PhotoLibraryRaw.copySelectedAsset(identifier,requestAccess:requestAccess)
                try Task.checkCancellation();guard token==revision else{return}
                try await publishRaw(document,renderer:renderer,token:token)
            }catch is CancellationError{}catch{
                guard token==revision else{return}
                busy=false;status="未能读取 RAW 原始资源，原工作未被替换";self.error=error.localizedDescription
            }
        }
    }
    func openSample() {
        guard !exporting else{return}
        guard !projectBusy else{return}
        loadTask?.cancel();previewTask?.cancel();importingRaw=false;revision=UUID();photoIdentity=revision
        activeProject=nil;sourceName="色彩测试图"
        resetNewPhotoRecipe()
        renderedPreviewIdentity=nil;renderedPreviewRecipe=nil
        let r=Raster.sampleChart()
        sourceData=nil;rawDocument=nil;rawProxy=nil;rawProxyBalance=nil;rawProxyShape=nil;isRaw=false;encodedManagedInput=false;sourceReceipt="";sample=r;proxy=r;developed=nil;displayHistogram=nil
        if let cg=r.image{original=UIImage(cgImage:cg);uncroppedReference=original;referenceRotation=0}
        dimensions="色彩测试图 · \(r.width) × \(r.height)"
        schedulePreview()
    }
    func schedulePreview() {
        guard let proxy,let renderer,!exporting,!importingRaw else{return}
        // The quiet interval begins at the edit, not at the completion
        // of a superseded, possibly slow native decode.
        let deadline=ContinuousClock.now.advanced(by:.milliseconds(160))
        let prior=previewTask;prior?.cancel()
        let token=revision;let target=recipe;let balance=target.rawSettings.decodeKey
        let shape=target.decodeCropShape
        let linear=rawProxyBalance==balance && rawProxyShape==shape ? rawProxy:nil
        if linear == nil {rawProxy=nil;rawProxyBalance=nil;rawProxyShape=nil}
        let document=rawDocument;let sourceIsRaw=isRaw
        let data=sourceData;let cachedJPEG=jpegProxyShape==shape && !jpegProxyDiscarded && proxy.renderInputAvailable ? proxy:nil
        busy=true;status="光谱显影 · \(target.fast ? "Fast":"Exact") · CPU"
        previewTask=Task {
            do {
                // ImageIO does not guarantee an immediate cancellation. Wait
                // for the preceding preview owner before allocating a new one.
                await prior?.value
                try Task.checkCancellation()
                try await Task.sleep(until:deadline,clock:.continuous)
                try Task.checkCancellation()
                guard token==revision,target==recipe else{return}
                let r:Raster
                var fullReference:CGImage?
                var croppedReference:CGImage?
                if sourceIsRaw {
                    let raw:NativeRaw
                    if let linear{raw=linear}
                    else if let document{
                        status="LibRaw · 读取真实构图代理与输入校准"
                        raw=try await renderer.decodeRaw(document,preview:true,pixelCeiling:2_000_000,settings:balance,crop:target.crop,rotation:target.resolvedRotation)
                        try Task.checkCancellation();guard token==revision,target==recipe else{return}
                        rawProxy=raw;rawProxyBalance=balance;rawProxyShape=shape
                        status="光谱显影 · \(target.fast ? "Fast":"Exact") · CPU"
                    }else{throw StudioError.native("原始 RAW 已不可用，不能替换成 SDR 预览。")}
                    if target.crop != nil {
                        // Input-reference is the actual current linear WB
                        // and crop, not an embedded JPEG or tiny old proxy.
                        croppedReference=try await renderer.reference(raw,crop:target.crop,rotation:target.resolvedRotation).image
                    }
                    var upright=proxy
                    if target.crop==nil && rawReferenceBalance != balance {
                        // Never display the previous white balance beside
                        // a newly calibrated full-frame proof. A promoted
                        // deep crop must not be retained as a fit proxy.
                        upright=try await renderer.reference(raw)
                        try Task.checkCancellation();guard token==revision,target==recipe else{return}
                        self.proxy=upright;rawReferenceBalance=balance
                    }
                    if target.resolvedRotation==0{fullReference=upright.image}
                    else{
                        let angle=target.resolvedRotation,baseline=upright
                        let turned=try await cancellableWork{try baseline.turnedReference(angle)}
                        fullReference=turned.image
                    }
                    try Task.checkCancellation();guard token==revision,target==recipe else{return}
                    let consume = (!target.resolvedCreativeWB.neutral || target.resolvedRotation != 0) && raw.pixelCount>2_000_000
                    if consume{
                        // The large/deep proxy has already supplied the
                        // untouched reference. Do not retain a second full
                        // linear buffer or let the consumed cache be reused.
                        if rawProxy===raw{rawProxy=nil;rawProxyBalance=nil;rawProxyShape=nil}
                        status="创意白平衡 · 深裁线性代理"
                    }
                    r=try await renderer.renderRaw(raw,recipe:target,disposable:consume)
                }else{
                    let source:Raster
                    if let cachedJPEG{source=cachedJPEG}
                    else if let data{
                        source=try await cancellableWork{
                            try Raster.decode(data,pixelCeiling:2_000_000,edgeCeiling:1400,crop:target.crop,preview:true,rotation:target.resolvedRotation)
                        }
                        try Task.checkCancellation();guard token==revision,target==recipe else{return}
                        self.proxy=source;jpegProxyShape=shape;jpegProxyDiscarded=false;encodedManagedInput=source.isManagedLinearInput
                    }else{source=proxy}
                    if target.resolvedRotation==0{fullReference=source.image}
                    else{
                        let angle=target.resolvedRotation
                        let turned=try await cancellableWork{try source.turnedReference(angle)}
                        fullReference=turned.image
                    }
                    try Task.checkCancellation();guard token==revision,target==recipe else{return}
                    let consume = (!target.resolvedCreativeWB.neutral || target.resolvedRotation != 0) && source.usesBorrowedLinearBuffer &&
                        Int64(source.width)*Int64(source.height)>2_000_000
                    if consume{jpegProxyDiscarded=true;status="创意白平衡 · 深裁线性代理"}
                    r=try await renderer.render(source,recipe:target,disposable:consume)
                }
                let stats=try await cancellableWork{r.displayHistogram()}
                try Task.checkCancellation()
                guard token==revision,target==recipe else{return}
                if let fullReference{
                    uncroppedReference=UIImage(cgImage:fullReference);referenceRotation=target.resolvedRotation
                    if let croppedReference{original=UIImage(cgImage:croppedReference)}
                    else if let crop=target.crop,
                        let box=crop.rect(width:fullReference.width,height:fullReference.height),
                        let visible=fullReference.cropping(to:box) {
                        original=UIImage(cgImage:visible)
                    }else{original=uncroppedReference}
                }
                if let cg=r.image{
                    let rendered=UIImage(cgImage:cg)
                    developed=rendered;displayHistogram=stats;histogramIncludesFrame=target.frame != nil
                    renderedPreviewIdentity=photoIdentity;renderedPreviewRecipe=target
                    if let project=activeProject,project.recipe==target{StudioPreviewCache.save(rendered,for:project)}
                }
                busy=false;status="显影完成 · \(r.width) × \(r.height)"
            } catch is CancellationError {} catch {
                guard !Task.isCancelled,token==revision,target==recipe else{return}
                busy=false;status="显影失败";self.error=error.localizedDescription
            }
        }
    }
    func export(maxPixels:Int) {
        guard canExport,let renderer else{return}
        let prior=previewTask;prior?.cancel();previewTask=nil
        releasePreviewCaches()
        let data=sourceData;let demo=sample;let target=recipe;let raw=rawDocument
        exporting=true;exportCommitting=false;busy=true;status="读取出片尺寸"
        exportTask=Task {
            do {
                // The canceled preview can still be in native or ImageIO
                // work. Do not overlap its large allocations with export.
                await prior?.value;try Task.checkCancellation()
                let encoded:EncodedJPEG
                do{
                    let result:Raster
                    if let raw{
                        status="LibRaw · 完整解码（非代理）"
                        let linear=try await renderer.decodeRaw(raw,preview:false,pixelCeiling:maxPixels,settings:target.rawSettings,crop:target.crop,rotation:target.resolvedRotation)
                        try Task.checkCancellation()
                        status="原始解码 \(linear.info.width) × \(linear.info.height) · 光谱显影"
                        result=try await renderer.renderRaw(linear,recipe:target,disposable:true)
                    }else{
                        let r=try await cancellableWork{() throws -> Raster in
                            if let data{return try Raster.decode(data,pixelCeiling:maxPixels,edgeCeiling:9000,crop:target.crop,includeReference:false,rotation:target.resolvedRotation)}
                            if let demo{return demo}
                            throw StudioError.invalidImage
                        }
                        try Task.checkCancellation()
                        status="光谱显影 · \(r.width) × \(r.height) · \(target.fast ? "Fast":"Exact")"
                        result=try await renderer.render(r,recipe:target,disposable:true)
                    }
                    try Task.checkCancellation()
                    status="系统 JPEG 编码 · \(result.width) × \(result.height)"
                    encoded=try await cancellableWork{try result.encodePrivateJPEG()}
                }
                // Full-resolution RGBA ends its scope before permission
                // prompts or asynchronous system-library upload.
                try Task.checkCancellation()
                status="等待系统相册授权"
                let access=await PHPhotoLibrary.requestAuthorization(for:.addOnly)
                guard access == .authorized || access == .limited else{throw StudioError.photosDenied}
                try Task.checkCancellation()
                // PhotoKit commits a new external asset. Once started, a
                // Cancel button cannot honestly promise to undo the transaction.
                try encoded.markPhotoLibraryStarted()
                exportCommitting=true
                status="写入系统相册"
                try await PHPhotoLibrary.shared().performChanges {
                    PHAssetCreationRequest.forAsset().addResource(with:.photo,fileURL:encoded.url,options:nil)
                }
                exporting=false;exportCommitting=false;busy=false;status="已保存 \(encoded.width) × \(encoded.height) 到相册"
            } catch is CancellationError {
                exporting=false;exportCommitting=false;busy=false;status="已取消出片"
            } catch {
                exporting=false;exportCommitting=false;busy=false;status="出片失败";self.error=error.localizedDescription
            }
        }
    }
    // Original and display/reference images are independently owned.
    // Release only their rebuildable linear proxy storage. The encoded
    // original and its color route remain intact for a fresh decode.
    private func releasePreviewCaches(){
        rawProxy=nil;rawProxyBalance=nil;rawProxyShape=nil
        if sourceData != nil,let raster=proxy,raster.usesBorrowedLinearBuffer{
            proxy=raster.referenceOnly();jpegProxyShape=nil;jpegProxyDiscarded=true
        }
    }
    func releaseIdlePreviewStorage() {
        guard !projectBusy,!importingRaw else{return}
        if !exporting,busy,previewTask != nil{
            previewTask?.cancel();revision=UUID();busy=false
            status="内存压力 · 已释放预览缓存，原片与当前配方保持"
            // Keep the canceled task handle: the next preview will wait
            // until the old native/ImageIO allocations have finished.
        }
        releasePreviewCaches()
    }
    func cancel() {
        if exporting { if !exportCommitting { exportTask?.cancel() } } else { loadTask?.cancel(); previewTask?.cancel();importingRaw=false;revision=UUID();busy=false;status="已暂停显影" }
    }
}

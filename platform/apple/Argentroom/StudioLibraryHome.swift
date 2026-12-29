// SPDX-License-Identifier: GPL-3.0-or-later
import SwiftUI
import CryptoKit
import UIKit
import PhotosUI
import Photos
import Foundation
import ImageIO

/// The developed thumbnail is a disposable visualization, never a source or
/// recipe. Its key includes the complete saved revision and original hash.
/// No background import, decode, or film rendering is triggered by scrolling.
@MainActor enum StudioPreviewCache {
    private static func root()->URL? {
        FileManager.default.urls(for:.cachesDirectory,in:.userDomainMask).first?
            .appendingPathComponent("Argentroom/ProjectPreviews",isDirectory:true)
    }
    // Include the actual rendering/decoder generation. A major change
    // to LibRaw, the ingress bridge or the physical look advances this
    // cache schema rather than misrepresenting an old thumbnail.
    static let didStore=Notification.Name("Argentroom.ProjectPreviewDidStore")
    static func key(_ p:StudioProject)->String? {
        let encoder=JSONEncoder();encoder.outputFormatting=[.sortedKeys]
        guard let recipe=try? encoder.encode(p.recipe) else{return nil}
        let digest=SHA256.hash(data:recipe).map{String(format:"%02x",$0)}.joined()
        return [p.id.uuidString,p.sourceHash,String(p.modified.timeIntervalSinceReferenceDate.bitPattern,radix:16),digest,
            String(p.pixelCeiling),p.isRaw ? "raw0222" : "managed-image","preview2"].joined(separator:"-")+".jpg"
    }
    nonisolated private static func read(_ u:URL)->Data?{
        guard !Task.isCancelled,
              let v=try? u.resourceValues(forKeys:[.fileSizeKey,.isRegularFileKey,.isSymbolicLinkKey]),
              v.isRegularFile==true,v.isSymbolicLink != true,let size=v.fileSize,size>0,size<=1_048_576,
              let data=try? Data(contentsOf:u),data.count==size,
              let image=CGImageSourceCreateWithData(data as CFData,[kCGImageSourceShouldCache:false] as CFDictionary),
              let properties=CGImageSourceCopyPropertiesAtIndex(image,0,nil) as? [CFString:Any],
              let w=properties[kCGImagePropertyPixelWidth] as? Int,
              let h=properties[kCGImagePropertyPixelHeight] as? Int,
              w>0,h>0,w<=320,h<=320,!Task.isCancelled else{return nil}
        return data
    }
    static func load(_ p:StudioProject,directory:URL?=nil) async->UIImage? {
        guard let name=key(p),let url=(directory ?? root())?.appendingPathComponent(name) else{return nil}
        let task=Task.detached(priority:.utility){Self.read(url)}
        let data=await withTaskCancellationHandler(operation:{await task.value},onCancel:{task.cancel()})
        guard !Task.isCancelled,let data else{return nil}
        return UIImage(data:data)
    }
    static func save(_ image:UIImage,for project:StudioProject,directory:URL?=nil,afterAtomicWrite:(()->Void)?=nil) {
        guard let root=directory ?? root(),let name=key(project),image.size.width>0,image.size.height>0 else{return}
        let scale=min(1,320/max(image.size.width,image.size.height))
        let size=CGSize(width:max(1,image.size.width*scale),height:max(1,image.size.height*scale))
        let format=UIGraphicsImageRendererFormat();format.scale=1;format.opaque=true
        let thumb=UIGraphicsImageRenderer(size:size,format:format).image{context in
            UIColor.black.setFill();context.cgContext.fill(CGRect(origin:.zero,size:size))
            image.draw(in:CGRect(origin:.zero,size:size))
        }
        guard let jpeg=thumb.jpegData(compressionQuality:0.82),jpeg.count<=1_048_576 else{return}
        do {
            try FileManager.default.createDirectory(at:root,withIntermediateDirectories:true)
            let url=root.appendingPathComponent(name)
            try jpeg.write(to:url,options:[.atomic,.completeFileProtectionUntilFirstUserAuthentication])
            // The exact saved key is the notification identity. Once the
            // write succeeds, do not suppress its signal merely because
            // a scrolling task was concurrently canceled.
            afterAtomicWrite?()
            NotificationCenter.default.post(name:didStore,object:name)
            // Only app-owned cache siblings of this exact UUID. The actual
            // immutable RAW/project store is separate and never touched.
            for candidate in try FileManager.default.contentsOfDirectory(at:root,includingPropertiesForKeys:nil)
                where candidate.lastPathComponent.hasPrefix(project.id.uuidString+"-") && candidate != url {
                try? FileManager.default.removeItem(at:candidate)
            }
            // Optional bounded LRU. Only managed JPGs in this cache; never
            // touch originals or unrelated cache files.
            let previews=try FileManager.default.contentsOfDirectory(at:root,includingPropertiesForKeys:[.contentModificationDateKey,.isRegularFileKey,.isSymbolicLinkKey])
                .compactMap{candidate -> (URL,Date)? in
                    guard candidate.pathExtension=="jpg",UUID(uuidString:String(candidate.lastPathComponent.prefix(36))) != nil,
                          let v=try? candidate.resourceValues(forKeys:[.contentModificationDateKey,.isRegularFileKey,.isSymbolicLinkKey]),
                          v.isRegularFile==true,v.isSymbolicLink != true else{return nil}
                    return (candidate,v.contentModificationDate ?? .distantPast)
                }.sorted{$0.1>$1.1}
            for (candidate,_) in previews.dropFirst(96){try? FileManager.default.removeItem(at:candidate)}
        }catch{ /* A preview cache is optional, not a photo save gate. */ }
    }
    static func remove(_ id:UUID) {
        guard let root=root(),let files=try? FileManager.default.contentsOfDirectory(at:root,includingPropertiesForKeys:nil) else{return}
        for f in files where f.lastPathComponent.hasPrefix(id.uuidString+"-"){try? FileManager.default.removeItem(at:f)}
    }
}

struct StudioLibraryHome: View {
    @ObservedObject var studio:StudioModel
    @Binding var photo:PhotosPickerItem?
    let openFiles:()->Void
    let openCamera:()->Void
    let openProject:(StudioProject)->Void
    let openOriginal:(CameraArchiveEntry)->Void
    let resume:()->Void
    let sample:()->Void
    @Binding var query:String
    @Binding var section:Int
    @Binding var returnAnchor:String?
    @Environment(\.dynamicTypeSize) private var dynamicType
    private let accent=Color(red:0.96,green:0.71,blue:0.39)
    @State private var showingList=false
    private var hasCatalog:Bool{!studio.projects.isEmpty || !studio.cameraOriginals.isEmpty}
    private var projects:[StudioProject]{
        let q=query.trimmingCharacters(in:.whitespacesAndNewlines)
        if q.isEmpty{return studio.projects}
        let matchingFilms=Set(studio.films.filter{$0.name.localizedCaseInsensitiveContains(q)}.map(\.id))
        return studio.projects.filter{$0.name.localizedCaseInsensitiveContains(q) ||
            $0.originalName.localizedCaseInsensitiveContains(q) || matchingFilms.contains($0.recipe.film)}
    }
    private var originals:[CameraArchiveEntry]{
        let q=query.trimmingCharacters(in:.whitespacesAndNewlines)
        return studio.cameraOriginals.filter{q.isEmpty || $0.url.lastPathComponent.localizedCaseInsensitiveContains(q) || $0.container.title.localizedCaseInsensitiveContains(q)}
    }
    private var useList:Bool{showingList || dynamicType.isAccessibilitySize}
    private var columns:[GridItem]{
        [GridItem(useList ? .flexible():.adaptive(minimum:132),spacing:10,alignment:.top)]
    }
    @ViewBuilder private var heading:some View{
        ViewThatFits(in:.horizontal){
            HStack(alignment:.firstTextBaseline){
                Text("暗房库").font(.largeTitle.weight(.bold)).accessibilityAddTraits(.isHeader)
                Spacer()
                Text("\(studio.projects.count) 工程 · \(studio.cameraOriginals.count) 原片")
                    .font(.caption.monospacedDigit()).foregroundStyle(Color.secondary)
            }
            VStack(alignment:.leading,spacing:5){
                Text("暗房库").font(.largeTitle.weight(.bold)).accessibilityAddTraits(.isHeader)
                Text("\(studio.projects.count) 工程 · \(studio.cameraOriginals.count) 原片")
                    .font(.caption).foregroundStyle(Color.secondary)
            }
        }
    }
    @ViewBuilder private var resumeCard:some View{
        if studio.hasPhoto {
            Button(action:resume){
                HStack(spacing:14){
                    if let preview=studio.hasCurrentDevelopedPreview ? studio.developed:studio.original{
                        Image(uiImage:preview).resizable().scaledToFill().frame(width:82,height:72).clipped()
                    }else{Image(systemName:"photo").frame(width:82,height:72)}
                    VStack(alignment:.leading,spacing:4){
                        Text("继续编辑").font(.headline)
                        if studio.hasUnsavedWork{Text("配方尚未保存").font(.caption).foregroundStyle(accent)}
                        Text(studio.currentSourceTitle).foregroundStyle(Color.secondary).font(.footnote).lineLimit(2)
                    }
                    Spacer()
                    Image(systemName:"chevron.right").foregroundStyle(Color.secondary)
                }.padding(10).background(.thinMaterial,in:RoundedRectangle(cornerRadius:12))
            }.buttonStyle(.plain).disabled(studio.projectBusy || studio.exporting).accessibilityIdentifier("library-resume")
        }
    }
    private var importActions:some View{
        let stack=dynamicType.isAccessibilitySize ? AnyLayout(VStackLayout(spacing:8)):AnyLayout(HStackLayout(spacing:10))
        return stack{
            PhotosPicker(selection:$photo,matching:.images,preferredItemEncoding:.current,photoLibrary:.shared()){
                Label("相册",systemImage:"photo.on.rectangle").font(.headline)
                    .frame(maxWidth:.infinity,minHeight:46)
            }.buttonStyle(.borderedProminent).tint(accent).foregroundStyle(.black)
                .accessibilityLabel("从相册导入照片")
            Button(action:openFiles){
                Label("文件 / RAW",systemImage:"folder").font(.headline)
                    .frame(maxWidth:.infinity,minHeight:46)
            }.buttonStyle(.bordered).accessibilityLabel("从文件导入 RAW 或照片")
        }.disabled(studio.exporting || studio.projectBusy)
    }
    @ViewBuilder private var filtering:some View{
        if hasCatalog {
            HStack{
                Picker("暗房库",selection:$section){
                    Text("全部").tag(0);Text("工程").tag(1);Text("原片").tag(2)
                }.pickerStyle(.segmented).accessibilityIdentifier("library-filter")
                if !dynamicType.isAccessibilitySize{
                    Button{showingList.toggle()}label:{
                        Image(systemName:showingList ? "square.grid.2x2":"list.bullet").frame(width:44,height:44)
                    }.accessibilityLabel(showingList ? "切换到网格":"切换到列表")
                        .accessibilityIdentifier("library-display")
                }
            }
            HStack(spacing:9){
                Image(systemName:"magnifyingglass").foregroundStyle(Color.secondary)
                TextField("搜索工程、胶片或原片",text:$query).accessibilityIdentifier("library-search")
                if !query.isEmpty{
                    Button{query=""}label:{Image(systemName:"xmark.circle.fill").frame(minWidth:44,minHeight:44)}
                        .accessibilityLabel("清除搜索")
                }
            }.padding(.horizontal,12).frame(minHeight:44)
             .background(.thinMaterial,in:RoundedRectangle(cornerRadius:11))
        }
    }
    @ViewBuilder private var projectGrid:some View{
        if section != 2 && !projects.isEmpty {
            Text("暗房工程").font(.title2.weight(.semibold)).accessibilityAddTraits(.isHeader)
            LazyVGrid(columns:columns,alignment:.leading,spacing:16){
                ForEach(projects){p in
                    StudioProjectTileButton(project:p,list:useList,film:studio.films.first{$0.id==p.recipe.film}?.name,disabled:studio.projectBusy || studio.exporting){
                        returnAnchor="project:"+p.id.uuidString;openProject(p)
                    }.id("project:"+p.id.uuidString)
                }
            }
        }
    }
    @ViewBuilder private var originalGrid:some View{
        if section != 1 && !originals.isEmpty {
            Text("相机原片").font(.title2.weight(.semibold)).accessibilityAddTraits(.isHeader)
            LazyVGrid(columns:columns,alignment:.leading,spacing:16){
                ForEach(originals){p in
                    StudioOriginalTileButton(entry:p,list:useList,disabled:studio.projectBusy || studio.exporting){
                        returnAnchor="original:"+p.id.uuidString;openOriginal(p)
                    }.id("original:"+p.id.uuidString)
                }
            }
        }
    }
    @ViewBuilder private var emptyHint:some View{
        if (section==2 || projects.isEmpty) && (section==1 || originals.isEmpty) {
            VStack(spacing:12){
                Image(systemName:query.isEmpty ? "photo.on.rectangle":"magnifyingglass")
                    .font(.system(size:42,weight:.ultraLight)).foregroundStyle(Color.secondary)
                Text(hasCatalog ? "没有符合条件的照片":(studio.hasPhoto ? "还没有保存的工程":"从第一张照片开始"))
                    .font(.title3.weight(.medium))
                if hasCatalog {
                    Button("显示全部"){query="";section=0}.frame(minHeight:44)
                } else {
                    Text("导入后选择「保存当前配方」，下次可用同一份原片继续显影。")
                        .font(.subheadline).foregroundStyle(Color.secondary).multilineTextAlignment(.center)
                }

            }.frame(maxWidth:.infinity).padding(.vertical,38)
        }

        if let error=studio.projectError ?? studio.cameraArchiveError{
            Label(error,systemImage:"exclamationmark.triangle").font(.footnote).foregroundStyle(Color.secondary)
        }
    }
    private var sampleAction:some View{
        Button(action:sample){
            Label("打开色彩测试图",systemImage:"photo.artframe")
                .font(.subheadline).frame(maxWidth:.infinity,minHeight:44,alignment:.leading)
                .contentShape(Rectangle())
        }.buttonStyle(.plain).foregroundStyle(Color.secondary)
         .accessibilityLabel("打开色彩测试图")
    }
    @ViewBuilder private var cameraAction:some View{
        if UIImagePickerController.isSourceTypeAvailable(.camera) {
            Button(action:openCamera){
                Label("拍摄",systemImage:"camera.fill").font(.headline.weight(.semibold))
                    .frame(minWidth:104,minHeight:52).padding(.horizontal,14)
                    .foregroundStyle(Color.black).background(accent,in:Capsule())
            }.buttonStyle(DarkroomPressStyle()).accessibilityLabel("拍摄")
                .disabled(studio.exporting || studio.projectBusy)
                .padding(.vertical,6).frame(maxWidth:.infinity)
        }
    }
    private var tools:some View {
        VStack(alignment:.leading,spacing:13){
            heading
            if dynamicType.isAccessibilitySize{sampleAction}
            resumeCard
            importActions
            if !dynamicType.isAccessibilitySize{sampleAction}
            filtering
        }
    }
    private func catalog(side:Bool)->some View {
        ScrollViewReader { reader in
            ScrollView{
                VStack(alignment:.leading,spacing:18){
                    if !side{tools}
                    projectGrid
                    originalGrid
                    emptyHint
                }.padding(16).frame(maxWidth:1100).frame(maxWidth:.infinity)
            }.scrollDismissesKeyboard(.interactively)
             .accessibilityIdentifier("studio-library-home")
             .refreshable{await studio.refreshProjects();await studio.refreshCameraOriginals()}
             .task{
                 await studio.refreshProjects();await studio.refreshCameraOriginals()
                 if let anchor=returnAnchor{reader.scrollTo(anchor,anchor:.center)}
             }
        }
    }
    var body:some View {
        GeometryReader{geo in
            if geo.size.width>=860 && geo.size.height>=480 {
                HStack(spacing:0) {
                    ScrollView{tools.padding(16)}.scrollDismissesKeyboard(.interactively)
                        .safeAreaInset(edge:.bottom){cameraAction}
                        .frame(width:dynamicType.isAccessibilitySize ? 356:324)
                        .background(.thinMaterial)
                    Divider()
                    catalog(side:true)
                }
            }else{
                catalog(side:false).safeAreaInset(edge:.bottom){cameraAction}
            }
        }
        .onChange(of:hasCatalog){_,available in if !available{section=0;query=""}}
    }
}

/// Keep each grid's generic Button and accessibility modifiers local to a
/// small View type rather than one large SwiftUI builder expression.
private struct StudioProjectTileButton:View{
    let project:StudioProject
    let list:Bool
    let film:String?
    let disabled:Bool
    let action:()->Void
    var body:some View{
        Button(action:action){StudioProjectTile(project:project,list:list,film:film)}
            .buttonStyle(.plain).disabled(disabled)
            .accessibilityIdentifier("library-project."+project.id.uuidString)
    }
}
private struct StudioOriginalTileButton:View{
    let entry:CameraArchiveEntry
    let list:Bool
    let disabled:Bool
    let action:()->Void
    private var displayName:String{entry.url.lastPathComponent}
    private var fileStatus:String{entry.detail}
    private var accessibilityTitle:String{[displayName,entry.container.title,fileStatus].joined(separator:" · ")}
    var body:some View{
        Button(action:action){StudioOriginalTile(entry:entry,list:list)}
            .buttonStyle(.plain).disabled(disabled || !entry.canOpen)
            .accessibilityLabel(accessibilityTitle)
            .accessibilityIdentifier("library-original."+entry.id.uuidString)
    }
}
private struct StudioOriginalTile:View{
    let entry:CameraArchiveEntry
    let list:Bool
    @State private var loaded:(CameraLibraryThumbnail.Key,CGImage)?
    private var icon:String{entry.container == .rawContainer ? "camera.aperture":"photo"}
    private var status:String{
        switch entry.state{
        case .sealed:return "打开时核验"
        case .pending:return "等待恢复"
        case .unsealed:return "无首次凭证"
        case .unavailable:return "文件待核实"
        }
    }
    var body:some View{
        let key=CameraLibraryThumbnail.Key(entry)
        let layout=list ? AnyLayout(HStackLayout(spacing:12)):AnyLayout(VStackLayout(alignment:.leading,spacing:7))
        layout {
            Rectangle().fill(Color.white.opacity(0.055)).aspectRatio(1,contentMode:.fit)
                .overlay{
                    if let loaded,loaded.0==key{
                        Image(decorative:loaded.1,scale:1).resizable().scaledToFill()
                    }else{Image(systemName:icon).font(.title).foregroundStyle(.secondary)}
                }
                .clipShape(RoundedRectangle(cornerRadius:9)).frame(width:list ? 78:nil)
            VStack(alignment:.leading,spacing:4) {
                Text(entry.container.title+" · "+status).font(.caption.weight(.medium))
                Text(entry.url.lastPathComponent).font(.subheadline).lineLimit(2).truncationMode(.middle)
                Text(entry.modified,style:.date).font(.caption).foregroundStyle(Color.secondary)
            }.frame(maxWidth:.infinity,alignment:.leading)
        }.task(id:key){
            guard let key,loaded?.0 != key else{return}
            do{try await Task.sleep(for:.milliseconds(180))}catch{return}
            guard let image=await CameraLibraryThumbnail.shared.load(key),!Task.isCancelled else{return}
            loaded=(key,image)
        }
    }
}

private struct StudioProjectTile:View{
    let project:StudioProject
    let list:Bool
    let film:String?
    private struct Loaded{let key:String;let image:UIImage}
    private struct LoadID:Hashable{let key:String?;let revision:Int}
    @State private var loaded:Loaded?
    @State private var revision=0
    var body:some View{
        let key=StudioPreviewCache.key(project)
        // A reused cell never displays another source/recipe, even before
        // SwiftUI starts its replacement task. Same exact content remains
        // visible during a refresh without flashing the placeholder.
        let preview=loaded.flatMap{$0.key==key ? $0.image:nil}
        let layout=list ? AnyLayout(HStackLayout(spacing:12)):AnyLayout(VStackLayout(alignment:.leading,spacing:7))
        layout{
            ZStack(alignment:.bottomLeading){
                Rectangle().fill(Color.white.opacity(0.055)).aspectRatio(1,contentMode:.fit)
                    .overlay{
                        if let preview{Image(uiImage:preview).resizable().scaledToFill().clipped()}
                        else{Image(systemName:"photo").font(.system(size:32,weight:.light)).foregroundStyle(.secondary)}
                    }.clipped()
                if !list {Text(project.isRaw ? "RAW":"照片").font(.caption.weight(.semibold)).padding(6)
                    .background(.black.opacity(0.75),in:RoundedRectangle(cornerRadius:5)).padding(6)
                }
                if preview==nil && !list{
                    Text("未生成小样").font(.caption2).padding(5).background(.black.opacity(0.7),in:RoundedRectangle(cornerRadius:5))
                        .frame(maxWidth:.infinity,maxHeight:.infinity,alignment:.topTrailing).padding(5)
                }
            }.clipShape(RoundedRectangle(cornerRadius:9)).frame(width:list ? 78:nil)
            VStack(alignment:.leading,spacing:4) {
                Text(project.name).font(.subheadline.weight(.medium)).lineLimit(2)
                if let film{Text(film).font(.caption).foregroundStyle(.secondary).lineLimit(2)}
                if list{Text(project.isRaw ? "RAW":"照片").font(.caption.weight(.medium))}
                Text(project.modified,style:.date).font(.caption).foregroundStyle(.secondary)
            }.frame(maxWidth:.infinity,alignment:.leading)
        }.task(id:LoadID(key:key,revision:revision)){
            guard let key else{return}
            let image=await StudioPreviewCache.load(project)
            guard !Task.isCancelled,let image else{return}
            loaded=Loaded(key:key,image:image)
        }.onReceive(NotificationCenter.default.publisher(for:StudioPreviewCache.didStore)){note in
            if let name=note.object as? String,name==key{revision &+= 1}
        }.accessibilityElement(children:.combine)
    }
}

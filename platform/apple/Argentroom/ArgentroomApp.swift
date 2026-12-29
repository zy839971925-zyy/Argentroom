// Argentroom — native adaptive iPhone/iPad darkroom. GPL-3.0-or-later.
import SwiftUI
import Combine
import PhotosUI
import Photos
import UIKit
import UniformTypeIdentifiers

@main
struct ArgentroomApp: App {
    var body:some Scene { WindowGroup { StudioView() } }
}
private enum MobileDevelopGroup:String,CaseIterable,Identifiable,Hashable{
    case basic,composition,development,process,color
    var id:String{rawValue}
    var title:String{
        switch self{case .basic:return "曝光";case .composition:return "构图";case .development:return "冲洗";case .process:return "印放";case .color:return "色彩"}
    }
}
struct StudioView:View {
    @StateObject private var studio=StudioModel()
    @State private var surface:StudioSurface = .library
    @State private var pendingReplacement:(()->Void)?
    @State private var confirmReplacement=false
    @State private var showFilmChooser=false
    @State private var showExportOptions=false
    @State private var photo:PhotosPickerItem?
    @State private var libraryQuery=""
    @State private var librarySection=0
    @State private var libraryReturnAnchor:String?
    @State private var importing=false
    @State private var camera=false
    @State private var showCameraPreset=false
    @AppStorage("argentroom-camera-develop-v1") private var savedCameraPreset=Data()
    @State private var showLooks=false
    @State private var showContactSheet=false
    @State private var showCreativeGrade=false
    @State private var showCreativeWB=false
    @State private var showProjects=false
    @State private var showSourceStatus=false
    @State private var stockNotes:FilmStock?
    @State private var comparing=false
    @State private var splitComparing=false
    @State private var splitFraction=0.5
    @State private var findFilm=""
    @State private var maxPixels=12_000_000
    @State private var request=UUID()
    @State private var inspectorVisible=true
    @State private var railVisible=false
    @GestureState private var railDelta = 0.0
    @GestureState private var inspectorDelta = 0.0
    @Environment(\.layoutDirection) private var layoutDirection
    @State private var mobilePanel=0
    @State private var mobileDevelopGroup:MobileDevelopGroup = .basic
    @State private var expandedDevelopPanel=false
    @State private var layoutMode=StudioLayout(wide:false,threeColumn:false)
    @FocusState private var searchingFilm:Bool
    @SceneStorage("studio.filmRail") private var railWidth=230.0
    @SceneStorage("studio.inspector") private var inspectorWidth=312.0
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var dynamicType
    private let accent=Color(red:0.96,green:0.71,blue:0.39)
    private let dark=Color(red:0.078,green:0.077,blue:0.076)

    private var canSplitCompare:Bool{studio.hasCurrentDevelopedPreview && studio.recipe.frame == nil && PhotoViewport.compatible(studio.original,studio.developed)}
    private func resetComparison(){comparing=false;splitComparing=false;splitFraction=0.5}
    private var stocks:[FilmStock]{
        let q=findFilm.trimmingCharacters(in:.whitespacesAndNewlines)
        if q.isEmpty{return studio.films}
        return studio.films.filter{$0.name.localizedCaseInsensitiveContains(q)||$0.id.localizedCaseInsensitiveContains(q)||String($0.iso ?? 0).contains(q)}
    }
    var body:some View {
        NavigationStack {
            Group {
                if surface == .library {
                    StudioLibraryHome(studio:studio,photo:$photo,openFiles:beginFiles,
                        openCamera:beginCamera,openProject:openLibraryProject,openOriginal:openLibraryOriginal,
                        resume:{surface = .darkroom},sample:{replaceIfNeeded{studio.openSample();surface = .darkroom}},
                        manage:{showProjects=true},query:$libraryQuery,section:$librarySection,returnAnchor:$libraryReturnAnchor)
                } else if surface == .viewer {
                    photoViewer
                } else {
                    GeometryReader{geo in
                // An iPad keyboard must not force a landscape workspace into the phone dock.
                let mode=StudioLayout.resolve(width:Double(geo.size.width),height:Double(geo.size.height),
                    isPad:UIDevice.current.userInterfaceIdiom == .pad,accessibility:dynamicType.isAccessibilitySize)
                let wide=mode.wide
                let tri=mode.threeColumn
                Group {
                    if wide{
                        let rail = StudioPanelWidth(saved: railWidth, lower: 190, upper: min(300, Double(geo.size.width) * 0.26))
                        let panel = StudioPanelWidth(saved: inspectorWidth, lower: 260, upper: min(390, Double(geo.size.width) * (tri ? 0.36 : 0.46)))
                        HStack(spacing:0){
                            if tri && railVisible {
                                filmRail.frame(width:CGFloat(rail.width(railDelta)))
                                handle("胶片目录宽度",identifier:"panel-film-resize",value: $railWidth, bounds: rail, delta: $railDelta, sign: 1)
                            }
                            preview().frame(maxWidth:.infinity,maxHeight:.infinity)
                            if inspectorVisible {
                                handle("显影面板宽度",identifier:"panel-develop-resize",value: $inspectorWidth, bounds: panel, delta: $inspectorDelta, sign: -1)
                                VStack(spacing:7){
                                    // A single instrument panel, not an endless stack
                                    // of all controls. Stage state survives resize.
                                    materialSummary
                                    mobileDevelopWorkspace
                                }.padding(9)
                                 .frame(width:CGFloat(panel.width(inspectorDelta)))
                                 .frame(maxHeight:.infinity,alignment:.top)
                                 .background(.thinMaterial,in:RoundedRectangle(cornerRadius:13))
                            }
                        }.padding(14)
                    }else{
                        let phone=StudioPhoneLayout.resolve(width:Double(geo.size.width),height:Double(geo.size.height),
                            accessibility:dynamicType.isAccessibilitySize)
                        let filmSearchActive=mobilePanel==0 && searchingFilm
                        let developing=mobilePanel==1
                        let fullInspector=developing && expandedDevelopPanel
                        if phone.shortLandscape{
                            // A vertical 44–48pt dock in a short landscape
                            // window preserves actual photo and inspector height.
                            // The approved floating bottom dock remains in portrait.
                            VStack(spacing:5){
                                HStack(spacing:9){
                                    if !fullInspector && !filmSearchActive{preview(compact:true,shortLandscape:true).frame(maxWidth:.infinity,maxHeight:.infinity)}
                                    Group{
                                        if developing{mobileDevelopWorkspace}
                                        else{
                                            ScrollView{VStack(alignment:.leading,spacing:13){
                                                if mobilePanel==0{filmShelf()}else{exportPanel}
                                            }.padding(12)}.scrollDismissesKeyboard(.interactively)
                                             .accessibilityIdentifier(mobilePanel==0 ? "compact-film-shelf-scroll":"compact-export-scroll")
                                             .background(.thinMaterial,in:RoundedRectangle(cornerRadius:13))
                                        }
                                    }.frame(width:fullInspector || filmSearchActive ? nil:CGFloat(phone.inspectorWidth))
                                     .frame(maxWidth:fullInspector || filmSearchActive ? .infinity:nil,maxHeight:.infinity)
                                    if phone.trailingDock && !filmSearchActive{landscapeDock}
                                }.frame(maxHeight:.infinity)
                                if !phone.trailingDock && !filmSearchActive{mobileDock(compact:true)}
                            }.padding(.horizontal,12).padding(.bottom,4)
                        }else{
                            VStack(spacing:9){
                                if developing{
                                    if !fullInspector{preview(compact:true).frame(maxWidth:.infinity,maxHeight:.infinity)}
                                    let inspectorHeight=min(geo.size.height*(dynamicType.isAccessibilitySize ? 0.60:0.48),
                                                            dynamicType.isAccessibilitySize ? 440:365)
                                    mobileDevelopWorkspace.frame(maxHeight:fullInspector ? .infinity:inspectorHeight)
                                }else{
                                    if !filmSearchActive{preview().frame(maxWidth:.infinity,maxHeight:.infinity)}
                                    ScrollView{
                                        VStack(alignment:.leading,spacing:13){
                                            if mobilePanel==0 {filmShelf()}else{exportPanel}
                                        }.padding(12)
                                    }.scrollDismissesKeyboard(.interactively)
                                     .accessibilityIdentifier(mobilePanel==0 ? "compact-film-shelf-scroll":"compact-export-scroll")
                                     .frame(maxHeight:filmSearchActive ? .infinity : min(max(116,geo.size.height*0.29),dynamicType.isAccessibilitySize ? 310:255))
                                     .background(.thinMaterial,in:RoundedRectangle(cornerRadius:13))
                                }
                                if !filmSearchActive{mobileDock()}
                            }.padding(.horizontal,12).padding(.bottom,7)
                        }
                    }
                }
                .onChange(of:mode,initial:true){_,value in layoutMode=value}
                .animation(reduceMotion ? nil:.spring(response:0.36,dampingFraction:0.86),value:inspectorVisible)
                .animation(reduceMotion ? nil:.spring(response:0.36,dampingFraction:0.86),value:railVisible)
                    }
                }
            }
            // A modal material selection owns accessibility and keyboard
            // input. Do not leave the same film-search/card IDs exposed
            // underneath it, where VoiceOver would enter the wrong field.
            .accessibilityHidden(showFilmChooser)
            .background(dark)
            .navigationTitle(surface == .library ? "Argentroom":studio.currentSourceTitle)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar{
                ToolbarItemGroup(placement:.topBarLeading){
                    if surface != .library {
                        Button{searchingFilm=false;surface=surface.back;resetComparison()}label:{Image(systemName:"chevron.left")}
                            .accessibilityLabel(surface == .darkroom ? "返回照片":"返回暗房库")
                            .accessibilityIdentifier("studio-back").disabled(studio.exporting || studio.projectBusy)
                    } else {
                        Button(action:beginFiles){Image(systemName:"plus")}
                            .accessibilityLabel("添加文件").keyboardShortcut("o",modifiers:.command)
                            .disabled(studio.exporting || studio.projectBusy)
                    }
                }
                ToolbarItemGroup(placement:.topBarTrailing){
                    if surface == .library {
                        Button{showProjects=true}label:{Image(systemName:"rectangle.stack")}
                            .accessibilityLabel("暗房工程").accessibilityIdentifier("open-studio-projects")
                            .disabled(studio.exporting || studio.projectBusy)
                        Menu{
                            Button("打开色彩测试图",systemImage:"photo.artframe"){replaceIfNeeded{studio.openSample();surface = .darkroom}}
                            Button("拍摄显影预设",systemImage:"camera.filters"){showCameraPreset=true}
                                .accessibilityIdentifier("library-camera-preset")
                            Button("拍摄",systemImage:"camera"){beginCamera()}
                                .disabled(!UIImagePickerController.isSourceTypeAvailable(.camera))
                        }label:{Image(systemName:"ellipsis.circle")}.accessibilityLabel("暗房库更多操作")
                    } else {
                        Button{searchingFilm=false;showFilmChooser=true}label:{Image(systemName:"film")}
                            .accessibilityLabel("选择胶片").accessibilityIdentifier("open-material-chooser")
                            .disabled(studio.exporting || studio.projectBusy)
                        Button{showProjects=true}label:{Image(systemName:"rectangle.stack")}
                            .accessibilityLabel("暗房工程").accessibilityIdentifier("open-studio-projects")
                            .disabled(studio.exporting || studio.projectBusy)
                        if surface == .darkroom && layoutMode.threeColumn{
                            Button{railVisible.toggle()}label:{Image(systemName:"sidebar.left")}.accessibilityLabel("切换胶片目录")
                        }
                        if surface == .darkroom && layoutMode.wide{
                            Button{inspectorVisible.toggle()}label:{Image(systemName:"sidebar.right")}.accessibilityLabel("切换显影面板")
                        }
                        if surface == .darkroom {
                            Button{showExportOptions=true}label:{Image(systemName:"square.and.arrow.up")}
                                .accessibilityLabel("导出照片").keyboardShortcut("s",modifiers:[.command,.shift]).disabled(!studio.canExport)
                        }
                    }
                }
            }
            .confirmationDialog("当前修改尚未存为工程",isPresented:$confirmReplacement,titleVisibility:.visible){
                Button("先保存工程"){pendingReplacement=nil;showProjects=true}
                Button("放弃未保存的调整",role:.destructive){let action=pendingReplacement;pendingReplacement=nil;action?()}
                Button("取消",role:.cancel){pendingReplacement=nil}
            }message:{Text("更换照片会关闭当前工作。相册和已封存相机原片不会被删除。")}
            // A popover with intrinsic navigation content collapsed to a
            // 24pt viewport on actual iPadOS, and its compact adaptation
            // exposed the shelf search behind it on iPhone. Use a genuine
            // modal sheet with a sized scrolling viewport on both platforms.
            .sheet(isPresented:$showFilmChooser){
                StudioMaterialChooser(studio:studio,accent:accent)
                    .frame(maxWidth:.infinity,maxHeight:.infinity)
                    .presentationDetents([.large]).presentationDragIndicator(.visible)
            }
            .sheet(isPresented:$showExportOptions){
                NavigationStack{ScrollView{exportPanel.padding(18)}
                    .navigationTitle("出片设置").navigationBarTitleDisplayMode(.inline)
                    .toolbar{ToolbarItem(placement:.confirmationAction){Button("完成"){showExportOptions=false}}}
                }.presentationDetents([.medium,.large]).presentationDragIndicator(.visible)
            }
            .sheet(isPresented:$importing){
                NativeOriginalPicker(onSelection:{url in
                    // Begin the scope inside the UIKit delegate. The picker
                    // makes a provider copy, and the darkroom verifies its
                    // own independent source snapshot before processing.
                    request=UUID();resetComparison();studio.openFile(url)
                    surface = .viewer;importing=false
                },onCancel:{importing=false})
                    .ignoresSafeArea()
            }
            .onOpenURL{url in
                if !studio.exporting{
                    replaceIfNeeded{request=UUID();resetComparison();studio.openFile(url);surface = .viewer}
                }
            }
            .sheet(isPresented:$showCameraPreset){
                // This is deliberately available even when the current
                // device cannot take a photo (e.g. a simulator/iPad window).
                // It never changes the open editor's recipe or camera AE.
                let restored=CameraDevelopIntent.restoredPreference(savedCameraPreset,availableFilms:Set(studio.films.map(\.id)))
                CameraDevelopSheet(films:studio.films,initial:restored ?? .standard,unresolvedPreference:!savedCameraPreset.isEmpty && restored==nil){value in
                    if let bytes=value.preferenceBytes(){savedCameraPreset=bytes}
                    showCameraPreset=false
                }.presentationDetents([.large]).presentationDragIndicator(.visible)
            }
            .fullScreenCover(isPresented:$camera){NativeCamera(films:studio.films){entry in
                Task{if await studio.openCameraOriginal(entry){resetComparison();surface = .viewer}}
            }}
            .sheet(item:$stockNotes){stock in
                StockNotesSheet(stock:stock,note:studio.fieldNote(for:stock.id)).presentationDetents([.medium,.large]).presentationDragIndicator(.visible)
            }
            .sheet(isPresented:$showSourceStatus){
                NavigationStack{ScrollView{sourceStatusDetails(expanded:true).padding(20)}
                    .navigationTitle("显影与原片信息").navigationBarTitleDisplayMode(.inline)
                    .toolbar{ToolbarItem(placement:.confirmationAction){Button("完成"){showSourceStatus=false}}}
                }.presentationDetents([.medium,.large]).presentationDragIndicator(.visible)
            }
            .sheet(isPresented:$showLooks){StudioLooksSheet(studio:studio).presentationDetents([.large]).presentationDragIndicator(.visible)}
            .fullScreenCover(isPresented:$showContactSheet){StudioContactSheet(studio:studio)}
            .sheet(isPresented:$showProjects){
                StudioProjectsSheet(studio:studio,pixelCeiling:maxPixels,onOpened:{
                    resetComparison();surface = .darkroom
                }).presentationDetents([.large]).presentationDragIndicator(.visible)
            }
            .onChange(of:surface){_,_ in request=UUID()}
            .onChange(of:showProjects){_,visible in if visible{request=UUID()}}
            .onChange(of:studio.activeProject){_,project in
                if let project{maxPixels=project.pixelCeiling}
            }
            .onChange(of:studio.photoIdentity){_,_ in maxPixels=studio.activeProject?.pixelCeiling ?? 12_000_000}
            .onChange(of:photo){_,item in
                guard let item else{return}
                photo=nil
                replaceIfNeeded{openSelectedPhoto(item)}
            }
            .alert("Argentroom",isPresented:Binding(get:{studio.error != nil},set:{if !$0{studio.error=nil}})){
                Button("好"){studio.error=nil}
            }message:{Text(studio.error ?? "")}
        }.tint(.primary).preferredColorScheme(.dark)
            .sensoryFeedback(.selection,trigger:studio.recipe.film)
            .onReceive(NotificationCenter.default.publisher(for:UIApplication.didReceiveMemoryWarningNotification)){_ in
                studio.releaseIdlePreviewStorage()
            }
    }
    private func replaceIfNeeded(_ action:@escaping ()->Void){
        guard !studio.exporting,!studio.projectBusy else{return}
        request=UUID()
        if studio.hasUnsavedWork || (studio.activeProject.map{$0.pixelCeiling != maxPixels} ?? false){
            pendingReplacement=action;confirmReplacement=true
        }else{action()}
    }
    private func beginFiles(){replaceIfNeeded{request=UUID();importing=true}}
    private func beginCamera(){replaceIfNeeded{request=UUID();camera=true}}
    private func openLibraryProject(_ project:StudioProject){
        replaceIfNeeded{Task{if await studio.openProject(project.id){resetComparison();surface = .viewer}}}
    }
    private func openLibraryOriginal(_ entry:CameraArchiveEntry){
        replaceIfNeeded{Task{if await studio.openCameraOriginal(entry){resetComparison();surface = .viewer}}}
    }
    private func openSelectedPhoto(_ item:PhotosPickerItem){
        let token=UUID();request=token
        let source=studio.photoIdentity,base=studio.recipe,origin=surface
        let identifier=item.itemIdentifier
        let advertisedRaw=item.supportedContentTypes.contains(where:{$0.conforms(to:.rawImage)})
        func current()->Bool{
            request==token && studio.photoIdentity==source && studio.recipe==base &&
            surface==origin && !studio.projectBusy && !studio.exporting && !showProjects
        }
        Task{
            // Query only the selected identifier with pre-existing permission.
            // Do not turn a normal system picker interaction into a library
            // access prompt. A known RAW never goes through its JPEG preview.
            var knownRaw:Bool?
            if !advertisedRaw,let identifier{
                knownRaw=await Task.detached(priority:.userInitiated){
                    PhotoLibraryRaw.authorizedOriginalExists(identifier)
                }.value
            }
            guard current() else{return}
            switch PhotoLibraryRaw.route(advertisedRaw:advertisedRaw,
                hasIdentifier:identifier != nil,authorizedRaw:knownRaw){
            case .originalRaw(let requestAccess):
                guard let identifier else{return}
                resetComparison();studio.openPhotoRaw(identifier,requestAccess:requestAccess);surface = .viewer
            case .requireFiles:
                studio.error="此相册资源包含 RAW，请从“文件”选择原始 RAW 文件以保留传感器数据。"
            case .pickerCurrent:
                do{
                    if let data=try await item.loadTransferable(type:Data.self),current(){
                        resetComparison();studio.open(data);surface = .viewer
                    }
                }catch{if current(){studio.error=error.localizedDescription}}
            }
        }
    }
    private var photoViewer:some View{
        VStack(spacing:12){
            ZStack{
                Color.black
                if let image=(comparing ? studio.original:studio.developed ?? studio.original){
                    PhotoViewport(image:image,identity:studio.photoIdentity,
                        accessibilityTitle:comparing || studio.developed == nil ? (studio.isRaw ? "实际线性 RAW 参考":"输入照片"):
                            (studio.hasCurrentDevelopedPreview ? "实际光谱显影预览":"上一版显影，当前参数尚未渲染"),
                        holdReference:comparing ? nil:studio.original)
                        .clipped()
                }else if studio.busy{
                    VStack(spacing:10){ProgressView();Text(studio.status).font(.footnote).multilineTextAlignment(.center)}
                        .padding()
                }else{
                    ContentUnavailableView("照片不可用",systemImage:"photo",description:Text("返回暗房库或重新选择原片。"))
                }
            }.frame(maxWidth:.infinity,maxHeight:.infinity)
            if studio.projectBusy {
                Label(studio.status,systemImage:"hourglass").font(.footnote).foregroundStyle(.secondary)
                    .padding(.horizontal,12).accessibilityLabel("正在读取新原片；现有照片尚未替换")
            }else if studio.hasPhoto && !studio.hasCurrentDevelopedPreview && !studio.busy{
                HStack{
                    Text("当前参数尚未完成显影").font(.footnote).foregroundStyle(.secondary)
                    Spacer()
                    Button("重新显影"){studio.schedulePreview()}.buttonStyle(.bordered)
                }.padding(.horizontal,14)
            }
            HStack(alignment:.center,spacing:8){
                Button{showSourceStatus=true}label:{
                    Label(studio.isRaw ? "RAW 原片":"照片",systemImage:"info.circle").font(.subheadline)
                }.accessibilityLabel("显影与原片信息").buttonStyle(.bordered)
                if studio.hasPhoto{
                    Button{comparing.toggle()}label:{
                        Label(comparing ? "线性参考":"显影",systemImage:comparing ? "photo":"circle.lefthalf.filled")
                            .font(.subheadline).lineLimit(1)
                    }.buttonStyle(.bordered).accessibilityLabel("切换显影与输入参考")
                }
                Spacer(minLength:2)
                if studio.busy && !studio.exportCommitting{
                    Button{studio.cancel()}label:{Image(systemName:"xmark.circle").frame(minWidth:44,minHeight:44)}
                        .accessibilityLabel("取消显影")
                }else{
                    Text(studio.dimensions).font(.caption2.monospacedDigit()).foregroundStyle(.secondary).lineLimit(2)
                }
            }.padding(.horizontal,14)
            if !studio.sourceReceipt.isEmpty {
                Text(studio.sourceReceipt).font(.caption2.monospaced()).foregroundStyle(.secondary)
                    .lineLimit(2).frame(maxWidth:.infinity,alignment:.leading).padding(.horizontal,14)
                    .accessibilityLabel("原始文件校验 "+studio.sourceReceipt)
            }
        }.safeAreaInset(edge:.bottom){
            HStack(spacing:10){
                Button{showExportOptions=true}label:{
                    Image(systemName:"square.and.arrow.up").font(.title3).frame(width:52,height:48)
                }.buttonStyle(.plain).background(.ultraThinMaterial,in:Capsule())
                    .accessibilityLabel("导出照片").disabled(!studio.canExport)
                Spacer(minLength:3)
                Button{showProjects=true}label:{Image(systemName:studio.activeProject == nil ? "archivebox":"archivebox.fill").font(.title3).frame(width:48,height:48)}
                    .buttonStyle(.plain).background(.ultraThinMaterial,in:Capsule())
                    .accessibilityLabel(studio.activeProject == nil ? "保存为暗房工程":"管理已保存工程")
                    .disabled(!studio.canSaveProject)
                Button{resetComparison();surface = .darkroom}label:{
                    ViewThatFits(in:.horizontal){
                        Label("进入显影",systemImage:"slider.horizontal.3").font(.headline).fixedSize(horizontal:true,vertical:false)
                        Image(systemName:"slider.horizontal.3").font(.title3)
                    }.frame(minWidth:48,minHeight:48)
                }.buttonStyle(.borderedProminent).tint(accent).foregroundStyle(.black)
                    .accessibilityLabel("进入显影").accessibilityIdentifier("viewer-edit").disabled(!studio.hasPhoto || studio.exporting || studio.projectBusy)
            }.padding(.horizontal,16).padding(.bottom,4).background(.ultraThinMaterial)
        }
    }
    private func handle(_ label: String, identifier:String,value: Binding<Double>, bounds: StudioPanelWidth,
                        delta: GestureState<Double>, sign: Double) -> some View {
        let direction = layoutDirection == .rightToLeft ? -sign : sign
        let commit: (Double) -> Void = { offset in
            let next = bounds.width(offset)
            if next != bounds.width(0) { value.wrappedValue = next }
        }
        return Capsule()
            .fill(delta.wrappedValue == 0 ? Color.secondary.opacity(0.42) : accent)
            .frame(width: 3, height: 42)
            .frame(width: 44, height: 76)
            .contentShape(Rectangle())
            .hoverEffect(.highlight)
            .gesture(DragGesture(minimumDistance: 2, coordinateSpace: .global)
                .updating(delta) { drag, offset, transaction in
                    transaction.disablesAnimations = true
                    offset = Double(drag.translation.width) * direction
                }
                .onEnded { drag in commit(Double(drag.translation.width) * direction) })
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(label)
            .accessibilityIdentifier(identifier)
            .accessibilityValue("\(Int(bounds.width(delta.wrappedValue).rounded())) pt")
            .accessibilityAdjustableAction { adjustment in
                switch adjustment {
                case .increment: commit(12)
                case .decrement: commit(-12)
                @unknown default: break
                }
            }
    }
    private func preview(compact:Bool=false,shortLandscape:Bool=false)->some View {
        VStack(spacing:compact ? 5:10) {
            HStack(alignment:.center){
                if shortLandscape{
                    Button{showSourceStatus=true}label:{
                        Image(systemName:studio.busy ? "info.circle.fill":"info.circle")
                            .font(.system(size:20,weight:.medium)).frame(minWidth:44,minHeight:44)
                            .foregroundStyle(studio.busy ? accent:Color.secondary)
                    }.buttonStyle(.plain).accessibilityLabel("显影与原片信息")
                     .accessibilityValue(studio.status+" · "+studio.dimensions)
                     .accessibilityIdentifier("landscape-source-status")
                    if studio.busy && !studio.exportCommitting{
                        Button{studio.cancel()}label:{Image(systemName:"xmark.circle").frame(minWidth:44,minHeight:44)}
                            .accessibilityLabel("取消显影")
                    }
                }else{
                    Button{showSourceStatus=true}label:{
                        Label(studio.isRaw ? "RAW":"显影",systemImage:"info.circle").font(.caption.weight(.medium))
                    }.buttonStyle(.plain).foregroundStyle(.secondary)
                       .accessibilityLabel("显影与原片信息")
                }
                Spacer(minLength:3)
                if studio.hasPhoto {
                    ViewThatFits(in:.horizontal){
                        HStack(spacing:3){
                            Button{studio.undo()}label:{Image(systemName:"arrow.uturn.backward").frame(minWidth:44,minHeight:44)}
                                .accessibilityLabel("撤销显影调整").keyboardShortcut("z",modifiers:.command).disabled(!studio.canUndo || studio.exporting)
                            Button{studio.redo()}label:{Image(systemName:"arrow.uturn.forward").frame(minWidth:44,minHeight:44)}
                                .accessibilityLabel("重做显影调整").keyboardShortcut("z",modifiers:[.command,.shift]).disabled(!studio.canRedo || studio.exporting)
                        }.fixedSize()
                        Menu{
                            Button("撤销",systemImage:"arrow.uturn.backward"){studio.undo()}.disabled(!studio.canUndo)
                            Button("重做",systemImage:"arrow.uturn.forward"){studio.redo()}.disabled(!studio.canRedo)
                        }label:{Image(systemName:"clock.arrow.circlepath").frame(minWidth:44,minHeight:44)}
                            .accessibilityLabel("显影历史").disabled(studio.exporting || studio.projectBusy)
                    }
                    Menu{
                        Button{
                            comparing=false;splitComparing=false
                        }label:{Label("显影结果",systemImage:!comparing && !splitComparing ? "checkmark":"photo")}
                        Button{
                            comparing=true;splitComparing=false
                        }label:{Label(studio.isRaw ? "线性参考":"原片",systemImage:comparing ? "checkmark":"photo")}
                        Button{
                            comparing=false;splitComparing=true
                        }label:{Label("分割对照",systemImage:splitComparing ? "checkmark":"rectangle.split.2x1")}.disabled(!canSplitCompare)
                        Button("切换显影与输入参考"){comparing.toggle();splitComparing=false}
                            .keyboardShortcut("b",modifiers:.command)
                    }label:{
                        let symbol=splitComparing ? "rectangle.split.2x1":(comparing ? "photo":"circle.lefthalf.filled")
                        if shortLandscape{Image(systemName:symbol).frame(minWidth:30,minHeight:34)}
                        else{Label(splitComparing ? "对照":(comparing ? (studio.isRaw ? "线性参考":"原片"):"显影"),
                              systemImage:symbol).font(.caption.weight(.medium))}
                    }.buttonStyle(.bordered)
                    .accessibilityLabel("照片显示方式").accessibilityIdentifier("comparison-menu")
                }
            }
            ZStack {
                Rectangle().fill(Color.black)
                if let image=(comparing ? studio.original:studio.developed ?? studio.original) {
                    PhotoViewport(image:image,identity:studio.photoIdentity,
                        accessibilityTitle:splitComparing && canSplitCompare ? "左侧输入参考，右侧光谱显影" :
                            (comparing || studio.developed==nil ? (studio.isRaw ? "实际线性 RAW 参考":"输入照片"):
                                (studio.hasCurrentDevelopedPreview ? "实际光谱显影预览":"上一版显影，当前参数尚未渲染")),
                        reference:splitComparing && canSplitCompare ? studio.original:nil,splitFraction:splitFraction,
                        holdReference:comparing ? nil:studio.original)
                        .clipped()
                } else {
                    // The empty photo surface must remain usable at the
                    // largest type and in a short landscape window.
                    GeometryReader{geo in
                        ScrollView{
                            VStack(spacing:15){
                                Image(systemName:"film.stack").font(.system(size:48,weight:.ultraLight)).foregroundStyle(accent)
                                Text("让光成为记忆").font(.title2.weight(.medium))
                                Text("选择一张照片，沿底片与印相的路径显影。").font(.footnote).foregroundStyle(.secondary)
                                    .multilineTextAlignment(.center)
                                PhotosPicker(selection:$photo,matching:.images,preferredItemEncoding:.current,photoLibrary:.shared()){
                                    Label("从相册开始",systemImage:"photo.on.rectangle")
                                }.buttonStyle(.borderedProminent)
                                Button("从文件导入 RAW"){beginFiles()}.buttonStyle(.bordered)
                                Button("试用色彩测试图"){studio.openSample()}
                                    .font(.caption).buttonStyle(.plain).accessibilityLabel("打开色彩测试图")
                            }.padding(18).frame(maxWidth:.infinity,minHeight:geo.size.height)
                        }.scrollIndicators(.visible)
                    }
                }
            }.clipped()
                .animation(reduceMotion ? nil:.easeInOut(duration:0.2),value:comparing)
            if splitComparing && canSplitCompare {
                HStack(spacing:10){
                    if !shortLandscape{Text(studio.isRaw ? "线性参考":"原片").font(.caption2).foregroundStyle(.secondary)}
                    Slider(value:$splitFraction,in:0...1).accessibilityLabel("分割对照位置")
                        .accessibilityIdentifier("comparison-wipe-slider")
                        .accessibilityValue("\(Int(splitFraction*100))%")
                    if !shortLandscape{Text("光谱显影").font(.caption2).foregroundStyle(accent)}
                }.padding(.horizontal,8)
            }
            if !shortLandscape{
                sourceStatusDetails().padding(.horizontal,7).padding(.vertical,4).frame(maxWidth:.infinity,alignment:.leading)
            }
        }.padding(4)
    }
    private func sourceStatusDetails(expanded:Bool=false)->some View{
        VStack(alignment:.leading,spacing:5){
            HStack{
                Circle().fill(studio.busy ? accent:.green).frame(width:6,height:6).accessibilityHidden(true)
                Text(studio.status).font(.caption.monospacedDigit()).lineLimit(expanded ? nil:3)
                Spacer()
                if studio.busy{ProgressView().controlSize(.small);if !studio.exportCommitting{Button("取消"){studio.cancel()}.font(.caption)}}
                else if studio.hasPhoto && !studio.hasCurrentDevelopedPreview && !studio.projectBusy{Button("重新显影"){studio.schedulePreview()}.font(.caption)}
            }
            Text(studio.dimensions).font(.caption2.monospacedDigit()).foregroundStyle(.secondary)
            if !studio.sourceReceipt.isEmpty{
                Text(studio.sourceReceipt).font(.caption2.monospaced()).foregroundStyle(.secondary)
                    .lineLimit(expanded ? nil:3).accessibilityLabel("原始文件校验 "+studio.sourceReceipt)
            }
        }
    }
    private func filmShelf()->some View{
        VStack(alignment:.leading,spacing:10){
            filmHeading
            filmSearchField
            if searchingFilm || !findFilm.trimmingCharacters(in:.whitespacesAndNewlines).isEmpty{
                // A filtered catalog remains a vertical result list even
                // after choosing a film dismisses the keyboard. Returning
                // to the centered horizontal rail could clip neighboring
                // results outside the window (including their AX targets).
                Text("搜索结果").font(.caption.weight(.medium)).foregroundStyle(.secondary)
                    .accessibilityIdentifier("wide-film-search-results")
                LazyVStack(spacing:8){
                    ForEach(stocks){stock in compactFilmResult(stock)}
                }
            }else{
                ScrollViewReader{proxy in
                    ScrollView(.horizontal,showsIndicators:false){
                        LazyHStack(spacing:8){
                            ForEach(stocks){stock in
                                stockCard(stock,vertical:true)
                                    .frame(width:dynamicType.isAccessibilitySize ? 206:144)
                                    .id(stock.id)
                            }
                        }
                    }.onChange(of:studio.recipe.film,initial:true){_,selected in
                        if stocks.contains(where:{$0.id==selected}){
                            proxy.scrollTo(selected,anchor:.center)
                        }
                    }
                }
            }
        }
    }
    private func compactFilmResult(_ stock:FilmStock)->some View{
        let selected=studio.recipe.film==stock.id
        return HStack(spacing:4){
            Button{searchingFilm=false;studio.selectFilm(stock)}label:{
                HStack(spacing:9){
                    if !dynamicType.isAccessibilitySize,let image=StockArtwork.image(stock.id){
                        Image(uiImage:image).resizable().scaledToFit().frame(width:64,height:39)
                            .accessibilityHidden(true)
                    }
                    VStack(alignment:.leading,spacing:3){
                        Text(stock.name).font(.subheadline.weight(.semibold))
                            .lineLimit(dynamicType.isAccessibilitySize ? nil:2)
                        Text(stock.iso.map{"ISO \($0)"} ?? stock.group).font(.caption2.monospaced()).foregroundStyle(.secondary)
                    }
                    Spacer(minLength:4)
                    if selected{Image(systemName:"checkmark.circle.fill").foregroundStyle(accent).accessibilityHidden(true)}
                }.padding(.leading,10).frame(maxWidth:.infinity,minHeight:50,alignment:.leading)
                    .contentShape(Rectangle())
            }.buttonStyle(DarkroomPressStyle()).accessibilityLabel(stock.name)
                .accessibilityAddTraits(selected ? .isSelected:[]).accessibilityIdentifier("film."+stock.id)
                .disabled(studio.exporting || studio.projectBusy)
            stockNoteAction(stock)
        }.padding(.vertical,3)
            .background(selected ? accent.opacity(0.17):Color.secondary.opacity(0.1),in:RoundedRectangle(cornerRadius:12))
            .overlay(RoundedRectangle(cornerRadius:12).strokeBorder(selected ? accent.opacity(0.8):.clear,lineWidth:1).allowsHitTesting(false))
    }
    private var filmSearchField:some View{
        HStack(spacing:8){
            TextField("搜索胶片 / ISO",text:$findFilm).textFieldStyle(.roundedBorder)
                .focused($searchingFilm).submitLabel(.search)
                .onSubmit{searchingFilm=false}
                .accessibilityIdentifier("film-search")
            if searchingFilm{
                Button{searchingFilm=false}label:{
                    Image(systemName:"keyboard.chevron.compact.down")
                        .frame(minWidth:44,minHeight:44)
                }.buttonStyle(.plain).accessibilityLabel("收起键盘")
                    .accessibilityIdentifier("film-search-done")
            }else if !findFilm.isEmpty{
                Button{findFilm=""}label:{
                    Image(systemName:"xmark.circle.fill").frame(minWidth:44,minHeight:44)
                }.buttonStyle(.plain).accessibilityLabel("清空胶片搜索")
            }
        }
    }
    private var filmHeading:some View{
        HStack{
            Text("胶片库").font(.headline)
            Spacer()
            if !layoutMode.threeColumn && !dynamicType.isAccessibilitySize{
                Text("\(stocks.count) STOCKS").font(.caption2.monospaced()).foregroundStyle(accent)
            }
            Button{searchingFilm=false;showContactSheet=true}label:{
                Image(systemName:"square.grid.2x2").font(.system(size:19,weight:.medium)).frame(minWidth:44,minHeight:44)
            }.buttonStyle(DarkroomPressStyle()).accessibilityLabel("胶片试片对比")
                .accessibilityIdentifier("open-contact-sheet").disabled(!studio.canBuildContactSheet)
            Button{searchingFilm=false;showLooks=true}label:{
                Image(systemName:"bookmark").font(.system(size:19,weight:.medium)).frame(minWidth:44,minHeight:44)
            }.buttonStyle(DarkroomPressStyle()).accessibilityLabel("我的配方")
                .accessibilityIdentifier("open-personal-looks").disabled(studio.exporting || studio.projectBusy)
        }
    }
    private var filmRail:some View {
        VStack(alignment:.leading,spacing:12){
            filmHeading
            filmSearchField
            ScrollView{
                LazyVStack(spacing:7){ForEach(stocks){stock in stockCard(stock,vertical:false)}}
            }
        }.padding(12).background(.regularMaterial,in:RoundedRectangle(cornerRadius:24))
    }
    private func stockCard(_ stock:FilmStock,vertical:Bool)->some View {
        let selected=studio.recipe.film==stock.id
        return VStack(alignment:.leading,spacing:1){
            Button{searchingFilm=false;studio.selectFilm(stock)}label:{
                VStack(alignment:.leading,spacing:5){
                    if let image=StockArtwork.image(stock.id){
                        Image(uiImage:image).resizable().aspectRatio(contentMode:.fit)
                            .frame(maxWidth:.infinity,maxHeight:vertical ? 42:50).accessibilityHidden(true)
                    }else{
                        HStack{
                            Image(systemName:stock.experimental ? "flask":"film").foregroundStyle(accent)
                            Text(stock.iso.map{"ISO \($0)"} ?? "FILM").font(.caption2.monospaced())
                        }.frame(maxWidth:.infinity,minHeight:32,alignment:.leading)
                    }
                    Text(stock.name).font(.subheadline.weight(.semibold)).lineLimit(2)
                    HStack(spacing:4){
                        if stock.experimental{Text("LAB").font(.caption2.weight(.bold)).foregroundStyle(accent)}
                        Spacer()
                        if selected{Image(systemName:"checkmark.circle.fill").foregroundStyle(accent).accessibilityHidden(true)}
                    }.accessibilityHidden(true)
                }.frame(maxWidth:.infinity,alignment:.leading).padding(.horizontal,10).padding(.top,10)
                    .contentShape(Rectangle())
            }.buttonStyle(DarkroomPressStyle()).accessibilityAddTraits(selected ? .isSelected:[])
                .accessibilityIdentifier("film."+stock.id).disabled(studio.exporting || studio.projectBusy)
            HStack(spacing:2){
                Text(stock.iso.map{"ISO \($0)"} ?? "FILM").font(.caption2.monospaced()).foregroundStyle(.secondary)
                    .padding(.leading,10)
                Spacer(minLength:0)
                stockNoteAction(stock)
            }
        }.frame(maxWidth:.infinity,alignment:.leading)
            .background(selected ? accent.opacity(0.17):Color.secondary.opacity(0.1),in:RoundedRectangle(cornerRadius:14))
            .overlay(RoundedRectangle(cornerRadius:14).strokeBorder(selected ? accent.opacity(0.8):.clear,lineWidth:1).allowsHitTesting(false))
    }
    private func stockNoteAction(_ stock:FilmStock)->some View{
        Button{searchingFilm=false;stockNotes=stock}label:{
            Image(systemName:"info.circle").font(.system(size:17,weight:.medium))
                .foregroundStyle(.secondary).frame(minWidth:44,minHeight:44)
        }.buttonStyle(.plain).accessibilityLabel(stock.name+" · 资料")
            .accessibilityIdentifier("film.note."+stock.id)
    }
    private func mobileDock(compact:Bool=false)->some View {
        HStack(spacing:8){
            HStack(spacing:2){
                dockItem(0,"胶片","film.stack",iconOnly:compact)
                dockItem(1,"显影","slider.horizontal.3",iconOnly:compact)
                dockItem(2,"出片","square.and.arrow.up",iconOnly:compact)
            }.padding(4).background(.ultraThinMaterial,in:Capsule())
                .overlay(Capsule().strokeBorder(.white.opacity(0.12),lineWidth:0.6))
            Button(action:beginCamera){
                Image(systemName:"camera.fill").font(.system(size:23,weight:.medium))
                    .frame(width:compact ? 44:54,height:compact ? 44:54)
                    .background(.ultraThinMaterial,in:Circle())
                    .overlay(Circle().strokeBorder(.white.opacity(0.15),lineWidth:0.7))
            }.buttonStyle(DarkroomPressStyle()).accessibilityLabel("拍摄")
                .disabled(studio.exporting || !UIImagePickerController.isSourceTypeAvailable(.camera))
        }.frame(maxWidth:470).frame(maxWidth:.infinity)
            .sensoryFeedback(.selection,trigger:mobilePanel)
    }
    private var landscapeDock:some View{
        VStack(spacing:7){
            VStack(spacing:3){
                dockItem(0,"胶片","film.stack",iconOnly:true)
                dockItem(1,"显影","slider.horizontal.3",iconOnly:true)
                dockItem(2,"出片","square.and.arrow.up",iconOnly:true)
            }.padding(4).background(.ultraThinMaterial,in:Capsule())
                .overlay(Capsule().strokeBorder(.white.opacity(0.12),lineWidth:0.6))
            Button(action:beginCamera){
                Image(systemName:"camera.fill").font(.system(size:21,weight:.medium)).frame(width:48,height:48)
                    .background(.ultraThinMaterial,in:Circle())
                    .overlay(Circle().strokeBorder(.white.opacity(0.15),lineWidth:0.7))
            }.buttonStyle(DarkroomPressStyle()).accessibilityLabel("拍摄")
             .disabled(studio.exporting || !UIImagePickerController.isSourceTypeAvailable(.camera))
        }.frame(width:56).sensoryFeedback(.selection,trigger:mobilePanel)
    }
    private func dockItem(_ index:Int,_ title:String,_ icon:String,iconOnly:Bool=false)->some View {
        Button{
            searchingFilm=false
            withAnimation(reduceMotion ? nil:.spring(response:0.32,dampingFraction:0.88)){mobilePanel=index}
        }label:{
            VStack(spacing:2){
                Image(systemName:icon).font(.system(size:22,weight:.medium))
                if !iconOnly{Text(title).font(.caption2.weight(.medium)).lineLimit(1).minimumScaleFactor(0.8)}
            }.foregroundStyle(mobilePanel==index ? accent:Color.primary)
                .frame(maxWidth:.infinity,minHeight:iconOnly ? 44:46)
                .background(mobilePanel==index ? accent.opacity(0.12):.clear,in:Capsule())
                .contentShape(Capsule())
        }.buttonStyle(DarkroomPressStyle()).accessibilityAddTraits(mobilePanel==index ? .isSelected:[])
            .accessibilityLabel(title).accessibilityIdentifier("mobile-panel-\(index)")
    }
    private var materialSummary:some View{
        VStack(spacing:5){
            Button{showFilmChooser=true}label:{
                HStack(spacing:10){
                    if let stock=studio.currentFilm,let art=StockArtwork.image(stock.id){
                        Image(uiImage:art).resizable().scaledToFit().frame(width:70,height:42).accessibilityHidden(true)
                    }else{Image(systemName:"film").font(.title2).frame(width:54,height:42)}
                    VStack(alignment:.leading,spacing:4){
                        Text("胶片").font(.caption).foregroundStyle(.secondary)
                        Text(studio.currentFilm?.name ?? "选择片材").font(.subheadline.weight(.semibold)).lineLimit(2)
                    }
                    Spacer(minLength:4)
                    Image(systemName:"chevron.up.chevron.down").font(.caption).foregroundStyle(.secondary)
                }.frame(minHeight:52).padding(8).background(Color.white.opacity(0.035),in:RoundedRectangle(cornerRadius:9))
            }.buttonStyle(.plain).accessibilityLabel("选择胶片").accessibilityIdentifier("inspector-material").accessibilityValue(studio.currentFilm?.id ?? "")
              .disabled(studio.exporting || studio.projectBusy)
            HStack(spacing:6){
                Button{showContactSheet=true}label:{Label("试片",systemImage:"square.grid.2x2").font(.caption.weight(.medium)).frame(maxWidth:.infinity,minHeight:42)}
                    .buttonStyle(.bordered).accessibilityLabel("胶片试片").accessibilityIdentifier("open-contact-sheet")
                    .disabled(!studio.canBuildContactSheet)
                Button{showLooks=true}label:{Label("配方",systemImage:"bookmark").font(.caption.weight(.medium)).frame(maxWidth:.infinity,minHeight:42)}
                    .buttonStyle(.bordered).accessibilityLabel("个人预设").accessibilityIdentifier("open-personal-looks")
                    .disabled(studio.exporting || studio.projectBusy)
            }
        }
    }
    private var inspector:some View {
        VStack(alignment:.leading,spacing:13){histogramPanel;cropPanel;tonePanel;framePanel;exportPanel}.disabled(studio.exporting || studio.projectBusy)
    }
    @ViewBuilder private var histogramPanel:some View{
        if let histogram=studio.displayHistogram{
            DisplayHistogramPanel(histogram:histogram,includesFrame:studio.histogramIncludesFrame)
        }
    }
    private func cropValue(_ key:WritableKeyPath<NativeCrop,Double>)->Binding<Double>{
        Binding(get:{studio.recipe.crop?[keyPath:key] ?? NativeCrop()[keyPath:key]},
            set:{new in
                var crop=studio.recipe.crop ?? NativeCrop();crop[keyPath:key]=new
                if crop.valid{studio.recipe.crop=crop}
            })
    }
    private var cropPanel:some View{
        VStack(alignment:.leading,spacing:10){
            HStack{Text("构图").font(.headline);Spacer();Text("CROP").font(.caption2.monospaced()).foregroundStyle(accent)}
            Toggle("非破坏式裁切",isOn:Binding(get:{studio.recipe.crop != nil},
                set:{active in studio.recipe.crop=active ? NativeCrop():nil}))
                .accessibilityIdentifier("native-crop-toggle")
            HStack{
                Button{studio.rotateClockwise()}label:{
                    Label("旋转 90°",systemImage:"rotate.right")
                }.buttonStyle(.bordered).accessibilityIdentifier("native-rotate-clockwise")
                Spacer()
                Text("\(studio.recipe.resolvedRotation)°").font(.caption.monospacedDigit()).foregroundStyle(.secondary)
                    .accessibilityIdentifier("native-rotation-value")
            }
            if let crop=studio.recipe.crop {
                if studio.referenceRotation==studio.recipe.resolvedRotation,let image=studio.uncroppedReference{
                    GeometryReader{geo in
                        let size=image.size
                        let scale=min(geo.size.width/max(1,size.width),geo.size.height/max(1,size.height))
                        let w=size.width*scale,h=size.height*scale
                        ZStack{
                            Image(uiImage:image).resizable().aspectRatio(contentMode:.fit)
                            if let cg=image.cgImage,let rect=crop.rect(width:cg.width,height:cg.height){
                                let sx=w/CGFloat(cg.width),sy=h/CGFloat(cg.height)
                                RoundedRectangle(cornerRadius:2).strokeBorder(accent,lineWidth:2)
                                    .frame(width:rect.width*sx,height:rect.height*sy)
                                    .position(x:(geo.size.width-w)/2+rect.midX*sx,y:(geo.size.height-h)/2+rect.midY*sy)
                            }
                        }
                    }.frame(height:132).background(.black,in:RoundedRectangle(cornerRadius:10))
                    .accessibilityLabel("真实原片裁切区域")
                }
                dial("横向中心",value:cropValue(\.centerX),range:0...1,suffix:"",signed:false)
                dial("纵向中心",value:cropValue(\.centerY),range:0...1,suffix:"",signed:false)
                dial("横向范围",value:cropValue(\.sizeX),range:0.001...1,suffix:"",signed:false)
                dial("纵向范围",value:cropValue(\.sizeY),range:0.001...1,suffix:"",signed:false)
                Text("全场景测光后裁切，深裁由真实原片增加代理采样。RAW参考使用此时输入白平衡，不修改原片。")
                    .font(.caption).foregroundStyle(.secondary)
                Button("恢复完整构图"){studio.recipe.crop=nil}.font(.caption).buttonStyle(.bordered)
            }
        }.padding(.vertical,9)
            .disabled(studio.exporting || !studio.hasPhoto)
    }
    private var mobileDevelopWorkspace:some View{
        VStack(spacing:3){
            mobileDevelopBar
            ScrollView{
                mobileDevelopContent.padding(.horizontal,12).padding(.vertical,6)
            }.id(mobileDevelopGroup)
             .accessibilityIdentifier("mobile-develop-scroll")
             .scrollDismissesKeyboard(.interactively).scrollIndicators(.visible)
        }.background(layoutMode.wide ? Color.clear : Color.white.opacity(0.035),in:RoundedRectangle(cornerRadius:12))
    }
    private var mobileDevelopBar:some View{
        HStack(spacing:5){
            ScrollViewReader{proxy in
                ScrollView(.horizontal,showsIndicators:false){
                HStack(spacing:5){
                    ForEach(MobileDevelopGroup.allCases){group in
                        Button{
                            withAnimation(reduceMotion ? nil:.easeInOut(duration:0.16)){mobileDevelopGroup=group}
                        }label:{
                            Text(group.title).font(.subheadline.weight(.medium))
                                .fixedSize(horizontal:true,vertical:false).padding(.horizontal,12)
                                .frame(minWidth:58,minHeight:44)
                                .foregroundStyle(mobileDevelopGroup==group ? accent:Color.primary)
                                .background(mobileDevelopGroup==group ? accent.opacity(0.13):.clear,in:Capsule())
                        }.buttonStyle(.plain).accessibilityLabel(group.title)
                         .accessibilityIdentifier("mobile-develop-"+group.rawValue)
                         .accessibilityAddTraits(mobileDevelopGroup==group ? .isSelected:[])
                         .id(group)
                    }
                }.padding(.leading,7)
            }
                .onChange(of:mobileDevelopGroup,initial:true){_,group in
                    withAnimation(reduceMotion ? nil:.easeInOut(duration:0.16)){proxy.scrollTo(group,anchor:.center)}
                }
            }

            if !layoutMode.wide {
            Button{
                // Expansion changes the actual scroll viewport and removes
                // the photo. Publishing its AX frame while an outgoing
                // spring layout still owns the hit region caused a real
                // invalid activation point. Commit both geometries together.
                var geometry=Transaction(animation:nil)
                geometry.disablesAnimations=true
                withTransaction(geometry){expandedDevelopPanel.toggle()}
            }label:{
                Image(systemName:expandedDevelopPanel ? "arrow.down.right.and.arrow.up.left":"arrow.up.left.and.arrow.down.right")
                    .font(.system(size:17,weight:.medium)).frame(width:44,height:44)
            }.buttonStyle(.plain).foregroundStyle(accent)
             .accessibilityLabel(expandedDevelopPanel ? "恢复照片预览":"展开显影工作台")
             .accessibilityIdentifier("mobile-develop-expand")
            }
        }.padding(.top,4).padding(.trailing,6)
    }
    @ViewBuilder private var mobileDevelopContent:some View{
        switch mobileDevelopGroup{
        case .basic:
            VStack(alignment:.leading,spacing:12){
                Text("曝光与亮度").font(.headline)
                dial("底片曝光",value:$studio.recipe.filmEV,range:-4...4,suffix:" EV")
                if studio.recipe.resolvedRoute != .directScan{
                    dial(studio.recipe.resolvedRoute == .digitalIntermediate ? "DI 亮度":"相纸亮度",
                         value:$studio.recipe.paperEV,range:-3...3,suffix:" EV")
                }
                cameraToneControls
                Toggle("自动测光",isOn:$studio.recipe.autoExposure)
                Button("重置调整（保留胶片与相纸）"){studio.resetAdjustments()}.font(.caption).buttonStyle(.bordered)
                histogramPanel
            }.padding(.vertical,8).disabled(studio.exporting || studio.projectBusy)
        case .composition:
            VStack(spacing:12){cropPanel;framePanel}
        case .development:
            VStack(alignment:.leading,spacing:14){
                Text("底片与冲洗").font(.headline)
                developmentControls
                halationControls
                Toggle("胶片颗粒",isOn:$studio.recipe.grain).tint(accent)
            }.padding(.vertical,8).disabled(studio.exporting || studio.projectBusy)
        case .process:
            VStack(alignment:.leading,spacing:14){
                Text("印放与扫描").font(.headline)
                outputProcessControls
            }.padding(.vertical,8).disabled(studio.exporting || studio.projectBusy)
        case .color:
            VStack(alignment:.leading,spacing:12){
                if studio.isRaw {rawInputPanel}
                creativeWhiteBalancePanel
                creativeGradePanel
                NativeCurveInspector(studio:studio,accent:accent)
                histogramPanel
            }.disabled(studio.exporting || studio.projectBusy)
        }
    }
    @ViewBuilder private var outputProcessControls:some View{
            if studio.currentFilm?.positive == true {
                if studio.recipe.resolvedRoute == .paperPrint{
                    Text("历史配方 · 正片反相印放").font(.caption).foregroundStyle(.secondary)
                    Button("恢复反转片直接扫描"){studio.recipe.outputRoute = .directScan}.buttonStyle(.bordered)
                }else{
                    Text("反转片 · 直接扫描").font(.caption).foregroundStyle(.secondary)
                }
            }else{
                Picker("输出工艺",selection:Binding(get:{studio.recipe.resolvedRoute},
                    set:{studio.recipe.outputRoute=$0})){
                    ForEach(NativeOutputRoute.allCases,id:\.self){route in Text(route.title).tag(route)}
                }.pickerStyle(.menu).accessibilityIdentifier("native-output-route")
            }
            if studio.recipe.resolvedRoute == .directScan{
                Text(studio.currentFilm?.positive == true ? "正片扫描，无相纸曝光。" :
                    "保留底片负像和片基颜色，不进行反相印放。").font(.caption).foregroundStyle(.secondary)
            }else if studio.recipe.resolvedRoute == .digitalIntermediate{
                Text("使用底片目标印片的校准曲线进行数字中间片处理，不模拟相纸印放。").font(.caption).foregroundStyle(.secondary)
                dial("DI 亮度",value:$studio.recipe.paperEV,range:-3...3,suffix:" EV")
                Toggle("DI 蓝通道补偿",isOn:Binding(get:{studio.recipe.digitalBlueCompensation ?? false},
                    set:{studio.recipe.digitalBlueCompensation=$0}))
                    .accessibilityIdentifier("native-di-blue")
            }else{
                if let chosen=studio.compatiblePapers.first(where:{$0.id==studio.recipe.paperID}),
                   let image=StockArtwork.image(chosen.id){
                    HStack(spacing:10){
                        Image(uiImage:image).resizable().aspectRatio(contentMode:.fit).frame(width:76,height:42)
                            .accessibilityHidden(true)
                        Text(chosen.name).font(.subheadline.weight(.medium))
                        Spacer();stockNoteAction(chosen)
                    }
                }
                Picker("相纸 / 印片",selection:$studio.recipe.paperID){
                    Text("胶片原生匹配").tag("")
                    ForEach(studio.compatiblePapers){paper in Text(paper.name).tag(paper.id)}
                }.pickerStyle(.menu)
                dial("相纸亮度",value:$studio.recipe.paperEV,range:-3...3,suffix:" EV")
                Toggle(isOn:Binding(get:{studio.canExpandPrintHighlights && studio.recipe.highlightExpansionEnabled},
                    set:{studio.recipe.printHighlightExpansion=$0})){
                    VStack(alignment:.leading,spacing:3){
                        Text("相纸高光扩展")
                        Text(studio.canExpandPrintHighlights ? "使用所选相纸专属光学曲线，不是屏幕 HDR":"此相纸没有可用的彩色印放扩展曲线")
                            .font(.caption).foregroundStyle(.secondary)
                    }
                }.disabled(!studio.canExpandPrintHighlights)
                 .accessibilityIdentifier("print-highlight-expansion")
                 .accessibilityHint("相纸光学高光扩展，非屏幕 HDR")
            }
    }
    @ViewBuilder private var cameraToneControls:some View{
            dial("高光",value:$studio.recipe.highlights,range:-100...100,suffix:"")
            dial("阴影",value:$studio.recipe.shadows,range:-100...100,suffix:"")
            dial("白场",value:$studio.recipe.whites,range:-100...100,suffix:"")
            dial("黑场",value:$studio.recipe.blacks,range:-100...100,suffix:"")
    }
    @ViewBuilder private var developmentControls:some View{
        if studio.recipe.developmentAvailable(.film) || studio.recipe.developmentAvailable(.printFilm) || studio.recipe.resolvedDevelopment.remembered {
            NativeDevelopmentInspector(studio:studio,accent:accent)
        }
    }
    @ViewBuilder private var halationControls:some View{
        dial("高光光晕",value:$studio.recipe.halo,range:0...4,suffix:"")
        dial("光晕余量",value:$studio.recipe.headroom,range:0...8,suffix:" EV")
    }
    private var tonePanel:some View{
        VStack(alignment:.leading,spacing:12){
            HStack{Text("光与影").font(.headline);Spacer();Text("DEVELOP").font(.caption2.monospaced()).foregroundStyle(accent)}
            if studio.isRaw {rawInputPanel}
            creativeWhiteBalancePanel
            dial("底片曝光",value:$studio.recipe.filmEV,range:-4...4,suffix:" EV")
            outputProcessControls
            cameraToneControls
            developmentControls
            NativeCurveInspector(studio:studio,accent:accent)
            creativeGradePanel
            halationControls
            Toggle("自动测光",isOn:$studio.recipe.autoExposure)
            Toggle("胶片颗粒",isOn:$studio.recipe.grain)
            Button("重置调整（保留胶片与相纸）"){studio.resetAdjustments()}
                .font(.caption).buttonStyle(.bordered)
        }.padding(.vertical,9).disabled(studio.exporting || studio.projectBusy)
    }
    private var creativeWhiteBalancePanel:some View {
        NativeInspectorDisclosure(title:"创意白平衡",icon:"thermometer.sun",status:!studio.supportsCreativeWhiteBalance ? "休眠":(studio.recipe.resolvedCreativeWB.neutral ? "中性":"已调整"),
            identifier:"native-creative-wb",accent:accent,expanded:$showCreativeWB){
            VStack(alignment:.leading,spacing:9){
                Text(studio.supportsCreativeWhiteBalance ?
                    "在真实线性 ProPhoto 上进行 D50 创意色温与绿—品红调整，先于胶片测光与显影；不同于 RAW 传感器白平衡。" :
                    "当前旧 SDR 路径不支持此项，暂时休眠。色彩管理后的 RAW / JPEG 可用；不会更改原始照片。")
                    .font(.caption).foregroundStyle(.secondary)
                dial("创意色温",value:Binding(get:{studio.recipe.resolvedCreativeWB.temperature},
                    set:{v in studio.updateCreativeWB{$0.temperature=v}}),range:-100...100,suffix:"")
                    .disabled(!studio.supportsCreativeWhiteBalance)
                dial("创意色调",value:Binding(get:{studio.recipe.resolvedCreativeWB.tint},
                    set:{v in studio.updateCreativeWB{$0.tint=v}}),range:-100...100,suffix:"")
                    .disabled(!studio.supportsCreativeWhiteBalance)
                Button("创意白平衡恢复中性"){studio.updateCreativeWB{$0=NativeCreativeWB()}}
                    .font(.caption).buttonStyle(.bordered).disabled(!studio.supportsCreativeWhiteBalance)
                    .accessibilityIdentifier("reset-native-creative-wb")
            }
        }
    }
    private var creativeGradePanel:some View {
        NativeInspectorDisclosure(title:"创意色彩",icon:"slider.horizontal.3",status:studio.recipe.resolvedDisplayGrade.neutral ? "中性":"已调整",
            identifier:"native-creative-grade",accent:accent,expanded:$showCreativeGrade){
            VStack(alignment:.leading,spacing:10){
                Text("光谱显影完成后，在 sRGB 中感知式调整色度；不改变底片或相纸的物理模型。")
                    .font(.caption).foregroundStyle(.secondary)
                dial("饱和度",value:Binding(get:{studio.recipe.resolvedDisplayGrade.saturation},
                    set:{v in studio.updateDisplayGrade{$0.saturation=v}}),range:-100...100,suffix:"")
                dial("自然饱和",value:Binding(get:{studio.recipe.resolvedDisplayGrade.vibrance},
                    set:{v in studio.updateDisplayGrade{$0.vibrance=v}}),range:-100...100,suffix:"")
                dial("色域柔化",value:Binding(get:{studio.recipe.resolvedDisplayGrade.gamut},
                    set:{v in studio.updateDisplayGrade{$0.gamut=v}}),range:0...100,suffix:"",signed:false)
                Text("色域柔化仅平滑已有高饱和色彩，不能恢复已经截断的颜色。")
                    .font(.caption2).foregroundStyle(.secondary)
                Button("色彩恢复中性"){studio.updateDisplayGrade{$0=NativeDisplayGrade()}}
                    .font(.caption).buttonStyle(.bordered).accessibilityIdentifier("reset-native-creative-grade")
            }
        }
    }
    private var rawInputPanel:some View {
        VStack(alignment:.leading,spacing:10){
            HStack {
                Label("传感器白平衡",systemImage:"camera.aperture").font(.subheadline.weight(.semibold))
                Spacer();Text("RAW INPUT").font(.caption2.monospaced()).foregroundStyle(accent)
            }
            Picker("传感器白平衡",selection:Binding(
                get:{studio.recipe.rawSettings.mode},
                set:{mode in studio.changeRawImport{$0.mode=mode}}
            )){
                ForEach(RawWhiteBalance.allCases,id:\.self){mode in Text(mode.title).tag(mode)}
            }.pickerStyle(.menu).accessibilityIdentifier("raw-white-balance")
            if studio.recipe.rawSettings.mode == .custom{
                dial("色温",value:Binding(get:{studio.recipe.rawSettings.temperature},
                     set:{value in studio.changeRawImport{$0.temperature=value}}),
                     range:1000...12000,suffix:" K",signed:false,precision:0)
                dial("色调（绿色倍率）",value:Binding(get:{studio.recipe.rawSettings.tint},
                     set:{value in studio.changeRawImport{$0.tint=value}}),
                     range:0.2...1.8,suffix:" ×",signed:false)
            }
            Text(studio.recipe.rawSettings.mode == .calibratedDng ?
                "仅符合室内双光源标定条件的 DNG 生效；不适用时保留随拍摄结果。":
                "调整真实 RAW 的输入白平衡。原图比较保持随拍摄基准，不重复处理 JPEG。")
                .font(.caption).foregroundStyle(.secondary).fixedSize(horizontal:false,vertical:true)
        }.padding(10).background(accent.opacity(0.055),in:RoundedRectangle(cornerRadius:13))
    }
    private var framePanel:some View{
        VStack(alignment:.leading,spacing:12){
            HStack{
                Text("片边").font(.headline);Spacer()
                Text("FILM REBATE").font(.caption2.monospaced()).foregroundStyle(accent)
            }
            Picker("胶片规格",selection:Binding<FilmFrameFormat?>(
                get:{studio.recipe.frame?.format},
                set:{format in
                    if let format{
                        var edge=studio.recipe.frame ?? FilmFrame(format:format)
                        edge.format=format;studio.recipe.frame=edge
                    }else{studio.recipe.frame=nil}
                })){
                Text("无片边").tag(nil as FilmFrameFormat?)
                ForEach(FilmFrameFormat.allCases,id:\.self){format in
                    Text(format.title).tag(Optional(format))
                }
            }.pickerStyle(.menu).accessibilityIdentifier("film-edge-format")
            if studio.recipe.frame != nil{
                dial("边缘雾化",value:Binding(
                    get:{studio.recipe.frame?.fog ?? 0},
                    set:{value in if var edge=studio.recipe.frame{edge.fog=value;studio.recipe.frame=edge}}
                ),range:0...4,suffix:"")
                dial("漏光",value:Binding(
                    get:{studio.recipe.frame?.leaks ?? 0},
                    set:{value in if var edge=studio.recipe.frame{edge.leaks=value;studio.recipe.frame=edge}}
                ),range:0...4,suffix:"")
                Text("按原片方向拟合真实胶片规格，保留构图。片边与显影同时计算，成片画布会比画面更大。")
                    .font(.caption).foregroundStyle(.secondary)
            }
        }.padding(.vertical,9)
    }
    private var exportPanel:some View{
        VStack(alignment:.leading,spacing:10){
            HStack{Text("出片").font(.headline);Spacer();Text("PRINT").font(.caption2.monospaced()).foregroundStyle(accent)}
            Picker("显影模式",selection:$studio.recipe.fast){
                Text("快速").tag(true);Text("精确").tag(false)
            }.pickerStyle(.segmented)
            Picker("画面像素上限",selection:$maxPixels){
                Text("3 MP").tag(3_000_000);Text("6 MP").tag(6_000_000);Text("12 MP").tag(12_000_000)
            }.pickerStyle(.segmented)
            if studio.recipe.frame != nil {
                Text("片边画布最多 24 MP；如超限，请选择较小的画面像素上限。").font(.caption).foregroundStyle(.secondary)
            }
            Text("本地 CPU · RAW 完整解码 · SDR JPEG 出片。不以代理预览导出或插值放大。")
                .font(.caption).foregroundStyle(.secondary)
            Button{studio.export(maxPixels:maxPixels)}label:{
                Label("保存到系统相册",systemImage:"square.and.arrow.down").font(.subheadline.weight(.medium))
                    .frame(maxWidth:.infinity,minHeight:36)
            }.buttonStyle(.borderedProminent).disabled(!studio.canExport)
        }.padding(.vertical,9)
            .disabled(studio.exporting || studio.projectBusy)
    }
    private func dial(_ title:String,value:Binding<Double>,range:ClosedRange<Double>,suffix:String,
                      signed:Bool=true,precision:Int=2)->some View{
        let format=(signed ? "%+.":"%.")+String(precision)+"f"
        return VStack(spacing:4){
            HStack{Text(title).font(.subheadline);Spacer();Text(String(format:format,value.wrappedValue)+suffix).font(.caption.monospacedDigit()).foregroundStyle(accent)}
            Slider(value:value,in:range,onEditingChanged:{editing in
                if editing{studio.beginAdjustment()}else{studio.endAdjustment()}
            }).tint(accent).accessibilityLabel(title)
        }.padding(.vertical,2)
    }
}

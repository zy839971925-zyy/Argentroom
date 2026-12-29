// SPDX-License-Identifier: GPL-3.0-or-later
import SwiftUI
import UIKit

struct StudioProjectsSheet:View {
    @ObservedObject var studio:StudioModel
    let pixelCeiling:Int
    var onOpened:()->Void
    @Environment(\.dismiss) private var dismiss
    @State private var name=""
    @State private var deleteProject:StudioProject?
    @State private var confirmOpen=false
    @State private var pendingOpen:(()->Void)?
    @State private var savedPulse=0
    @State private var originalPackage:OriginalCameraPackage?
    @State private var preparingShare=false
    private enum ShareIntent:Equatable {case original,derived}
    @State private var librarySection=0
    @State private var librarySectionTouched=false
    private let accent=Color(red:0.96,green:0.71,blue:0.39)
    private var canSave:Bool {
        studio.canSaveProject && !name.trimmingCharacters(in:.whitespacesAndNewlines).isEmpty
    }
    private var originalStorage:String{
        var unique=[String:Int]()
        for project in studio.projects{unique[project.sourceHash]=project.sourceBytes}
        return ByteCountFormatter.string(fromByteCount:unique.values.reduce(Int64(0)){ $0+Int64($1) },countStyle:.file)
    }
    var body:some View{
        NavigationStack{
            List {
                Section{
                    Picker("暗房库类别",selection:$librarySection){
                        Text("工程 \(studio.projects.count)").tag(0).accessibilityLabel("暗房工程")
                        Text("原片 \(studio.cameraOriginals.count)").tag(1).accessibilityLabel("相机原片")
                    }.pickerStyle(.segmented).accessibilityIdentifier("studio-library-section")
                        .onChange(of:librarySection){_,_ in librarySectionTouched=true}
                        .disabled(studio.projectBusy)
                }
                if librarySection==0{
                Section {
                    VStack(alignment:.leading,spacing:12) {
                        Label("留住原片，也留住显影",systemImage:"rectangle.stack")
                            .font(.title3.weight(.semibold))
                        Text("工程保存经过校验的原片副本，以及独立的胶片、相纸和参数。相同原片的多个版本共用一份文件，不覆盖相册。")
                            .font(.footnote).foregroundStyle(.secondary)
                        Text("本地共享原片 · "+originalStorage)
                            .font(.caption.monospacedDigit()).foregroundStyle(.secondary)
                        if let active=studio.activeProject {
                            if let foreign=active.foreignRecipe{
                                Text(foreign.compatibility).font(.footnote).foregroundStyle(.secondary)
                                // A List cell's automatic button style may promote both
                                // actions to the row tap. Keep separate 44-point targets;
                                // selecting a derivative must never launch the original.
                                Button {
                                    requestShare(active.id,intent:.original)
                                } label:{
                                    Label("复制原 Android 工程",systemImage:"square.and.arrow.up")
                                        .frame(maxWidth:.infinity,minHeight:44,alignment:.leading)
                                        .contentShape(Rectangle())
                                }.buttonStyle(.borderless)
                                    .disabled(studio.projectBusy || preparingShare || originalPackage != nil)
                                    .accessibilityIdentifier("export-original-android-project")
                                Text("原始 Android 配方和原片逐字节保留。这里复制的是导入时的工程，不包含之后在本机的调整。")
                                    .font(.caption2).foregroundStyle(.secondary)
                                Button {
                                    requestShare(active.id,intent:.derived)
                                } label:{
                                    Label("传回 Android · 新显影版本",systemImage:"arrow.up.doc")
                                        .frame(maxWidth:.infinity,minHeight:44,alignment:.leading)
                                        .contentShape(Rectangle())
                                }.buttonStyle(.borderless)
                                    .disabled(!studio.canPrepareDerivedAndroidProject || preparingShare || originalPackage != nil)
                                    .accessibilityIdentifier("export-derived-android-project")
                                if !studio.projectBusy && !studio.canPrepareDerivedAndroidProject{
                                    Label("等待当前原片参考就绪后可回传。",systemImage:"hourglass")
                                        .font(.caption).foregroundStyle(.secondary)
                                }
                                Text("可回写兼容的曝光、影调、光晕、颗粒、自定义 RAW 白平衡、构图，以及标准胶片、相纸与保留画面的物理片边。未适配的高级显影路径将拒绝改写；Fast/Exact 是本机模式，原始工程始终独立保留。")
                                    .font(.caption2).foregroundStyle(.secondary)

                            }
                            Label("正在编辑「\(active.name)」",systemImage:"circle.dotted")
                                .font(.caption.weight(.medium)).foregroundStyle(accent)
                        }
                        TextField("工程名称",text:$name)
                            .textFieldStyle(.roundedBorder).accessibilityIdentifier("project-name")
                            .disabled(studio.projectBusy)
                        Button {
                            save(update:studio.activeProject != nil)
                        }label:{
                            Label(studio.activeProject == nil ? "保存当前工程":"更新当前工程",
                                  systemImage:"archivebox.fill").frame(maxWidth:.infinity,minHeight:42)
                        }.buttonStyle(.borderedProminent).disabled(!canSave)
                            .accessibilityIdentifier("save-studio-project")
                        if savedPulse>0 && !studio.projectBusy && !studio.hasUnsavedWork && studio.activeProject?.name==name{
                            Label("已保存当前配方 · 原片不变",systemImage:"checkmark.circle")
                                .font(.caption).foregroundStyle(accent)
                                .accessibilityIdentifier("studio-project-save-confirmed")
                        }
                        if studio.activeProject != nil {
                            Button("另存一份配方版本"){save(update:false)}
                                .buttonStyle(.bordered).disabled(!canSave)
                        }
                        if !studio.canSaveProject && !studio.projectBusy {
                            Text("先导入自己的照片。示例色卡不会被当作实拍工程保存。")
                                .font(.caption).foregroundStyle(.secondary)
                        }
                    }.padding(.vertical,6)
                }
                if let error=studio.projectError{
                    Section{Label(error,systemImage:"exclamationmark.triangle").font(.footnote).foregroundStyle(.secondary)}
                }
                Section("暗房工程 · \(studio.projects.count)"){
                    if studio.projects.isEmpty{
                        ContentUnavailableView("还没有保存的工程",systemImage:"photo.on.rectangle.angled",
                            description:Text("保存一份满意的显影，之后可以回到完整的原片继续编辑。"))
                    }else{
                        ForEach(studio.projects){project in
                            Button{
                                replaceWork{Task{if await studio.openProject(project.id){onOpened();dismiss()}}}
                            }label:{
                                HStack(spacing:12){
                                    if let artwork=StockArtwork.image(project.recipe.film) {
                                        Image(uiImage:artwork).resizable().aspectRatio(contentMode:.fit)
                                            .frame(width:66,height:44).accessibilityHidden(true)
                                    }else{
                                        Image(systemName:"film").foregroundStyle(accent).frame(width:66,height:44)
                                    }
                                    VStack(alignment:.leading,spacing:4){
                                        Text(project.name).font(.headline).foregroundStyle(.primary)
                                        Text(project.originalName).font(.caption).foregroundStyle(.secondary)
                                            .lineLimit(2)
                                        Text((project.isRaw ? "RAW":"照片")+" · "+ByteCountFormatter.string(fromByteCount:Int64(project.sourceBytes),countStyle:.file))
                                            .font(.caption2.monospacedDigit()).foregroundStyle(.secondary)
                                        if project.foreignRecipe != nil{
                                            Text("Android · 原配方保留").font(.caption2.weight(.medium)).foregroundStyle(accent)
                                        }
                                        Text(project.modified,style:.date).font(.caption2).foregroundStyle(.secondary)
                                    }.layoutPriority(1)
                                    Spacer(minLength:3)
                                    if studio.activeProject?.id==project.id{
                                        Image(systemName:"checkmark.circle.fill").foregroundStyle(accent)
                                    }
                                    Image(systemName:"chevron.right").font(.caption.weight(.medium))
                                        .foregroundStyle(.tertiary)
                                }.padding(.vertical,4)
                            }.buttonStyle(.plain).disabled(studio.projectBusy)
                              .accessibilityIdentifier("studio-project."+project.id.uuidString)
                              .accessibilityAction(named:Text("删除工程")){deleteProject=project}
                              .contextMenu{
                                  if project.foreignRecipe != nil{
                                      Button("复制原 Android 工程",systemImage:"square.and.arrow.up"){
                                          requestShare(project.id,intent:.original)
                                      }.disabled(studio.projectBusy || preparingShare || originalPackage != nil)
                                  }
                              }
                              .swipeActions(edge:.trailing,allowsFullSwipe:false){
                                  Button("删除",systemImage:"trash",role:.destructive){deleteProject=project}
                              }
                        }
                    }
                }
                }else{
                Section("相机原片 · \(studio.cameraOriginals.count)"){
                    Text("相机回调的实际文件单独保留。旧原片首次封存不可追溯时会明确标注；重新显影不覆盖原片。")
                        .font(.caption).foregroundStyle(.secondary)
                    if let failure=studio.cameraArchiveError{
                        Label(failure,systemImage:"exclamationmark.triangle").font(.footnote).foregroundStyle(.secondary)
                    }
                    if studio.cameraOriginals.isEmpty{
                        Text("还没有相机原片").font(.footnote).foregroundStyle(.secondary)
                    }
                    ForEach(studio.cameraOriginals){entry in
                        Button{
                            replaceWork{Task{if await studio.openCameraOriginal(entry){onOpened();dismiss()}}}
                        }label:{
                            HStack(alignment:.top,spacing:12){
                                Image(systemName:entry.container == .rawContainer ? "camera.aperture":"photo")
                                    .font(.title2).foregroundStyle(accent).frame(width:34,height:46)
                                    .accessibilityHidden(true)
                                VStack(alignment:.leading,spacing:4){
                                    Text(entry.container.title+" · "+entry.modified.formatted(date:.abbreviated,time:.shortened))
                                        .font(.subheadline.weight(.medium)).foregroundStyle(.primary)
                                    Text(ByteCountFormatter.string(fromByteCount:Int64(entry.bytes),countStyle:.file)+" · "+entry.detail)
                                        .font(.caption).foregroundStyle(.secondary)
                                    if let capture=entry.receipt?.capture,!capture.description.isEmpty{Text(capture.description).font(.caption2.monospacedDigit()).foregroundStyle(.secondary)}
                                    if let note=entry.receipt?.note{Text(note).font(.caption2).foregroundStyle(.secondary)}
                                    Text(entry.state == .unsealed ? "导入旧原片":(entry.canOpen ? "核验后重新显影":"请从 Files 查看原始文件"))
                                        .font(.caption.weight(.medium)).foregroundStyle(entry.canOpen ? accent:Color.secondary)
                                }.layoutPriority(1)
                                Spacer(minLength:2)
                                if entry.canOpen{Image(systemName:"chevron.right").font(.caption).foregroundStyle(.tertiary)}
                            }.padding(.vertical,5)
                        }.buttonStyle(.plain).disabled(!entry.canOpen||studio.projectBusy)
                            .accessibilityIdentifier("camera-original."+entry.id.uuidString)
                    }
                    Button("重新检查相机原片",systemImage:"arrow.clockwise"){
                        Task{await studio.refreshCameraOriginals()}
                    }.disabled(studio.projectBusy)
                    Text("也可在系统 Files 的 Argentroom Originals 找到实际原片；卸载应用前请将重要原片和工程复制到外部位置。")
                        .font(.caption2).foregroundStyle(.secondary)
                }
                }
                if studio.projectBusy{
                    Section{HStack(spacing:10){ProgressView();Text("正在处理真实原片与工程记录").font(.footnote)}}
                }
            }.navigationTitle("暗房工程").navigationBarTitleDisplayMode(.inline)
                .toolbar{ToolbarItem(placement:.topBarTrailing){Button("完成"){dismiss()}.disabled(studio.projectBusy)}}
                .confirmationDialog("删除该工程？",isPresented:Binding(get:{deleteProject != nil},set:{if !$0{deleteProject=nil}}),titleVisibility:.visible,presenting:deleteProject){project in
                    Button("删除工程",role:.destructive){
                        Task{await studio.removeProject(project.id,confirmed:project)}
                        deleteProject=nil
                    }
                    Button("取消",role:.cancel){deleteProject=nil}
                }message:{_ in
                    Text("这不会删除相册或相机原片。只有没有其他工程引用的应用内副本才会清理。")
                }
        }.tint(accent)
            .confirmationDialog("当前修改尚未存为工程",isPresented:$confirmOpen,titleVisibility:.visible){
                Button("放弃未保存调整",role:.destructive){let action=pendingOpen;pendingOpen=nil;action?()}
                Button("继续当前工程",role:.cancel){pendingOpen=nil}
            }message:{Text("你也可以先保存当前工程，再打开另一张照片。原片不会删除。")}
            .sheet(item:$originalPackage){package in
                OriginalCameraPackageShare(package:package)
            }
            .task {
                if name.isEmpty{name=studio.activeProject?.name ?? ""}
                await studio.refreshProjects()
                await studio.refreshCameraOriginals()
                if !librarySectionTouched && !studio.canSaveProject && studio.projects.isEmpty && !studio.cameraOriginals.isEmpty{
                    librarySection=1
                }
            }
            .sensoryFeedback(.success,trigger:savedPulse)
    }
    private func replaceWork(_ action:@escaping ()->Void){
        if studio.hasUnsavedWork || (studio.activeProject.map{$0.pixelCeiling != pixelCeiling} ?? false){
            pendingOpen=action;confirmOpen=true
        }else{action()}
    }
    @MainActor private func requestShare(_ id:UUID,intent:ShareIntent){
        // Reserve before spawning a Task, so two independent UI actions
        // cannot race to publish a different package into the same sheet.
        guard !preparingShare,originalPackage==nil,!studio.projectBusy else{return}
        if intent == .derived && !studio.canPrepareDerivedAndroidProject{return}
        preparingShare=true
        Task{@MainActor in
            defer{preparingShare=false}
            switch intent{
            case .original: originalPackage=await studio.originalAndroidPackage(id)
            case .derived: originalPackage=await studio.derivedAndroidPackage(id)
            }
        }
    }
    private func save(update:Bool){
        Task{
            if await studio.saveProject(name:name,pixelCeiling:pixelCeiling,update:update){
                savedPulse+=1;name=studio.activeProject?.name ?? name
            }
        }
    }
}


// System share sheet / Save to Files. Holding the package in the completion
// closure keeps the protected temp file alive until the activity finishes.
private struct OriginalCameraPackageShare:UIViewControllerRepresentable {
    let package:OriginalCameraPackage
    func makeUIViewController(context:Context)->UIActivityViewController{
        let controller=UIActivityViewController(activityItems:[package.url],applicationActivities:nil)
        controller.completionWithItemsHandler={ [package] _,_,_,_ in _=package }
        return controller
    }
    func updateUIViewController(_ controller:UIActivityViewController,context:Context){}
}

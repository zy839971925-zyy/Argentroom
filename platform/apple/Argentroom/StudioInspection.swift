// SPDX-License-Identifier: GPL-3.0-or-later
import SwiftUI
import UIKit

/// Inspect a photograph without changing its recipe. Only the explicit
/// edit action opens a mutable inspector. Never identify an old render as
/// the result of a new edit, or the fit-size proxy as a full-size RAW.
struct StudioInspection:View {
    @ObservedObject var studio:StudioModel
    @Binding var input:Bool
    let showInfo:()->Void
    let export:()->Void
    let save:()->Void
    let edit:()->Void
    @Environment(\.dynamicTypeSize) private var type
    @State private var zoom:PhotoViewport.ZoomRequest?
    private let gold=Color(red:0.96,green:0.71,blue:0.39)
    private var reference:Bool {input || !studio.hasCurrentDevelopedPreview}
    private var ready:Bool {studio.hasPhoto && !studio.exporting && !studio.projectBusy}
    private var sourceLabel:String {studio.isRaw ? "线性 RAW 参考":"输入照片"}
    var body:some View {
        GeometryReader{geo in
            let layout=StudioInspectionLayout.resolve(width:Double(geo.size.width),height:Double(geo.size.height),
                accessibility:type.isAccessibilitySize)
            let stack=layout.side ? AnyLayout(HStackLayout(spacing:0)):AnyLayout(VStackLayout(spacing:0))
            stack {
                canvas.frame(maxWidth:.infinity,maxHeight:.infinity)
                VStack(spacing:0){
                    ScrollView {
                        details.padding(.horizontal,12).padding(.vertical,8)
                    }
                    .scrollBounceBehavior(.basedOnSize)
                    .frame(maxHeight:layout.side ? .infinity:CGFloat(layout.detailHeight))
                    actions.padding(10)
                }.frame(width:CGFloat(layout.controlWidth))
                    .background(.thinMaterial)
            }
        }
        .onChange(of:studio.photoIdentity){_,_ in zoom=nil}
    }

    @ViewBuilder private var canvas:some View {
        ZStack {
            Color.black
            if studio.projectBusy && studio.busy && !studio.exporting {
                VStack(spacing:10) {
                    ProgressView()
                    Text(studio.status).multilineTextAlignment(.center).font(.callout)
                }.padding()
            } else if let image=reference ? studio.original:studio.developed {
                PhotoViewport(image:image,identity:studio.photoIdentity,
                    accessibilityTitle:reference ? (studio.isRaw ? "实际线性 RAW 参考":"输入照片"):"实际光谱显影预览",
                    holdReference:reference ? nil:studio.original,zoomRequest:zoom)
                    .clipped()
            } else {
                ContentUnavailableView("照片不可用",systemImage:"photo",
                    description:Text("返回暗房库，重新选择原片。"))
            }
        }.clipped()
    }

    private var details:some View {
        VStack(alignment:.leading,spacing:6) {
            if studio.projectBusy && studio.busy {
                Text("正在核验原片").font(.headline)
            } else if studio.hasPhoto {
                if studio.busy {
                    HStack{
                        ProgressView().controlSize(.small)
                        Text(studio.status).font(.caption)
                        Spacer(minLength:0)
                        if !studio.exportCommitting{
                            Button{studio.cancel()}label:{Image(systemName:"xmark").frame(width:44,height:44)}
                                .accessibilityLabel("取消显影")
                        }
                    }
                } else if !studio.hasCurrentDevelopedPreview {
                    Button("重新显影",systemImage:"arrow.clockwise"){studio.schedulePreview()}
                        .frame(minHeight:44).disabled(!ready)
                }
                HStack(spacing:6){
                    choice(false,title:"显影",icon:"circle.lefthalf.filled")
                    choice(true,title:"参考",icon:"photo")
                }
                Text(reference ? sourceLabel:(studio.currentFilm?.name ?? "显影预览"))
                    .font(.subheadline.weight(.medium)).accessibilityIdentifier("inspection-medium")
                if !studio.sourceReceipt.isEmpty {
                    Text(studio.sourceReceipt).font(.caption2.monospaced()).foregroundStyle(.secondary)
                        .lineLimit(2).accessibilityLabel("原始文件校验 "+studio.sourceReceipt)
                }
                Text(studio.dimensions).font(.caption.monospacedDigit()).foregroundStyle(.secondary)
                if studio.canSaveProject {
                    Button(action:save){
                        Label(studio.hasUnsavedWork ? "保存当前配方":"管理已保存工程",systemImage:"archivebox")
                            .font(.callout).frame(minHeight:44)
                    }.accessibilityIdentifier("viewer-save-project").keyboardShortcut("s",modifiers:.command)
                }
            }
        }.frame(maxWidth:.infinity,alignment:.leading)
    }

    private func choice(_ original:Bool,title:String,icon:String)->some View {
        let selected=reference==original
        return Button{input=original}label:{
            ViewThatFits(in:.horizontal){
                Label(title,systemImage:icon).font(.subheadline.weight(.medium)).fixedSize()
                Image(systemName:icon)
            }
            .frame(maxWidth:.infinity,minHeight:44)
            .background(selected ? gold.opacity(0.18):Color.clear,in:Capsule())
            .contentShape(Rectangle())
        }.buttonStyle(.plain).foregroundStyle(selected ? gold:Color.primary)
            .disabled(original ? studio.original==nil:!studio.hasCurrentDevelopedPreview)
            .accessibilityLabel(original ? sourceLabel:"光谱显影预览")
            .accessibilityAddTraits(selected ? .isSelected:[])
            .accessibilityIdentifier(original ? "viewer-input":"viewer-proof")
    }

    private var actions:some View {
        HStack(spacing:4){
            Button(action:showInfo){Image(systemName:"info.circle").frame(width:44,height:44)}
                .accessibilityLabel("显影与原片信息").disabled(!ready)
            Menu{
                Button("放大至适屏的 2 倍",systemImage:"plus.magnifyingglass"){zoom = .init(scale:2)}
                    .accessibilityIdentifier("viewer-zoom-2")
                Button("适合窗口",systemImage:"arrow.down.right.and.arrow.up.left"){zoom = .init(scale:1)}
            }label:{Image(systemName:"magnifyingglass").frame(width:44,height:44)}
                .accessibilityLabel("缩放预览").accessibilityIdentifier("viewer-zoom").disabled(!ready)
            Button(action:export){Image(systemName:"square.and.arrow.up").frame(width:44,height:44)}
                .accessibilityLabel("导出照片").disabled(!studio.canExport)
            Button(action:edit){
                ViewThatFits(in:.horizontal){
                    Label("进入显影",systemImage:"slider.horizontal.3").font(.headline).fixedSize()
                    Image(systemName:"slider.horizontal.3")
                }.frame(minWidth:44,maxWidth:.infinity,minHeight:46)
                    .foregroundStyle(.black).background(gold,in:Capsule()).contentShape(Capsule())
            }.disabled(!ready).accessibilityLabel("进入显影").accessibilityIdentifier("viewer-edit")
                .keyboardShortcut("e",modifiers:.command)
        }.buttonStyle(.plain)
    }
}

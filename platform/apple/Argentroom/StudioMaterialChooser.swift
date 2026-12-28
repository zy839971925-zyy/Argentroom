// SPDX-License-Identifier: GPL-3.0-or-later
import SwiftUI
import UIKit

/// One explicit, searchable material chooser. Actual catalog ids drive the
/// optical pipeline; a card is never a new LUT or a baked color filter.
struct StudioMaterialChooser:View{
    @ObservedObject var studio:StudioModel
    let accent:Color
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var dynamicType
    @State private var query=""
    @FocusState private var queryFocused:Bool
    @State private var category=0
    @State private var note:FilmStock?
    private var candidates:[FilmStock]{
        let q=query.trimmingCharacters(in:.whitespacesAndNewlines)
        return studio.films.filter{stock in
            let match:Bool
            switch category{
            case 1:match = !stock.positive && !stock.monochrome && !stock.experimental
            case 2:match = stock.positive && !stock.experimental
            case 3:match = stock.monochrome && !stock.experimental
            case 4:match = stock.experimental
            default:match=true
            }
            return match && (q.isEmpty || stock.name.localizedCaseInsensitiveContains(q) || stock.id.localizedCaseInsensitiveContains(q) || String(stock.iso ?? 0).contains(q))
        }
    }
    private var columns:[GridItem]{[GridItem(.adaptive(minimum:dynamicType.isAccessibilitySize ? 180:110),spacing:10,alignment:.top)]}
    var body:some View{
        NavigationStack{
            VStack(spacing:10){
                HStack(spacing:10){
                    Image(systemName:"magnifyingglass").foregroundStyle(.secondary)
                    TextField("搜索胶片、ISO",text:$query)
                        .frame(minHeight:44)
                        .focused($queryFocused).submitLabel(.search)
                        .onSubmit{queryFocused=false}
                        .accessibilityIdentifier("film-search")
                    if queryFocused{
                        Button{queryFocused=false}label:{Image(systemName:"keyboard.chevron.compact.down").frame(minWidth:44,minHeight:44)}
                            .buttonStyle(.plain).accessibilityLabel("收起键盘")
                    }
                    if !query.isEmpty{Button{query=""}label:{Image(systemName:"xmark.circle.fill").frame(minWidth:44,minHeight:44)}.buttonStyle(.plain).accessibilityLabel("清除搜索")}
                }.padding(.horizontal,12).frame(minHeight:44).background(Color.white.opacity(0.055),in:RoundedRectangle(cornerRadius:12))
                    .padding(.horizontal,14)
                ScrollView(.horizontal,showsIndicators:false){
                    HStack(spacing:6){
                        ForEach(Array(["全部","彩负","反转","黑白","实验"].enumerated()),id:\.offset){idx,title in
                            Button{category=idx}label:{
                                Text(title).font(.subheadline.weight(.medium)).fixedSize(horizontal:true,vertical:false)
                                    .padding(.horizontal,12).frame(minHeight:44)
                                    .background(category==idx ? accent.opacity(0.17):Color.clear,in:Capsule())
                                    .foregroundStyle(category==idx ? accent:Color.primary)
                            }.buttonStyle(.plain).accessibilityAddTraits(category==idx ? .isSelected:[])
                        }
                    }.padding(.horizontal,14)
                }
                if !candidates.isEmpty{
                    ScrollView{
                        LazyVGrid(columns:columns,alignment:.leading,spacing:12){
                            ForEach(candidates){stock in
                                VStack(alignment:.leading,spacing:3){
                                    Button{
                                        queryFocused=false
                                        studio.selectFilm(stock)
                                    }label:{
                                        VStack(alignment:.leading,spacing:6){
                                            ZStack(alignment:.topTrailing){
                                                RoundedRectangle(cornerRadius:7).fill(Color.white.opacity(0.03)).aspectRatio(1.75,contentMode:.fit)
                                                    .overlay{
                                                        if let artwork=StockArtwork.image(stock.id){
                                                            Image(uiImage:artwork).resizable().scaledToFit().padding(3)
                                                        }else{Image(systemName:"film").font(.title2).foregroundStyle(.secondary)}
                                                    }
                                                if studio.recipe.film==stock.id{
                                                    Image(systemName:"checkmark.circle.fill").font(.subheadline.weight(.semibold))
                                                        .foregroundStyle(accent).padding(5).background(.black.opacity(0.6),in:Circle())
                                                }
                                            }
                                            Text(stock.name).font(.subheadline.weight(.medium)).lineLimit(dynamicType.isAccessibilitySize ? 3:2)
                                            Text(stock.experimental ? "实验片材" : (stock.iso.map{"ISO \($0)"} ?? stock.group))
                                                .font(.caption2.monospacedDigit()).foregroundStyle(.secondary)
                                        }.frame(maxWidth:.infinity,alignment:.leading).padding(8)
                                        .background(Color.white.opacity(0.035),in:RoundedRectangle(cornerRadius:11))
                                        .overlay(RoundedRectangle(cornerRadius:11).strokeBorder(studio.recipe.film==stock.id ? accent:Color.white.opacity(0.08),lineWidth:studio.recipe.film==stock.id ? 1.6:0.7))
                                    }.buttonStyle(.plain).accessibilityIdentifier("film."+stock.id)
                                        .accessibilityAddTraits(studio.recipe.film==stock.id ? .isSelected:[])
                                    Button{note=stock}label:{Label("片材资料",systemImage:"info.circle").font(.caption2).frame(minHeight:32)}
                                        .buttonStyle(.plain).foregroundStyle(.secondary).accessibilityLabel(stock.name+" 片材资料").accessibilityIdentifier("film.note."+stock.id)
                                }
                            }
                        }.padding(.horizontal,14).padding(.bottom,12)
                    }.scrollDismissesKeyboard(.interactively)
                }else{ContentUnavailableView("没有匹配的胶片",systemImage:"film",description:Text("换一个名称或片材类别。")).frame(maxHeight:.infinity)}
            }.navigationTitle("选择胶片").navigationBarTitleDisplayMode(.inline)
                .toolbar{ToolbarItem(placement:.confirmationAction){Button("完成"){dismiss()}.accessibilityIdentifier("material-chooser-done")}}
        }.tint(accent).sheet(item:$note){stock in
            StockNotesSheet(stock:stock,note:studio.fieldNote(for:stock.id)).presentationDetents([.medium,.large]).presentationDragIndicator(.visible)
        }
    }
}

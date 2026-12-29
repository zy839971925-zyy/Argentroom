// SPDX-License-Identifier: GPL-3.0-or-later
import Foundation

struct StudioLayout:Equatable {
    let wide:Bool
    let threeColumn:Bool
    static func resolve(width:Double,height:Double,isPad:Bool,accessibility:Bool)->StudioLayout {
        // An iPad is not automatically tall: floating / split windows can be short.
        let wide=width>770 && height>440 && !accessibility
        return StudioLayout(wide:wide,threeColumn:wide && width>1100)
    }
}

/// A compact-height darkroom has to reserve its *vertical* space for the
/// photo and actual scrollable settings, not a second oversized bottom bar.
/// Width is measured from the active safe-area window, not a hardware name.
struct StudioPhoneLayout:Equatable {
    let shortLandscape:Bool
    let trailingDock:Bool
    let inspectorWidth:Double
    static func resolve(width:Double,height:Double,accessibility:Bool)->StudioPhoneLayout {
        // A portrait phone with its keyboard opened also becomes short;
        // keep its real search field mounted instead of switching columns.
        let short=width>=520 && width>height*1.45 && height<=440
        let rail=short && height>=224 && width>=520
        let available=max(1,width-24-(rail ? 64:0)-9)
        let fraction=accessibility ? 0.56:0.51
        let panel=min(max(1,available-116),max(min(320,available*0.64),available*fraction))
        return StudioPhoneLayout(shortLandscape:short,trailingDock:rail,inspectorWidth:panel)
    }
}

/// Actual safe-area camera window. The shutter stays outside scrollable
/// settings in a short or wide landscape window, with one real finder.
struct StudioCameraLayout:Equatable {
    let side:Bool
    let panelWidth:Double
    static func resolve(width:Double,height:Double,accessibility:Bool)->StudioCameraLayout{
        let w=max(1,width),h=max(1,height)
        let side=w>=580 && w>h*1.12
        let panel=side ? min(380,max(230,w*(accessibility ? 0.48:0.43))):w
        return StudioCameraLayout(side:side,panelWidth:panel)
    }
}

struct StudioPanelWidth {
    let saved:Double
    let lower:Double
    let upper:Double
    // Layout, gesture origin and spoken accessibility value share this exact
    // clamped preferred width. Temporary window shrink does not overwrite it.
    func width(_ offset:Double)->Double{
        let visible=min(upper,max(lower,saved))
        return min(upper,max(lower,visible+offset))
    }
}


/// Dimensions are measured in the active window, not the device/model or screen orientation.
/// Large text always keeps a single reachable card column. Wide workspaces reuse existing
/// developed proof pixels in a large native viewport, instead of generating larger images.
struct StudioContactLayout:Equatable {
    let focused:Bool
    let split:Bool
    let columns:Int
    let proofHeight:Double
    static func resolve(width:Double,height:Double,accessibility:Bool)->StudioContactLayout{
        let content=max(1,min(1220,width-36))
        let focused=width>=760 && height>=420 && !accessibility
        let split=focused && width>=1120 && width>height*1.12
        let columns=accessibility ? 1 : (split ? 2 : (focused && content>=750 ? 3 : (content>=308 ? 2:1)))
        let proofHeight=focused ? min(440,max(225,height*(split ? 0.49:0.32))) : 0
        return StudioContactLayout(focused:focused,split:split,columns:columns,proofHeight:proofHeight)
    }
}

/// Measured after the navigation bar and safe area. Landscape phones use
/// the same in-place canvas as tablets, with a narrower scrolling inspector.
struct StudioInspectionLayout:Equatable {
    let side:Bool
    let controlWidth:Double
    let detailHeight:Double
    static func resolve(width:Double,height:Double,accessibility:Bool)->Self {
        let w=max(1,width),h=max(1,height)
        let side=w>=540 && (w>h*1.12 || w>=900)
        let rail=min(accessibility ? 340:290,max(220,w*(accessibility ? 0.44:0.36)))
        return Self(side:side,controlWidth:side ? rail:w,
                    detailHeight:side ? h:min(h*0.40,accessibility ? 212:148))
    }
}

/// A "2×" command always means two times fit, never native sensor pixels.
struct StudioZoomAnchor:Equatable {
    let x:Double
    let y:Double
    static func resolve(viewport:CGSize,content:CGSize,offset:CGPoint)->Self{
        func coordinate(_ edge:CGFloat,_ total:CGFloat,_ origin:CGFloat)->Double{
            guard total>edge,edge>0,origin.isFinite else{return 0.5}
            return min(1,max(0,Double((origin+edge/2)/total)))
        }
        return Self(x:coordinate(viewport.width,content.width,offset.x),
                    y:coordinate(viewport.height,content.height,offset.y))
    }
}

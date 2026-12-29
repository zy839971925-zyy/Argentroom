// SPDX-License-Identifier: GPL-3.0-or-later
import XCTest
@testable import Argentroom

final class StudioLayoutTests:XCTestCase {
    func testWorkspaceVisibilityAndLargeTextFollowActualAvailableWidth(){
        for w in [320.0,600,770,771,800,1100,1101,1376] {
            for h in [300.0,440,441,900] {
                for pad in [true,false]{
                    let m=StudioLayout.resolve(width:w,height:h,isPad:pad,accessibility:false)
                    XCTAssertEqual(m.wide,w>770 && h>440, "Short iPad windows must not force the full-height inspector")
                    XCTAssertEqual(m.threeColumn,m.wide && w>1100)
                    XCTAssertEqual(StudioLayout.resolve(width:w,height:h,isPad:pad,accessibility:true),
                                   StudioLayout(wide:false,threeColumn:false))
                }
            }
        }
    }
    func testShortLandscapeGivesInspectorAndCanvasHeightWithoutCrowdingPortrait(){
        let portrait=StudioPhoneLayout.resolve(width:390,height:700,accessibility:true)
        XCTAssertFalse(portrait.shortLandscape);XCTAssertFalse(portrait.trailingDock)
        // A floating keyboard can shrink a portrait phone's safe area to
        // 140pt; do not remount its search field as a landscape workspace.
        for width in [320.0,390,430,512]{
            for height in [140.0,180,225,310]{
                let keyboard=StudioPhoneLayout.resolve(width:width,height:height,accessibility:true)
                XCTAssertFalse(keyboard.shortLandscape)
                XCTAssertFalse(keyboard.trailingDock)
            }
        }
        for w in [568.0,667,736,780,844,932] {
            for h in [224.0,260,300,390] where w>h*1.45 {
                let model=StudioPhoneLayout.resolve(width:w,height:h,accessibility:true)
                XCTAssertTrue(model.shortLandscape);XCTAssertTrue(model.trailingDock)
                // Remaining canvas is never stolen by the rail or inspector.
                XCTAssertGreaterThanOrEqual(w-24-64-9-model.inspectorWidth,116-0.001)
                XCTAssertGreaterThan(model.inspectorWidth,200)
            }
        }
        let short=StudioPhoneLayout.resolve(width:780,height:208,accessibility:true)
        XCTAssertTrue(short.shortLandscape);XCTAssertFalse(short.trailingDock)
        let previousFailure=StudioPhoneLayout.resolve(width:844,height:310,accessibility:true)
        XCTAssertTrue(previousFailure.trailingDock);XCTAssertGreaterThan(previousFailure.inspectorWidth,380)
    }
    func testContactWorkspaceUsesRealWindowAndLargeText(){
        XCTAssertEqual(StudioContactLayout.resolve(width:390,height:720,accessibility:false),
                       StudioContactLayout(focused:false,split:false,columns:2,proofHeight:0))
        let portrait=StudioContactLayout.resolve(width:1032,height:1270,accessibility:false)
        XCTAssertTrue(portrait.focused);XCTAssertFalse(portrait.split);XCTAssertEqual(portrait.columns,3)
        let landscape=StudioContactLayout.resolve(width:1376,height:920,accessibility:false)
        XCTAssertTrue(landscape.split);XCTAssertTrue(landscape.focused);XCTAssertEqual(landscape.columns,2)
        XCTAssertEqual(landscape.proofHeight,440)
        for w in [320.0,480,600,759,760,900,1032,1119,1120,1376] {
            for h in [300.0,419,420,500,900,1200] {
                let layout=StudioContactLayout.resolve(width:w,height:h,accessibility:false)
                XCTAssertTrue((1...3).contains(layout.columns))
                XCTAssertTrue(!layout.split || (layout.focused && w>=1120 && w>h*1.12))
                XCTAssertTrue(layout.focused ? (225...440).contains(layout.proofHeight) : layout.proofHeight==0)
                XCTAssertEqual(StudioContactLayout.resolve(width:w,height:h,accessibility:true),
                               StudioContactLayout(focused:false,split:false,columns:1,proofHeight:0))
            }
        }
    }
    func testShortIPadWindowsAndCameraControlsUseActualSafeArea(){
        let short=StudioLayout.resolve(width:900,height:300,isPad:true,accessibility:false)
        XCTAssertFalse(short.wide)
        XCTAssertTrue(StudioPhoneLayout.resolve(width:900,height:300,accessibility:false).shortLandscape)
        XCTAssertTrue(StudioPhoneLayout.resolve(width:900,height:440,accessibility:true).shortLandscape)
        XCTAssertTrue(StudioLayout.resolve(width:900,height:441,isPad:true,accessibility:false).wide)
        for w in [320.0,390,520,579,580,640,844,1024,1376] {
            for h in [240.0,360,439,440,720,900,1032] {
                for large in [true,false] {
                    let camera=StudioCameraLayout.resolve(width:w,height:h,accessibility:large)
                    XCTAssertEqual(camera.side,w>=580 && w>h*1.12)
                    if camera.side{
                        XCTAssertTrue((230...380).contains(camera.panelWidth))
                        XCTAssertGreaterThanOrEqual(w-camera.panelWidth,116)
                    }else{XCTAssertEqual(camera.panelWidth,w)}
                }
            }
        }
    }

    func testTemporaryClippingAndDragShareSameVisibleOrigin(){
        let clipped=StudioPanelWidth(saved:390,lower:260,upper:368)
        XCTAssertEqual(clipped.width(0),368)
        XCTAssertEqual(clipped.width(-1),367)
        XCTAssertEqual(clipped.width(-35),333)
        XCTAssertEqual(clipped.width(100),368)
        XCTAssertEqual(clipped.width(-1000),260)
        let expanded=StudioPanelWidth(saved:390,lower:260,upper:390)
        XCTAssertEqual(expanded.width(0),390)
        for width in 771...1500 {
            let tri=width>1100
            let upper=min(390,Double(width)*(tri ? 0.36:0.46))
            for saved in [220.0,312,390,450]{
                let panel=StudioPanelWidth(saved:saved,lower:260,upper:upper)
                for d in [-400.0,-12,0,12,400]{
                    XCTAssertTrue((260...upper).contains(panel.width(d)))
                    XCTAssertEqual(panel.width(0),min(upper,max(260,saved)))
                }
            }
        }
    }
}

extension StudioLayoutTests {
    func testInspectionAlwaysHasRoomForPhotoAndActions(){
        for large in [false,true]{
            for w in [320.0,390,540,568,670,844,900,1024,1366]{
                for h in [220.0,310,440,670,900,1200]{
                    let m=StudioInspectionLayout.resolve(width:w,height:h,accessibility:large)
                    XCTAssertGreaterThanOrEqual(m.controlWidth,4*44+3*4+20)
                    if m.side{
                        XCTAssertGreaterThanOrEqual(w-m.controlWidth,280)
                        XCTAssertEqual(m.detailHeight,h)
                    }else{
                        XCTAssertEqual(m.controlWidth,w)
                        XCTAssertGreaterThanOrEqual(h-m.detailHeight-66,64)
                    }
                }
            }
        }
    }
    func testZoomAnchorBelongsToOriginalBoundsAndClampsOverscroll(){
        let before=StudioZoomAnchor.resolve(viewport:CGSize(width:320,height:510),
            content:CGSize(width:640,height:480),offset:CGPoint(x:320,y:-15))
        XCTAssertEqual(before,StudioZoomAnchor(x:0.75,y:0.5))
        let after=StudioZoomAnchor.resolve(viewport:CGSize(width:510,height:320),
            content:CGSize(width:1020,height:640),offset:CGPoint(x:510,y:160))
        XCTAssertEqual(after,before)
        XCTAssertEqual(StudioZoomAnchor.resolve(viewport:.zero,content:.zero,offset:.zero),
                       StudioZoomAnchor(x:0.5,y:0.5))
        XCTAssertEqual(StudioZoomAnchor.resolve(viewport:CGSize(width:260,height:240),
            content:CGSize(width:520,height:480),offset:CGPoint(x:-200,y:480)),StudioZoomAnchor(x:0,y:1))
    }
}

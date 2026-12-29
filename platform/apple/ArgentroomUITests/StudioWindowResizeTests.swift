// SPDX-License-Identifier: GPL-3.0-or-later
import XCTest
import UIKit

/// A separate iPadOS system-window test, not a rotation or inspector-width
/// simulation. Some simulator configurations do not expose the actual window
/// handle; a real geometry probe explicitly reports that absence as a skip.
final class StudioWindowResizeTests:XCTestCase {
    @MainActor private func screenshot(_ name:String){
        let a=XCTAttachment(screenshot:XCUIScreen.main.screenshot())
        a.name=name;a.lifetime = .keepAlways;add(a)
    }
    @MainActor private func waitForWidth(_ window:XCUIElement,narrow:Bool,seconds:Double=10)->Bool{
        let p=NSPredicate(block:{value,_ in
            guard let w=value as? XCUIElement else{return false}
            return narrow ? w.frame.width<770 : w.frame.width>770
        })
        return XCTWaiter.wait(for:[XCTNSPredicateExpectation(predicate:p,object:window)],timeout:seconds) == .completed
    }
    @MainActor private func drag(_ window:XCUIElement,to target:CGPoint){
        let current=window.frame
        // The documented iPadOS 26 system resize handle is at the lower
        // trailing corner. An actual change in the real window frame, not
        // completion of this gesture, is the proof of a resize.
        let start=window.coordinate(withNormalizedOffset:CGVector(dx:0.995,dy:0.995))
        let startPoint=CGPoint(x:current.minX+current.width*0.995,y:current.minY+current.height*0.995)
        start.press(forDuration:0.10,thenDragTo:start.withOffset(CGVector(dx:target.x-startPoint.x,dy:target.y-startPoint.y)))
    }
    @MainActor private func narrow(_ window:XCUIElement,wide:CGRect)->Bool{
        drag(window,to:CGPoint(x:wide.minX+min(660,wide.width*0.63),y:wide.maxY-max(60,wide.height*0.15)))
        return waitForWidth(window,narrow:true)
    }
    @MainActor private func expand(_ window:XCUIElement,wide:CGRect)->Bool{
        drag(window,to:CGPoint(x:wide.maxX-5,y:wide.maxY-5))
        return waitForWidth(window,narrow:false)
    }
    @MainActor private func pickSony(_ app:XCUIApplication)->Bool{
        let picker=app.buttons["从文件导入 RAW 或照片"]
        guard picker.waitForExistence(timeout:15),picker.isHittable else{XCTFail("Files import is reachable");return false}
        picker.tap()
        let local=app.cells["DOC.sidebar.item.On My iPad"]
        if local.waitForExistence(timeout:10),local.isHittable{local.tap()}
        let grid=app.collectionViews["File View"].firstMatch
        guard grid.waitForExistence(timeout:15) else{XCTFail("Actual independent Files provider");return false}
        let folder=grid.cells.matching(NSPredicate(format:"label BEGINSWITH[c] %@","Argentroom Test Negatives")).firstMatch
        if folder.waitForExistence(timeout:12),folder.isHittable{folder.tap()}
        let predicate=NSPredicate(format:"label CONTAINS[c] %@","Argentroom-Test-Sony-A7III")
        var original=grid.cells.matching(predicate).firstMatch
        if !original.waitForExistence(timeout:10){
            let search=app.buttons["Search"].firstMatch
            if search.exists&&search.isHittable{
                search.tap()
                let field=app.searchFields.firstMatch
                if field.waitForExistence(timeout:5){field.tap();field.typeText("Argentroom-Test-Sony-A7III")}
            }
            original=grid.cells.matching(predicate).firstMatch
        }
        guard original.waitForExistence(timeout:15),original.isHittable else{
            screenshot("window-real-files-source-not-found");XCTFail("Pinned real Sony RAW must be selected in Files");return false
        }
        func closed(_ seconds:Double)->Bool{
            XCTWaiter.wait(for:[XCTNSPredicateExpectation(predicate:NSPredicate(format:"exists == false"),object:grid)],timeout:seconds) == .completed
        }
        original.coordinate(withNormalizedOffset:CGVector(dx:0.30,dy:0.35)).tap()
        if !closed(8){
            let icons=app.buttons["DOC.itemCollectionMenuButton.Icons"].firstMatch
            if icons.exists&&icons.isHittable{
                icons.tap()
                let list=app.buttons["List"].firstMatch
                if list.waitForExistence(timeout:4),list.isHittable{
                    list.tap();original=grid.cells.matching(predicate).firstMatch
                    if original.waitForExistence(timeout:8),original.isHittable{
                        original.coordinate(withNormalizedOffset:CGVector(dx:0.20,dy:0.4)).tap()
                    }
                }
            }
            if !closed(5),let open=["Open","Choose","打开","选取"].map({app.buttons[$0]}).first(where:{$0.exists&&$0.isHittable&&$0.isEnabled}){open.tap()}
        }
        guard closed(15) else{screenshot("window-real-files-not-closed");XCTFail("Files selection must complete");return false}
        let receipt=app.staticTexts.containing(NSPredicate(format:"label CONTAINS %@","SHA-256 250784580ea5")).firstMatch
        let edit=app.buttons["viewer-edit"]
        guard receipt.waitForExistence(timeout:90),edit.waitForExistence(timeout:90),edit.isEnabled else{
            screenshot("window-real-raw-viewer-no-result");XCTFail("Original RAW digest and editable viewer required");return false
        }
        edit.tap()
        let histogram=app.descendants(matching:.any)["native-display-histogram"].firstMatch
        guard receipt.waitForExistence(timeout:90),histogram.waitForExistence(timeout:90) else{
            screenshot("window-real-raw-no-result");XCTFail("Actual source SHA and developed histogram required");return false
        }
        return true
    }
    @MainActor func testIPadActualWindowResizeRetainsRealRawAndRecipe()throws{
        guard UIDevice.current.userInterfaceIdiom == .pad,
              ProcessInfo.processInfo.operatingSystemVersion.majorVersion>=26 else{throw XCTSkip("iPadOS 26 actual windowing required")}
        let app=XCUIApplication();XCUIDevice.shared.orientation = .portrait;app.launch()
        let window=app.windows.firstMatch
        XCTAssertTrue(window.waitForExistence(timeout:15))
        let portrait=window.frame
        guard portrait.width>770 else{throw XCTSkip("No initial wide iPad window for the real resize probe")}
        print("REAL_IPAD_WINDOW_GEOMETRY initial=\(portrait)")
        screenshot("window-resize-initial")
        guard narrow(window,wide:portrait) else{
            screenshot("window-resize-not-exposed-by-runtime")
            throw XCTSkip("Standard system resize gesture did not produce a narrower real app window in this simulator. No resize claim.")
        }
        print("REAL_IPAD_WINDOW_GEOMETRY probeNarrow=\(window.frame)")
        XCTAssertTrue(expand(window,wide:portrait),"The actual system window must expand again")
        guard window.frame.width>770,pickSony(app) else{return}
        XCUIDevice.shared.orientation = .landscapeLeft
        XCTAssertTrue(waitForWidth(window,narrow:false))
        let wide=window.frame
        app.buttons["open-material-chooser"].tap()
        let search=app.textFields["film-search"].firstMatch
        XCTAssertTrue(search.waitForExistence(timeout:15))
        XCTAssertEqual(app.textFields.matching(identifier:"film-search").count,1)
        XCTAssertTrue(search.isHittable,"The modal search must not collapse into a clipped popover")
        search.tap();search.typeText("Portra")
        let selected=app.buttons["film.kodak_portra_400"].firstMatch
        XCTAssertTrue(selected.waitForExistence(timeout:15))
        XCTAssertEqual(XCTWaiter.wait(for:[XCTNSPredicateExpectation(predicate:NSPredicate(format:"hittable == true"),object:selected)],timeout:20),.completed)
        selected.tap();XCTAssertTrue(selected.isSelected)
        let done=app.buttons["material-chooser-done"]
        XCTAssertTrue(done.waitForExistence(timeout:10));done.tap()
        let comparison=app.buttons["comparison-menu"]
        XCTAssertTrue(comparison.waitForExistence(timeout:15));comparison.tap()
        let linear=app.buttons["线性参考"].firstMatch
        XCTAssertTrue(linear.waitForExistence(timeout:8));linear.tap()
        let reference=app.descendants(matching:.any).matching(NSPredicate(format:"label == %@","实际线性 RAW 参考")).firstMatch
        XCTAssertTrue(reference.waitForExistence(timeout:15))
        screenshot("window-real-raw-wide-reference")
        // The following changes are actual window resizing only. Do not
        // change device orientation, relaunch, or restart the project.
        XCTAssertTrue(narrow(window,wide:wide),"A demonstrated system window must actually become compact")
        XCTAssertLessThan(window.frame.width,770)
        print("REAL_IPAD_WINDOW_GEOMETRY realRawWide=\(wide) narrow=\(window.frame)")
        XCTAssertTrue(app.buttons["mobile-panel-0"].waitForExistence(timeout:10))
        app.buttons["mobile-panel-0"].tap()
        let narrowSearch=app.textFields["film-search"].firstMatch
        XCTAssertTrue(narrowSearch.waitForExistence(timeout:12));narrowSearch.tap();narrowSearch.typeText("Portra")
        XCTAssertTrue(selected.waitForExistence(timeout:12));XCTAssertTrue(selected.isSelected)
        selected.tap()
        XCTAssertTrue(reference.waitForExistence(timeout:10),"Window geometry must not replace the input reference")
        // Explicitly choose another real stock in the compact workspace.
        let alternate=app.buttons["film.kodak_portra_160"].firstMatch
        let results=app.descendants(matching:.any)["wide-film-search-results"].firstMatch
        XCTAssertTrue(results.waitForExistence(timeout:12),"Filtered results stay vertical after keyboard dismissal")
        XCTAssertEqual(narrowSearch.value as? String,"Portra")
        let shelf=app.scrollViews["compact-film-shelf-scroll"].firstMatch
        XCTAssertTrue(shelf.waitForExistence(timeout:12))
        // Portra 160 precedes Portra 400. Reveal the earlier row in the
        // actual vertical viewport before asking XCTest for an AX hit point.
        for _ in 0..<4{
            if alternate.exists && shelf.frame.contains(CGPoint(x:alternate.frame.midX,y:alternate.frame.midY)){break}
            shelf.swipeDown()
        }
        XCTAssertTrue(alternate.waitForExistence(timeout:12))
        XCTAssertTrue(shelf.frame.contains(CGPoint(x:alternate.frame.midX,y:alternate.frame.midY)))
        XCTAssertTrue(alternate.isHittable)
        alternate.tap();XCTAssertTrue(alternate.isSelected)
        screenshot("window-real-raw-narrow-selected")
        XCTAssertTrue(expand(window,wide:wide));XCTAssertGreaterThan(window.frame.width,770)
        let material=app.buttons["inspector-material"]
        XCTAssertTrue(material.waitForExistence(timeout:12));XCTAssertEqual(material.value as? String,"kodak_portra_160")
        XCTAssertTrue(reference.waitForExistence(timeout:12))
        let receipt=app.staticTexts.containing(NSPredicate(format:"label CONTAINS %@","SHA-256 250784580ea5")).firstMatch
        XCTAssertTrue(receipt.waitForExistence(timeout:15),"The same actual original must remain selected")
        XCTAssertTrue(comparison.waitForExistence(timeout:12));comparison.tap()
        let developed=app.buttons["显影结果"].firstMatch
        XCTAssertTrue(developed.waitForExistence(timeout:8));developed.tap()
        XCTAssertTrue(app.descendants(matching:.any).matching(NSPredicate(format:"label == %@","实际光谱显影预览")).firstMatch.waitForExistence(timeout:90))
        print("REAL_IPAD_WINDOW_GEOMETRY restored=\(window.frame)")
        screenshot("window-real-raw-wide-restored")
    }
}

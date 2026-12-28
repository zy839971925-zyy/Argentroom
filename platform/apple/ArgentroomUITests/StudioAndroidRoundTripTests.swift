// SPDX-License-Identifier: GPL-3.0-or-later
import XCTest
import UIKit

final class StudioAndroidRoundTripTests:XCTestCase{
    @MainActor private func proof(_ name:String,app:XCUIApplication){
        let a=XCTAttachment(screenshot:XCUIScreen.main.screenshot())
        a.name=name;a.lifetime = .keepAlways;add(a)
        let tree=XCTAttachment(string:app.debugDescription)
        tree.name=name+"-actual-AX";tree.lifetime = .keepAlways;add(tree)
    }

    // Identical actual Files provider path as the already exercised Sony
    // RAW picker. The source is the frozen, SHA-verified Android export,
    // not a test-only app import or an already-open native project.
    @MainActor private func selectActualAndroidFile(_ app:XCUIApplication)throws{
        let picker=app.buttons["从文件导入 RAW 或照片"]
        XCTAssertTrue(picker.waitForExistence(timeout:15));XCTAssertTrue(picker.isHittable);picker.tap()
        let name="Argentroom-Test-Android-Project"
        let filePredicate=NSPredicate(format:"label CONTAINS[c] %@",name)
        let folderPredicate=NSPredicate(format:"label BEGINSWITH[c] %@","Argentroom Test Negatives")
        let local=app.cells["DOC.sidebar.item.On My iPad"]
        if local.waitForExistence(timeout:10),local.isHittable{local.tap()}
        let grid=app.collectionViews["File View"].firstMatch
        XCTAssertTrue(grid.waitForExistence(timeout:12))
        let folder=grid.cells.matching(folderPredicate).firstMatch
        if folder.waitForExistence(timeout:12),folder.isHittable{folder.tap()}
        func file()->XCUIElement{grid.cells.matching(filePredicate).firstMatch}
        var selected=file()
        if !selected.waitForExistence(timeout:10){
            let search=app.buttons["Search"].firstMatch
            if search.exists && search.isHittable{
                search.tap();let field=app.searchFields.firstMatch
                if field.waitForExistence(timeout:5){field.tap();field.typeText(name)}
            }
            selected=file()
        }
        guard selected.waitForExistence(timeout:15),selected.isHittable else{
            proof("Android-project-files-missing",app:app)
            XCTFail("Independent system Files fixture not accessible; no import result")
            throw RoundTripFailure.unavailable
        }
        func pickerClosed(_ seconds:Double)->Bool{
            XCTWaiter.wait(for:[XCTNSPredicateExpectation(predicate:NSPredicate(format:"exists == false"),object:grid)],timeout:seconds) == .completed
        }
        selected.coordinate(withNormalizedOffset:CGVector(dx:0.30,dy:0.35)).tap()
        if !pickerClosed(8){
            let icons=app.buttons["DOC.itemCollectionMenuButton.Icons"].firstMatch
            if icons.exists && icons.isHittable{
                icons.tap()
                let list=app.buttons["List"].firstMatch
                if list.waitForExistence(timeout:4),list.isHittable{
                    list.tap();selected=file()
                    if selected.waitForExistence(timeout:8),selected.isHittable{
                        selected.coordinate(withNormalizedOffset:CGVector(dx:0.20,dy:0.4)).tap()
                    }
                }
            }
            if !pickerClosed(5){
                let choose=["Open","Choose","打开","选取"].map{app.buttons[$0]}.first{$0.exists && $0.isHittable && $0.isEnabled}
                choose?.tap()
            }
        }
        guard pickerClosed(15) else{
            proof("Android-project-files-not-dismissed",app:app)
            XCTFail("Actual Files picker did not complete selection")
            throw RoundTripFailure.unavailable
        }
    }

    private enum RoundTripFailure:Error{case unavailable}

    /// Scroll the actual inspector or sheet only; never move the photo
    /// viewport or use a hidden control as proof of a visible action.
    @MainActor private func reveal(_ app:XCUIApplication,_ target:XCUIElement,towardTop:Bool=false,inspector:Bool=false)->Bool{
        for _ in 0..<10{
            if target.exists && target.isHittable{return true}
            let containers=(app.scrollViews.allElementsBoundByIndex+app.collectionViews.allElementsBoundByIndex)
                .filter{$0.frame.height>100 && $0.frame.width>app.frame.width*0.30}
            guard let region=containers.max(by:{a,b in
                if inspector {
                    return app.frame.width>app.frame.height ? a.frame.midX<b.frame.midX:a.frame.midY<b.frame.midY
                }
                let aw=a.frame.width,bw=b.frame.width
                return abs(aw-bw)>40 ? aw<bw:a.frame.height<b.frame.height
            }) else{return false}
            let earlier=target.exists && target.frame != .zero ?
                target.frame.midY<region.frame.minY:towardTop
            let from=region.coordinate(withNormalizedOffset:CGVector(dx:0.95,dy:earlier ? 0.19:0.83))
            let to=region.coordinate(withNormalizedOffset:CGVector(dx:0.95,dy:earlier ? 0.83:0.19))
            from.press(forDuration:0.06,thenDragTo:to)
        }
        return target.exists && target.isHittable
    }

    @MainActor func testIPadActualAndroidFileEditSaveReopenAndPrepareDerivedShare()throws{
        continueAfterFailure=false // do not spend twenty minutes on dependent steps after a failed source/save proof
        guard UIDevice.current.userInterfaceIdiom == .pad else{XCTFail("Dedicated iPad destination required");return}
        let app=XCUIApplication()
        XCUIDevice.shared.orientation = .portrait
        app.launch()
        try selectActualAndroidFile(app)
        let receipt=app.staticTexts.containing(NSPredicate(format:"label CONTAINS %@ AND label CONTAINS %@","Argentroom_20240703_054843_456.dng","SHA-256 50bc64ee8cfb")).firstMatch
        XCTAssertTrue(receipt.waitForExistence(timeout:100),"Actual original source must be verified and decoded")
        proof("iPad-Android-file-imported",app:app)

        let edit=app.buttons["viewer-edit"]
        XCTAssertTrue(edit.waitForExistence(timeout:90));XCTAssertTrue(edit.isHittable&&edit.isEnabled);edit.tap()
        let panel=app.buttons["mobile-panel-1"]
        if panel.exists&&panel.isHittable {panel.tap()}
        let basic=app.buttons["mobile-develop-basic"].firstMatch
        if basic.exists&&basic.isHittable && !basic.isSelected{basic.tap()}
        let ev=app.sliders["底片曝光"].firstMatch
        XCTAssertTrue(reveal(app,ev,inspector:true),"A real editable exposure slider must be reachable")
        let initial=try XCTUnwrap(ev.value as? String)
        ev.adjust(toNormalizedSliderPosition:0.80)
        let adjusted=try XCTUnwrap(ev.value as? String)
        XCTAssertNotEqual(adjusted,initial,"Change exactly one creative film-exposure control")
        proof("iPad-Android-edited-film-EV",app:app)
        let histogram=app.descendants(matching:.any)["native-display-histogram"].firstMatch
        XCTAssertTrue(histogram.waitForExistence(timeout:100),"An actual source render must complete")

        let library=app.buttons["open-studio-projects"]
        XCTAssertTrue(library.waitForExistence(timeout:12));XCTAssertTrue(library.isHittable);library.tap()
        let save=app.buttons["save-studio-project"].firstMatch
        XCTAssertTrue(reveal(app,save));XCTAssertTrue(save.isHittable&&save.isEnabled);save.tap()
        // The actual SwiftUI Label exposes both an icon and a text node.
        // Assert the visible semantic text, not the decorative Image.
        let confirmation=app.staticTexts["studio-project-save-confirmed"].firstMatch
        XCTAssertTrue(confirmation.waitForExistence(timeout:60),"Saving must actually finish and show the confirmation")
        XCTAssertEqual(confirmation.label,"已保存当前配方 · 原片不变")
        proof("iPad-Android-project-saved",app:app)

        app.terminate();app.launch()
        XCTAssertTrue(library.waitForExistence(timeout:15));library.tap()
        let project=app.buttons.matching(NSPredicate(format:"identifier BEGINSWITH %@","studio-project.")).firstMatch
        XCTAssertTrue(reveal(app,project),"Saved project must be present after process restart")
        XCTAssertTrue(project.isHittable&&project.isEnabled);project.tap()
        XCTAssertTrue(receipt.waitForExistence(timeout:100),"Reopened same real original SHA")
        // Opening a saved native project goes directly to its darkroom,
        // not the initial import viewer. Prove a newly rendered result.
        XCTAssertTrue(histogram.waitForExistence(timeout:100),"Reopened real RAW must render again")
        if panel.exists&&panel.isHittable{panel.tap()}
        if basic.exists&&basic.isHittable && !basic.isSelected{basic.tap()}
        XCTAssertTrue(reveal(app,ev,inspector:true))
        XCTAssertEqual(adjusted,ev.value as? String,"The edited exposure, not the Android initial one, must reopen")
        proof("iPad-Android-project-reopened",app:app)

        // Let the current RAW reference finish before the real backflow
        // button is enabled. The actual product prepares a bounded,
        // hash-verified share file. A runner-side watcher preserves ONLY
        // that disposable fixture's completed share output for byte checks.
        XCTAssertTrue(library.waitForExistence(timeout:12));library.tap()
        let derived=app.buttons["export-derived-android-project"].firstMatch
        XCTAssertTrue(reveal(app,derived))
        let ready=XCTNSPredicateExpectation(predicate:NSPredicate(format:"enabled == true"),object:derived)
        XCTAssertEqual(XCTWaiter.wait(for:[ready],timeout:100),.completed)
        XCTAssertTrue(derived.isHittable);derived.tap()
        let exportedName=app.descendants(matching:.any).matching(NSPredicate(format:"label CONTAINS[c] %@","Argentroom_20240703_054843_456-derived")).firstMatch
        let saveToFiles=app.buttons["Save to Files"].firstMatch
        var visible=false
        for _ in 0..<15{
            if exportedName.waitForExistence(timeout:1) || saveToFiles.waitForExistence(timeout:1){visible=true;break}
        }
        XCTAssertTrue(visible,"Actual share UI must present the derived document, not an editor-only placeholder")
        proof("iPad-Android-derived-share",app:app)
        // This is an actual prepared share, not a claim that an arbitrary
        // external Files provider accepted a Save. The watcher copies the
        // real generated test-only document and verifies the complete bytes.
    }
}

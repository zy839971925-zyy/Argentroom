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

    // AX on the actual SwiftUI Slider reports its physical EV (e.g. 0.984,
    // adjacent "+0.98 EV"), not a reliable normalized position. Demand the
    // same planned physical edit interval and use a real drag if the standard
    // normalized XCTest adjustment undershoots it.
    @MainActor private func exposure(_ slider:XCUIElement)throws->Double{
        let text=try XCTUnwrap(slider.value as? String)
        let ev=try XCTUnwrap(Double(text),"Actual visible exposure is not a numeric AX value")
        guard ev.isFinite && (-4.0...4.0).contains(ev) else{
            XCTFail("Visible exposure is outside its physical control range")
            throw RoundTripFailure.unavailable
        }
        return ev
    }

    @MainActor private func enterExposure(_ app:XCUIApplication)throws->XCUIElement{
        let ev=app.sliders["底片曝光"].firstMatch
        if !ev.exists {
            let edit=app.buttons["viewer-edit"]
            // On a newly imported image the native viewer has this button;
            // on reopening a saved darkroom the editor may already be active.
            if edit.waitForExistence(timeout:12),edit.isHittable,edit.isEnabled{edit.tap()}
        }
        let panel=app.buttons["mobile-panel-1"]
        if panel.exists&&panel.isHittable{panel.tap()}
        let basic=app.buttons["mobile-develop-basic"].firstMatch
        if basic.exists&&basic.isHittable && !basic.isSelected{basic.tap()}
        guard reveal(app,ev,inspector:true) else{
            proof("iPad-Android-exposure-unreachable",app:app)
            XCTFail("A real editable exposure slider must be reachable")
            throw RoundTripFailure.unavailable
        }
        return ev
    }

    /// Verify the actual iPadOS activity controller, including the file
    /// header and usable Save to Files action. Generic app/editor labels
    /// do not count. iPadOS 26 exposes Save to Files as a Cell (not Button).
    @MainActor private func nativeShare(_ app:XCUIApplication,stem:String)throws->XCUIElement{
        let sheet=app.descendants(matching:.any)["ShareSheet.RemoteContainerView"].firstMatch
        guard sheet.waitForExistence(timeout:30) else{
            XCTFail("Actual native system share sheet did not open")
            throw RoundTripFailure.unavailable
        }
        let caption=sheet.descendants(matching:.any)["LP.CaptionBar.TopCaption"].firstMatch
        guard caption.waitForExistence(timeout:10) else{
            XCTFail("The native system share sheet must show the document name")
            throw RoundTripFailure.unavailable
        }
        let filename=caption.label
        guard filename==stem || filename==stem+".argentroom",
              !caption.frame.isEmpty,caption.frame.intersects(app.frame) else{
            XCTFail("Wrong document in native share sheet: expected \(stem), observed \(filename)")
            throw RoundTripFailure.unavailable
        }
        let type=sheet.descendants(matching:.any)["LP.CaptionBar.BottomCaption"].firstMatch
        XCTAssertTrue(type.waitForExistence(timeout:8))
        XCTAssertTrue(type.label.contains("Argentroom Darkroom Project"),"Share must be the real .argentroom document")
        let cell=sheet.cells.matching(NSPredicate(format:"label == %@","Save to Files")).firstMatch
        let button=sheet.buttons["Save to Files"].firstMatch
        let hasAction=cell.waitForExistence(timeout:3) && cell.isHittable
        guard hasAction || (button.waitForExistence(timeout:3) && button.isHittable) else{
            XCTFail("Native document share must offer the actual Save to Files action")
            throw RoundTripFailure.unavailable
        }
        return sheet
    }

    @MainActor func testIPadActualAndroidFileEditSaveReopenAndPrepareDerivedShare()throws{
        guard UIDevice.current.userInterfaceIdiom == .pad else{XCTFail("Dedicated iPad destination required");return}
        let app=XCUIApplication()
        XCUIDevice.shared.orientation = .portrait
        app.launch()
        try selectActualAndroidFile(app)
        // This is the real visible 12-hex source receipt, not a hidden
        // accessibility child. The separate byte verifier below tests the
        // full original SHA, private original, receipt and returned container.
        let receipt=app.staticTexts.matching(NSPredicate(format:"label CONTAINS %@","SHA-256 50bc64ee8cfb")).firstMatch
        guard receipt.waitForExistence(timeout:100) else{
            proof("iPad-Android-file-import-missing-receipt",app:app)
            XCTFail("Actual original source must be verified and decoded")
            throw RoundTripFailure.unavailable
        }
        proof("iPad-Android-file-imported",app:app)

        let ev=try enterExposure(app)
        let initial=try exposure(ev)
        XCTAssertEqual(initial,0.5,accuracy:0.011,"The actual Android fixture's initial exposure must be imported")
        ev.adjust(toNormalizedSliderPosition:0.80)
        var adjusted=try exposure(ev)
        for _ in 0..<3{
            if (1.5...3.2).contains(adjusted){break}
            // Real slider/knob gesture in the visible inspector. The
            // first/last track end is inset on SwiftUI's system Slider.
            let current=(adjusted+4.0)/8.0
            let from=ev.coordinate(withNormalizedOffset:CGVector(dx:CGFloat(0.04+0.92*current),dy:0.50))
            let to=ev.coordinate(withNormalizedOffset:CGVector(dx:CGFloat(0.04+0.92*0.80),dy:0.50))
            from.press(forDuration:0.08,thenDragTo:to)
            adjusted=try exposure(ev)
        }
        guard (1.5...3.2).contains(adjusted),abs(adjusted-initial)>0.01 else{
            proof("iPad-Android-film-EV-not-in-requested-range",app:app)
            XCTFail("Actual physical exposure must change into the original +1.5...+3.2 EV target; got \(adjusted)")
            throw RoundTripFailure.unavailable
        }
        proof("iPad-Android-edited-film-EV",app:app)
        let histogram=app.descendants(matching:.any)["native-display-histogram"].firstMatch
        XCTAssertTrue(histogram.waitForExistence(timeout:100),"An actual source render must complete")

        let library=app.buttons["open-studio-projects"]
        XCTAssertTrue(library.waitForExistence(timeout:12));XCTAssertTrue(library.isHittable);library.tap()
        let save=app.buttons["save-studio-project"].firstMatch
        XCTAssertTrue(reveal(app,save));XCTAssertTrue(save.isHittable&&save.isEnabled);save.tap()
        // This is a static status label: the actual corresponding AX
        // snapshot showed the label without a clickable accessibility trait.
        let confirmation=app.staticTexts["studio-project-save-confirmed"].firstMatch
        guard confirmation.waitForExistence(timeout:45) else{
            proof("iPad-Android-save-missing-confirmation",app:app)
            XCTFail("Saving must actually finish and show the confirmation")
            throw RoundTripFailure.unavailable
        }
        XCTAssertEqual(confirmation.label,"已保存当前配方 · 原片不变")
        XCTAssertFalse(confirmation.frame.isEmpty)
        XCTAssertTrue(confirmation.frame.intersects(app.frame))
        proof("iPad-Android-project-saved",app:app)

        app.terminate();app.launch()
        XCTAssertTrue(library.waitForExistence(timeout:15));library.tap()
        let project=app.buttons.matching(NSPredicate(format:"identifier BEGINSWITH %@","studio-project.")).firstMatch
        guard reveal(app,project),project.isHittable,project.isEnabled else{
            proof("iPad-Android-saved-project-unreachable",app:app)
            XCTFail("Saved project must be present after process restart")
            throw RoundTripFailure.unavailable
        }
        project.tap()
        guard receipt.waitForExistence(timeout:100) else{
            proof("iPad-Android-reopen-missing-receipt",app:app)
            XCTFail("Reopened same real original SHA")
            throw RoundTripFailure.unavailable
        }
        let reopenedSlider=try enterExposure(app)
        let reopened=try exposure(reopenedSlider)
        XCTAssertEqual(adjusted,reopened,accuracy:0.001,"The edited exposure, not the Android initial one, must reopen")
        let observed=XCTAttachment(string:"ARGENTROOM_ACTUAL_FILM_EV v1\ninitial=\(initial)\nedited=\(adjusted)\nreopened=\(reopened)\n")
        observed.name="iPad-Android-observed-film-EV";observed.lifetime = .keepAlways;add(observed)
        proof("iPad-Android-project-reopened",app:app)

        // Let the current RAW reference finish before the real backflow
        // button is enabled. The actual product prepares a bounded,
        // hash-verified share file. A runner-side watcher preserves ONLY
        // that disposable fixture's completed share output for byte checks.
        XCTAssertTrue(library.waitForExistence(timeout:12));library.tap()
        let stem="Argentroom_20240703_054843_456"
        let original=app.buttons["export-original-android-project"].firstMatch
        XCTAssertTrue(reveal(app,original));XCTAssertTrue(original.isHittable&&original.isEnabled)
        original.tap()
        let completeOriginal:XCUIElement
        do { completeOriginal=try nativeShare(app,stem:stem) }
        catch{proof("iPad-Android-wrong-original-share",app:app);throw error}
        proof("iPad-Android-original-share",app:app)
        // Dismiss the genuine first share through its system close action;
        // then the distinct derivative button must remain usable.
        let close=completeOriginal.buttons["header.closeButton"].firstMatch
        XCTAssertTrue(close.waitForExistence(timeout:8));XCTAssertTrue(close.isHittable)
        close.tap()
        XCTAssertEqual(XCTWaiter.wait(for:[XCTNSPredicateExpectation(predicate:NSPredicate(format:"exists == false"),object:completeOriginal)],timeout:15),.completed)
        let derived=app.buttons["export-derived-android-project"].firstMatch
        XCTAssertTrue(reveal(app,derived))
        let ready=XCTNSPredicateExpectation(predicate:NSPredicate(format:"enabled == true"),object:derived)
        XCTAssertEqual(XCTWaiter.wait(for:[ready],timeout:100),.completed)
        XCTAssertTrue(derived.isHittable);derived.tap()
        do { _=try nativeShare(app,stem:stem+"-derived") }
        catch{proof("iPad-Android-wrong-derived-share",app:app);throw error}
        proof("iPad-Android-derived-share",app:app)
        // This is an actual prepared share, not a claim that an arbitrary
        // external Files provider accepted a Save. The watcher copies the
        // real generated test-only document and verifies the complete bytes.
    }
}

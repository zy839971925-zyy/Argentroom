import XCTest
import UIKit
final class StudioAdaptiveTests:XCTestCase {
    // Apple's simulator still executes legacy-resolution apps successfully;
    // assert the application's actual screenshot covers the modern screen.
    @MainActor private func assertModernViewport(_ app:XCUIApplication,file:StaticString=#filePath,line:UInt=#line){
        let view=app.screenshot().image.size
        let screen=XCUIScreen.main.screenshot().image.size
        XCTAssertGreaterThan(min(view.width,view.height)/min(screen.width,screen.height),0.91,
                             "App is letterboxed in the short dimension",file:file,line:line)
        XCTAssertGreaterThan(max(view.width,view.height)/max(screen.width,screen.height),0.91,
                             "App is letterboxed in the long dimension",file:file,line:line)
    }

    /// The screen centre is the real photo viewport, not the inspector.
    /// Drag within the exposed inspector margin, with no hidden debug route.
    @MainActor private func revealInspector(_ app:XCUIApplication,_ element:XCUIElement,
                                            towardTop:Bool=false,tries:Int=8)->Bool{
        for _ in 0..<tries{
            if element.exists&&element.isHittable{return true}
            let landscape=app.frame.width>app.frame.height
            let panes=app.scrollViews.allElementsBoundByIndex.filter{
                $0.frame.height>65 && $0.frame.width>app.frame.width*0.34
            }
            guard let pane=panes.max(by:{a,b in landscape ? a.frame.midX<b.frame.midX:a.frame.midY<b.frame.midY}) else{return false}
            let target=element.exists ? element.frame:CGRect.zero
            let towardEarlier=target != .zero ? target.midY<pane.frame.minY:towardTop
            let from=pane.coordinate(withNormalizedOffset:CGVector(dx:0.97,dy:towardEarlier ? 0.19:0.83))
            let to=pane.coordinate(withNormalizedOffset:CGVector(dx:0.97,dy:towardEarlier ? 0.83:0.19))
            from.press(forDuration:0.04,thenDragTo:to)
        }
        return element.exists&&element.isHittable
    }
    @MainActor private func selectDevelopGroup(_ app:XCUIApplication,_ group:String,
                                                file:StaticString=#filePath,line:UInt=#line){
        let control=app.buttons["mobile-develop-"+group].firstMatch
        XCTAssertTrue(control.waitForExistence(timeout:10),file:file,line:line)
        if !control.isHittable{
            let bars=app.scrollViews.allElementsBoundByIndex.filter{$0.frame.height<90&&$0.frame.width>140}
            if let bar=bars.first{for _ in 0..<3 where !control.isHittable{bar.swipeLeft()}}
        }
        XCTAssertTrue(control.isHittable,file:file,line:line);control.tap()
        XCTAssertTrue(control.isSelected,file:file,line:line)
    }
    @MainActor func testIPhoneRealContactSheetAppliesOnlyConfirmedStock()throws{
        guard UIDevice.current.userInterfaceIdiom == .phone else{throw XCTSkip("iPhone contact sheet test")}
        let app=XCUIApplication();XCUIDevice.shared.orientation = .portrait;app.launch()
        let sample=app.buttons["打开色彩测试图"]
        XCTAssertTrue(sample.waitForExistence(timeout:12));sample.tap()
        let open=app.buttons["open-contact-sheet"]
        XCTAssertTrue(open.waitForExistence(timeout:10));open.tap()
        let current=app.staticTexts["contact-original-film"]
        XCTAssertTrue(current.waitForExistence(timeout:10));XCTAssertTrue(current.label.contains("Velvia 100"))
        let portra=app.buttons["contact-stock.kodak_portra_400"]
        XCTAssertTrue(portra.waitForExistence(timeout:15))
        let ready=NSPredicate(format:"enabled == true")
        expectation(for:ready,evaluatedWith:portra);waitForExpectations(timeout:70)
        XCTAssertTrue(portra.isHittable,"A real developed proof must be reachable")
        portra.tap();XCTAssertTrue(portra.isSelected);XCTAssertTrue(current.label.contains("Velvia 100"))
        let proof=XCTAttachment(screenshot:XCUIScreen.main.screenshot());proof.name="iPhone-native-real-contact-sheet";proof.lifetime = .keepAlways;add(proof)
        let apply=app.buttons["apply-contact-stock"]
        XCTAssertTrue(apply.waitForExistence(timeout:8));XCTAssertTrue(apply.isEnabled);apply.tap()
        let search=app.textFields["film-search"]
        XCTAssertTrue(search.waitForExistence(timeout:12));search.tap();search.typeText("Portra 400")
        let chosen=app.buttons["film.kodak_portra_400"].firstMatch
        XCTAssertTrue(chosen.waitForExistence(timeout:12));XCTAssertTrue(chosen.isSelected)
    }
    @MainActor func testIPhoneReopenLegacyCameraOriginal()throws{
        guard UIDevice.current.userInterfaceIdiom == .phone else{throw XCTSkip("iPhone camera archive test")}
        let app=XCUIApplication();XCUIDevice.shared.orientation = .portrait;app.launch()
        let library=app.buttons["open-studio-projects"]
        XCTAssertTrue(library.waitForExistence(timeout:12));library.tap()
        // Seeded by simctl into the real isolated Files-visible Documents,
        // not a hidden app launch argument or pretend RAW fixture route.
        let original=app.buttons["camera-original.3F17A397-BA3F-42E8-8A25-63030FA40002"]
        let archiveTab=app.buttons.matching(NSPredicate(format:"label == %@ OR label BEGINSWITH %@","相机原片","原片 ")).firstMatch
        if archiveTab.waitForExistence(timeout:8),archiveTab.isHittable,!archiveTab.isSelected{archiveTab.tap()}
        let list=app.collectionViews.firstMatch
        for _ in 0..<5 where !original.exists || !original.isHittable {
            if list.exists{list.swipeUp()}else{app.swipeUp()}
        }
        XCTAssertTrue(original.waitForExistence(timeout:20));XCTAssertTrue(original.isHittable)
        XCTAssertTrue(original.label.contains("旧原片"),"An old capture must not claim a verified first-seal receipt")
        let archive=XCTAttachment(screenshot:XCUIScreen.main.screenshot());archive.name="iPhone-native-camera-archive";archive.lifetime = .keepAlways;add(archive)
        original.tap()
        let evidence=app.staticTexts.containing(NSPredicate(format:"label CONTAINS %@","SHA-256 50bc64ee8cfb")).firstMatch
        XCTAssertTrue(evidence.waitForExistence(timeout:90))
        // The actual iPhone histogram lives in the develop panel, not the
        // film shelf. Keep the real-render assertion and open its real panel.
        let panel=app.buttons["mobile-panel-1"]
        XCTAssertTrue(panel.waitForExistence(timeout:10));panel.tap();XCTAssertTrue(panel.isSelected)
        let histogram=app.descendants(matching:.any)["native-display-histogram"].firstMatch
        XCTAssertTrue(histogram.waitForExistence(timeout:60))
        let preview=XCTAttachment(screenshot:XCUIScreen.main.screenshot());preview.name="iPhone-real-archived-camera-RAW";preview.lifetime = .keepAlways;add(preview)
    }
    @MainActor func testIPhoneStockNotesDoNotSelectStock()throws{
        guard UIDevice.current.userInterfaceIdiom == .phone else {throw XCTSkip("Phone stock notes test")}
        let app=XCUIApplication();XCUIDevice.shared.orientation = .portrait;app.launch()
        let sample=app.buttons["打开色彩测试图"]
        XCTAssertTrue(sample.waitForExistence(timeout:10));sample.tap()
        let search=app.textFields["film-search"].firstMatch
        XCTAssertTrue(search.waitForExistence(timeout:10));search.tap();search.typeText("Portra 400")
        let selected=app.buttons["film.kodak_portra_400"].firstMatch
        XCTAssertTrue(selected.waitForExistence(timeout:8));XCTAssertFalse(selected.isSelected)
        let info=app.buttons["film.note.kodak_portra_400"].firstMatch
        XCTAssertTrue(info.waitForExistence(timeout:8))
        expectation(for:NSPredicate(format:"hittable == true"),evaluatedWith:info);waitForExpectations(timeout:8)
        info.tap()
        let note=app.staticTexts["stock-note-description"]
        XCTAssertTrue(note.waitForExistence(timeout:8))
        XCTAssertFalse(note.label.isEmpty)
        let image=XCTAttachment(screenshot:XCUIScreen.main.screenshot());image.name="iPhone-sourced-film-field-note";image.lifetime = .keepAlways;add(image)
        app.buttons["stock-note-close"].tap()
        XCTAssertTrue(selected.waitForExistence(timeout:8));XCTAssertFalse(selected.isSelected)
    }
    @MainActor func testIPhoneDockRetainsSelectedStock() throws{
        guard UIDevice.current.userInterfaceIdiom == .phone else {throw XCTSkip("Phone dock test")}
        let app=XCUIApplication()
        XCUIDevice.shared.orientation = .portrait
        app.launch()
        let sample=app.buttons["打开色彩测试图"]
        XCTAssertTrue(sample.waitForExistence(timeout:10));assertModernViewport(app);sample.tap()
        let search=app.textFields["film-search"].firstMatch
        XCTAssertTrue(search.waitForExistence(timeout:10));search.tap();search.typeText("Portra 400")
        let selected=app.buttons["film.kodak_portra_400"].firstMatch
        XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout:10),"The actual system keyboard remains open")
        XCTAssertTrue(selected.waitForExistence(timeout:8))
        let resultList=app.descendants(matching:.any)["wide-film-search-results"].firstMatch
        XCTAssertTrue(resultList.waitForExistence(timeout:10),"Focused wide search uses the real vertical result list")
        let began=Date()
        let hittable=NSPredicate(format:"hittable == true")
        expectation(for:hittable,evaluatedWith:selected)
        // The previous hosted AX query itself took 7.26s, even though the
        // recording showed the full result above the keyboard. Allow an
        // actual simulator lookup, not a hidden coordinate or closing it.
        waitForExpectations(timeout:20)
        XCTAssertTrue(selected.isHittable,"Film search results must remain reachable with the keyboard open")
        XCTAssertTrue(app.keyboards.firstMatch.exists)
        XCTAssertLessThan(selected.frame.maxY,app.keyboards.firstMatch.frame.minY,"Real result is above the visible keyboard")
        let searchProof=XCTAttachment(screenshot:XCUIScreen.main.screenshot())
        searchProof.name="iPad-keyboard-open-search-results";searchProof.lifetime = .keepAlways;add(searchProof)
        print("actual iPad focus/hittable query seconds",Date().timeIntervalSince(began))
        selected.tap()
        XCTAssertTrue(selected.isSelected)
        app.buttons["mobile-panel-1"].tap()
        XCTAssertTrue(app.buttons["mobile-panel-1"].isSelected)
        app.buttons["mobile-panel-2"].tap()
        XCTAssertTrue(app.buttons["mobile-panel-2"].isSelected)
        app.buttons["mobile-panel-0"].tap()
        XCTAssertTrue(selected.waitForExistence(timeout:8));XCTAssertTrue(selected.isSelected)
        let screenshot=XCTAttachment(screenshot:XCUIScreen.main.screenshot());screenshot.name="iPhone-darkroom-native-dock";screenshot.lifetime = .keepAlways;add(screenshot)
    }
    @MainActor func testIPhonePrintHighlightExpansionControlsActualPaperRoute()throws{
        guard UIDevice.current.userInterfaceIdiom == .phone else{throw XCTSkip("iPhone paper control test")}
        let app=XCUIApplication();XCUIDevice.shared.orientation = .portrait;app.launch()
        let sample=app.buttons["打开色彩测试图"];XCTAssertTrue(sample.waitForExistence(timeout:12));sample.tap()
        let search=app.textFields["film-search"].firstMatch
        func choose(_ query:String,_ id:String)throws{
            XCTAssertTrue(search.waitForExistence(timeout:10))
            let clear=app.buttons["清空胶片搜索"]
            if clear.exists&&clear.isHittable{clear.tap()}
            search.tap()
            if let previous=search.value as? String,previous != "搜索胶片 / ISO",!previous.isEmpty{
                search.typeText(String(repeating:XCUIKeyboardKey.delete.rawValue,count:previous.count))
            }
            search.typeText(query)
            let card=app.buttons["film."+id].firstMatch
            XCTAssertTrue(card.waitForExistence(timeout:12))
            expectation(for:NSPredicate(format:"hittable == true"),evaluatedWith:card);waitForExpectations(timeout:10)
            card.tap();XCTAssertTrue(card.isSelected)
        }
        try choose("Portra 400","kodak_portra_400")
        let panel=app.buttons["mobile-panel-1"]
        XCTAssertTrue(panel.waitForExistence(timeout:10));panel.tap();selectDevelopGroup(app,"process")
        let toggle=app.switches["print-highlight-expansion"].firstMatch
        XCTAssertTrue(revealInspector(app,toggle))
        XCTAssertTrue(toggle.waitForExistence(timeout:10));XCTAssertTrue(toggle.isHittable&&toggle.isEnabled)
        XCTAssertEqual(toggle.value as? String,"0")
        toggle.tap();XCTAssertEqual(toggle.value as? String,"1")
        let proof=XCTAttachment(screenshot:XCUIScreen.main.screenshot())
        proof.name="iPhone-real-paper-highlight-expansion";proof.lifetime = .keepAlways;add(proof)
        app.buttons["mobile-panel-0"].tap()
        try choose("Tri-X 400","kodak_tri_x_400")
        panel.tap();selectDevelopGroup(app,"process")
        XCTAssertTrue(revealInspector(app,toggle))
        XCTAssertTrue(toggle.waitForExistence(timeout:10))
        XCTAssertFalse(toggle.isEnabled,"A silver print has no active colour expansion curve")
        XCTAssertEqual(toggle.value as? String,"0")
    }
    @MainActor func testIPhoneNativeOutputProcessesHaveDistinctControls()throws{
        guard UIDevice.current.userInterfaceIdiom == .phone else{throw XCTSkip("iPhone output routes")}
        let app=XCUIApplication();XCUIDevice.shared.orientation = .portrait;app.launch()
        let sample=app.buttons["打开色彩测试图"];XCTAssertTrue(sample.waitForExistence(timeout:12));sample.tap()
        let search=app.textFields["film-search"].firstMatch
        XCTAssertTrue(search.waitForExistence(timeout:10));search.tap();search.typeText("Portra 400")
        let card=app.buttons["film.kodak_portra_400"].firstMatch
        XCTAssertTrue(card.waitForExistence(timeout:12));card.tap()
        let panel=app.buttons["mobile-panel-1"];XCTAssertTrue(panel.waitForExistence(timeout:10));panel.tap();selectDevelopGroup(app,"process")
        let selector=app.buttons["native-output-route"].firstMatch
        XCTAssertTrue(revealInspector(app,selector))
        XCTAssertTrue(selector.waitForExistence(timeout:10));selector.tap()
        let di=app.buttons["数字中间片 · DI"].firstMatch
        XCTAssertTrue(di.waitForExistence(timeout:8));di.tap()
        let blue=app.switches["native-di-blue"].firstMatch
        XCTAssertTrue(blue.waitForExistence(timeout:10))
        XCTAssertTrue(revealInspector(app,blue))
        XCTAssertTrue(blue.isHittable&&blue.isEnabled);blue.tap()
        XCTAssertEqual(blue.value as? String,"1")
        let proof=XCTAttachment(screenshot:XCUIScreen.main.screenshot())
        proof.name="iPhone-real-DI-workspace";proof.lifetime = .keepAlways;add(proof)
        XCTAssertTrue(revealInspector(app,selector,towardTop:true))
        XCTAssertTrue(selector.isHittable);selector.tap()
        let direct=app.buttons["直接扫描"].firstMatch
        XCTAssertTrue(direct.waitForExistence(timeout:8));direct.tap()
        XCTAssertFalse(blue.exists)
        XCTAssertFalse(app.switches["print-highlight-expansion"].exists)
    }
    @MainActor func testIPhoneCreativeColorPanelKeepsIndependentNeutralReset()throws{
        guard UIDevice.current.userInterfaceIdiom == .phone else{throw XCTSkip("iPhone creative grade")}
        let app=XCUIApplication();XCUIDevice.shared.orientation = .portrait;app.launch()
        let sample=app.buttons["打开色彩测试图"];XCTAssertTrue(sample.waitForExistence(timeout:12));sample.tap()
        let panel=app.buttons["mobile-panel-1"];XCTAssertTrue(panel.waitForExistence(timeout:10));panel.tap();selectDevelopGroup(app,"color")
        let label=app.buttons["native-creative-grade"].firstMatch
        XCTAssertTrue(revealInspector(app,label))
        XCTAssertTrue(label.waitForExistence(timeout:10));XCTAssertTrue(label.isHittable);label.tap()
        let saturation=app.sliders["饱和度"].firstMatch
        XCTAssertTrue(revealInspector(app,saturation))
        XCTAssertTrue(saturation.waitForExistence(timeout:8));saturation.adjust(toNormalizedSliderPosition:0.78)
        XCTAssertTrue((label.value as? String)?.contains("已调整")==true)
        let reset=app.buttons["reset-native-creative-grade"].firstMatch
        XCTAssertTrue(revealInspector(app,reset))
        XCTAssertTrue(reset.waitForExistence(timeout:8));XCTAssertTrue(reset.isHittable)
        let proof=XCTAttachment(screenshot:XCUIScreen.main.screenshot());proof.name="iPhone-native-creative-color";proof.lifetime = .keepAlways;add(proof)
        reset.tap()
        XCTAssertTrue(revealInspector(app,label,towardTop:true))
        XCTAssertTrue((label.value as? String)?.contains("中性")==true)
    }
    @MainActor func testIPhoneNativeRotationControlRetainsCrop()throws{
        guard UIDevice.current.userInterfaceIdiom == .phone else{throw XCTSkip("iPhone composition controls")}
        let app=XCUIApplication();XCUIDevice.shared.orientation = .portrait;app.launch()
        let sample=app.buttons["打开色彩测试图"];XCTAssertTrue(sample.waitForExistence(timeout:12));sample.tap()
        let panel=app.buttons["mobile-panel-1"];XCTAssertTrue(panel.waitForExistence(timeout:10));panel.tap();selectDevelopGroup(app,"composition")
        let turn=app.buttons["native-rotate-clockwise"].firstMatch
        XCTAssertTrue(revealInspector(app,turn))
        XCTAssertTrue(turn.waitForExistence(timeout:10));XCTAssertTrue(turn.isHittable)
        let crop=app.switches["native-crop-toggle"].firstMatch
        XCTAssertTrue(revealInspector(app,crop))
        XCTAssertTrue(crop.waitForExistence(timeout:8));XCTAssertTrue(crop.isEnabled)
        if (crop.value as? String)=="0"{crop.tap()}
        XCTAssertTrue(revealInspector(app,turn,towardTop:true))
        XCTAssertTrue(turn.isHittable);turn.tap()
        let angle=app.staticTexts["native-rotation-value"].firstMatch
        let first=NSPredicate(format:"label == %@", "90°")
        expectation(for:first,evaluatedWith:angle);waitForExpectations(timeout:10)
        XCTAssertEqual(crop.value as? String,"1")
        let proof=XCTAttachment(screenshot:XCUIScreen.main.screenshot())
        proof.name="iPhone-native-orthogonal-crop";proof.lifetime = .keepAlways;add(proof)
        turn.tap()
        let second=NSPredicate(format:"label == %@", "180°")
        expectation(for:second,evaluatedWith:angle);waitForExpectations(timeout:10)
        XCTAssertEqual(crop.value as? String,"1")
    }
    @MainActor func testIPhoneCreativeWhiteBalanceDormantOnLegacySDRSample()throws{
        guard UIDevice.current.userInterfaceIdiom == .phone else{throw XCTSkip("iPhone creative WB")}
        let app=XCUIApplication();XCUIDevice.shared.orientation = .portrait;app.launch()
        let sample=app.buttons["打开色彩测试图"];XCTAssertTrue(sample.waitForExistence(timeout:12));sample.tap()
        let panel=app.buttons["mobile-panel-1"];XCTAssertTrue(panel.waitForExistence(timeout:10));panel.tap();selectDevelopGroup(app,"color")
        let label=app.buttons["native-creative-wb"].firstMatch
        XCTAssertTrue(revealInspector(app,label))
        XCTAssertTrue(label.waitForExistence(timeout:10));XCTAssertTrue(label.isHittable);label.tap()
        let reset=app.buttons["reset-native-creative-wb"].firstMatch
        XCTAssertTrue(revealInspector(app,reset))
        XCTAssertTrue(reset.waitForExistence(timeout:10));XCTAssertFalse(reset.isEnabled)
        XCTAssertTrue((label.value as? String)?.contains("休眠")==true)
        XCTAssertTrue(app.staticTexts.containing(NSPredicate(format:"label CONTAINS %@","当前旧 SDR 路径不支持")).firstMatch.exists)
        let proof=XCTAttachment(screenshot:XCUIScreen.main.screenshot());proof.name="iPhone-creative-WB-dormant-legacy";proof.lifetime = .keepAlways;add(proof)
    }
    @MainActor func testIPhonePersonalLookPersistsAcrossLaunch() throws{
        guard UIDevice.current.userInterfaceIdiom == .phone else {throw XCTSkip("Phone looks test")}
        let app=XCUIApplication();XCUIDevice.shared.orientation = .portrait;app.launch()
        let sample=app.buttons["打开色彩测试图"]
        XCTAssertTrue(sample.waitForExistence(timeout:10));sample.tap()
        let search=app.textFields["film-search"].firstMatch
        XCTAssertTrue(search.waitForExistence(timeout:10));search.tap();search.typeText("Portra 400")
        let portra=app.buttons["film.kodak_portra_400"].firstMatch
        XCTAssertTrue(portra.waitForExistence(timeout:8))
        expectation(for:NSPredicate(format:"hittable == true"),evaluatedWith:portra)
        waitForExpectations(timeout:8);portra.tap();XCTAssertTrue(portra.isSelected)
        let open=app.buttons["open-personal-looks"]
        XCTAssertTrue(open.waitForExistence(timeout:8));open.tap()
        let name="Trail "+String(UUID().uuidString.prefix(8))
        let field=app.textFields["new-look-name"]
        XCTAssertTrue(field.waitForExistence(timeout:8));field.tap();field.typeText(name)
        let save=app.buttons["save-personal-look"]
        if save.isHittable {save.tap()}else{field.typeText("\n")}
        let saved=app.buttons.matching(NSPredicate(format:"identifier BEGINSWITH %@ AND label CONTAINS %@","personal-look.",name)).firstMatch
        XCTAssertTrue(saved.waitForExistence(timeout:10),"New named recipe must be visible in the real list")
        let lookSheet=XCTAttachment(screenshot:XCUIScreen.main.screenshot());lookSheet.name="iPhone-personal-looks-native";lookSheet.lifetime = .keepAlways;add(lookSheet)
        app.terminate();app.launch()
        XCTAssertTrue(sample.waitForExistence(timeout:10));sample.tap()
        XCTAssertTrue(open.waitForExistence(timeout:8));open.tap()
        XCTAssertTrue(saved.waitForExistence(timeout:10));saved.tap()
        XCTAssertTrue(search.waitForExistence(timeout:8));search.tap();search.typeText("Portra 400")
        XCTAssertTrue(portra.waitForExistence(timeout:8));XCTAssertTrue(portra.isSelected,"Applying saved look must restore the actual film selection")
        portra.tap() // dismiss the keyboard, keeping the applied stock
        let menu=app.buttons["comparison-menu"]
        XCTAssertTrue(menu.waitForExistence(timeout:8));menu.tap()
        let split=app.buttons["分割对照"].firstMatch
        XCTAssertTrue(split.waitForExistence(timeout:8))
        expectation(for:NSPredicate(format:"enabled == true"),evaluatedWith:split)
        waitForExpectations(timeout:30);split.tap()
        let slider=app.sliders["comparison-wipe-slider"]
        XCTAssertTrue(slider.waitForExistence(timeout:8));slider.adjust(toNormalizedSliderPosition:0.7)
        let wipe=XCTAttachment(screenshot:XCUIScreen.main.screenshot());wipe.name="iPhone-native-photographic-comparison";wipe.lifetime = .keepAlways;add(wipe)
    }
    @MainActor func testIPadContactSheetRetainsProofSelectionAcrossRotation()throws{
        guard UIDevice.current.userInterfaceIdiom == .pad else{throw XCTSkip("iPad contact layout test")}
        let app=XCUIApplication();XCUIDevice.shared.orientation = .landscapeLeft;app.launch()
        let sample=app.buttons["打开色彩测试图"]
        XCTAssertTrue(sample.waitForExistence(timeout:15));sample.tap()
        let show=app.buttons["open-contact-sheet"]
        XCTAssertTrue(show.waitForExistence(timeout:10));XCTAssertTrue(show.isHittable);show.tap()
        let current=app.staticTexts["contact-original-film"],portra=app.buttons["contact-stock.kodak_portra_400"]
        XCTAssertTrue(current.waitForExistence(timeout:12));XCTAssertTrue(current.label.contains("Velvia 100"))
        XCTAssertTrue(portra.waitForExistence(timeout:15))
        expectation(for:NSPredicate(format:"enabled == true"),evaluatedWith:portra);waitForExpectations(timeout:70)
        portra.tap();XCTAssertTrue(portra.isSelected);XCTAssertTrue(current.label.contains("Velvia 100"))
        let landscape=XCTAttachment(screenshot:XCUIScreen.main.screenshot());landscape.name="iPad-native-real-contact-sheet-landscape";landscape.lifetime = .keepAlways;add(landscape)
        XCUIDevice.shared.orientation = .portrait
        XCTAssertTrue(portra.waitForExistence(timeout:12));XCTAssertTrue(portra.isSelected);XCTAssertTrue(current.label.contains("Velvia 100"))
        let apply=app.buttons["apply-contact-stock"];XCTAssertTrue(apply.waitForExistence(timeout:8));XCTAssertTrue(apply.isEnabled)
        let portrait=XCTAttachment(screenshot:XCUIScreen.main.screenshot());portrait.name="iPad-native-real-contact-sheet-portrait";portrait.lifetime = .keepAlways;add(portrait)
        app.buttons["close-contact-sheet"].tap()
        if !app.textFields["film-search"].firstMatch.exists {app.buttons["open-material-chooser"].tap()}
        let search=app.textFields["film-search"]
        XCTAssertTrue(search.waitForExistence(timeout:12));search.tap();search.typeText("Velvia 100")
        let original=app.buttons["film.fujifilm_velvia_100"].firstMatch
        XCTAssertTrue(original.waitForExistence(timeout:12));XCTAssertTrue(original.isSelected,"Closing without confirmation must not alter the current film")
    }
    @MainActor func testIPadActualRAWContactLoupePreservesWipeAndRecipe()throws{
        guard UIDevice.current.userInterfaceIdiom == .pad else{throw XCTSkip("iPad RAW contact workspace")}
        let app=XCUIApplication();XCUIDevice.shared.orientation = .landscapeLeft;app.launch()
        let library=app.buttons["open-studio-projects"]
        XCTAssertTrue(library.waitForExistence(timeout:12));library.tap()
        let archiveTab=app.buttons.matching(NSPredicate(format:"label == %@ OR label BEGINSWITH %@","相机原片","原片 ")).firstMatch
        if archiveTab.waitForExistence(timeout:8),archiveTab.isHittable,!archiveTab.isSelected{archiveTab.tap()}
        let original=app.buttons["camera-original.3F17A397-BA3F-42E8-8A25-63030FA40002"]
        XCTAssertTrue(original.waitForExistence(timeout:20));XCTAssertTrue(original.isHittable);original.tap()
        let verified=app.staticTexts.containing(NSPredicate(format:"label CONTAINS %@","SHA-256 50bc64ee8cfb")).firstMatch
        XCTAssertTrue(verified.waitForExistence(timeout:90))
        let show=app.buttons["open-contact-sheet"]
        XCTAssertTrue(show.waitForExistence(timeout:12));XCTAssertTrue(show.isHittable);show.tap()
        let current=app.staticTexts["contact-original-film"]
        XCTAssertTrue(current.waitForExistence(timeout:12));XCTAssertTrue(current.label.contains("Velvia 100"))
        let portra=app.buttons["contact-stock.kodak_portra_400"]
        XCTAssertTrue(portra.waitForExistence(timeout:15))
        expectation(for:NSPredicate(format:"enabled == true"),evaluatedWith:portra);waitForExpectations(timeout:90)
        XCTAssertTrue(portra.isHittable,"The larger film card remains reachable in landscape")
        portra.tap();XCTAssertTrue(portra.isSelected)
        let slider=app.sliders["contact-proof-wipe"]
        XCTAssertTrue(slider.waitForExistence(timeout:12));XCTAssertTrue(slider.isHittable)
        slider.adjust(toNormalizedSliderPosition:0.65)
        let retained=slider.value as? String
        XCTAssertNotNil(retained)
        let largeProof=app.images.matching(NSPredicate(format:"label == %@","左侧当前胶片，右侧待应用试片")).firstMatch
        XCTAssertTrue(largeProof.waitForExistence(timeout:10))
        XCTAssertGreaterThan(largeProof.frame.width,240,"The comparison actually occupies a large native photo viewport")
        XCTAssertTrue(current.label.contains("Velvia 100"),"Inspection must not apply a film")
        let wide=XCTAttachment(screenshot:XCUIScreen.main.screenshot());wide.name="iPad-actual-RAW-contact-loupe-landscape";wide.lifetime = .keepAlways;add(wide)
        let toggle=app.buttons["contact-compare-toggle"]
        XCTAssertTrue(toggle.isHittable);toggle.tap()
        expectation(for:NSPredicate(format:"exists == false"),evaluatedWith:slider);waitForExpectations(timeout:8)
        toggle.tap();XCTAssertTrue(slider.waitForExistence(timeout:8));XCTAssertEqual(slider.value as? String,retained)
        XCUIDevice.shared.orientation = .portrait
        XCTAssertTrue(slider.waitForExistence(timeout:12));XCTAssertEqual(slider.value as? String,retained)
        XCTAssertTrue(portra.waitForExistence(timeout:12));XCTAssertTrue(portra.isSelected)
        XCTAssertTrue(current.label.contains("Velvia 100"))
        let vertical=XCTAttachment(screenshot:XCUIScreen.main.screenshot());vertical.name="iPad-actual-RAW-contact-loupe-portrait";vertical.lifetime = .keepAlways;add(vertical)
        app.buttons["close-contact-sheet"].tap()
        if !app.textFields["film-search"].firstMatch.exists {app.buttons["open-material-chooser"].tap()}
        let search=app.textFields["film-search"]
        XCTAssertTrue(search.waitForExistence(timeout:12));search.tap();search.typeText("Velvia 100")
        let selected=app.buttons["film.fujifilm_velvia_100"].firstMatch
        XCTAssertTrue(selected.waitForExistence(timeout:12));XCTAssertTrue(selected.isSelected)
    }
    @MainActor func testIPadPortraitLandscapeRetainsSelectedStock() throws{
        guard UIDevice.current.userInterfaceIdiom == .pad else {throw XCTSkip("iPad adaptive test")}
        let app=XCUIApplication()
        XCUIDevice.shared.orientation = .portrait
        app.launch()
        let sample=app.buttons["打开色彩测试图"]
        XCTAssertTrue(sample.waitForExistence(timeout:10));assertModernViewport(app);sample.tap()
        if !app.textFields["film-search"].firstMatch.exists {app.buttons["open-material-chooser"].tap()}
        let search=app.textFields["film-search"].firstMatch
        XCTAssertTrue(search.waitForExistence(timeout:10));XCTAssertEqual(app.textFields.matching(identifier:"film-search").count,1,
            "Only the active material picker may expose search to accessibility")
        XCTAssertTrue(search.isHittable,"The real material search field must be hittable");search.tap();search.typeText("Portra 400")
        let selected=app.buttons["film.kodak_portra_400"].firstMatch
        XCTAssertTrue(selected.waitForExistence(timeout:8))
        let hittable=NSPredicate(format:"hittable == true")
        expectation(for:hittable,evaluatedWith:selected)
        waitForExpectations(timeout:8)
        XCTAssertTrue(selected.isHittable,"Film search results must remain reachable with the keyboard open")
        selected.tap()
        XCTAssertTrue(selected.isSelected)
        let done=app.buttons["material-chooser-done"]
        if done.waitForExistence(timeout:5){done.tap()}
        XCUIDevice.shared.orientation = .landscapeLeft
        let moved=app.buttons["inspector-material"]
        XCTAssertTrue(moved.waitForExistence(timeout:8));XCTAssertEqual(moved.value as? String,"kodak_portra_400")
        assertModernViewport(app)
        let resize=app.descendants(matching:.any)["panel-develop-resize"].firstMatch
        XCTAssertTrue(resize.waitForExistence(timeout:8));XCTAssertTrue(resize.isHittable)
        func width(_ element:XCUIElement)->Int?{
            guard let text=element.value as? String,let first=text.split(separator:" ").first else{return nil}
            return Int(first)
        }
        let oldWidth=try XCTUnwrap(width(resize))
        let begin=resize.coordinate(withNormalizedOffset:CGVector(dx:0.5,dy:0.5))
        let delta:CGFloat=oldWidth>=360 ? 34 : -34
        begin.press(forDuration:0.12,thenDragTo:begin.withOffset(CGVector(dx:delta,dy:0)))
        expectation(for:NSPredicate(format:"value != %@", "\(oldWidth) pt"),evaluatedWith:resize)
        waitForExpectations(timeout:10)
        let changed=try XCTUnwrap(width(resize))
        if delta<0{XCTAssertGreaterThan(changed,oldWidth)}else{XCTAssertLessThan(changed,oldWidth)}
        XCTAssertEqual(moved.value as? String,"kodak_portra_400","Panel adjustment must not change the actual recipe")
        let screenshot=XCTAttachment(screenshot:XCUIScreen.main.screenshot());screenshot.name="iPad-native-landscape-selected";screenshot.lifetime = .keepAlways;add(screenshot)
        XCUIDevice.shared.orientation = .portrait
        XCTAssertTrue(moved.waitForExistence(timeout:8));XCTAssertEqual(moved.value as? String,"kodak_portra_400")
        assertModernViewport(app)
        XCTAssertTrue(resize.waitForExistence(timeout:8))
        XCTAssertEqual(width(resize),changed,"Preferred inspector width survives orientation")
        XCTAssertFalse(app.buttons["切换胶片目录"].exists,"Hidden third column must not expose a dead toolbar toggle")
        let portrait=XCTAttachment(screenshot:XCUIScreen.main.screenshot());portrait.name="iPad-native-portrait-selected";portrait.lifetime = .keepAlways;add(portrait)
    }
    @MainActor func testIPhoneHistogramUsesRealRenderedSample() throws{
        guard UIDevice.current.userInterfaceIdiom == .phone else{throw XCTSkip("iPhone dock test")}
        let app=XCUIApplication();app.launch()
        let sample=app.buttons["打开色彩测试图"]
        XCTAssertTrue(sample.waitForExistence(timeout:15));sample.tap()
        let panel=app.buttons["mobile-panel-1"]
        XCTAssertTrue(panel.waitForExistence(timeout:10));panel.tap()
        let histogram=app.descendants(matching:.any)["native-display-histogram"].firstMatch
        XCTAssertTrue(histogram.waitForExistence(timeout:60),"Only an actual completed display render may create the histogram")
        let proof=XCTAttachment(screenshot:XCUIScreen.main.screenshot())
        proof.name="iPhone-real-sample-display-histogram";proof.lifetime = .keepAlways;add(proof)
    }
    @MainActor func testIPadSystemFilesRealRAW() throws{
        guard UIDevice.current.userInterfaceIdiom == .pad else{throw XCTSkip("iPad Files test")}
        let app=XCUIApplication()
        // Start portrait for the actual system picker, then rotate after
        // the real RAW has been imported. This also avoids depending on
        // a landscape-rotated remote provider's AX tap conversion.
        XCUIDevice.shared.orientation = .portrait
        app.launch()
        let pickerButton=app.buttons["从文件导入 RAW 或照片"]
        XCTAssertTrue(pickerButton.waitForExistence(timeout:12));pickerButton.tap()
        let testName="Argentroom-Test-Sony-A7III"
        let filePredicate=NSPredicate(format:"label CONTAINS[c] %@",testName)
        let folderPredicate=NSPredicate(format:"label BEGINSWITH[c] %@","Argentroom Test Negatives")
        // The CC0 source belongs to an independent Files-visible fixture
        // app. Actual app code never opens a test URL or injection path.
        let local=app.cells["DOC.sidebar.item.On My iPad"]
        if local.waitForExistence(timeout:10),local.isHittable{local.tap()}
        let grid=app.collectionViews["File View"].firstMatch
        XCTAssertTrue(grid.waitForExistence(timeout:10))
        let folder=grid.cells.matching(folderPredicate).firstMatch
        if folder.waitForExistence(timeout:12),folder.isHittable{folder.tap()}
        func file()->XCUIElement { grid.cells.matching(filePredicate).firstMatch }
        var selected=file()
        if !selected.waitForExistence(timeout:10){
            let search=app.buttons["Search"].firstMatch
            if search.exists && search.isHittable{
                search.tap()
                let text=app.searchFields.firstMatch
                if text.waitForExistence(timeout:5){text.tap();text.typeText(testName)}
            }
            selected=file()
        }
        guard selected.waitForExistence(timeout:15),selected.isHittable else{
            let diagnostic=XCTAttachment(string:app.debugDescription);diagnostic.name="Actual-Files-picker-hierarchy";diagnostic.lifetime = .keepAlways;add(diagnostic)
            XCTFail("Real Files picker could not find the independent verified Sony RAW")
            return
        }
        func pickerClosed(_ seconds:Double)->Bool{
            XCTWaiter.wait(for:[XCTNSPredicateExpectation(predicate:NSPredicate(format:"exists == false"),object:grid)],timeout:seconds) == .completed
        }
        // Tap actual visible thumbnail/name, not the far date-column
        // center of a wide accessibility row in the system Files service.
        selected.coordinate(withNormalizedOffset:CGVector(dx:0.30,dy:0.35)).tap()
        if !pickerClosed(8){
            // Try a different legitimate system display mode, not a backdoor:
            // icon-cell selection can be flaky in the remote provider UI.
            let icons=app.buttons["DOC.itemCollectionMenuButton.Icons"].firstMatch
            if icons.exists && icons.isHittable{
                icons.tap()
                let list=app.buttons["List"].firstMatch
                if list.waitForExistence(timeout:4),list.isHittable{
                    list.tap()
                    selected=file()
                    if selected.waitForExistence(timeout:8),selected.isHittable{
                        selected.coordinate(withNormalizedOffset:CGVector(dx:0.20,dy:0.4)).tap()
                    }
                }
            }
            if !pickerClosed(5){
                let choose=["Open","Choose","打开","选取"].map{app.buttons[$0]}.first{$0.exists && $0.isHittable && $0.isEnabled}
                if let choose{choose.tap()}
            }
        }
        guard pickerClosed(15) else{
            let diagnostic=XCTAttachment(string:app.debugDescription);diagnostic.name="Actual-Files-modal-still-open";diagnostic.lifetime = .keepAlways;add(diagnostic)
            let screenshot=XCTAttachment(screenshot:XCUIScreen.main.screenshot());screenshot.name="Actual-Files-modal-still-open";screenshot.lifetime = .keepAlways;add(screenshot)
            XCTFail("The independent system document picker did not complete RAW selection")
            return
        }
        let receipt=app.staticTexts.containing(NSPredicate(format:"label CONTAINS %@","SHA-256 250784580ea5")).firstMatch
        guard receipt.waitForExistence(timeout:90) else{
            let diagnostic=XCTAttachment(string:app.debugDescription);diagnostic.name="Actual-RAW-import-result-hierarchy";diagnostic.lifetime = .keepAlways;add(diagnostic)
            XCTFail("Actual original RAW digest must be shown after the Files picker dismissed")
            return
        }
        let edit=app.buttons["viewer-edit"]
        XCTAssertTrue(edit.waitForExistence(timeout:90))
        XCTAssertTrue(edit.isHittable&&edit.isEnabled);edit.tap()
        let histogram=app.descendants(matching:.any)["native-display-histogram"].firstMatch
        XCTAssertTrue(histogram.waitForExistence(timeout:90),"Real decoded/processed RAW must produce the displayed preview histogram")
        let portrait=XCTAttachment(screenshot:XCUIScreen.main.screenshot());portrait.name="iPad-real-RAW-from-system-Files-portrait";portrait.lifetime = .keepAlways;add(portrait)
        // Actual user workflow: save a nondestructive project, restart the
        // app, restore the original sensor-file digest and then print it.
        let library=app.buttons["open-studio-projects"]
        XCTAssertTrue(library.waitForExistence(timeout:10));library.tap()
        let name=app.textFields["project-name"]
        XCTAssertTrue(name.waitForExistence(timeout:8));name.tap()
        name.typeText("Sony workbench")
        let save=app.buttons["save-studio-project"]
        XCTAssertTrue(save.waitForExistence(timeout:8));save.tap()
        let projectPredicate=NSPredicate(format:"identifier BEGINSWITH %@ AND label CONTAINS[c] %@","studio-project.","Sony workbench")
        let project=app.buttons.matching(projectPredicate).firstMatch
        XCTAssertTrue(project.waitForExistence(timeout:45),"The real RAW project must be saved after hashing")
        let projectProof=XCTAttachment(screenshot:XCUIScreen.main.screenshot());projectProof.name="iPad-real-nondestructive-project";projectProof.lifetime = .keepAlways;add(projectProof)
        app.terminate();app.launch()
        XCTAssertTrue(library.waitForExistence(timeout:15));library.tap()
        XCTAssertTrue(project.waitForExistence(timeout:12));project.tap()
        XCTAssertTrue(receipt.waitForExistence(timeout:90),"Reopened project must restore the same real RAW original SHA")
        XCUIDevice.shared.orientation = .landscapeLeft
        guard receipt.waitForExistence(timeout:12) else{XCTFail("RAW document and receipt survive rotation");return}
        let landscape=XCTAttachment(screenshot:XCUIScreen.main.screenshot());landscape.name="iPad-real-RAW-from-system-Files-landscape";landscape.lifetime = .keepAlways;add(landscape)
        // This is a synthetic isolated simulator granted add-only permission
        // by CI where available. Never assume that permission on a real device.
        let monitor=addUIInterruptionMonitor(withDescription:"Photo album add-only authorization"){alert in
            for name in ["Allow","Allow Access","Add Photos","允许","好","OK"]{
                let button=alert.buttons[name]
                if button.exists {button.tap();return true}
            }
            return false
        }
        defer{removeUIInterruptionMonitor(monitor)}
        let export=app.buttons["导出照片"]
        XCTAssertTrue(export.waitForExistence(timeout:12));export.tap()
        let saveToPhotos=app.buttons["保存到系统相册"].firstMatch
        XCTAssertTrue(saveToPhotos.waitForExistence(timeout:12));saveToPhotos.tap()
        let complete=app.buttons["完成"].firstMatch
        if complete.waitForExistence(timeout:5),complete.isHittable{complete.tap()}
        let saved=app.staticTexts.containing(NSPredicate(format:"label CONTAINS %@ AND label CONTAINS %@","已保存","到相册")).firstMatch
        // A tap on the app lets XCTest invoke a real system interruption monitor.
        if !saved.waitForExistence(timeout:5) && app.exists {app.tap()}
        XCTAssertTrue(saved.waitForExistence(timeout:180),"Actual full RAW decode/render and PhotoKit save must complete")
        let receiptAfter=XCTAttachment(screenshot:XCUIScreen.main.screenshot());receiptAfter.name="iPad-real-RAW-export-confirmed";receiptAfter.lifetime = .keepAlways;add(receiptAfter)
    }
    @MainActor func testIPhoneScanCurveChannelAndDormantControls()throws{
        guard UIDevice.current.userInterfaceIdiom == .phone else{throw XCTSkip("iPhone scan curve")}
        let app=XCUIApplication();XCUIDevice.shared.orientation = .portrait;app.launch()
        let sample=app.buttons["打开色彩测试图"];XCTAssertTrue(sample.waitForExistence(timeout:12));sample.tap()
        let panel=app.buttons["mobile-panel-1"];XCTAssertTrue(panel.waitForExistence(timeout:10));panel.tap();selectDevelopGroup(app,"color")
        let expand=app.buttons["mobile-develop-expand"];XCTAssertTrue(expand.isHittable);expand.tap()
        let heading=app.buttons["native-tone-curve"].firstMatch
        XCTAssertTrue(revealInspector(app,heading))
        XCTAssertTrue(heading.isHittable);heading.tap()
        let contrast=app.sliders["native-curve-contrast"].firstMatch
        XCTAssertTrue(revealInspector(app,contrast))
        XCTAssertTrue(contrast.isHittable);contrast.adjust(toNormalizedSliderPosition:0.76)
        let enabled=app.switches["native-curve-enabled"].firstMatch
        XCTAssertTrue(enabled.waitForExistence(timeout:8));XCTAssertEqual(enabled.value as? String,"1")
        let channel=app.buttons["native-curve-channel"].firstMatch
        XCTAssertTrue(revealInspector(app,channel))
        XCTAssertTrue(channel.isHittable);channel.tap()
        let red=app.buttons["红"].firstMatch;XCTAssertTrue(red.waitForExistence(timeout:8));red.tap()
        XCTAssertEqual(enabled.value as? String,"1")
        let addPoint=app.buttons["添加点"].firstMatch
        XCTAssertTrue(revealInspector(app,addPoint))
        XCTAssertTrue(addPoint.isHittable);addPoint.tap()
        let third=app.buttons["native-curve-point-2"];XCTAssertTrue(revealInspector(app,third,towardTop:true))
        let proof=XCTAttachment(screenshot:XCUIScreen.main.screenshot())
        proof.name="iPhone-native-scan-curve-points";proof.lifetime = .keepAlways;add(proof)
        let reset=app.buttons["reset-native-curve-channel"].firstMatch
        // Reset now sits beside its channel menu above the graph; exercise
        // the visible real control, rather than a hidden/test-only element.
        XCTAssertTrue(revealInspector(app,reset,towardTop:true))
        XCTAssertTrue(reset.isHittable);reset.tap()
        XCTAssertFalse(third.exists)
        XCTAssertTrue(revealInspector(app,enabled,towardTop:true))
        XCTAssertTrue(enabled.isHittable);XCTAssertEqual(enabled.value as? String,"1")
        enabled.tap();XCTAssertEqual(enabled.value as? String,"0")
        XCTAssertTrue((heading.value as? String)?.contains("休眠")==true)
        XCTAssertTrue(revealInspector(app,app.staticTexts["当前曲线休眠。所有数值与节点仍保存在配方中。"]))
        expand.tap();XCTAssertEqual(expand.label,"展开显影工作台")
    }

    @MainActor func testIPhoneDiscreteDevelopmentAndDormancy()throws{
        guard UIDevice.current.userInterfaceIdiom == .phone else{throw XCTSkip("iPhone discrete development")}
        let app=XCUIApplication();XCUIDevice.shared.orientation = .portrait;app.launch()
        let sample=app.buttons["打开色彩测试图"];XCTAssertTrue(sample.waitForExistence(timeout:12));sample.tap()
        func choose(_ id:String)throws{
            let search=app.textFields["film-search"].firstMatch
            XCTAssertTrue(search.waitForExistence(timeout:10));search.tap()
            if let old=search.value as? String,old != "搜索胶片 / ISO",!old.isEmpty{
                search.typeText(String(repeating:XCUIKeyboardKey.delete.rawValue,count:old.count))
            }
            search.typeText(id)
            let card=app.buttons["film."+id].firstMatch
            XCTAssertTrue(card.waitForExistence(timeout:10));XCTAssertTrue(card.isHittable);card.tap();XCTAssertTrue(card.isSelected)
        }
        try choose("lab_double_x")
        let panel=app.buttons["mobile-panel-1"];XCTAssertTrue(panel.waitForExistence(timeout:10));panel.tap()
        selectDevelopGroup(app,"development")
        let expand=app.buttons["mobile-develop-expand"];XCTAssertTrue(expand.isHittable);expand.tap()
        XCTAssertEqual(expand.label,"恢复照片预览","Expanded geometry is the actual visible workspace")
        let clock=app.buttons["native-development-panel"].firstMatch
        XCTAssertTrue(clock.waitForExistence(timeout:8))
        XCTAssertTrue(revealInspector(app,clock));clock.tap()
        let film=app.buttons["native-film-development"].firstMatch
        XCTAssertTrue(revealInspector(app,film));film.tap()
        let short=app.buttons["4:00"].firstMatch;XCTAssertTrue(short.waitForExistence(timeout:8));short.tap()
        let print=app.buttons["native-print-development"].firstMatch
        XCTAssertTrue(revealInspector(app,print));print.tap()
        let brief=app.buttons["2:00"].firstMatch;XCTAssertTrue(brief.waitForExistence(timeout:8));brief.tap()
        XCTAssertTrue(revealInspector(app,clock,towardTop:true))
        let proof=XCTAttachment(screenshot:XCUIScreen.main.screenshot());proof.name="iPhone-native-development-clocks";proof.lifetime = .keepAlways;add(proof)
        app.buttons["mobile-panel-0"].tap()
        try choose("kodak_portra_400");panel.tap();selectDevelopGroup(app,"development")
        XCTAssertTrue(revealInspector(app,clock))
        if (clock.value as? String)?.contains("已折叠")==true{clock.tap()}
        XCTAssertTrue((clock.value as? String)?.contains("休眠")==true)
        XCTAssertFalse(film.exists);XCTAssertFalse(print.exists)
    }
    @MainActor func testNewLibraryViewerDarkroomRetainsDraft()throws{
        let app=XCUIApplication();XCUIDevice.shared.orientation = .portrait;app.launch()
        let sample=app.buttons["打开色彩测试图"].firstMatch
        XCTAssertTrue(sample.waitForExistence(timeout:15))
        let library=app.descendants(matching:.any)["studio-library-home"].firstMatch
        XCTAssertTrue(library.exists,"Launch is a real library, not an empty editor")
        let home=XCTAttachment(screenshot:XCUIScreen.main.screenshot());home.name="native-studio-new-library";home.lifetime = .keepAlways;add(home)
        sample.tap()
        let chooser=app.buttons["open-material-chooser"]
        XCTAssertTrue(chooser.waitForExistence(timeout:15));chooser.tap()
        let search=app.textFields["film-search"].firstMatch
        XCTAssertTrue(search.waitForExistence(timeout:10));XCTAssertEqual(app.textFields.matching(identifier:"film-search").count,1,
            "Only the active material picker may expose search to accessibility")
        XCTAssertTrue(search.isHittable,"The real material search field must be hittable");search.tap();search.typeText("Portra 400")
        let stock=app.buttons["film.kodak_portra_400"].firstMatch
        XCTAssertTrue(stock.waitForExistence(timeout:12));XCTAssertTrue(stock.isHittable);stock.tap();XCTAssertTrue(stock.isSelected)
        let proof=XCTAttachment(screenshot:XCUIScreen.main.screenshot());proof.name="native-studio-grid-material-chooser";proof.lifetime = .keepAlways;add(proof)
        let done=app.buttons["material-chooser-done"]
        XCTAssertTrue(done.waitForExistence(timeout:8));done.tap()
        let back=app.buttons["studio-back"]
        XCTAssertTrue(back.waitForExistence(timeout:10));back.tap()
        let edit=app.buttons["viewer-edit"]
        XCTAssertTrue(edit.waitForExistence(timeout:12));XCTAssertTrue(edit.isEnabled)
        let viewer=XCTAttachment(screenshot:XCUIScreen.main.screenshot());viewer.name="native-studio-photo-viewer";viewer.lifetime = .keepAlways;add(viewer)
        back.tap()
        let resume=app.buttons["library-resume"]
        XCTAssertTrue(resume.waitForExistence(timeout:10));resume.tap()
        XCTAssertTrue(back.waitForExistence(timeout:10));chooser.tap()
        let restoredSearch=app.textFields["film-search"].firstMatch
        XCTAssertTrue(restoredSearch.waitForExistence(timeout:10))
        XCTAssertEqual(app.textFields.matching(identifier:"film-search").count,1)
        XCTAssertTrue(restoredSearch.isHittable);restoredSearch.tap();restoredSearch.typeText("Portra 400")
        XCTAssertTrue(stock.waitForExistence(timeout:12));XCTAssertTrue(stock.isSelected,"Navigating between library, viewer, and editor must retain the actual chosen film")
    }

    @MainActor func testIPhoneExpandedInspectorAccessibilityAndOrientation()throws{
        guard UIDevice.current.userInterfaceIdiom == .phone else{throw XCTSkip("iPhone adaptive inspector")}
        let app=XCUIApplication();XCUIDevice.shared.orientation = .portrait
        app.launchArguments += ["-UIPreferredContentSizeCategoryName","UICTContentSizeCategoryAccessibilityXXL"]
        app.launch()
        let sample=app.buttons["打开色彩测试图"];XCTAssertTrue(sample.waitForExistence(timeout:12))
        if !sample.isHittable{
            let upper=app.scrollViews.allElementsBoundByIndex.filter{$0.frame.midY<app.frame.midY}.max(by:{$0.frame.height<$1.frame.height})
            if let upper{for _ in 0..<4 where !sample.isHittable{upper.swipeUp()}}
        }
        XCTAssertTrue(sample.isHittable);sample.tap()
        let panel=app.buttons["mobile-panel-1"];XCTAssertTrue(panel.waitForExistence(timeout:10));panel.tap()
        selectDevelopGroup(app,"composition")
        let expand=app.buttons["mobile-develop-expand"];XCTAssertTrue(expand.isHittable);expand.tap()
        XCTAssertEqual(expand.label,"恢复照片预览")
        XCTAssertTrue(panel.exists);XCTAssertTrue(app.buttons["mobile-develop-composition"].isSelected)
        let crop=app.switches["native-crop-toggle"].firstMatch
        XCTAssertTrue(revealInspector(app,crop));if (crop.value as? String)=="0"{crop.tap()}
        XCTAssertEqual(crop.value as? String,"1")
        let large=XCTAttachment(screenshot:XCUIScreen.main.screenshot());large.name="iPhone-large-type-expanded-composition";large.lifetime = .keepAlways;add(large)
        expand.tap();XCTAssertEqual(expand.label,"展开显影工作台")
        XCUIDevice.shared.orientation = .landscapeLeft
        XCTAssertTrue(app.buttons["mobile-develop-composition"].waitForExistence(timeout:10))
        XCTAssertTrue(app.buttons["mobile-develop-composition"].isSelected)
        XCTAssertTrue(revealInspector(app,crop));XCTAssertEqual(crop.value as? String,"1")
        let photo=app.images["实际光谱显影预览"].firstMatch
        XCTAssertTrue(photo.waitForExistence(timeout:10));XCTAssertGreaterThan(photo.frame.height,100,
            "Large type in landscape must keep a real photo viewport, not a thumbnail strip")
        let scroll=app.scrollViews["mobile-develop-scroll"].firstMatch
        XCTAssertTrue(scroll.exists)
        XCTAssertGreaterThan(scroll.frame.height,170,"Inspector must offer more actual scroll height than the old 137.7pt failure")
        let details=app.buttons["landscape-source-status"].firstMatch
        XCTAssertTrue(details.isHittable);details.tap()
        XCTAssertTrue(app.navigationBars["显影与原片信息"].waitForExistence(timeout:8))
        app.buttons["完成"].tap();XCTAssertTrue(revealInspector(app,crop));XCTAssertEqual(crop.value as? String,"1")
        let land=XCTAttachment(screenshot:XCUIScreen.main.screenshot());land.name="iPhone-large-type-landscape-composition";land.lifetime = .keepAlways;add(land)
        XCUIDevice.shared.orientation = .portrait
    }

    @MainActor func testCameraDevelopPresetCanBeEditedWithoutCameraAndPersistsAfterRelaunch()throws{
        let app=XCUIApplication()
        XCUIDevice.shared.orientation = UIDevice.current.userInterfaceIdiom == .pad ? .landscapeLeft:.portrait
        app.launch()
        func openPreset(){
            let more=app.buttons["暗房库更多操作"].firstMatch
            XCTAssertTrue(more.waitForExistence(timeout:15));XCTAssertTrue(more.isHittable);more.tap()
            let preset=app.buttons["library-camera-preset"].firstMatch
            XCTAssertTrue(preset.waitForExistence(timeout:8));XCTAssertTrue(preset.isHittable);preset.tap()
        }
        openPreset()
        let film=app.buttons["camera-preset-film"].firstMatch
        XCTAssertTrue(film.waitForExistence(timeout:10));film.tap()
        let search=app.textFields["camera-preset-search"].firstMatch
        XCTAssertTrue(search.waitForExistence(timeout:10));XCTAssertTrue(search.isHittable)
        search.tap();search.typeText("Portra 400")
        XCTAssertEqual(search.value as? String,"Portra 400")
        let stock=app.buttons["camera-preset-stock.kodak_portra_400"].firstMatch
        XCTAssertTrue(stock.waitForExistence(timeout:12));XCTAssertTrue(stock.isHittable);stock.tap()
        XCTAssertTrue(film.waitForExistence(timeout:8))
        XCTAssertTrue((film.value as? String)?.localizedCaseInsensitiveContains("Portra 400")==true)
        let slider=app.sliders["camera-preset-film-ev"]
        XCTAssertTrue(slider.waitForExistence(timeout:8));slider.adjust(toNormalizedSliderPosition:0.65)
        let changed=slider.value as? String;XCTAssertNotNil(changed)
        let frame=app.buttons["camera-preset-frame"].firstMatch
        XCTAssertTrue(frame.waitForExistence(timeout:8));frame.tap()
        let mm=app.buttons["120 · 645"].firstMatch
        XCTAssertTrue(mm.waitForExistence(timeout:8));mm.tap()
        let apply=app.buttons["camera-preset-apply"]
        XCTAssertTrue(apply.waitForExistence(timeout:8));XCTAssertTrue(apply.isHittable)
        let proof=XCTAttachment(screenshot:XCUIScreen.main.screenshot());proof.name="native-camera-frozen-develop-preset";proof.lifetime = .keepAlways;add(proof)
        apply.tap()
        app.terminate();app.launch();openPreset()
        XCTAssertTrue(film.waitForExistence(timeout:8))
        XCTAssertTrue((film.value as? String)?.localizedCaseInsensitiveContains("Portra 400")==true)
        XCTAssertTrue(frame.waitForExistence(timeout:8))
        XCTAssertTrue((frame.value as? String)?.contains("645")==true)
        XCTAssertTrue(slider.waitForExistence(timeout:8));XCTAssertEqual(slider.value as? String,changed)
        // Cancelling a new choice must leave the persisted preset unchanged.
        let reset=app.buttons["恢复默认显影预设"]
        // The bottom section may be outside the visible sheet on small phones.
        for _ in 0..<5 where !reset.isHittable{app.swipeUp()}
        XCTAssertTrue(reset.exists&&reset.isHittable);reset.tap()
        app.buttons["取消"].firstMatch.tap()
        openPreset();XCTAssertTrue(film.waitForExistence(timeout:8))
        XCTAssertTrue((film.value as? String)?.localizedCaseInsensitiveContains("Portra 400")==true)
        for _ in 0..<5 where !reset.isHittable{app.swipeUp()}
        XCTAssertTrue(reset.isHittable);reset.tap();app.buttons["camera-preset-apply"].tap()
    }

}

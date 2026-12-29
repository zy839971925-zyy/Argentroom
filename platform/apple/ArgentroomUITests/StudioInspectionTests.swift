// SPDX-License-Identifier: GPL-3.0-or-later
import XCTest
import UIKit

final class StudioInspectionTests:XCTestCase {
    @MainActor func testLibraryToProofReferenceRotationAndEditableRecipe()throws{
        let app=XCUIApplication()
        XCUIDevice.shared.orientation = .portrait
        defer{XCUIDevice.shared.orientation = .portrait}
        app.launch()
        let sample=app.buttons["打开色彩测试图"].firstMatch
        XCTAssertTrue(sample.waitForExistence(timeout:15));XCTAssertTrue(sample.isHittable);sample.tap()
        let back=app.buttons["studio-back"].firstMatch
        XCTAssertTrue(back.waitForExistence(timeout:15))
        let proof=app.images["实际光谱显影预览"].firstMatch
        XCTAssertTrue(proof.waitForExistence(timeout:60))
        back.tap()
        let original=app.buttons["viewer-input"].firstMatch
        XCTAssertTrue(original.waitForExistence(timeout:10))
        XCTAssertTrue(original.isHittable);original.tap()
        XCTAssertTrue(original.isSelected)
        XCTAssertFalse(app.buttons["open-material-chooser"].exists)
        let input=app.images["输入照片"].firstMatch
        XCTAssertTrue(input.waitForExistence(timeout:5))
        let zoom=app.buttons["viewer-zoom"].firstMatch
        XCTAssertTrue(zoom.isHittable);zoom.tap()
        let twice=app.buttons["viewer-zoom-2"].firstMatch
        XCTAssertTrue(twice.waitForExistence(timeout:5));twice.tap()
        func enlarged(_ image:XCUIElement)->Bool{
            let e=XCTNSPredicateExpectation(predicate:NSPredicate(format:"value == %@","适屏 2.0 倍"),object:image)
            return XCTWaiter.wait(for:[e],timeout:8) == .completed
        }
        XCTAssertTrue(enlarged(input))
        XCUIDevice.shared.orientation = .landscapeLeft
        XCTAssertTrue(original.isSelected);XCTAssertTrue(enlarged(input))
        let shot=XCTAttachment(screenshot:XCUIScreen.main.screenshot())
        shot.name="inspection-2x-reference-landscape";shot.lifetime = .keepAlways;add(shot)
        let rendered=app.buttons["viewer-proof"].firstMatch
        XCTAssertTrue(rendered.isHittable);rendered.tap()
        XCTAssertTrue(proof.waitForExistence(timeout:10));XCTAssertTrue(enlarged(proof))
        let edit=app.buttons["viewer-edit"].firstMatch
        XCTAssertTrue(edit.isHittable);edit.tap()
        XCTAssertTrue(app.buttons["open-material-chooser"].waitForExistence(timeout:10))
        XCTAssertTrue(proof.waitForExistence(timeout:10))
    }
}

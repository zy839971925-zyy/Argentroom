// SPDX-License-Identifier: GPL-3.0-or-later
import XCTest
@testable import Argentroom

/// Real ImageIO/LibRaw and StudioModel tests for a supported iOS simulator.
/// Linux syntax proof is not execution of these tests.
@MainActor final class StudioSourceContinuityTests:XCTestCase{
    private func settle(_ studio:StudioModel,seconds:Double=15)async throws{
        let deadline=Date().addingTimeInterval(seconds)
        while studio.projectBusy || studio.busy{
            guard Date()<deadline else{throw NSError(domain:"StudioSourceContinuity",code:1)}
            try await Task.sleep(nanoseconds:30_000_000)
        }
    }
    func testBadSDRAndCancelledRawNeverReplaceWorkingSourceAndNextSuccessfulPhotoStartsNewRecipe()async throws{
        let studio=StudioModel()
        let first=try Raster.sampleChart().jpeg()
        studio.open(first,name:"A.jpg");try await settle(studio)
        XCTAssertTrue(studio.hasPhoto)
        studio.recipe.filmEV=1.25;studio.recipe.paperEV=0.5
        try await settle(studio)
        let identity=studio.photoIdentity,recipe=studio.recipe,receipt=studio.sourceReceipt
        XCTAssertTrue(studio.hasCurrentDevelopedPreview)
        studio.open(Data([7,8,9,10,11]),name:"Damaged.jpg");try await settle(studio)
        XCTAssertEqual(studio.photoIdentity,identity);XCTAssertEqual(studio.recipe,recipe)
        XCTAssertEqual(studio.sourceReceipt,receipt);XCTAssertEqual(studio.currentSourceTitle,"A.jpg")
        XCTAssertNotNil(studio.error);XCTAssertTrue(studio.hasCurrentDevelopedPreview)
        let raw=try XCTUnwrap(Bundle(for:Self.self).url(forResource:"iphone_xs",withExtension:"dng",subdirectory:"Fixtures"))
        studio.error=nil
        studio.openFile(raw);studio.cancel();try await settle(studio)
        XCTAssertFalse(studio.projectBusy);XCTAssertTrue(studio.hasPhoto)
        XCTAssertEqual(studio.photoIdentity,identity);XCTAssertEqual(studio.recipe,recipe)
        studio.open(first,name:"B.jpg");try await settle(studio)
        XCTAssertNotEqual(studio.photoIdentity,identity);XCTAssertEqual(studio.currentSourceTitle,"B.jpg")
        XCTAssertEqual(studio.recipe,Recipe());XCTAssertTrue(studio.hasCurrentDevelopedPreview)
        studio.recipe.filmEV=0.7;studio.cancel()
        XCTAssertFalse(studio.hasCurrentDevelopedPreview);XCTAssertFalse(studio.canExport)
        studio.schedulePreview();try await settle(studio)
        XCTAssertTrue(studio.hasCurrentDevelopedPreview);XCTAssertTrue(studio.canExport)
    }
}

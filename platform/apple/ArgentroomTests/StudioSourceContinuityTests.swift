// SPDX-License-Identifier: GPL-3.0-or-later
import XCTest
import CoreGraphics
import UIKit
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
    func testDurableThumbnailAfterCancellationNotifiesExactRevisionAndSurvivesReload()async throws{
        let root=FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString,isDirectory:true)
        defer{try? FileManager.default.removeItem(at:root)}
        let uuid=UUID(),created=Date()
        let base=Recipe()
        func project(_ id:UUID,_ source:String,_ recipe:Recipe,_ date:Date)->StudioProject{
            StudioProject(id:id,name:"Photo",originalName:"original.dng",sourceHash:source,sourceBytes:100,
                isRaw:true,recipe:recipe,pixelCeiling:12_000_000,created:created,modified:date)
        }
        let a=project(uuid,String(repeating:"a",count:64),base,created)
        let b=project(UUID(),String(repeating:"b",count:64),base,created)
        var changed=base;changed.filmEV=1.7
        let a2=project(uuid,a.sourceHash,changed,created.addingTimeInterval(1))
        let aKey=try XCTUnwrap(StudioPreviewCache.key(a)),newKey=try XCTUnwrap(StudioPreviewCache.key(a2))
        XCTAssertNotEqual(aKey,newKey);XCTAssertNotEqual(aKey,StudioPreviewCache.key(b))
        let initial=await StudioPreviewCache.load(a,directory:root);XCTAssertNil(initial)
        let delivered=expectation(description:"durable exact key even after cancellation")
        let registration=NotificationCenter.default.addObserver(forName:StudioPreviewCache.didStore,object:nil,queue:.main){n in
            if n.object as? String == aKey{delivered.fulfill()}
        }
        defer{NotificationCenter.default.removeObserver(registration)}
        let image=try XCTUnwrap(Raster.sampleChart().image)
        // The write is already durable at this deliberate cancellation edge.
        let work=Task{
            StudioPreviewCache.save(UIImage(cgImage:image),for:a,directory:root,afterAtomicWrite:{
                withUnsafeCurrentTask{$0?.cancel()}
            })
        }
        await work.value;XCTAssertTrue(work.isCancelled)
        await fulfillment(of:[delivered],timeout:2)
        let a1=await StudioPreviewCache.load(a,directory:root)
        let other=await StudioPreviewCache.load(b,directory:root)
        let next=await StudioPreviewCache.load(a2,directory:root)
        let again=await StudioPreviewCache.load(a,directory:root)
        XCTAssertNotNil(a1);XCTAssertNil(other);XCTAssertNil(next)
        XCTAssertEqual(a1?.pngData(),again?.pngData())
        StudioPreviewCache.save(UIImage(cgImage:image),for:a2,directory:root)
        let prior=await StudioPreviewCache.load(a,directory:root)
        let saved=await StudioPreviewCache.load(a2,directory:root)
        XCTAssertNil(prior);XCTAssertNotNil(saved)
    }
    func testWideGamutSourceAndRecipeSurvivePressureAndIdenticalReopen()async throws{
        let studio=StudioModel()
        let data=try JPEGColorTests.fixture(CGColorSpace.displayP3)
        studio.open(data,name:"wide.jpg");try await settle(studio)
        XCTAssertTrue(studio.retainsWidePreviewLinear);XCTAssertTrue(studio.supportsCreativeWhiteBalance)
        studio.recipe.filmEV=0.7
        studio.updateCreativeWB{$0.temperature=35}
        try await settle(studio)
        let identity=studio.photoIdentity,recipe=studio.recipe
        let original=try XCTUnwrap(studio.original?.pngData())
        let developed=try XCTUnwrap(studio.developed?.pngData())
        studio.releaseIdlePreviewStorage()
        XCTAssertFalse(studio.retainsWidePreviewLinear);XCTAssertTrue(studio.supportsCreativeWhiteBalance)
        XCTAssertEqual(studio.photoIdentity,identity);XCTAssertEqual(studio.recipe,recipe)
        XCTAssertEqual(studio.original?.pngData(),original);XCTAssertEqual(studio.developed?.pngData(),developed)
        studio.schedulePreview();try await settle(studio)
        XCTAssertTrue(studio.retainsWidePreviewLinear);XCTAssertTrue(studio.supportsCreativeWhiteBalance)
        XCTAssertEqual(studio.original?.pngData(),original);XCTAssertEqual(studio.developed?.pngData(),developed)
        // Pressure during a pending preview must hold the immutable original,
        // never allow the old result to publish as the new recipe's print.
        studio.recipe.filmEV=1.1
        studio.releaseIdlePreviewStorage()
        XCTAssertFalse(studio.busy);XCTAssertFalse(studio.hasCurrentDevelopedPreview)
        XCTAssertFalse(studio.canExport);XCTAssertEqual(studio.photoIdentity,identity)
        studio.schedulePreview();try await settle(studio)
        XCTAssertTrue(studio.hasCurrentDevelopedPreview);XCTAssertTrue(studio.canExport)
        XCTAssertEqual(studio.original?.pngData(),original)
        XCTAssertNotEqual(studio.developed?.pngData(),developed)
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
    func testFilesOriginalEditedAndRestoredInFreshModelWithoutProviderOrThumbnail()async throws{
        let root=FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString,isDirectory:true)
        try FileManager.default.createDirectory(at:root,withIntermediateDirectories:true)
        defer{try? FileManager.default.removeItem(at:root)}
        let source=root.appendingPathComponent("P3-exif6.jpg")
        let data=try JPEGColorTests.fixture(CGColorSpace.displayP3)
        try data.write(to:source,options:.atomic)
        let projects=root.appendingPathComponent("projects",isDirectory:true)
        let studio=StudioModel(projectStore:StudioProjectStore(root:projects))
        studio.openFile(source);try await settle(studio)
        XCTAssertTrue(studio.supportsCreativeWhiteBalance)
        studio.rotateClockwise();studio.recipe.filmEV=0.7
        try await settle(studio)
        let reference=try XCTUnwrap(studio.original?.pngData())
        let printBytes=try XCTUnwrap(studio.developed?.pngData())
        let saved=await studio.saveProject(name:"横幅",pixelCeiling:6_000_000,update:false)
        XCTAssertTrue(saved)
        let project=try XCTUnwrap(studio.activeProject)
        defer{StudioPreviewCache.remove(project.id)}
        try FileManager.default.removeItem(at:source)
        StudioPreviewCache.remove(project.id)
        let store=StudioProjectStore(root:projects)
        let reopened=StudioModel(projectStore:store)
        await reopened.refreshProjects()
        XCTAssertEqual(reopened.projects,[project])
        let opened=await reopened.openProject(project.id)
        XCTAssertTrue(opened);try await settle(reopened)
        XCTAssertEqual(reopened.recipe,studio.recipe)
        XCTAssertEqual(reopened.referenceRotation,90)
        XCTAssertEqual(reopened.activeProject?.pixelCeiling,6_000_000)
        XCTAssertEqual(reopened.original?.pngData(),reference)
        XCTAssertEqual(reopened.developed?.pngData(),printBytes)
        XCTAssertTrue(reopened.canExport);XCTAssertFalse(reopened.hasUnsavedWork)
        guard case let .photo(bytes,name)=try store.reopen(project.id).1 else{return XCTFail("Expected an encoded original")}
        XCTAssertEqual(bytes,data);XCTAssertEqual(name,source.lastPathComponent)
    }
}

extension StudioSourceContinuityTests {
    func testCalibratedRawReferenceAndProofAgreeAfterProjectReopen()async throws{
        let url=try XCTUnwrap(Bundle(for:Self.self).url(forResource:"sony_a7iii",withExtension:"arw",subdirectory:"Fixtures"))
        let root=FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer{try? FileManager.default.removeItem(at:root)}
        let store=StudioProjectStore(root:root)
        let model=StudioModel(projectStore:store)
        model.openFile(url);try await settle(model,seconds:90)
        XCTAssertTrue(model.isRaw)
        let initial=try XCTUnwrap(model.original?.pngData())
        model.changeRawImport{$0=RawImportSettings(mode:.custom,temperature:3000,tint:1.3)}
        try await settle(model,seconds:90)
        let calibrated=try XCTUnwrap(model.original?.pngData())
        XCTAssertNotEqual(initial,calibrated)
        let proof=try XCTUnwrap(model.developed?.pngData())
        let saved=await model.saveProject(name:"Sony WB",pixelCeiling:6_000_000,update:false)
        XCTAssertTrue(saved)
        let project=try XCTUnwrap(model.activeProject)
        defer{StudioPreviewCache.remove(project.id)}
        let fresh=StudioModel(projectStore:store)
        let opened=await fresh.openProject(project.id)
        XCTAssertTrue(opened)
        XCTAssertEqual(fresh.original?.pngData(),calibrated)
        try await settle(fresh,seconds:90)
        XCTAssertTrue(fresh.hasCurrentDevelopedPreview)
        XCTAssertEqual(fresh.developed?.pngData(),proof)
        XCTAssertEqual(fresh.original?.pngData(),calibrated)
        fresh.changeRawImport{$0 = .standard}
        try await settle(fresh,seconds:90)
        XCTAssertEqual(fresh.original?.pngData(),initial)
    }
}

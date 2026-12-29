// SPDX-License-Identifier: GPL-3.0-or-later
import XCTest
@testable import Argentroom

final class CameraArchiveTests:XCTestCase{
    private func workspace()throws->URL{
        let root=FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString,isDirectory:true)
        try FileManager.default.createDirectory(at:root,withIntermediateDirectories:true)
        return root
    }
    private func roots(_ root:URL)->(URL,URL){(root.appendingPathComponent("originals"),root.appendingPathComponent("receipts"))}
    func testActualReturnedJPEGIsPreservedWithoutPretendingRAW() throws {
        let root=try workspace();defer{try? FileManager.default.removeItem(at:root)}
        let (originals,receipts)=roots(root),data=try Raster.sampleChart().jpeg()
        let entry=try CameraOriginalStore.archive(data,requested:.bayerRAW,providerRaw:false,directory:originals,receiptDirectory:receipts)
        let duplicate=try CameraOriginalStore.archive(data,requested:.bayerRAW,providerRaw:false,directory:originals,receiptDirectory:receipts)
        XCTAssertNotEqual(entry.id,duplicate.id);XCTAssertEqual(entry.url.pathExtension,"jpg")
        XCTAssertEqual(entry.container,.jpeg);XCTAssertEqual(entry.state,.sealed);XCTAssertEqual(entry.receipt?.requested,.bayerRAW)
        XCTAssertTrue(entry.receipt?.note?.contains("JPEG") == true)
        let listed=try CameraOriginalStore.list(directory:originals,receiptDirectory:receipts)
        XCTAssertEqual(listed.count,2);XCTAssertEqual(Set(listed.compactMap{$0.receipt?.sha256}).count,1)
        guard case .jpeg(let copied)=try CameraOriginalStore.open(entry,receiptDirectory:receipts)else{XCTFail("Camera JPEG must not enter RAW route");return}
        XCTAssertEqual(copied,data);XCTAssertEqual(try Data(contentsOf:duplicate.url),data)
    }
    func testRealRawSealedIdentityReopenedAndMutationRefused()throws{
        let root=try workspace();defer{try? FileManager.default.removeItem(at:root)}
        let (originals,receipts)=roots(root)
        let fixture=try XCTUnwrap(Bundle(for:Self.self).url(forResource:"iphone_xs",withExtension:"dng",subdirectory:"Fixtures"))
        let data=try Data(contentsOf:fixture)
        let entry=try CameraOriginalStore.archive(data,requested:.bayerRAW,providerRaw:true,directory:originals,receiptDirectory:receipts)
        XCTAssertEqual(entry.container,.rawContainer);XCTAssertEqual(entry.url.pathExtension,"dng")
        XCTAssertEqual(entry.receipt?.sha256,"50bc64ee8cfbbfb6c0531e29ab428ff985506a16fe2d1d2e74656f21b54505f6")
        let reopened=try XCTUnwrap(CameraOriginalStore.list(directory:originals,receiptDirectory:receipts).first)
        guard case .raw(let doc)=try CameraOriginalStore.open(reopened,receiptDirectory:receipts)else{XCTFail("Raw source must remain native");return}
        XCTAssertEqual(doc.sha256,entry.receipt?.sha256);XCTAssertEqual(try Data(contentsOf:doc.url),data)
        var changed=data;changed[changed.count-1]^=1;try changed.write(to:entry.url,options:.atomic)
        XCTAssertThrowsError(try CameraOriginalStore.open(reopened,receiptDirectory:receipts))
        XCTAssertEqual(try Data(contentsOf:entry.url),changed);XCTAssertEqual(try Data(contentsOf:doc.url),data)
        // The receipt must not silently be rehashed to the now altered file.
        XCTAssertEqual(try CameraOriginalStore.list(directory:originals,receiptDirectory:receipts).first?.receipt?.sha256,doc.sha256)
        try data.write(to:entry.url,options:.atomic)
        guard case .raw(let restored)=try CameraOriginalStore.open(reopened,receiptDirectory:receipts)else{XCTFail();return}
        XCTAssertEqual(restored.sha256,doc.sha256);XCTAssertEqual(try Data(contentsOf:fixture),data)
    }
    func testUnknownAndUnsealedRecoveryAreNeverPresentedAsVerifiedRaw()throws{
        let root=try workspace();defer{try? FileManager.default.removeItem(at:root)}
        let (originals,receipts)=roots(root),data=try Raster.sampleChart().jpeg()
        let unknown=Data([7,8,9,10,11])
        let archived=try CameraOriginalStore.archive(unknown,requested:.bayerRAW,providerRaw:true,directory:originals,receiptDirectory:receipts)
        XCTAssertEqual(archived.url.pathExtension,"bin");XCTAssertEqual(archived.container,.unknown);XCTAssertFalse(archived.canOpen)
        XCTAssertEqual(try Data(contentsOf:archived.url),unknown);XCTAssertThrowsError(try CameraOriginalStore.open(archived,receiptDirectory:receipts))
        let legacy=try CameraOriginalStore.preserve(data,source:.jpeg,directory:originals)
        let old=try XCTUnwrap(CameraOriginalStore.list(directory:originals,receiptDirectory:receipts).first{$0.url==legacy})
        XCTAssertEqual(old.state,.unsealed);XCTAssertNil(old.receipt)
        guard case .jpeg(let opened)=try CameraOriginalStore.open(old,receiptDirectory:receipts)else{XCTFail();return}
        XCTAssertEqual(opened,data)
        // A successful source write followed by an unavailable receipt store
        // must retain actual bytes, not silently drop the shot or bless it.
        let badReceipt=root.appendingPathComponent("receipt-is-file");try Data([1]).write(to:badReceipt)
        XCTAssertThrowsError(try CameraOriginalStore.archive(data,requested:.jpeg,providerRaw:false,directory:originals,receiptDirectory:badReceipt))
        let interrupted=try CameraOriginalStore.list(directory:originals,receiptDirectory:receipts).filter{$0.url != legacy && $0.url != archived.url}
        XCTAssertEqual(interrupted.count,1);XCTAssertEqual(interrupted.first?.state,.unsealed)
        XCTAssertEqual(try Data(contentsOf:XCTUnwrap(interrupted.first?.url)),data)
    }
    func testCorruptReceiptCannotSilentlyBecomeAnUnsealedValidOriginal()throws{
        let root=try workspace();defer{try? FileManager.default.removeItem(at:root)}
        let (originals,receipts)=roots(root),data=try Raster.sampleChart().jpeg()
        let entry=try CameraOriginalStore.archive(data,requested:.jpeg,providerRaw:false,directory:originals,receiptDirectory:receipts)
        let receipt=receipts.appendingPathComponent(entry.id.uuidString+".json")
        try Data([0,1,2]).write(to:receipt,options:.atomic)
        let listed=try XCTUnwrap(CameraOriginalStore.list(directory:originals,receiptDirectory:receipts).first)
        XCTAssertEqual(listed.state,.unavailable);XCTAssertFalse(listed.canOpen)
        XCTAssertThrowsError(try CameraOriginalStore.open(entry,receiptDirectory:receipts))
        XCTAssertEqual(try Data(contentsOf:entry.url),data)
    }
    @MainActor func testStudioActualCameraArchiveReopenKeepsCurrentPhotoWhenIdentityFails()async throws{
        let root=try workspace();defer{try? FileManager.default.removeItem(at:root)}
        let (originals,receipts)=roots(root),data=try Raster.sampleChart().jpeg()
        let fixture=try XCTUnwrap(Bundle(for:Self.self).url(forResource:"iphone_xs",withExtension:"dng",subdirectory:"Fixtures"))
        let raw=try Data(contentsOf:fixture)
        let first=try CameraOriginalStore.archive(data,requested:.bayerRAW,providerRaw:false,directory:originals,receiptDirectory:receipts)
        let next=try CameraOriginalStore.archive(raw,requested:.bayerRAW,providerRaw:true,directory:originals,receiptDirectory:receipts)
        let studio=StudioModel(cameraDirectory:originals,cameraReceiptDirectory:receipts)
        await studio.refreshCameraOriginals();XCTAssertEqual(studio.cameraOriginals.count,2)
        let firstOpened=await studio.openCameraOriginal(first);XCTAssertTrue(firstOpened);XCTAssertFalse(studio.isRaw)
        XCTAssertTrue(studio.sourceReceipt.contains("设备实际返回 JPEG"))
        let secondOpened=await studio.openCameraOriginal(next);XCTAssertTrue(secondOpened);XCTAssertTrue(studio.isRaw)
        XCTAssertTrue(studio.sourceReceipt.contains("50bc64ee8cfb"));XCTAssertTrue(studio.sourceReceipt.contains("16-bit"))
        let prior=studio.photoIdentity,recipe=studio.recipe,receipt=studio.sourceReceipt
        var changed=data;changed[changed.count-1]^=1;try changed.write(to:first.url,options:.atomic)
        let wrong=await studio.openCameraOriginal(first);XCTAssertFalse(wrong)
        XCTAssertEqual(studio.photoIdentity,prior);XCTAssertEqual(studio.recipe,recipe);XCTAssertEqual(studio.sourceReceipt,receipt);XCTAssertTrue(studio.isRaw)
        XCTAssertEqual(try Data(contentsOf:next.url),raw);XCTAssertEqual(try Data(contentsOf:first.url),changed)
    }
    @MainActor func testFrozenCaptureDevelopPresetRestoresExactRawAndDoesNotLeakPreviousRecipe()async throws{
        let root=try workspace();defer{try? FileManager.default.removeItem(at:root)}
        let (originals,receipts)=roots(root)
        let fixture=try XCTUnwrap(Bundle(for:Self.self).url(forResource:"iphone_xs",withExtension:"dng",subdirectory:"Fixtures"))
        let raw=try Data(contentsOf:fixture),jpeg=try Raster.sampleChart().jpeg()
        var draft=CameraDevelopIntent(film:"kodak_portra_400",filmEV:1.2,frame:CameraFramePreset(format:"120_645",fog:0.8,leaks:0.3))
        let frozen=draft
        let sensor=CameraCaptureEvidence(requestedMaximum:nil,resolved:nil,exposureTarget:-0.67)
        let first=try CameraOriginalStore.archive(raw,requested:.bayerRAW,providerRaw:true,directory:originals,receiptDirectory:receipts,capture:sensor,develop:frozen)
        draft.film="fujifilm_velvia_100";draft.filmEV = -0.5;draft.frame=nil
        let second=try CameraOriginalStore.archive(jpeg,requested:.jpeg,providerRaw:false,directory:originals,receiptDirectory:receipts,develop:draft)
        let old=try CameraOriginalStore.archive(jpeg,requested:.jpeg,providerRaw:false,directory:originals,receiptDirectory:receipts)
        XCTAssertEqual(first.receipt?.develop,frozen);XCTAssertEqual(first.receipt?.capture,sensor)
        XCTAssertEqual(second.receipt?.develop,draft);XCTAssertNil(old.receipt?.develop)
        XCTAssertNotEqual(second.id,old.id)
        let listed=try CameraOriginalStore.list(directory:originals,receiptDirectory:receipts)
        XCTAssertEqual(listed.first{$0.id==first.id}?.receipt,first.receipt)
        let studio=StudioModel(cameraDirectory:originals,cameraReceiptDirectory:receipts)
        XCTAssertTrue(Set(FilmFrameFormat.allCases.map(\.rawValue))==CameraFramePreset.formatIDs)
        let opened=await studio.openCameraOriginal(try XCTUnwrap(listed.first{$0.id==first.id}));XCTAssertTrue(opened)
        XCTAssertTrue(studio.isRaw);XCTAssertEqual(studio.recipe.film,frozen.film)
        XCTAssertEqual(studio.recipe.filmEV,1.2);XCTAssertEqual(studio.recipe.resolvedRoute,.paperPrint)
        XCTAssertEqual(studio.recipe.frame,FilmFrame(format:.medium645,fog:0.8,leaks:0.3))
        XCTAssertTrue(studio.sourceReceipt.contains("拍摄测光补偿 -0.7 EV"))
        XCTAssertTrue(studio.sourceReceipt.contains("底片 +1.2 EV"))
        XCTAssertTrue(studio.sourceReceipt.contains("50bc64ee8cfb"));XCTAssertFalse(studio.canUndo)
        let deadline=Date().addingTimeInterval(90)
        while !studio.hasCurrentDevelopedPreview && Date()<deadline{try await Task.sleep(nanoseconds:50_000_000)}
        XCTAssertTrue(studio.hasCurrentDevelopedPreview);XCTAssertTrue(studio.canExport)
        let source=try XCTUnwrap(studio.original),rendered=try XCTUnwrap(studio.developed)
        XCTAssertEqual(source.size.width>=source.size.height,rendered.size.width>=rendered.size.height)
        XCTAssertGreaterThan(rendered.size.width,0);XCTAssertGreaterThan(rendered.size.height,0)
        // Work on this original, then open a different camera photo: only
        // the latter photo's own frozen intent is restored, not these edits.
        studio.recipe.filmEV=3;studio.recipe.paperEV=1;studio.recipe.shadows=75;studio.recipe.manualRotation=90
        let next=await studio.openCameraOriginal(second);XCTAssertTrue(next)
        XCTAssertFalse(studio.isRaw);XCTAssertEqual(studio.recipe.film,draft.film);XCTAssertEqual(studio.recipe.filmEV,-0.5)
        XCTAssertNil(studio.recipe.frame);XCTAssertNil(studio.recipe.manualRotation);XCTAssertEqual(studio.recipe.paperEV,0)
        XCTAssertEqual(studio.recipe.shadows,0);XCTAssertEqual(studio.recipe.rawSettings,.standard);XCTAssertFalse(studio.canUndo)
        let reopened=await studio.openCameraOriginal(first);XCTAssertTrue(reopened)
        XCTAssertEqual(studio.recipe.filmEV,1.2);XCTAssertEqual(studio.recipe.frame?.format,.medium645)
        let legacy=await studio.openCameraOriginal(old);XCTAssertTrue(legacy);XCTAssertEqual(studio.recipe,Recipe())
        XCTAssertEqual(try Data(contentsOf:first.url),raw);XCTAssertEqual(try Data(contentsOf:second.url),jpeg)
    }

    @MainActor func testUnsupportedOrMalformedCreativeRecordDoesNotLoseSealedCameraSource()async throws{
        let root=try workspace();defer{try? FileManager.default.removeItem(at:root)}
        let (originals,receipts)=roots(root),jpeg=try Raster.sampleChart().jpeg()
        let unknown=CameraDevelopIntent(film:"future_unavailable_stock",filmEV:1)
        let first=try CameraOriginalStore.archive(jpeg,requested:.jpeg,providerRaw:false,directory:originals,receiptDirectory:receipts,develop:unknown)
        let studio=StudioModel(cameraDirectory:originals,cameraReceiptDirectory:receipts)
        let opened=await studio.openCameraOriginal(first);XCTAssertTrue(opened)
        XCTAssertEqual(studio.recipe,Recipe());XCTAssertTrue(studio.sourceReceipt.contains("预设无法恢复"))
        let path=receipts.appendingPathComponent(first.id.uuidString+".json")
        var record=try XCTUnwrap(JSONSerialization.jsonObject(with:Data(contentsOf:path)) as? [String:Any])
        record["develop"]="malformed optional creative payload"
        try JSONSerialization.data(withJSONObject:record).write(to:path,options:.atomic)
        XCTAssertThrowsError(try CameraOriginalStore.open(first,receiptDirectory:receipts)) // stale snapshot
        let relisted=try XCTUnwrap(CameraOriginalStore.list(directory:originals,receiptDirectory:receipts).first)
        XCTAssertEqual(relisted.state,.sealed);XCTAssertEqual(relisted.receipt?.develop?.valid,false)
        let restored=await studio.openCameraOriginal(relisted);XCTAssertTrue(restored)
        XCTAssertTrue(studio.sourceReceipt.contains("预设无法恢复"));XCTAssertEqual(studio.recipe,Recipe())
        let invalid=try CameraOriginalStore.archive(jpeg,requested:.jpeg,providerRaw:false,directory:originals,receiptDirectory:receipts,develop:CameraDevelopIntent(filmEV:.nan))
        XCTAssertEqual(invalid.state,.sealed);XCTAssertEqual(invalid.receipt?.develop?.valid,false)
        XCTAssertEqual(try Data(contentsOf:first.url),jpeg);XCTAssertEqual(try Data(contentsOf:invalid.url),jpeg)
    }

    func testDeliveredRawPendingIntentRecoversOnlyItsExactSourceAndPreset()throws{
        let root=try workspace();defer{try? FileManager.default.removeItem(at:root)}
        let (originals,receipts)=roots(root)
        let fixture=try XCTUnwrap(Bundle(for:Self.self).url(forResource:"iphone_xs",withExtension:"dng",subdirectory:"Fixtures"))
        let raw=try Data(contentsOf:fixture)
        let intent=CameraDevelopIntent(film:"kodak_portra_400",filmEV:1.2,frame:CameraFramePreset(format:"120_645",fog:0.8,leaks:0.3))
        XCTAssertThrowsError(try CameraOriginalStore.archive(raw,requested:.bayerRAW,providerRaw:true,directory:originals,
            receiptDirectory:receipts,develop:intent,beforeReceiptPublication:{throw StudioError.native("interrupted publication")}))
        let entry=try XCTUnwrap(CameraOriginalStore.list(directory:originals,receiptDirectory:receipts).first)
        XCTAssertEqual(entry.state,.pending);XCTAssertTrue(entry.canOpen);XCTAssertFalse(entry.autoOpenMatchesShutter)
        XCTAssertEqual(entry.receipt?.develop,intent);XCTAssertEqual(entry.receipt?.sha256,"50bc64ee8cfbbfb6c0531e29ab428ff985506a16fe2d1d2e74656f21b54505f6")
        let pending=receipts.appendingPathComponent(entry.id.uuidString+".pending.json")
        let final=receipts.appendingPathComponent(entry.id.uuidString+".json")
        let recorded=try Data(contentsOf:pending)
        XCTAssertFalse(FileManager.default.fileExists(atPath:final.path))
        var changed=raw;changed[changed.count-1]^=1
        try changed.write(to:entry.url,options:.atomic)
        XCTAssertThrowsError(try CameraOriginalStore.open(entry,receiptDirectory:receipts))
        XCTAssertEqual(try Data(contentsOf:entry.url),changed);XCTAssertEqual(try Data(contentsOf:pending),recorded)
        XCTAssertFalse(FileManager.default.fileExists(atPath:final.path))
        try raw.write(to:entry.url,options:.atomic)
        guard case .raw(let source)=try CameraOriginalStore.open(entry,receiptDirectory:receipts)else{XCTFail();return}
        XCTAssertEqual(try Data(contentsOf:source.url),raw)
        XCTAssertEqual(source.sha256,entry.receipt?.sha256)
        let promoted=try XCTUnwrap(CameraOriginalStore.list(directory:originals,receiptDirectory:receipts).first)
        XCTAssertEqual(promoted.state,.sealed);XCTAssertEqual(promoted.receipt,entry.receipt)
        XCTAssertFalse(FileManager.default.fileExists(atPath:pending.path));XCTAssertEqual(try Data(contentsOf:final),recorded)
        // A stale recovery row may be opened if and only if the promoted
        // final record proves the exact same immutable source and preset.
        guard case .raw(let again)=try CameraOriginalStore.open(entry,receiptDirectory:receipts)else{XCTFail();return}
        XCTAssertEqual(again.sha256,source.sha256);XCTAssertEqual(try Data(contentsOf:fixture),raw)
    }
    func testInterruptedJPEGFinalConflictMalformedPendingAndUnsealedRaceFailClosed()throws{
        let root=try workspace();defer{try? FileManager.default.removeItem(at:root)}
        let (originals,receipts)=roots(root),jpeg=try Raster.sampleChart().jpeg()
        let intent=CameraDevelopIntent(film:"kodak_tri_x_400",filmEV:-0.6)
        XCTAssertThrowsError(try CameraOriginalStore.archive(jpeg,requested:.jpeg,providerRaw:false,directory:originals,
            receiptDirectory:receipts,develop:intent,beforeReceiptPublication:{throw StudioError.native("interrupted")}))
        let p=try XCTUnwrap(CameraOriginalStore.list(directory:originals,receiptDirectory:receipts).first)
        let pending=receipts.appendingPathComponent(p.id.uuidString+".pending.json"),final=receipts.appendingPathComponent(p.id.uuidString+".json")
        let saved=try Data(contentsOf:pending)
        try Data([0,1,2]).write(to:final)
        XCTAssertThrowsError(try CameraOriginalStore.open(p,receiptDirectory:receipts))
        XCTAssertEqual(try CameraOriginalStore.list(directory:originals,receiptDirectory:receipts).first?.state,.unavailable)
        try FileManager.default.removeItem(at:final)
        try Data([0,1,2]).write(to:pending,options:.atomic)
        XCTAssertThrowsError(try CameraOriginalStore.open(p,receiptDirectory:receipts))
        XCTAssertEqual(try CameraOriginalStore.list(directory:originals,receiptDirectory:receipts).first?.state,.unavailable)
        try FileManager.default.removeItem(at:pending)
        let unsealed=try XCTUnwrap(CameraOriginalStore.list(directory:originals,receiptDirectory:receipts).first)
        XCTAssertEqual(unsealed.state,.unsealed)
        try saved.write(to:pending,options:.atomic)
        XCTAssertThrowsError(try CameraOriginalStore.open(unsealed,receiptDirectory:receipts))
        guard case .jpeg(let same)=try CameraOriginalStore.open(p,receiptDirectory:receipts)else{XCTFail();return}
        XCTAssertEqual(same,jpeg);XCTAssertEqual(try Data(contentsOf:p.url),jpeg)
        XCTAssertEqual(try Data(contentsOf:final),saved)
    }

}

extension CameraArchiveTests {
    func testGalleryPreviewIsBoundedAndRejectsChangedCameraFile()async throws{
        let root=try workspace();defer{try? FileManager.default.removeItem(at:root)}
        let (originals,receipts)=roots(root),data=try Raster.sampleChart().jpeg()
        let file=try CameraOriginalStore.archive(data,requested:.jpeg,providerRaw:false,directory:originals,receiptDirectory:receipts)
        let alternate=Date(timeIntervalSince1970:1_700_000_000)
        try FileManager.default.setAttributes([.modificationDate:alternate],ofItemAtPath:file.url.path)
        let entry=try XCTUnwrap(CameraOriginalStore.list(directory:originals,receiptDirectory:receipts).first)
        XCTAssertEqual(entry.modified,file.modified)
        let key=try XCTUnwrap(CameraLibraryThumbnail.Key(entry))
        let image=await CameraLibraryThumbnail.shared.load(key)
        let thumb=try XCTUnwrap(image)
        XCTAssertLessThanOrEqual(max(thumb.width,thumb.height),320)
        XCTAssertEqual(try Data(contentsOf:file.url),data)
        try FileManager.default.setAttributes([.modificationDate:alternate.addingTimeInterval(10)],ofItemAtPath:file.url.path)
        let stale=await CameraLibraryThumbnail.shared.load(key)
        XCTAssertNil(stale)
        try Data([1,2,3]).write(to:file.url,options:.atomic)
        let changed=try XCTUnwrap(CameraOriginalStore.list(directory:originals,receiptDirectory:receipts).first)
        XCTAssertNil(CameraLibraryThumbnail.Key(changed))
        XCTAssertThrowsError(try CameraOriginalStore.open(entry,receiptDirectory:receipts))
    }
}

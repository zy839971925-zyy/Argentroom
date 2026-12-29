// SPDX-License-Identifier: GPL-3.0-or-later
import XCTest
import CryptoKit
@testable import Argentroom

final class StudioProjectStoreTests:XCTestCase {
    func testExplicitProjectsShareOriginalButKeepIndependentRecipes()throws{
        let root=FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer{try? FileManager.default.removeItem(at:root)}
        let store=StudioProjectStore(root:root)
        let data=Data((0..<16384).map{UInt8($0&255)})
        var first=Recipe();first.filmEV=0.7
        var second=first;second.film="kodak_portra_400";second.filmEV = -0.3
        let a=try store.save(name:"第一次",source:.photo(data,name:"original.jpg"),recipe:first,pixelCeiling:12_000_000)
        let b=try store.save(name:"第二次",source:.photo(data,name:"original.jpg"),recipe:second,pixelCeiling:6_000_000)
        XCTAssertNotEqual(a.id,b.id)
        XCTAssertEqual(a.sourceHash,b.sourceHash)
        let originals=root.appendingPathComponent("originals")
        XCTAssertEqual(try FileManager.default.contentsOfDirectory(atPath:originals.path).count,1)
        let (reopened,source)=try store.reopen(a.id)
        XCTAssertEqual(reopened.recipe,first);XCTAssertEqual(reopened.pixelCeiling,12_000_000)
        guard case let .photo(bytes,name)=source else{return XCTFail("wrong source")}
        XCTAssertEqual(bytes,data);XCTAssertEqual(name,"original.jpg")
        let updated=try store.save(name:"第二次修订",source:.photo(data,name:"original.jpg"),recipe:first,pixelCeiling:3_000_000,updating:b.id)
        XCTAssertEqual(updated.id,b.id)
        XCTAssertEqual(updated.created,b.created)
        XCTAssertThrowsError(try store.save(name:"invalid",source:.photo(Data([5]),name:"other.jpg"),
            recipe:first,pixelCeiling:3_000_000,updating:a.id))
        XCTAssertEqual(try store.list().count,2)
        try store.remove(a.id)
        XCTAssertTrue(FileManager.default.fileExists(atPath:originals.appendingPathComponent(a.sourceHash+".bytes").path))
        try store.remove(b.id)
        XCTAssertEqual(try store.list().count,0)
        XCTAssertEqual(try FileManager.default.contentsOfDirectory(atPath:originals.path).count,0)
        XCTAssertEqual(bytes,data,"Open working data remains independent of project deletion")
    }
    func testCorruptedOriginalRefusesOpenAndUpdateWithoutOverwriting()throws{
        let root=FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer{try? FileManager.default.removeItem(at:root)}
        let store=StudioProjectStore(root:root)
        let source=Data([1,2,3,4])
        let project=try store.save(name:"Keep",source:.photo(source,name:"photo.jpg"),recipe:Recipe(),pixelCeiling:3_000_000)
        let path=root.appendingPathComponent("originals").appendingPathComponent(project.sourceHash+".bytes")
        let corrupt=Data([4,3,2,1]);try corrupt.write(to:path)
        XCTAssertThrowsError(try store.reopen(project.id))
        XCTAssertThrowsError(try store.save(name:"Keep",source:.photo(source,name:"photo.jpg"),
            recipe:Recipe(),pixelCeiling:3_000_000,updating:project.id))
        XCTAssertEqual(try Data(contentsOf:path),corrupt)
        XCTAssertEqual(try store.list().count,1)
    }
    func testRealRawProjectReopensPrivateWorkingSnapshotWithOriginalHash()throws{
        let root=FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer{try? FileManager.default.removeItem(at:root)}
        let store=StudioProjectStore(root:root)
        let bundle=Bundle(for:Self.self)
        let fixture=try XCTUnwrap(bundle.url(forResource:"sony_a7iii",withExtension:"arw",subdirectory:"Fixtures"))
        let doc=try RawDocument.importFile(fixture)
        let project=try store.save(name:"Sony 原片",source:.raw(doc),recipe:Recipe(),pixelCeiling:12_000_000)
        let (_,working)=try store.reopen(project.id)
        guard case let .raw(reopened)=working else{return XCTFail("RAW became JPEG")}
        XCTAssertEqual(reopened.sha256,doc.sha256)
        XCTAssertEqual(reopened.name,doc.name)
        try store.remove(project.id)
        XCTAssertTrue(FileManager.default.fileExists(atPath:reopened.url.path))
        XCTAssertEqual(SHA256.hash(data:try Data(contentsOf:reopened.url)).map{String(format:"%02x",$0)}.joined(),doc.sha256)
    }
    func testAnotherIPadWindowCannotOverwriteOrDeleteAChangedRevision()throws{
        let root=FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer{try? FileManager.default.removeItem(at:root)}
        let left=StudioProjectStore(root:root),right=StudioProjectStore(root:root)
        let source=StudioProjectSource.photo(Data([32,65,89]),name:"A.jpg")
        let initial=try left.save(name:"A",source:source,recipe:Recipe(),pixelCeiling:12_000_000)
        let stale=try right.reopen(initial.id).0
        var edited=initial.recipe;edited.filmEV=0.7
        let current=try left.save(name:"A",source:source,recipe:edited,pixelCeiling:6_000_000,
            updating:initial.id,expected:initial)
        var other=stale.recipe;other.manualRotation=90
        XCTAssertThrowsError(try right.save(name:"B",source:source,recipe:other,pixelCeiling:3_000_000,
            updating:stale.id,expected:stale)){error in
            guard case StudioProjectFailure.conflict=error else{return XCTFail("Wrong failure: \(error)")}
        }
        XCTAssertThrowsError(try right.remove(stale.id,expected:stale)){error in
            guard case StudioProjectFailure.conflict=error else{return XCTFail("Wrong failure: \(error)")}
        }
        let fork=try right.save(name:"B",source:source,recipe:other,pixelCeiling:3_000_000)
        let fresh=StudioProjectStore(root:root)
        XCTAssertEqual(try fresh.reopen(initial.id).0,current)
        XCTAssertEqual(try fresh.reopen(fork.id).0.recipe,other)
        XCTAssertEqual(fork.sourceHash,current.sourceHash)
    }

    func testUnreadableOwnerDoesNotHideHealthyRecordsOrAllowSourceDeletion()throws{
        let root=FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer{try? FileManager.default.removeItem(at:root)}
        let store=StudioProjectStore(root:root)
        let source=StudioProjectSource.photo(Data([7,8,9]),name:"A.jpg")
        let first=try store.save(name:"A",source:source,recipe:Recipe(),pixelCeiling:3_000_000)
        let second=try store.save(name:"B",source:source,recipe:Recipe(),pixelCeiling:6_000_000)
        let file=root.appendingPathComponent("records").appendingPathComponent(first.id.uuidString+".json")
        let original=try Data(contentsOf:file),unreadable=Data("{".utf8)
        try unreadable.write(to:file,options:.atomic)
        let restarted=StudioProjectStore(root:root)
        let catalog=try restarted.catalog()
        XCTAssertEqual(catalog.unreadable,1);XCTAssertNotNil(catalog.warning)
        XCTAssertEqual(catalog.projects,[second])
        XCTAssertThrowsError(try restarted.reopen(first.id))
        let edited=try restarted.save(name:"B2",source:source,recipe:Recipe(),pixelCeiling:12_000_000,
            updating:second.id,expected:second)
        XCTAssertThrowsError(try restarted.remove(edited.id,expected:edited)){error in
            guard case StudioProjectFailure.unverifiedOwners=error else{return XCTFail("Wrong failure: \(error)")}
        }
        XCTAssertEqual(try restarted.reopen(edited.id).0,edited)
        XCTAssertEqual(try Data(contentsOf:file),unreadable)
        try original.write(to:file,options:.atomic)
        XCTAssertNil(try restarted.catalog().warning)
        try restarted.remove(edited.id,expected:edited)
        XCTAssertEqual(try restarted.reopen(first.id).0,first)
    }

    func testUnreadableRecordsStillCountTowardCapacity()throws{
        let root=FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer{try? FileManager.default.removeItem(at:root)}
        let store=StudioProjectStore(root:root)
        let source=StudioProjectSource.photo(Data([7,8,9]),name:"A.jpg")
        let current=try store.save(name:"A",source:source,recipe:Recipe(),pixelCeiling:3_000_000)
        let records=root.appendingPathComponent("records")
        for _ in 1..<StudioProjectStore.maximumProjects{
            try Data("{}".utf8).write(to:records.appendingPathComponent(UUID().uuidString+".json"))
        }
        XCTAssertThrowsError(try store.save(name:"B",source:source,recipe:Recipe(),pixelCeiling:3_000_000)){error in
            guard case StudioProjectFailure.capacity=error else{return XCTFail("Wrong failure: \(error)")}
        }
        XCTAssertEqual(try store.catalog().unreadable,StudioProjectStore.maximumProjects-1)
        XCTAssertEqual(try store.list(),[current])
        XCTAssertEqual(try store.reopen(current.id).0,current)
    }

    func testCancelledSaveLeavesPublishedRevisionAndNoStagingFiles()async throws{
        let root=FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer{try? FileManager.default.removeItem(at:root)}
        let store=StudioProjectStore(root:root)
        let source=StudioProjectSource.photo(Data([3,4,5]),name:"A.jpg")
        let project=try store.save(name:"A",source:source,recipe:Recipe(),pixelCeiling:3_000_000)
        let interrupted=Task.detached{
            withUnsafeCurrentTask{$0?.cancel()}
            return try store.save(name:"B",source:source,recipe:Recipe(),pixelCeiling:6_000_000,
                updating:project.id,expected:project)
        }
        do{_=try await interrupted.value;XCTFail("A cancelled save committed")}
        catch is CancellationError{}
        let fresh=StudioProjectStore(root:root)
        XCTAssertEqual(try fresh.reopen(project.id).0,project)
        for folder in ["records","originals"]{
            let url=root.appendingPathComponent(folder)
            XCTAssertEqual(try FileManager.default.contentsOfDirectory(atPath:url.path).count,1)
        }
    }
}
